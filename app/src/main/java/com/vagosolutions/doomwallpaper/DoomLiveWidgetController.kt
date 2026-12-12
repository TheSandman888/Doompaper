package com.vagosolutions.doomwallpaper

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.SizeF
import android.widget.RemoteViews
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Manages live gameplay rendering and RemoteViews streaming for the Doompaper Live View widget.
 *
 * Key stability, smoothness & resolution scaling design:
 * - Reads exact launcher widget dimensions via OPTION_APPWIDGET_SIZES (API 31+) with
 *   orientation-aware MIN/MAX fallbacks, subtracts widget header/footer chrome, and scales
 *   each widget's pixel resolution dynamically to match its exact physical aspect ratio and size.
 * - Renders standalone ticks pixel-for-pixel at the widget's exact resolution (exactSize = true)
 *   so there is zero resampling blur, stretching, or cropping.
 * - Always calls AppWidgetManager.updateAppWidget() with double-buffered RGB_565 Bitmaps and
 *   cached PendingIntents so system_server never accumulates leaked bitmaps in mBitmapCache.
 * - Coordinates with DoomWidgetLiveService (specialUse FGS) when no live wallpaper is active so
 *   Android 12–15's Cached App Freezer never freezes the widget after leaving the app.
 */
object DoomLiveWidgetController {

    private const val TAG = "DoomLiveWidget"
    private const val KEY_WIDGET_LIVE = "widget_live_enabled"
    private const val STANDALONE_INTERVAL_MS = 90L
    private const val MIRROR_INTERVAL_MS = 90L
    private const val POWER_SAVE_INTERVAL_MS = 240L
    private const val EXTERNAL_HOLD_MS = 260L

    // Dynamic resolution bounds: scales smoothly from small 2x2 widgets up to large 5x5/tablet widgets
    // while keeping every RGB_565 frame well under Binder IPC limits (~45 KB to ~144 KB).
    private const val MIN_WIDGET_PIXELS = 24_000
    private const val MAX_WIDGET_PIXELS = 72_000
    private const val WIDGET_MIN_W = 144
    private const val WIDGET_MAX_W = 360
    private const val WIDGET_MIN_H = 96
    private const val WIDGET_MAX_H = 340
    private const val WIDGET_CHROME_H_DP = 68f
    private const val WIDGET_CHROME_W_DP = 4f

    private data class WidgetTargetSize(val width: Int, val height: Int)

    private val lock = Any()
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var standaloneSim: DoomEngineSimulator? = null
    private var standaloneAi: ModelInferenceEngine? = null
    private var appContextRef: Context? = null

    private class SizeBitmapRing {
        val slots = arrayOfNulls<Bitmap>(2)
        var nextSlot = 0
        fun recycleAll() {
            for (i in slots.indices) {
                slots[i]?.let { if (!it.isRecycled) it.recycle() }
                slots[i] = null
            }
        }
    }

    private var scaledPixels = IntArray(0)
    private val bitmapRings = HashMap<WidgetTargetSize, SizeBitmapRing>()
    private var mirrorStagingPixels = IntArray(0)
    private var mirrorBusy = false

    private val widgetSizes = HashMap<Int, WidgetTargetSize>()
    private var primaryTarget = WidgetTargetSize(240, 148)
    private var lastMeasuredOrientation = Configuration.ORIENTATION_UNDEFINED

    private var cachedOpenPi: PendingIntent? = null
    private var cachedTogglePi: PendingIntent? = null
    private var cachedNextPi: PendingIntent? = null

    @Volatile
    private var running = false

    @Volatile
    private var liveEnabled = true

    @Volatile
    private var livePrefLoaded = false

    @Volatile
    private var lastPushMs = 0L

    @Volatile
    private var lastExternalPublishMs = 0L

    @Volatile
    private var lastWidgetCheckMs = 0L

    @Volatile
    private var cachedHasWidgets = false

    @Volatile
    private var lastMissionIdx = 0

    @Volatile
    private var externalMissionAdvanceSeq = 0

