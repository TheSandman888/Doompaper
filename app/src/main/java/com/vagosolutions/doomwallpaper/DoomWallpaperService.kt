package com.vagosolutions.doomwallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.util.Locale

class DoomWallpaperService : WallpaperService() {

    companion object {
        const val PREFS_NAME = "doom_wallpaper_prefs"
        const val KEY_SHOW_HUD = "show_hud_overlay"
        const val KEY_GZDOOM_MODE = "gzdoom_enhanced_mode"
    }

    override fun onCreateEngine(): Engine = DoomEngine()

    inner class DoomEngine : Engine() {
        private lateinit var renderThread: HandlerThread
        private lateinit var handler: Handler

        @Volatile
        private var visible = false

        private var frameBitmap = Bitmap.createBitmap(
            DoomEngineSimulator.DEFAULT_WIDTH,
            DoomEngineSimulator.DEFAULT_HEIGHT,
            Bitmap.Config.ARGB_8888
        )
        private val bitmapPaint = Paint().apply { isFilterBitmap = false }
        private val hudPaint = Paint().apply {
            color = Color.RED
            typeface = Typeface.MONOSPACE
            isAntiAlias = true
        }
        private val srcRect = Rect(0, 0, DoomEngineSimulator.DEFAULT_WIDTH, DoomEngineSimulator.DEFAULT_HEIGHT)
        private val dstRect = RectF()

        private lateinit var inferenceEngine: ModelInferenceEngine
        private lateinit var doomSimulator: DoomEngineSimulator

        private val prefs by lazy {
            applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }

        private val drawRunner = object : Runnable {
            override fun run() {
                if (!visible) return
                val t0 = System.nanoTime()
                drawFrame()
                val elapsed = (System.nanoTime() - t0) / 1_000_000L
                val delay = (33L - elapsed).coerceAtLeast(1L)
                if (visible) handler.postDelayed(this, delay)
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            DoomRenderSettings.gzdoomEnhanced = prefs.getBoolean(KEY_GZDOOM_MODE, true)
            bitmapPaint.isFilterBitmap = DoomRenderSettings.gzdoomEnhanced
            renderThread = HandlerThread("DoomWallpaperThread").apply { start() }
            handler = Handler(renderThread.looper)
            inferenceEngine = ModelInferenceEngine(applicationContext)
            doomSimulator = DoomEngineSimulator(applicationContext, "doom1.wad")
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            doomSimulator.setViewportSize(width, height)
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            handler.removeCallbacks(drawRunner)
            if (isVisible) handler.post(drawRunner)
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(drawRunner)
            handler.post {
                inferenceEngine.close()
                renderThread.quitSafely()
            }
            super.onDestroy()
        }

        private fun drawFrame() {
            val holder = surfaceHolder
            val canvas = try {
                holder.lockCanvas() ?: return
            } catch (_: IllegalArgumentException) {
                return
            }
            try {
                val w = canvas.width
                val h = canvas.height
                doomSimulator.setViewportSize(w, h)

                val gzdoom = prefs.getBoolean(KEY_GZDOOM_MODE, true)
                DoomRenderSettings.gzdoomEnhanced = gzdoom
                bitmapPaint.isFilterBitmap = gzdoom
                val frame = doomSimulator.nextFrame()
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

                if (frameBitmap.width != frame.width || frameBitmap.height != frame.height) {
                    frameBitmap.recycle()
                    frameBitmap = Bitmap.createBitmap(
                        frame.width,
                        frame.height,
                        Bitmap.Config.ARGB_8888
                    )
                    srcRect.set(0, 0, frame.width, frame.height)
                }

                frameBitmap.setPixels(
                    frame.argbPixels,
                    0,
                    frame.width,
                    0,
                    0,
                    frame.width,
                    frame.height
                )

                dstRect.set(0f, 0f, w.toFloat(), h.toFloat())
                canvas.drawBitmap(frameBitmap, srcRect, dstRect, bitmapPaint)

                if (prefs.getBoolean(KEY_SHOW_HUD, true)) {
                    hudPaint.textSize = (minOf(w, h) * 0.032f).coerceAtLeast(22f)
                    val ms = String.format(Locale.US, "%.1f", inferenceEngine.lastLatencyMs)
                    canvas.drawText(
                        "${frame.missionCode} | ${frame.objectiveSummary} | AI: ${ms}ms",
                        24f,
                        hudPaint.textSize + 28f,
                        hudPaint
                    )
                }
            } catch (t: Throwable) {
                android.util.Log.e("DoomWallpaper", "Wallpaper frame draw failed", t)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }
    }
}
