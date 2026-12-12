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
 * - Mirrors frames from the companion app or live wallpaper when active (zero duplicate CPU work).
 * - Uses adaptive ~14 FPS pacing with compact RGB_565 bitmaps (~58 KB) and delta-only
 *   partiallyUpdateAppWidget ticks so widget playback stays smooth without lagging the launcher.
 * - Computes orientation-aware widget aspect ratios so resized widgets scale with zero distortion.
 */
object DoomLiveWidgetController {

    private const val TAG = "DoomLiveWidget"
    private const val KEY_WIDGET_LIVE = "widget_live_enabled"
    private const val STANDALONE_INTERVAL_MS = 72L
    private const val MIRROR_INTERVAL_MS = 72L
    private const val POWER_SAVE_INTERVAL_MS = 220L
    private const val EXTERNAL_HOLD_MS = 240L
    private const val MAX_WIDGET_PIXELS = 30_000
    private const val FULL_BIND_REFRESH_INTERVAL = 240

    private val lock = Any()
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var standaloneSim: DoomEngineSimulator? = null
    private var standaloneAi: ModelInferenceEngine? = null
    private var appContextRef: Context? = null

    private var scaledPixels = IntArray(0)
    private var reusableBitmap: Bitmap? = null
    private var mirrorStagingPixels = IntArray(0)
    private var mirrorBusy = false
    private var targetW = 224
    private var targetH = 136
    private var partialTickCounter = 0
    private var needsFullBind = true
    private var lastBoundMissionTitle: String? = null
    private var lastBoundStats: String? = null
    private var lastBoundWeapon: String? = null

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
                stopLoopLocked()
                return
            }

            val live = isLiveEnabled(ctx)
            val interactive = isScreenInteractive(ctx)
            if (!live || !interactive) {
                return
            }

            val startMs = SystemClock.uptimeMillis()
            val externalActive = (startMs - lastExternalPublishMs) < EXTERNAL_HOLD_MS
            if (!externalActive) {
                try {
                    renderStandaloneStep(ctx, ids, forceFullBind = needsFullBind)
                } catch (t: Throwable) {
                    Log.e(TAG, "Standalone widget frame failed", t)
                }
            }

            val elapsedMs = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
            synchronized(lock) {
                if (running && liveEnabled && isScreenInteractive(ctx)) {
                    val baseInterval = if (isPowerSaveMode(ctx)) POWER_SAVE_INTERVAL_MS else STANDALONE_INTERVAL_MS
                    // Adaptive backpressure: run at ~14 FPS on fast devices, auto-pace if launcher IPC is slow
                    val targetInterval = if (!externalActive && elapsedMs > 36L) {
                        maxOf(baseInterval, elapsedMs * 2L).coerceAtMost(320L)
                    } else {
                        baseInterval
                    }
                    val delayMs = (targetInterval - elapsedMs).coerceAtLeast(8L)
                    workerHandler?.postDelayed(this, delayMs)
                }
            }
        }
    }

    /**
     * Called when the companion app goes to background so standalone widget rendering
     * takes over immediately without waiting for EXTERNAL_HOLD_MS.
     */
    fun onCompanionAppPaused(context: Context) {
        val appCtx = context.applicationContext
        if (!cachedHasWidgets) {
            cachedHasWidgets = activeWidgetIds(appCtx).isNotEmpty()
        }
        if (!cachedHasWidgets || !liveEnabled) return
        lastExternalPublishMs = 0L
        synchronized(lock) {
            if (running && isScreenInteractive(appCtx)) {
                workerHandler?.removeCallbacks(tickRunnable)
                workerHandler?.post(tickRunnable)
            }
        }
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
            needsFullBind = true
            ensureWorkerLocked()
            registerScreenReceiverLocked(appCtx)
            updateTargetDimensionsLocked(appCtx, ids)
            running = true
            val h = workerHandler ?: return
            h.removeCallbacks(tickRunnable)
            if (renderImmediately) {
                h.post {
                    try {
                        renderStandaloneStep(appCtx, activeWidgetIds(appCtx), forceFullBind = true)
                    } catch (t: Throwable) {
                        Log.e(TAG, "Immediate widget render failed", t)
                    }
                }
            }
            if (live && isScreenInteractive(appCtx)) {
                h.postDelayed(tickRunnable, STANDALONE_INTERVAL_MS)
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
            needsFullBind = true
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
                    renderStandaloneStep(appCtx, ids, forceFullBind = true)
                } catch (t: Throwable) {
                    Log.e(TAG, "Toggle live render failed", t)
                }
                if (next && isScreenInteractive(appCtx)) {
                    running = true
                    h.postDelayed(tickRunnable, STANDALONE_INTERVAL_MS)
                }
            }
        }
    }

    fun advanceMission(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            appContextRef = appCtx
            needsFullBind = true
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
                    renderStandaloneStep(appCtx, ids, forceFullBind = true)
                } catch (t: Throwable) {
                    Log.e(TAG, "Widget map advance failed", t)
                }
            }
        }
    }

    fun onOptionsChanged(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val ids = activeWidgetIds(appCtx)
            if (ids.isEmpty()) return
            appContextRef = appCtx
            needsFullBind = true
            ensureWorkerLocked()
            updateTargetDimensionsLocked(appCtx, ids)
            workerHandler?.post {
                try {
                    renderStandaloneStep(appCtx, activeWidgetIds(appCtx), forceFullBind = true)
                } catch (t: Throwable) {
                    Log.e(TAG, "Widget resize render failed", t)
                }
            }
        }
    }

    fun stopAll(context: Context) {
        synchronized(lock) {
            cachedHasWidgets = false
            needsFullBind = true
            unregisterScreenReceiverLocked(context.applicationContext)
            stopLoopLocked()
            standaloneAi?.close()
            standaloneAi = null
            standaloneSim?.close()
            standaloneSim = null
            reusableBitmap?.let { if (!it.isRecycled) it.recycle() }
            reusableBitmap = null
        }
    }

    /**
     * Called by DoomPreviewViewModel or DoomWallpaperService after rendering a frame.
     * Throttled, allocation-free, and offloaded to a background worker so it never lags
     * the live wallpaper or Android launcher.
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
            // Skip if the background worker is still encoding the previous frame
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
                        weaponLabel = weapon,
                        forceFullBind = needsFullBind
                    )
                } catch (t: Throwable) {
                    Log.e(TAG, "Shared frame push failed", t)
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
        ids: IntArray,
        forceFullBind: Boolean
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
            weaponLabel = finalFrame.activeWeaponLabel,
            forceFullBind = forceFullBind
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
        weaponLabel: String,
        forceFullBind: Boolean
    ) {
        if (srcW <= 0 || srcH <= 0 || srcPixels.size < srcW * srcH) return
        val outW = targetW.coerceIn(144, 260)
        val outH = targetH.coerceIn(96, 200)
        val bitmap = buildCompactBitmap(srcPixels, srcW, srcH, outW, outH)

        val isLive = liveEnabled
        val doFullBind = forceFullBind || (partialTickCounter % FULL_BIND_REFRESH_INTERVAL == 0)
        partialTickCounter++
        if (doFullBind) {
            needsFullBind = false
        }

        val titleStr = "$missionCode • ${missionTitle.uppercase()}"
        val statsStr = "HP $health% • AMMO $ammo • KILLS $kills"

        val views = RemoteViews(context.packageName, R.layout.widget_doom_live)
        views.setImageViewBitmap(R.id.widget_viewport_image, bitmap)

        // Only bind TextViews on full bind or when values actually change to avoid launcher relayout lag
        if (doFullBind || titleStr != lastBoundMissionTitle) {
            views.setTextViewText(R.id.widget_mission_title, titleStr)
            lastBoundMissionTitle = titleStr
        }
        if (doFullBind || statsStr != lastBoundStats) {
            views.setTextViewText(R.id.widget_stats_text, statsStr)
            lastBoundStats = statsStr
        }
        if (doFullBind || weaponLabel != lastBoundWeapon) {
            views.setTextViewText(R.id.widget_weapon_badge, weaponLabel)
            lastBoundWeapon = weaponLabel
        }

        val mgr = AppWidgetManager.getInstance(context)
        if (doFullBind) {
            if (isLive) {
                views.setTextViewText(R.id.widget_live_badge, context.getString(R.string.widget_status_live))
                views.setTextColor(R.id.widget_live_badge, Color.parseColor("#FF39FF6E"))
                views.setImageViewResource(R.id.widget_btn_toggle_live, R.drawable.ic_widget_pause)
            } else {
                views.setTextViewText(R.id.widget_live_badge, context.getString(R.string.widget_status_paused))
                views.setTextColor(R.id.widget_live_badge, Color.parseColor("#FFFFB300"))
                views.setImageViewResource(R.id.widget_btn_toggle_live, R.drawable.ic_widget_play)
            }

            // Tap gameplay viewport to open full companion app
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPi = PendingIntent.getActivity(
                context,
                1001,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_viewport_image, openPi)

            // Tap Pause/Play button to toggle live streaming
            val toggleIntent = Intent(context, DoomLiveWidgetProvider::class.java).apply {
                action = DoomLiveWidgetProvider.ACTION_TOGGLE_LIVE
            }
            val togglePi = PendingIntent.getBroadcast(
                context,
                1002,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_toggle_live, togglePi)

            // Tap Next Map button to jump AI to next mission
            val nextIntent = Intent(context, DoomLiveWidgetProvider::class.java).apply {
                action = DoomLiveWidgetProvider.ACTION_NEXT_MAP
            }
            val nextPi = PendingIntent.getBroadcast(
                context,
                1003,
                nextIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_next_map, nextPi)

            mgr.updateAppWidget(ids, views)
        } else {
            // Partial update skips full view hierarchy re-inflation on the launcher main thread
            mgr.partiallyUpdateAppWidget(ids, views)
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

        var bmp = reusableBitmap
        if (bmp == null || bmp.isRecycled || bmp.width != finalW || bmp.height != finalH) {
            bmp?.let { if (!it.isRecycled) it.recycle() }
            bmp = Bitmap.createBitmap(finalW, finalH, Bitmap.Config.RGB_565)
            reusableBitmap = bmp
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
        if (w > 260.0) {
            val s = 260.0 / w
            w *= s
            h *= s
        }
        if (h > 200.0) {
            val s = 200.0 / h
            w *= s
            h *= s
        }
        if (w < 160.0) {
            val s = 160.0 / w
            w *= s
            h *= s
        }
        targetW = ((w.roundToInt().coerceIn(144, 260) + 1) / 2) * 2
        targetH = ((h.roundToInt().coerceIn(96, 200) + 1) / 2) * 2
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
                    Intent.ACTION_SCREEN_ON -> {
                        ensureRunning(ctx, renderImmediately = true)
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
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