    fun currentMissionAdvanceSeq(): Int = externalMissionAdvanceSeq

    private val tickRunnable = object : Runnable {
        override fun run() {
            val ctx = appContextRef ?: return
            if (!running) return

            val ids = activeWidgetIds(ctx)
            if (ids.isEmpty()) {
                stopAll(ctx)
                return
            }

            val live = isLiveEnabled(ctx)
            val interactive = isScreenInteractive(ctx)
            if (!live || !interactive) {
                return
            }

            val startMs = SystemClock.uptimeMillis()
            val externalActive = (startMs - lastExternalPublishMs) < EXTERNAL_HOLD_MS
            var failedPush = false
            if (!externalActive) {
                try {
                    renderStandaloneStep(ctx, ids)
                } catch (t: Throwable) {
                    failedPush = true
                    Log.w(TAG, "Standalone widget frame transient failure: ${t.message}")
                }
            }

            val elapsedMs = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
            synchronized(lock) {
                if (running && liveEnabled && isScreenInteractive(ctx)) {
                    val baseInterval = if (isPowerSaveMode(ctx)) POWER_SAVE_INTERVAL_MS else STANDALONE_INTERVAL_MS
                    val targetInterval = when {
                        failedPush -> 220L
                        !externalActive && elapsedMs > 44L -> maxOf(baseInterval, elapsedMs * 2L).coerceAtMost(320L)
                        else -> baseInterval
                    }
                    val delayMs = (targetInterval - elapsedMs).coerceAtLeast(10L)
                    workerHandler?.postDelayed(this, delayMs)
                }
            }
        }
    }

    fun hasActiveWidgets(context: Context): Boolean {
        val ids = activeWidgetIds(context.applicationContext)
        cachedHasWidgets = ids.isNotEmpty()
        lastWidgetCheckMs = SystemClock.uptimeMillis()
        return cachedHasWidgets
    }

