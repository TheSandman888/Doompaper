package com.vagosolutions.doomwallpaper

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.Display
import android.view.SurfaceHolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DoomWallpaperService : WallpaperService() {

    companion object {
        const val PREFS_NAME = "doom_wallpaper_prefs"
        const val KEY_SHOW_HUD = "show_hud_overlay"
        const val KEY_GZDOOM_MODE = "gzdoom_enhanced_mode"
        private const val WALLPAPER_MAX_PIXELS = 64_000
        private const val WALLPAPER_COVER_PIXELS = 56_000
        private const val WALLPAPER_POWER_SAVE_PIXELS = 42_000
        private const val TARGET_FRAME_MS = 33L
        private const val POWER_SAVE_FRAME_MS = 66L

        private val activeEngineCount = AtomicInteger(0)

        val isWallpaperEngineActive: Boolean
            get() = activeEngineCount.get() > 0
    }

    override fun onCreateEngine(): Engine = DoomEngine()

    inner class DoomEngine : Engine() {
        private lateinit var renderThread: HandlerThread
        private lateinit var handler: Handler

        @Volatile
        private var visible = false

        @Volatile
        private var showHud = true

        @Volatile
        private var gzdoomEnhanced = true

        @Volatile
        private var surfaceW = 0

        @Volatile
        private var surfaceH = 0

        private var frameBitmap: Bitmap? = null
        private val bitmapPaint = Paint().apply { isFilterBitmap = true }
        private val hudPaint = Paint().apply {
            color = Color.RED
            typeface = Typeface.MONOSPACE
            isAntiAlias = true
        }
        private val srcRect = Rect()
        private val dstRect = RectF()
        private val glRenderer = DoomWallpaperGlRenderer()
        private var useGlPipeline = true
        private var lastHandledWidgetMapSeq = DoomLiveWidgetController.currentMissionAdvanceSeq()

        private lateinit var inferenceEngine: ModelInferenceEngine
        private lateinit var doomSimulator: DoomEngineSimulator

        private val prefs by lazy {
            applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }

        private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
            when (key) {
                KEY_SHOW_HUD -> showHud = sp.getBoolean(KEY_SHOW_HUD, true)
                KEY_GZDOOM_MODE -> {
                    val enabled = sp.getBoolean(KEY_GZDOOM_MODE, true)
                    gzdoomEnhanced = enabled
                    DoomRenderSettings.gzdoomEnhanced = enabled
                    bitmapPaint.isFilterBitmap = enabled
                }
            }
        }

        private val powerManager by lazy {
            applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        }
        private var lastPowerCheckMs = 0L
        private var powerSaveActive = false

        private fun isCoverDisplaySurface(w: Int, h: Int): Boolean {
            val secondaryDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val disp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        displayContext?.display
                    } else {
                        null
                    }
                    disp != null && disp.displayId != Display.DEFAULT_DISPLAY
                } catch (_: Throwable) {
                    false
                }
            } else {
                false
            }
            return secondaryDisplay || (minOf(w, h) <= 840 && maxOf(w, h) <= 1220)
        }

        private fun currentPixelBudget(w: Int, h: Int): Int = when {
            powerSaveActive -> WALLPAPER_POWER_SAVE_PIXELS
            isCoverDisplaySurface(w, h) -> WALLPAPER_COVER_PIXELS
            else -> WALLPAPER_MAX_PIXELS
        }

        private val drawRunner = object : Runnable {
            override fun run() {
                if (!visible) return
                val now = SystemClock.uptimeMillis()
                if (now - lastPowerCheckMs > 3000L) {
                    lastPowerCheckMs = now
                    val prev = powerSaveActive
                    powerSaveActive = powerManager?.isPowerSaveMode == true
                    if (prev != powerSaveActive && surfaceW > 0 && surfaceH > 0) {
                        doomSimulator.setViewportSize(surfaceW, surfaceH, maxPixels = currentPixelBudget(surfaceW, surfaceH))
                    }
                }
                val t0 = System.nanoTime()
                drawFrame()
                val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                val targetMs = if (powerSaveActive) POWER_SAVE_FRAME_MS else TARGET_FRAME_MS
                val delay = (targetMs - elapsedMs).coerceAtLeast(2L)
                if (visible) handler.postDelayed(this, delay)
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            showHud = prefs.getBoolean(KEY_SHOW_HUD, true)
            gzdoomEnhanced = prefs.getBoolean(KEY_GZDOOM_MODE, true)
            DoomRenderSettings.gzdoomEnhanced = gzdoomEnhanced
            bitmapPaint.isFilterBitmap = gzdoomEnhanced
            prefs.registerOnSharedPreferenceChangeListener(prefsListener)

            renderThread = HandlerThread("DoomWallpaperThread", Process.THREAD_PRIORITY_DEFAULT).apply {
                start()
            }
            handler = Handler(renderThread.looper)
            inferenceEngine = ModelInferenceEngine(applicationContext)
            doomSimulator = DoomEngineSimulator(applicationContext, "doom1.wad")
            activeEngineCount.incrementAndGet()
            DoomWidgetLiveService.sync(applicationContext)
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            if (width > 0 && height > 0) {
                surfaceW = width
                surfaceH = height
                doomSimulator.setViewportSize(width, height, maxPixels = currentPixelBudget(width, height))
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(drawRunner)
            val latch = CountDownLatch(1)
            val posted = handler.post {
                try {
                    glRenderer.releaseWindowSurface()
                } finally {
                    latch.countDown()
                }
            }
            if (posted) {
                runCatching { latch.await(250L, TimeUnit.MILLISECONDS) }
            }
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            handler.removeCallbacks(drawRunner)
            if (isVisible) handler.post(drawRunner)
        }

        override fun onDestroy() {
            visible = false
            if (activeEngineCount.decrementAndGet() < 0) {
                activeEngineCount.set(0)
            }
            runCatching { prefs.unregisterOnSharedPreferenceChangeListener(prefsListener) }
            handler.removeCallbacks(drawRunner)
            handler.post {
                glRenderer.release()
                doomSimulator.close()
                inferenceEngine.close()
                frameBitmap?.let { if (!it.isRecycled) it.recycle() }
                frameBitmap = null
                renderThread.quitSafely()
            }
            DoomWidgetLiveService.sync(applicationContext)
            super.onDestroy()
        }

        private fun drawFrame() {
            val holder = surfaceHolder
            var sw = surfaceW
            var sh = surfaceH
            if (sw <= 0 || sh <= 0) {
                val rect = holder.surfaceFrame
                if (rect != null && rect.width() > 0 && rect.height() > 0) {
                    sw = rect.width()
                    sh = rect.height()
                    surfaceW = sw
                    surfaceH = sh
                    doomSimulator.setViewportSize(sw, sh, maxPixels = currentPixelBudget(sw, sh))
                } else {
                    return
                }
            }

            // Initialize/bind the OpenGL ES 2.0 GPU shader pipeline if available
            val glReady = if (useGlPipeline) {
                val ok = glRenderer.ensureReady(holder, sw, sh)
                if (!ok) useGlPipeline = false
                ok
            } else {
                false
            }

            val frame: DoomEngineSimulator.FrameData
            val hudText: String?
            try {
                DoomRenderSettings.gzdoomEnhanced = gzdoomEnhanced
                bitmapPaint.isFilterBitmap = gzdoomEnhanced
                val widgetMapSeq = DoomLiveWidgetController.currentMissionAdvanceSeq()
                if (widgetMapSeq != lastHandledWidgetMapSeq) {
                    lastHandledWidgetMapSeq = widgetMapSeq
                    doomSimulator.nextMission()
                }

                // Multi-core raycast -> offload bloom, flashes, and scaling to GPU shader when GL is active
                frame = doomSimulator.nextFrame(gpuPostProcess = glReady)
                val action = inferenceEngine.predict(
                    ascii = frame.asciiFrame,
                    depth = frame.depthBuffer,
                    objectiveBearingError = frame.objectiveBearingError,
                    movedLastStep = frame.movedLastStep,
                    centerWallDist = frame.centerWallDist,
                    leftWallDist = frame.leftWallDist,
                    rightWallDist = frame.rightWallDist,
                    waitingAtDoor = frame.waitingAtDoor,
                    stuckNudgeActive = frame.stuckNudgeActive,
                    combatTargetBearing = frame.combatTargetBearing,
                    hasCombatTarget = frame.hasCombatTarget,
                    combatTargetDist = frame.combatTargetDist
                )
                doomSimulator.applyAction(action)
                DoomLiveWidgetController.publishSharedFrame(applicationContext, frame)

                hudText = if (showHud) {
                    val tenths = (inferenceEngine.lastLatencyMs * 10.0).toInt()
                    val msStr = "${tenths / 10}.${tenths % 10}"
                    "${frame.missionCode} | ${frame.objectiveSummary} | AI: ${msStr}ms"
                } else {
                    null
                }
            } catch (t: Throwable) {
                android.util.Log.e("DoomWallpaper", "Wallpaper frame prepare failed", t)
                return
            }

            // Primary path: GPU OpenGL ES 2.0 shader post-processing & presentation
            if (glReady) {
                if (glRenderer.renderFrame(frame, gzdoomEnhanced, hudText)) {
                    return
                }
                // If GL surface swap fails transiently, fall back cleanly on next tick
                return
            }

            // Fallback path: GPU-accelerated hardware Canvas blit (only used if EGL/GLES20 is unavailable)
            val bmp = ensureFallbackBitmap(frame.width, frame.height)
            bmp.setPixels(
                frame.argbPixels,
                0,
                frame.width,
                0,
                0,
                frame.width,
                frame.height
            )

            val canvas = try {
                holder.lockHardwareCanvas()
            } catch (_: Throwable) {
                try {
                    holder.lockCanvas()
                } catch (_: Throwable) {
                    null
                }
            } ?: return

            try {
                val w = canvas.width
                val h = canvas.height
                if (w != surfaceW || h != surfaceH) {
                    surfaceW = w
                    surfaceH = h
                    doomSimulator.setViewportSize(w, h, maxPixels = currentPixelBudget(w, h))
                }
                val bmpAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
                val surfAspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
                if (bmpAspect > surfAspect * 1.005f) {
                    val cropW = (bmp.height * surfAspect).toInt().coerceIn(1, bmp.width)
                    val left = (bmp.width - cropW) / 2
                    srcRect.set(left, 0, left + cropW, bmp.height)
                } else if (surfAspect > bmpAspect * 1.005f) {
                    val cropH = (bmp.width / surfAspect).toInt().coerceIn(1, bmp.height)
                    val top = ((bmp.height - cropH) * 0.75f).toInt().coerceIn(0, bmp.height - cropH)
                    srcRect.set(0, top, bmp.width, top + cropH)
                } else {
                    srcRect.set(0, 0, bmp.width, bmp.height)
                }
                dstRect.set(0f, 0f, w.toFloat(), h.toFloat())
                canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)

                if (hudText != null) {
                    val baseSize = (minOf(w, h) * 0.028f).coerceIn(18f, 38f)
                    hudPaint.textSize = baseSize
                    val maxTextW = (w - 48f).coerceAtLeast(120f)
                    val measured = hudPaint.measureText(hudText).coerceAtLeast(1f)
                    if (measured > maxTextW) {
                        hudPaint.textSize = (baseSize * (maxTextW / measured)).coerceAtLeast(14f)
                    }
                    val safeTop = if (h <= w * 1.25f) {
                        (h * 0.03f).coerceIn(18f, 44f)
                    } else {
                        (h * 0.055f).coerceIn(48f, 156f)
                    }
                    canvas.drawText(hudText, 24f, safeTop + hudPaint.textSize, hudPaint)
                }
            } catch (t: Throwable) {
                android.util.Log.e("DoomWallpaper", "Wallpaper frame draw failed", t)
            } finally {
                try {
                    holder.unlockCanvasAndPost(canvas)
                } catch (_: Throwable) {
                    // Surface may have been torn down during screen/launcher transition
                }
            }
        }

        private fun ensureFallbackBitmap(width: Int, height: Int): Bitmap {
            val current = frameBitmap
            if (current != null && !current.isRecycled && current.width == width && current.height == height) {
                return current
            }
            current?.let { if (!it.isRecycled) it.recycle() }
            val created = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            frameBitmap = created
            srcRect.set(0, 0, width, height)
            return created
        }
    }
}
