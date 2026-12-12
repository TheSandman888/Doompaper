package com.vagosolutions.doomwallpaper

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.RemoteViews
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Manages live gameplay rendering and RemoteViews streaming for the Doom AI Live View home screen widget.
 *
 * - Mirrors frames from the companion app or live wallpaper when either is active (zero duplicate CPU work).
 * - Automatically steps a lightweight standalone AI simulation when the user is viewing the home screen.
 * - Uses compact RGB_565 bitmaps (~100-140 KB) to stay well below Android's RemoteViews Binder IPC limit.
 * - Automatically pauses when the screen turns off to conserve battery.
 */
object DoomLiveWidgetController {

    private const val TAG = "DoomLiveWidget"
    private const val KEY_WIDGET_LIVE = "widget_live_enabled"
    private const val STANDALONE_INTERVAL_MS = 260L
    private const val MIRROR_INTERVAL_MS = 240L
    private const val EXTERNAL_HOLD_MS = 950L
    private const val MAX_WIDGET_PIXELS = 72_000

    private val lock = Any()
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var standaloneSim: DoomEngineSimulator? = null
    private var standaloneAi: ModelInferenceEngine? = null
    private var appContextRef: Context? = null

    private var scaledPixels = IntArray(0)
    private var targetW = 300
    private var targetH = 188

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

            val now = SystemClock.uptimeMillis()
            val externalActive = (now - lastExternalPublishMs) < EXTERNAL_HOLD_MS
            if (!externalActive) {
                try {
                    renderStandaloneStep(ctx, ids)
                } catch (t: Throwable) {
                    Log.e(TAG, "Standalone widget frame failed", t)
                }
            }

            synchronized(lock) {
                if (running && isLiveEnabled(ctx) && isScreenInteractive(ctx)) {
                    workerHandler?.postDelayed(this, STANDALONE_INTERVAL_MS)
                }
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
            ensureWorkerLocked()
            updateTargetDimensionsLocked(appCtx, ids)
            workerHandler?.post {
                try {
                    renderStandaloneStep(appCtx, activeWidgetIds(appCtx))
                } catch (t: Throwable) {
                    Log.e(TAG, "Widget resize render failed", t)
                }
            }
        }
    }

    fun stopAll(context: Context) {
        synchronized(lock) {
            cachedHasWidgets = false
            unregisterScreenReceiverLocked(context.applicationContext)
            stopLoopLocked()
            standaloneAi?.close()
            standaloneAi = null
            standaloneSim = null
        }
    }

    /**
     * Called by DoomPreviewViewModel or DoomWallpaperService after rendering a frame.
     * Throttled and offloaded to the widget worker thread so it never stalls the main renderer.
     */
    fun publishSharedFrame(context: Context, frame: DoomEngineSimulator.FrameData) {
        val now = SystemClock.uptimeMillis()
        val appCtx = context.applicationContext
        if (now - lastWidgetCheckMs > 2000L) {
            lastWidgetCheckMs = now
            cachedHasWidgets = activeWidgetIds(appCtx).isNotEmpty()
        }
        if (!cachedHasWidgets) return
        if (!liveEnabled) return
        if (now - lastPushMs < MIRROR_INTERVAL_MS) return

        lastPushMs = now
        lastExternalPublishMs = now
        lastMissionIdx = frame.missionIndex

        // Copy pixel buffer snapshot for safe handoff across threads
        val srcW = frame.width
        val srcH = frame.height
        val srcCopy = frame.argbPixels.copyOf()
        val missionCode = frame.missionCode
        val missionTitle = frame.missionTitle
        val hp = frame.health
        val ammo = frame.ammo
        val kills = frame.kills
        val weapon = frame.activeWeaponLabel

        synchronized(lock) {
            appContextRef = appCtx
            ensureWorkerLocked()
            workerHandler?.post {
                val ids = activeWidgetIds(appCtx)
                if (ids.isEmpty()) {
                    cachedHasWidgets = false
                    return@post
                }
                try {
                    pushFrameToWidgets(
                        context = appCtx,
                        ids = ids,
                        srcPixels = srcCopy,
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
                    Log.e(TAG, "Shared frame push failed", t)
                }
            }
        }
    }

    private fun renderStandaloneStep(context: Context, ids: IntArray) {
        if (ids.isEmpty()) return
        val sim = getOrCreateSimulator(context)
        val ai = getOrCreateAi(context)

        val prefs = context.getSharedPreferences(DoomWallpaperService.PREFS_NAME, Context.MODE_PRIVATE)
        DoomRenderSettings.gzdoomEnhanced = prefs.getBoolean(DoomWallpaperService.KEY_GZDOOM_MODE, true)

        sim.setViewportSize(targetW, targetH)

        // Advance 3 simulation steps per widget frame when live so AI movement feels fluid at ~4 fps
        val steps = if (isLiveEnabled(context)) 3 else 1
        var frame: DoomEngineSimulator.FrameData? = null
        for (i in 0 until steps) {
            val f = sim.nextFrame()
            frame = f
            val action = ai.predict(
                ascii = f.asciiFrame,
                depth = f.depthBuffer,
                objectiveBearingError = f.objectiveBearingError,
                movedLastStep = f.movedLastStep,
                centerWallDist = f.centerWallDist,
                leftWallDist = f.leftWallDist,
                rightWallDist = f.rightWallDist,
                waitingAtDoor = f.waitingAtDoor,
                stuckNudgeActive = f.stuckNudgeActive,
                combatTargetBearing = f.combatTargetBearing,
                hasCombatTarget = f.hasCombatTarget,
                combatTargetDist = f.combatTargetDist
            )
            sim.applyAction(action)
        }

        val finalFrame = frame ?: return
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
        val outW = targetW.coerceIn(160, 340)
        val outH = targetH.coerceIn(110, 260)
        val bitmap = buildCompactBitmap(srcPixels, srcW, srcH, outW, outH)

        val isLive = isLiveEnabled(context)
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

        val mgr = AppWidgetManager.getInstance(context)
        mgr.updateAppWidget(ids, views)
    }

    private fun buildCompactBitmap(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): Bitmap {
        val needed = dstW * dstH
        if (scaledPixels.size != needed) {
            scaledPixels = IntArray(needed)
        }
        val out = scaledPixels
        for (y in 0 until dstH) {
            val sy = (y * srcH) / dstH
            val srcRow = sy * srcW
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val sx = (x * srcW) / dstW
                out[dstRow + x] = src[srcRow + sx]
            }
        }
        val bmp = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.RGB_565)
        bmp.setPixels(out, 0, dstW, 0, 0, dstW, dstH)
        return bmp
    }

    private fun updateTargetDimensionsLocked(context: Context, ids: IntArray) {
        val mgr = AppWidgetManager.getInstance(context)
        var bestAspect = 1.6
        for (id in ids) {
            val opts = mgr.getAppWidgetOptions(id)
            val minW = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val minH = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            if (minW > 0 && minH > 0) {
                bestAspect = (minW.toDouble() / minH.toDouble()).coerceIn(0.75, 2.2)
                break
            }
        }
        val h = sqrt(MAX_WIDGET_PIXELS / bestAspect).roundToInt().coerceIn(120, 240)
        val w = (h * bestAspect).roundToInt().coerceIn(170, 336)
        targetW = (w / 2) * 2
        targetH = (h / 2) * 2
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

    private fun ensureWorkerLocked() {
        if (workerThread?.isAlive == true && workerHandler != null) return
        val thread = HandlerThread("DoomLiveWidgetThread").apply { start() }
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