    fun isLiveEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(
            DoomWallpaperService.PREFS_NAME,
            Context.MODE_PRIVATE
        )
        val value = prefs.getBoolean(KEY_WIDGET_LIVE, true)
        liveEnabled = value
        livePrefLoaded = true
        return value
    }

    fun ensureRunning(context: Context, renderImmediately: Boolean = true) {
        val appCtx = context.applicationContext
        val ids = activeWidgetIds(appCtx)
        cachedHasWidgets = ids.isNotEmpty()
        lastWidgetCheckMs = SystemClock.uptimeMillis()
        if (ids.isEmpty()) {
            stopAll(appCtx)
            return
        }

        val live = isLiveEnabled(appCtx)
        synchronized(lock) {
            appContextRef = appCtx
            ensureWorkerLocked()
            registerScreenReceiverLocked(appCtx)
            refreshWidgetSizesLocked(appCtx, ids, force = true)
            running = true
            val h = workerHandler ?: return
            h.removeCallbacks(tickRunnable)
            if (renderImmediately) {
                h.post {
                    try {
                        renderStandaloneStep(appCtx, activeWidgetIds(appCtx))
                    } catch (t: Throwable) {
                        Log.w(TAG, "Immediate widget render failed: ${t.message}")
                    }
                }
            }
            if (live && isScreenInteractive(appCtx)) {
                h.postDelayed(tickRunnable, STANDALONE_INTERVAL_MS)
            }
        }
        DoomWidgetLiveService.sync(appCtx)
    }

    /**
     * Called when the companion app goes to background so standalone widget rendering
     * and the keep-alive service take over immediately with zero handoff stutter.
     */
    fun onCompanionAppPaused(context: Context) {
        val appCtx = context.applicationContext
        if (!hasActiveWidgets(appCtx) || !isLiveEnabled(appCtx)) return
        lastExternalPublishMs = 0L
        DoomWidgetLiveService.sync(appCtx)
        synchronized(lock) {
            appContextRef = appCtx
            ensureWorkerLocked()
            registerScreenReceiverLocked(appCtx)
            running = true
            if (isScreenInteractive(appCtx)) {
                workerHandler?.removeCallbacks(tickRunnable)
                workerHandler?.post(tickRunnable)
            }
        }
    }

    fun toggleLive(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(DoomWallpaperService.PREFS_NAME, Context.MODE_PRIVATE)
        val next = !prefs.getBoolean(KEY_WIDGET_LIVE, true)
        prefs.edit().putBoolean(KEY_WIDGET_LIVE, next).apply()
        liveEnabled = next
        livePrefLoaded = true

        synchronized(lock) {
            appContextRef = appCtx
            ensureWorkerLocked()
            running = next
            val h = workerHandler ?: return
            h.removeCallbacks(tickRunnable)
            h.post {
                val ids = activeWidgetIds(appCtx)
                if (ids.isEmpty()) {
                    stopAll(appCtx)
                    return@post
                }
                try {
                    renderStandaloneStep(appCtx, ids)
                } catch (t: Throwable) {
                    Log.w(TAG, "Toggle live render failed: ${t.message}")
                }
                synchronized(lock) {
                    if (next && liveEnabled && isScreenInteractive(appCtx)) {
                        running = true
                        h.removeCallbacks(tickRunnable)
                        h.postDelayed(tickRunnable, STANDALONE_INTERVAL_MS)
                    } else {
                        running = false
                    }
                }
            }
        }
        DoomWidgetLiveService.sync(appCtx)
    }

    fun advanceMission(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            externalMissionAdvanceSeq++
            appContextRef = appCtx
            ensureWorkerLocked()
            val h = workerHandler ?: return
            h.post {
                val ids = activeWidgetIds(appCtx)
                if (ids.isEmpty()) return@post
                try {
                    val sim = getOrCreateSimulator(appCtx)
                    val total = DoomMissionCatalog.missions.size.coerceAtLeast(1)
                    lastMissionIdx = (lastMissionIdx + 1) % total
                    sim.selectMission(lastMissionIdx)
                    renderStandaloneStep(appCtx, ids)
                } catch (t: Throwable) {
                    Log.w(TAG, "Widget map advance failed: ${t.message}")
                }
            }
        }
        DoomWidgetLiveService.sync(appCtx)
    }

    fun onOptionsChanged(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val ids = activeWidgetIds(appCtx)
            if (ids.isEmpty()) return
            appContextRef = appCtx
            ensureWorkerLocked()
            refreshWidgetSizesLocked(appCtx, ids, force = true)
            workerHandler?.post {
                try {
                    renderStandaloneStep(appCtx, activeWidgetIds(appCtx))
                } catch (t: Throwable) {
                    Log.w(TAG, "Widget resize render failed: ${t.message}")
                }
            }
        }
        DoomWidgetLiveService.sync(appCtx)
    }

    fun onWidgetsDeleted(context: Context, deletedIds: IntArray) {
        val appCtx = context.applicationContext
        val remaining = activeWidgetIds(appCtx)
        if (remaining.isEmpty()) {
            stopAll(appCtx)
            return
        }
        synchronized(lock) {
            for (id in deletedIds) {
                widgetSizes.remove(id)
            }
            refreshWidgetSizesLocked(appCtx, remaining, force = true)
            val activeSizes = widgetSizes.values.toSet()
            workerHandler?.post {
                pruneUnusedBitmapRings(activeSizes)
            }
        }
    }

    fun stopAll(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            cachedHasWidgets = false
            widgetSizes.clear()
            unregisterScreenReceiverLocked(appCtx)
            stopLoopLocked()
            val h = workerHandler
            if (h != null && Thread.currentThread() !== workerThread) {
                // Dispose simulator, AI interpreter, and bitmap rings strictly on the worker thread
                // so in-flight frames never race with native close() or Bitmap.recycle().
                h.post {
                    if (!running) {
                        disposeWorkerResources()
                    }
                }
            } else {
                disposeWorkerResources()
            }
        }
        DoomWidgetLiveService.sync(appCtx)
    }

    private fun disposeWorkerResources() {
        standaloneAi?.close()
        standaloneAi = null
        standaloneSim?.close()
        standaloneSim = null
        for (ring in bitmapRings.values) {
            ring.recycleAll()
        }
        bitmapRings.clear()
    }

    private fun pruneUnusedBitmapRings(activeSizes: Set<WidgetTargetSize>) {
        val iter = bitmapRings.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key !in activeSizes) {
                entry.value.recycleAll()
                iter.remove()
            }
        }
    }

    /**
     * Called by DoomPreviewViewModel or DoomWallpaperService after rendering a frame.
     * Throttled, double-buffered, and offloaded to the widget worker thread so it never
     * blocks the companion app or live wallpaper.
     */
    fun publishSharedFrame(context: Context, frame: DoomEngineSimulator.FrameData) {
        val now = SystemClock.uptimeMillis()
        val appCtx = context.applicationContext
        if (now - lastWidgetCheckMs > 2500L) {
            lastWidgetCheckMs = now
            cachedHasWidgets = activeWidgetIds(appCtx).isNotEmpty()
        }
        if (!cachedHasWidgets) return
        if (!livePrefLoaded) {
            isLiveEnabled(appCtx)
        }
        if (!liveEnabled) return
        val minInterval = if (isPowerSaveMode(appCtx)) POWER_SAVE_INTERVAL_MS else MIRROR_INTERVAL_MS
        if (now - lastPushMs < minInterval) return

        val srcW = frame.width
        val srcH = frame.height
        val needed = srcW * srcH
        if (needed <= 0 || frame.argbPixels.size < needed) return

        val missionCode = frame.missionCode
        val missionTitle = frame.missionTitle
        val hp = frame.health
        val ammo = frame.ammo
        val kills = frame.kills
        val weapon = frame.activeWeaponLabel

        synchronized(lock) {
            if (mirrorBusy) return
            if (mirrorStagingPixels.size < needed) {
                mirrorStagingPixels = IntArray(needed)
            }
            System.arraycopy(frame.argbPixels, 0, mirrorStagingPixels, 0, needed)
            mirrorBusy = true
            lastPushMs = now
            lastExternalPublishMs = now
            lastMissionIdx = frame.missionIndex
            appContextRef = appCtx
            ensureWorkerLocked()
            val h = workerHandler
            if (h == null) {
                mirrorBusy = false
                return
            }
            h.post {
                try {
                    val ids = activeWidgetIds(appCtx)
                    if (ids.isEmpty()) {
                        cachedHasWidgets = false
                        return@post
                    }
                    pushFrameToWidgets(
                        context = appCtx,
                        ids = ids,
                        srcPixels = mirrorStagingPixels,
                        srcW = srcW,
                        srcH = srcH,
                        missionCode = missionCode,
                        missionTitle = missionTitle,
                        health = hp,
                        ammo = ammo,
                        kills = kills,
                        weaponLabel = weapon
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "Shared frame push failed: ${t.message}")
                } finally {
                    synchronized(lock) {
                        mirrorBusy = false
                    }
                }
            }
        }
    }

    private fun renderStandaloneStep(
        context: Context,
        ids: IntArray
    ) {
        if (ids.isEmpty()) return
        val sim = getOrCreateSimulator(context)
        val ai = getOrCreateAi(context)

        val prefs = context.getSharedPreferences(DoomWallpaperService.PREFS_NAME, Context.MODE_PRIVATE)
        DoomRenderSettings.gzdoomEnhanced = prefs.getBoolean(DoomWallpaperService.KEY_GZDOOM_MODE, true)

        val target: WidgetTargetSize
        synchronized(lock) {
            refreshWidgetSizesLocked(context, ids, force = false)
            target = primaryTarget
        }

        // Render pixel-for-pixel at the exact widget target resolution (zero resampling artifacts!)
        sim.setViewportSize(
            targetWidth = target.width,
            targetHeight = target.height,
            maxPixels = (target.width * target.height).coerceIn(MIN_WIDGET_PIXELS, MAX_WIDGET_PIXELS),
            exactSize = true
        )

        val finalFrame = sim.nextFrame()
        val finalAction = ai.predict(
            ascii = finalFrame.asciiFrame,
            depth = finalFrame.depthBuffer,
            objectiveBearingError = finalFrame.objectiveBearingError,
            movedLastStep = finalFrame.movedLastStep,
            centerWallDist = finalFrame.centerWallDist,
            leftWallDist = finalFrame.leftWallDist,
            rightWallDist = finalFrame.rightWallDist,
            waitingAtDoor = finalFrame.waitingAtDoor,
            stuckNudgeActive = finalFrame.stuckNudgeActive,
            combatTargetBearing = finalFrame.combatTargetBearing,
            hasCombatTarget = finalFrame.hasCombatTarget,
            combatTargetDist = finalFrame.combatTargetDist
        )
        sim.applyAction(finalAction)

        lastMissionIdx = finalFrame.missionIndex
        lastPushMs = SystemClock.uptimeMillis()

        pushFrameToWidgets(
            context = context,
            ids = ids,
            srcPixels = finalFrame.argbPixels,
            srcW = finalFrame.width,
            srcH = finalFrame.height,
            missionCode = finalFrame.missionCode,
            missionTitle = finalFrame.missionTitle,
            health = finalFrame.health,
            ammo = finalFrame.ammo,
            kills = finalFrame.kills,
            weaponLabel = finalFrame.activeWeaponLabel
        )
    }

    private fun pushFrameToWidgets(
        context: Context,
        ids: IntArray,
        srcPixels: IntArray,
        srcW: Int,
        srcH: Int,
        missionCode: String,
        missionTitle: String,
        health: Int,
        ammo: Int,
        kills: Int,
        weaponLabel: String
    ) {
        if (srcW <= 0 || srcH <= 0 || srcPixels.size < srcW * srcH) return

        val groupedBySize = LinkedHashMap<WidgetTargetSize, MutableList<Int>>()
        synchronized(lock) {
            refreshWidgetSizesLocked(context, ids, force = false)
            for (id in ids) {
                val sz = widgetSizes[id] ?: primaryTarget
                groupedBySize.getOrPut(sz) { ArrayList(2) }.add(id)
            }
        }

        val isLive = liveEnabled
        val titleText = "$missionCode • ${missionTitle.uppercase()}"
        val statsText = "HP $health% • AMMO $ammo • KILLS $kills"
        ensurePendingIntents(context)
        val mgr = AppWidgetManager.getInstance(context)

        for ((size, idList) in groupedBySize) {
            val bitmap = buildScaledWidgetBitmap(srcPixels, srcW, srcH, size.width, size.height)
            val views = RemoteViews(context.packageName, R.layout.widget_doom_live)
            views.setImageViewBitmap(R.id.widget_viewport_image, bitmap)
            views.setTextViewText(R.id.widget_mission_title, titleText)
            views.setTextViewText(R.id.widget_stats_text, statsText)
            views.setTextViewText(R.id.widget_weapon_badge, weaponLabel)

            if (isLive) {
                views.setTextViewText(R.id.widget_live_badge, context.getString(R.string.widget_status_live))
                views.setTextColor(R.id.widget_live_badge, Color.parseColor("#FF39FF6E"))
                views.setImageViewResource(R.id.widget_btn_toggle_live, R.drawable.ic_widget_pause)
            } else {
                views.setTextViewText(R.id.widget_live_badge, context.getString(R.string.widget_status_paused))
                views.setTextColor(R.id.widget_live_badge, Color.parseColor("#FFFFB300"))
                views.setImageViewResource(R.id.widget_btn_toggle_live, R.drawable.ic_widget_play)
            }

            cachedOpenPi?.let { views.setOnClickPendingIntent(R.id.widget_viewport_image, it) }
            cachedTogglePi?.let { views.setOnClickPendingIntent(R.id.widget_btn_toggle_live, it) }
            cachedNextPi?.let { views.setOnClickPendingIntent(R.id.widget_btn_next_map, it) }

            // Always use updateAppWidget() so system_server replaces RemoteViews cleanly
            // without accumulating leaked bitmaps in mBitmapCache.
            mgr.updateAppWidget(idList.toIntArray(), views)
        }
    }

    private fun ensurePendingIntents(context: Context) {
        if (cachedOpenPi == null) {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            cachedOpenPi = PendingIntent.getActivity(
                context,
                1001,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        if (cachedTogglePi == null) {
            val toggleIntent = Intent(context, DoomLiveWidgetProvider::class.java).apply {
                action = DoomLiveWidgetProvider.ACTION_TOGGLE_LIVE
            }
            cachedTogglePi = PendingIntent.getBroadcast(
                context,
                1002,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        if (cachedNextPi == null) {
            val nextIntent = Intent(context, DoomLiveWidgetProvider::class.java).apply {
                action = DoomLiveWidgetProvider.ACTION_NEXT_MAP
            }
            cachedNextPi = PendingIntent.getBroadcast(
                context,
                1003,
                nextIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    private fun buildScaledWidgetBitmap(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): Bitmap {
        val pixelsToUse: IntArray
        val finalW: Int
        val finalH: Int
        if (srcW == dstW && srcH == dstH) {
            // Fast 1:1 exact path — zero resampling overhead or aliasing!
            pixelsToUse = src
            finalW = srcW
            finalH = srcH
        } else {
            val needed = dstW * dstH
            if (scaledPixels.size != needed) {
                scaledPixels = IntArray(needed)
            }
            val out = scaledPixels
            // Aspect-preserving crop + crisp fixed-point bilinear resample when mirroring
            // from a differently shaped companion/wallpaper frame
            val srcAspect = srcW.toFloat() / srcH.toFloat()
            val dstAspect = dstW.toFloat() / dstH.toFloat()
            var cropX = 0f
            var cropY = 0f
            var cropW = srcW.toFloat()
            var cropH = srcH.toFloat()
            if (srcAspect > dstAspect * 1.005f) {
                cropW = (srcH * dstAspect).coerceIn(1f, srcW.toFloat())
                cropX = (srcW - cropW) * 0.5f
            } else if (dstAspect > srcAspect * 1.005f) {
                cropH = (srcW / dstAspect).coerceIn(1f, srcH.toFloat())
                // Keep bottom weapon & status bar anchored cleanly
                cropY = (srcH - cropH) * 0.72f
            }

            val maxSx = srcW - 1
            val maxSy = srcH - 1
            val stepX = cropW / dstW.toFloat()
            val stepY = cropH / dstH.toFloat()

            for (y in 0 until dstH) {
                val fy = (cropY + (y + 0.5f) * stepY - 0.5f).coerceIn(0f, maxSy.toFloat())
                val y0 = fy.toInt()
                val y1 = min(y0 + 1, maxSy)
                val wy = ((fy - y0) * 256f).toInt()
                val iwy = 256 - wy
                val row0 = y0 * srcW
                val row1 = y1 * srcW
                val dstRow = y * dstW

                for (x in 0 until dstW) {
                    val fx = (cropX + (x + 0.5f) * stepX - 0.5f).coerceIn(0f, maxSx.toFloat())
                    val x0 = fx.toInt()
                    val x1 = min(x0 + 1, maxSx)
                    val wx = ((fx - x0) * 256f).toInt()
                    val iwx = 256 - wx

                    val c00 = src[row0 + x0]
                    val c10 = src[row0 + x1]
                    val c01 = src[row1 + x0]
                    val c11 = src[row1 + x1]

                    val w00 = (iwx * iwy) shr 8
                    val w10 = (wx * iwy) shr 8
                    val w01 = (iwx * wy) shr 8
                    val w11 = (wx * wy) shr 8

                    val r = (((c00 ushr 16) and 0xFF) * w00 +
                        ((c10 ushr 16) and 0xFF) * w10 +
                        ((c01 ushr 16) and 0xFF) * w01 +
                        ((c11 ushr 16) and 0xFF) * w11) ushr 8
                    val g = (((c00 ushr 8) and 0xFF) * w00 +
                        ((c10 ushr 8) and 0xFF) * w10 +
                        ((c01 ushr 8) and 0xFF) * w01 +
                        ((c11 ushr 8) and 0xFF) * w11) ushr 8
                    val b = ((c00 and 0xFF) * w00 +
                        (c10 and 0xFF) * w10 +
                        (c01 and 0xFF) * w01 +
                        (c11 and 0xFF) * w11) ushr 8

                    out[dstRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            pixelsToUse = out
            finalW = dstW
            finalH = dstH
        }

        // Per-size double-buffered bitmap ring so multi-size widgets (home + cover screen)
        // never overwrite or recycle a Bitmap while Binder/Launcher is reading it.
        val sizeKey = WidgetTargetSize(finalW, finalH)
        val ring = bitmapRings.getOrPut(sizeKey) { SizeBitmapRing() }
        val slot = ring.nextSlot
        ring.nextSlot = 1 - slot
        var bmp = ring.slots[slot]
        if (bmp == null || bmp.isRecycled || bmp.width != finalW || bmp.height != finalH) {
            bmp?.let { if (!it.isRecycled) it.recycle() }
            bmp = Bitmap.createBitmap(finalW, finalH, Bitmap.Config.RGB_565)
            ring.slots[slot] = bmp
        }
        bmp.setPixels(pixelsToUse, 0, finalW, 0, 0, finalW, finalH)
        return bmp
    }

    private fun refreshWidgetSizesLocked(context: Context, ids: IntArray, force: Boolean) {
        val orientation = context.resources.configuration.orientation
        val needsRefresh = force ||
            orientation != lastMeasuredOrientation ||
            ids.any { !widgetSizes.containsKey(it) }
        if (!needsRefresh) return

        lastMeasuredOrientation = orientation
        val mgr = AppWidgetManager.getInstance(context)
        val density = context.resources.displayMetrics.density.coerceIn(1f, 4.5f)
        val isLandscape = orientation == Configuration.ORIENTATION_LANDSCAPE

        widgetSizes.clear()
        var bestArea = 0
        var chosenPrimary: WidgetTargetSize? = null

        for (id in ids) {
            val opts = mgr.getAppWidgetOptions(id)
            val measured = computeWidgetTargetSize(opts, density, isLandscape)
            widgetSizes[id] = measured
            val area = measured.width * measured.height
            if (area > bestArea) {
                bestArea = area
                chosenPrimary = measured
            }
        }
        if (chosenPrimary != null) {
            primaryTarget = chosenPrimary
        }
    }

    private fun computeWidgetTargetSize(
        opts: Bundle,
        density: Float,
        isLandscape: Boolean
    ): WidgetTargetSize {
        var widthDp = 0f
        var heightDp = 0f

        // Android 12+ (API 31+): OPTION_APPWIDGET_SIZES provides the exact launcher cell layout sizes
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes: ArrayList<SizeF>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                opts.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            } else {
                @Suppress("DEPRECATION")
                opts.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            }
            if (!sizes.isNullOrEmpty()) {
                val chosen = if (sizes.size == 1) {
                    sizes[0]
                } else if (isLandscape) {
                    sizes.maxByOrNull { it.width / it.height.coerceAtLeast(1f) } ?: sizes[0]
                } else {
                    sizes.minByOrNull { it.width / it.height.coerceAtLeast(1f) } ?: sizes[0]
                }
                if (chosen.width > 0f && chosen.height > 0f) {
                    widthDp = chosen.width
                    heightDp = chosen.height
                }
            }
        }

        // Fallback for API 26–30 or launchers that don't populate OPTION_APPWIDGET_SIZES
        if (widthDp <= 0f || heightDp <= 0f) {
            val w = if (isLandscape) {
                opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
            } else {
                opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            }
            val h = if (isLandscape) {
                opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            } else {
                opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            }
            if (w > 0 && h > 0) {
                widthDp = w.toFloat()
                heightDp = h.toFloat()
            } else {
                widthDp = 280f
                heightDp = 200f
            }
        }

        // Subtract widget border + header + footer bars to get exact gameplay viewport dimensions
        val viewportWdp = (widthDp - WIDGET_CHROME_W_DP).coerceAtLeast(96f)
        val viewportHdp = (heightDp - WIDGET_CHROME_H_DP).coerceAtLeast(60f)
        val exactAspect = (viewportWdp.toDouble() / viewportHdp.toDouble()).coerceIn(0.45, 3.20)

        // Convert to physical pixels, then scale proportionally to widget size within our fast budget
        // Small widgets stay razor-sharp without wasting CPU; large widgets scale smoothly up to 72k px!
        val physicalW = (viewportWdp * density).toDouble()
        val physicalH = (viewportHdp * density).toDouble()
        val physicalArea = physicalW * physicalH

        // Target ~40% of physical pixel density (0.63x per axis), clamped cleanly between 24k and 72k px
        val adaptiveBudget = (physicalArea * 0.22).coerceIn(
            MIN_WIDGET_PIXELS.toDouble(),
            MAX_WIDGET_PIXELS.toDouble()
        )
        val targetPixels = min(physicalArea, adaptiveBudget)

        var targetH = sqrt(targetPixels / exactAspect)
        var targetW = targetH * exactAspect

        // Scale BOTH axes together when enforcing min/max bounds so aspect ratio remains exact
        if (targetW > WIDGET_MAX_W) {
            val s = WIDGET_MAX_W / targetW
            targetW *= s
            targetH *= s
        }
        if (targetH > WIDGET_MAX_H) {
            val s = WIDGET_MAX_H / targetH
            targetW *= s
            targetH *= s
        }
        if (targetW < WIDGET_MIN_W) {
            val s = WIDGET_MIN_W / targetW
            targetW *= s
            targetH *= s
        }
        if (targetH < WIDGET_MIN_H) {
            val s = WIDGET_MIN_H / targetH
            targetW *= s
            targetH *= s
        }

        val finalW = ((targetW.roundToInt().coerceIn(WIDGET_MIN_W, WIDGET_MAX_W) + 1) / 2) * 2
        val finalH = ((targetH.roundToInt().coerceIn(WIDGET_MIN_H, WIDGET_MAX_H) + 1) / 2) * 2
        return WidgetTargetSize(finalW, finalH)
    }

    private fun getOrCreateSimulator(context: Context): DoomEngineSimulator {
        return standaloneSim ?: DoomEngineSimulator(context.applicationContext, "doom1.wad").also {
            standaloneSim = it
        }
    }

    private fun getOrCreateAi(context: Context): ModelInferenceEngine {
        return standaloneAi ?: ModelInferenceEngine(context.applicationContext).also {
            standaloneAi = it
        }
    }

    private fun activeWidgetIds(context: Context): IntArray {
        val mgr = AppWidgetManager.getInstance(context)
        return mgr.getAppWidgetIds(ComponentName(context, DoomLiveWidgetProvider::class.java))
    }

    private fun isScreenInteractive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isInteractive
    }

    private fun isPowerSaveMode(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isPowerSaveMode
    }

    private fun ensureWorkerLocked() {
        if (workerThread?.isAlive == true && workerHandler != null) return
        val thread = HandlerThread("DoomLiveWidgetThread", Process.THREAD_PRIORITY_DEFAULT).apply {
            start()
        }
        workerThread = thread
        workerHandler = Handler(thread.looper)
    }

    private fun stopLoopLocked() {
        running = false
        workerHandler?.removeCallbacks(tickRunnable)
    }

    private fun registerScreenReceiverLocked(context: Context) {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        synchronized(lock) {
                            workerHandler?.removeCallbacks(tickRunnable)
                        }
                    }
                    Intent.ACTION_SCREEN_ON,
                    Intent.ACTION_USER_PRESENT -> {
                        ensureRunning(ctx, renderImmediately = true)
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        screenReceiver = receiver
    }

    private fun unregisterScreenReceiverLocked(context: Context) {
        val r = screenReceiver ?: return
        runCatching { context.unregisterReceiver(r) }
        screenReceiver = null
    }
}
