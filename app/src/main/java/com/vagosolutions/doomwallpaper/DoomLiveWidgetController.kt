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
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.widget.RemoteViews
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Manages live gameplay rendering and RemoteViews streaming for the Doompaper Live View widget.
 *
 * Key stability & smoothness design:
 * - Always calls AppWidgetManager.updateAppWidget() (never partiallyUpdateAppWidget() with bitmaps)
 *   so system_server replaces RemoteViews cleanly instead of accumulating leaked bitmaps in
 *   RemoteViews.mBitmapCache (which triggers Binder/memory freezes after ~5 seconds).
 *   AppWidgetHostView reuses the existing View hierarchy via reapply() whenever the layout ID matches.
 * - Uses double-buffered RGB_565 Bitmaps (~51 KB) and cached PendingIntents so frames are never
 *   mutated in flight and Binder overhead stays minimal.
 * - Coordinates with DoomWidgetLiveService (specialUse FGS) when no live wallpaper is active so
 *   Android 12–15's Cached App Freezer never freezes the widget 5 seconds after leaving the app.
 */
object DoomLiveWidgetController {

    private const val TAG = "DoomLiveWidget"
    private const val KEY_WIDGET_LIVE = "widget_live_enabled"
    private const val STANDALONE_INTERVAL_MS = 90L
    private const val MIRROR_INTERVAL_MS = 90L
    private const val POWER_SAVE_INTERVAL_MS = 240L
    private const val EXTERNAL_HOLD_MS = 260L
    private const val MAX_WIDGET_PIXELS = 26_000

    private val lock = Any()
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var standaloneSim: DoomEngineSimulator? = null
    private var standaloneAi: ModelInferenceEngine? = null
    private var appContextRef: Context? = null

    private var scaledPixels = IntArray(0)
    private val bitmapRing = arrayOfNulls<Bitmap>(2)
    private var bitmapRingIndex = 0
    private var mirrorStagingPixels = IntArray(0)
    private var mirrorBusy = false
    private var targetW = 208
    private var targetH = 128

    private var cachedOpenPi: PendingIntent? = null
    private var cachedTogglePi: PendingIntent? = null
    private var cachedNextPi: PendingIntent? = null

    @Volatile
    private var running = false

    @Volatile
    private var liveEnabled = true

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
            updateTargetDimensionsLocked(appCtx, ids)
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

        synchronized(lock) {
            appContextRef = appCtx
            ensureWorkerLocked()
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
                if (next && isScreenInteractive(appCtx)) {
                    running = true
                    h.postDelayed(tickRunnable, STANDALONE_INTERVAL_MS)
                }
            }
        }
        DoomWidgetLiveService.sync(appCtx)
    }

    fun advanceMission(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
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
            updateTargetDimensionsLocked(appCtx, ids)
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

    fun stopAll(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            cachedHasWidgets = false
            unregisterScreenReceiverLocked(appCtx)
            stopLoopLocked()
            standaloneAi?.close()
            standaloneAi = null
            standaloneSim?.close()
            standaloneSim = null
            for (i in bitmapRing.indices) {
                bitmapRing[i]?.let { if (!it.isRecycled) it.recycle() }
                bitmapRing[i] = null
            }
        }
        DoomWidgetLiveService.sync(appCtx)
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

        sim.setViewportSize(targetW, targetH, maxPixels = MAX_WIDGET_PIXELS)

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
        val outW = targetW.coerceIn(144, 240)
        val outH = targetH.coerceIn(96, 184)
        val bitmap = buildCompactBitmap(srcPixels, srcW, srcH, outW, outH)

        val isLive = liveEnabled
        val views = RemoteViews(context.packageName, R.layout.widget_doom_live)
        views.setImageViewBitmap(R.id.widget_viewport_image, bitmap)
        views.setTextViewText(R.id.widget_mission_title, "$missionCode • ${missionTitle.uppercase()}")
        views.setTextViewText(R.id.widget_stats_text, "HP $health% • AMMO $ammo • KILLS $kills")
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

        ensurePendingIntents(context)
        cachedOpenPi?.let { views.setOnClickPendingIntent(R.id.widget_viewport_image, it) }
        cachedTogglePi?.let { views.setOnClickPendingIntent(R.id.widget_btn_toggle_live, it) }
        cachedNextPi?.let { views.setOnClickPendingIntent(R.id.widget_btn_next_map, it) }

        // Always use updateAppWidget() so system_server replaces RemoteViews cleanly
        // (avoids partiallyUpdateAppWidget mBitmapCache accumulation/freeze while
        // AppWidgetHostView still reuses the existing View tree via reapply()).
        val mgr = AppWidgetManager.getInstance(context)
        mgr.updateAppWidget(ids, views)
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

    private fun buildCompactBitmap(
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
            pixelsToUse = src
            finalW = srcW
            finalH = srcH
        } else {
            val needed = dstW * dstH
            if (scaledPixels.size != needed) {
                scaledPixels = IntArray(needed)
            }
            val out = scaledPixels
            // Aspect-preserving crop so portrait wallpaper frames never stretch inside wide widgets
            val srcAspect = srcW.toFloat() / srcH.toFloat()
            val dstAspect = dstW.toFloat() / dstH.toFloat()
            var cropX = 0
            var cropY = 0
            var cropW = srcW
            var cropH = srcH
            if (srcAspect > dstAspect * 1.01f) {
                cropW = (srcH * dstAspect).roundToInt().coerceIn(1, srcW)
                cropX = (srcW - cropW) / 2
            } else if (dstAspect > srcAspect * 1.01f) {
                cropH = (srcW / dstAspect).roundToInt().coerceIn(1, srcH)
                // Bias slightly toward bottom so weapon & status bar stay nicely framed
                cropY = ((srcH - cropH) * 0.65f).roundToInt().coerceIn(0, srcH - cropH)
            }
            for (y in 0 until dstH) {
                val sy = cropY + (y * cropH) / dstH
                val srcRow = sy * srcW + cropX
                val dstRow = y * dstW
                for (x in 0 until dstW) {
                    val sx = (x * cropW) / dstW
                    out[dstRow + x] = src[srcRow + sx]
                }
            }
            pixelsToUse = out
            finalW = dstW
            finalH = dstH
        }

        // Double-buffer bitmaps so we never overwrite a Bitmap while Binder/Launcher is reading it
        val slot = bitmapRingIndex
        bitmapRingIndex = 1 - bitmapRingIndex
        var bmp = bitmapRing[slot]
        if (bmp == null || bmp.isRecycled || bmp.width != finalW || bmp.height != finalH) {
            bmp?.let { if (!it.isRecycled) it.recycle() }
            bmp = Bitmap.createBitmap(finalW, finalH, Bitmap.Config.RGB_565)
            bitmapRing[slot] = bmp
        }
        bmp.setPixels(pixelsToUse, 0, finalW, 0, 0, finalW, finalH)
        return bmp
    }

    private fun updateTargetDimensionsLocked(context: Context, ids: IntArray) {
        val mgr = AppWidgetManager.getInstance(context)
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        var bestAspect = 1.65
        for (id in ids) {
            val opts = mgr.getAppWidgetOptions(id)
            // On Android: portrait uses (MIN_WIDTH, MAX_HEIGHT); landscape uses (MAX_WIDTH, MIN_HEIGHT)
            val widthDp = if (isLandscape) {
                opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
            } else {
                opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            }
            val heightDp = if (isLandscape) {
                opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            } else {
                opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            }
            if (widthDp > 0 && heightDp > 0) {
                // Subtract top header + bottom telemetry bar (~64dp) so bitmap matches exact visible viewport
                val viewportHeightDp = (heightDp - 64).coerceAtLeast(60)
                bestAspect = (widthDp.toDouble() / viewportHeightDp.toDouble()).coerceIn(0.80, 2.35)
                break
            }
        }
        var h = sqrt(MAX_WIDGET_PIXELS / bestAspect)
        var w = h * bestAspect
        if (w > 240.0) {
            val s = 240.0 / w
            w *= s
            h *= s
        }
        if (h > 184.0) {
            val s = 184.0 / h
            w *= s
            h *= s
        }
        if (w < 152.0) {
            val s = 152.0 / w
            w *= s
            h *= s
        }
        targetW = ((w.roundToInt().coerceIn(144, 240) + 1) / 2) * 2
        targetH = ((h.roundToInt().coerceIn(96, 184) + 1) / 2) * 2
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
