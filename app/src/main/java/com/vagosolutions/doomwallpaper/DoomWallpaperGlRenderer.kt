package com.vagosolutions.doomwallpaper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer

/**
 * OpenGL ES 2.0 GPU presentation and post-processing pipeline for the Doompaper live wallpaper.
 *
 * The multi-core raycaster produces raw ARGB frames, then hands them off directly to this
 * GPU shader pipeline for:
 * - Zero-swizzle ARGB->RGBA texture upload (swizzled in the fragment shader)
 * - Hardware bilinear / crisp-nearest full-screen upscaling
 * - GPU bright-pass bloom glow and subtle vignette in Enhanced mode
 * - GPU damage flash, golden pickup flash, and Berserk overdrive edge aura
 * - Cached GPU-composited HUD text quad
 */
class DoomWallpaperGlRenderer {

    companion object {
        private const val TAG = "DoomGlRenderer"

        private val FULLSCREEN_QUAD = floatArrayOf(
            // x,    y,    u,   v
            -1f, -1f, 0f, 1f,
             1f, -1f, 1f, 1f,
            -1f,  1f, 0f, 0f,
             1f,  1f, 1f, 0f
        )

        private const val VERTEX_SHADER = """
            attribute vec2 aPos;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }
        """

        // Little-endian Android IntArray ARGB (0xAARRGGBB) uploaded as GL_RGBA/GL_UNSIGNED_BYTE
        // arrives in GLSL as (B, G, R, A), so .bgr restores exact (R, G, B) with zero CPU swizzle.
        private const val SCENE_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            uniform vec2 uTexelSize;
            uniform float uEnhancedFx;
            uniform float uDamageFlash;
            uniform float uPickupFlash;
            uniform float uOverdrivePulse;
            uniform float uViewRatio;
            uniform float uSwapRB;

            vec3 sampleRgb(vec2 uv) {
                vec4 raw = texture2D(uTexture, uv);
                return mix(raw.rgb, raw.bgr, uSwapRB);
            }

            void main() {
                vec3 col = sampleRgb(vTexCoord);
                if (vTexCoord.y < uViewRatio) {
                    if (uEnhancedFx > 0.5) {
                        // GPU 4-tap diagonal bright-pass bloom glow on emissive/hot pixels
                        vec2 d = uTexelSize * 1.65;
                        vec3 s0 = sampleRgb(clamp(vTexCoord + vec2( d.x,  d.y), vec2(0.0), vec2(1.0, uViewRatio)));
                        vec3 s1 = sampleRgb(clamp(vTexCoord + vec2(-d.x,  d.y), vec2(0.0), vec2(1.0, uViewRatio)));
                        vec3 s2 = sampleRgb(clamp(vTexCoord + vec2( d.x, -d.y), vec2(0.0), vec2(1.0, uViewRatio)));
                        vec3 s3 = sampleRgb(clamp(vTexCoord + vec2(-d.x, -d.y), vec2(0.0), vec2(1.0, uViewRatio)));
                        vec3 avg = (s0 + s1 + s2 + s3) * 0.25;
                        float luma = dot(avg, vec3(0.299, 0.587, 0.114));
                        float bright = max(0.0, luma - 0.66);
                        col += avg * (bright * 0.65);

                        // Subtle GPU vignette framing
                        vec2 centered = vec2(vTexCoord.x - 0.5, (vTexCoord.y / max(uViewRatio, 0.01)) - 0.5);
                        float vig = 1.0 - dot(centered, centered) * 0.24;
                        col *= clamp(vig, 0.80, 1.0);
                    }

                    if (uDamageFlash > 0.01) {
                        col.r = min(1.0, col.r + 0.32 * uDamageFlash);
                        col.gb *= (1.0 - 0.34 * uDamageFlash);
                    } else if (uPickupFlash > 0.01) {
                        col += vec3(0.28, 0.21, 0.07) * uPickupFlash;
                    } else if (uOverdrivePulse > 0.01) {
                        float edgeX = min(vTexCoord.x, 1.0 - vTexCoord.x);
                        float edgeY = min(vTexCoord.y, max(0.0, uViewRatio - vTexCoord.y));
                        float edge = min(edgeX, edgeY);
                        float border = clamp((0.08 - edge) / 0.08, 0.0, 1.0);
                        col.r = min(1.0, col.r + border * 0.28 * uOverdrivePulse);
                    }
                }
                gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
            }
        """

        private const val HUD_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """
    }

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglConfig: EGLConfig? = null
    private var attachedSurface: Surface? = null

    private var sceneProgram = 0
    private var hudProgram = 0
    private var sceneTexId = 0
    private var hudTexId = 0
    private var texWidth = 0
    private var texHeight = 0
    private var lastLinearFilter = true

    private var surfaceWidth = 0
    private var surfaceHeight = 0

    // Uniform / attribute locations for scene shader
    private var aScenePos = -1
    private var aSceneTex = -1
    private var uSceneTexture = -1
    private var uTexelSize = -1
    private var uEnhancedFx = -1
    private var uDamageFlash = -1
    private var uPickupFlash = -1
    private var uOverdrivePulse = -1
    private var uViewRatio = -1
    private var uSwapRB = -1

    // Uniform / attribute locations for HUD shader
    private var aHudPos = -1
    private var aHudTex = -1
    private var uHudTexture = -1

    private val swapRbValue = if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) 1f else 0f

    private val fullscreenBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(FULLSCREEN_QUAD.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(FULLSCREEN_QUAD)
            position(0)
        }

    private val hudQuadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private var pixelUploadBuffer: IntBuffer? = null
    private var pixelUploadCapacity = 0

    private var lastQuadFrameW = 0
    private var lastQuadFrameH = 0
    private var lastQuadSurfW = 0
    private var lastQuadSurfH = 0

    private var hudBitmap: Bitmap? = null
    private var hudCanvas: Canvas? = null
    private var lastHudText: String? = null
    private var lastHudSurfaceW = 0
    private val hudBgPaint = Paint().apply {
        color = Color.argb(148, 8, 6, 6)
        isAntiAlias = true
    }
    private val hudPaint = Paint().apply {
        color = Color.parseColor("#FFFF453A")
        typeface = Typeface.MONOSPACE
        isAntiAlias = true
    }

    val isReady: Boolean
        get() = eglDisplay != EGL14.EGL_NO_DISPLAY &&
            eglContext != EGL14.EGL_NO_CONTEXT &&
            eglSurface != EGL14.EGL_NO_SURFACE &&
            sceneProgram != 0

    fun ensureReady(holder: SurfaceHolder, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val surface = holder.surface
        if (surface == null || !surface.isValid) return false

        return try {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
                initEglCore()
            }
            if (eglSurface == EGL14.EGL_NO_SURFACE || attachedSurface != surface) {
                recreateWindowSurface(surface)
            }
            if (sceneProgram == 0) {
                initGlResources()
            }
            if (width != surfaceWidth || height != surfaceHeight) {
                surfaceWidth = width
                surfaceHeight = height
                GLES20.glViewport(0, 0, width, height)
            }
            isReady
        } catch (t: Throwable) {
            Log.w(TAG, "EGL/GLES20 init failed, falling back to hardware Canvas: ${t.message}")
            release()
            false
        }
    }

    fun renderFrame(
        frame: DoomEngineSimulator.FrameData,
        enhancedFx: Boolean,
        hudText: String?
    ): Boolean {
        if (!isReady) return false
        return try {
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                val err = EGL14.eglGetError()
                if (err == EGL14.EGL_CONTEXT_LOST) {
                    release()
                } else {
                    releaseWindowSurface()
                }
                return false
            }

            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES20.glDisable(GLES20.GL_BLEND)

            uploadSceneTexture(frame.argbPixels, frame.width, frame.height, enhancedFx)

            GLES20.glUseProgram(sceneProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneTexId)
            GLES20.glUniform1i(uSceneTexture, 0)
            GLES20.glUniform2f(uTexelSize, 1f / frame.width.coerceAtLeast(1), 1f / frame.height.coerceAtLeast(1))
            GLES20.glUniform1f(uEnhancedFx, if (enhancedFx) 1f else 0f)
            GLES20.glUniform1f(uDamageFlash, frame.damageFlashStrength)
            GLES20.glUniform1f(uPickupFlash, frame.pickupFlashStrength)
            GLES20.glUniform1f(uOverdrivePulse, frame.overdrivePulse)
            GLES20.glUniform1f(uViewRatio, frame.viewportHeightRatio)
            GLES20.glUniform1f(uSwapRB, swapRbValue)

            updateSceneQuadForAspect(frame.width, frame.height, surfaceWidth, surfaceHeight)

            fullscreenBuffer.position(0)
            GLES20.glEnableVertexAttribArray(aScenePos)
            GLES20.glVertexAttribPointer(aScenePos, 2, GLES20.GL_FLOAT, false, 16, fullscreenBuffer)
            fullscreenBuffer.position(2)
            GLES20.glEnableVertexAttribArray(aSceneTex)
            GLES20.glVertexAttribPointer(aSceneTex, 2, GLES20.GL_FLOAT, false, 16, fullscreenBuffer)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aScenePos)
            GLES20.glDisableVertexAttribArray(aSceneTex)

            if (!hudText.isNullOrEmpty() && hudProgram != 0 && hudTexId != 0) {
                drawHudOverlay(hudText)
            }

            val swapped = EGL14.eglSwapBuffers(eglDisplay, eglSurface)
            if (!swapped) {
                val err = EGL14.eglGetError()
                when (err) {
                    EGL14.EGL_CONTEXT_LOST -> release()
                    EGL14.EGL_BAD_SURFACE -> releaseWindowSurface()
                }
            }
            swapped
        } catch (t: Throwable) {
            Log.w(TAG, "GL render frame failed: ${t.message}")
            false
        }
    }

    private fun uploadSceneTexture(pixels: IntArray, width: Int, height: Int, linearFilter: Boolean) {
        val count = width * height
        if (pixelUploadBuffer == null || pixelUploadCapacity < count) {
            pixelUploadCapacity = count
            pixelUploadBuffer = ByteBuffer
                .allocateDirect(count * 4)
                .order(ByteOrder.nativeOrder())
                .asIntBuffer()
        }
        val buf = pixelUploadBuffer!!
        buf.clear()
        buf.put(pixels, 0, count)
        buf.position(0)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneTexId)
        if (linearFilter != lastLinearFilter) {
            lastLinearFilter = linearFilter
            val mode = if (linearFilter) GLES20.GL_LINEAR else GLES20.GL_NEAREST
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, mode)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, mode)
        }

        if (width != texWidth || height != texHeight) {
            texWidth = width
            texHeight = height
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                width,
                height,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                buf
            )
        } else {
            GLES20.glTexSubImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                0,
                0,
                width,
                height,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                buf
            )
        }
    }

    private fun updateSceneQuadForAspect(frameW: Int, frameH: Int, surfW: Int, surfH: Int) {
        if (frameW <= 0 || frameH <= 0 || surfW <= 0 || surfH <= 0) return
        if (frameW == lastQuadFrameW && frameH == lastQuadFrameH && surfW == lastQuadSurfW && surfH == lastQuadSurfH) {
            return
        }
        lastQuadFrameW = frameW
        lastQuadFrameH = frameH
        lastQuadSurfW = surfW
        lastQuadSurfH = surfH

        val frameAspect = frameW.toFloat() / frameH.toFloat()
        val surfAspect = surfW.toFloat() / surfH.toFloat()
        var u0 = 0f
        var u1 = 1f
        var v0 = 0f
        var v1 = 1f
        if (frameAspect > surfAspect * 1.005f) {
            // Frame is wider than surface -> crop left/right evenly so aspect stays 1:1
            val keep = (surfAspect / frameAspect).coerceIn(0.25f, 1f)
            val trim = (1f - keep) * 0.5f
            u0 = trim
            u1 = 1f - trim
        } else if (surfAspect > frameAspect * 1.005f) {
            // Surface is wider than frame -> anchor bottom status bar and trim top slightly
            val keep = (frameAspect / surfAspect).coerceIn(0.25f, 1f)
            v0 = (1f - keep) * 0.75f
            v1 = (v0 + keep).coerceAtMost(1f)
        }

        fullscreenBuffer.clear()
        fullscreenBuffer.put(
            floatArrayOf(
                -1f, -1f, u0, v1,
                 1f, -1f, u1, v1,
                -1f,  1f, u0, v0,
                 1f,  1f, u1, v0
            )
        )
        fullscreenBuffer.position(0)
    }

    private fun drawHudOverlay(hudText: String) {
        val minDim = minOf(surfaceWidth, surfaceHeight)
        val bmpW = surfaceWidth.coerceIn(256, 1600)
        val baseTextPx = (minDim * 0.028f).coerceIn(18f, 38f)
        val sidePad = (bmpW * 0.035f).coerceIn(16f, 44f)
        val maxTextWidth = (bmpW - sidePad * 2f - 24f).coerceAtLeast(120f)
        hudPaint.textSize = baseTextPx
        val measured = hudPaint.measureText(hudText).coerceAtLeast(1f)
        val textPx = if (measured > maxTextWidth) {
            (baseTextPx * (maxTextWidth / measured)).coerceAtLeast(14f)
        } else {
            baseTextPx
        }
        val bmpH = (textPx * 2.15f).toInt().coerceIn(40, 128)

        if (hudBitmap == null || hudBitmap!!.width != bmpW || hudBitmap!!.height != bmpH) {
            hudBitmap?.recycle()
            hudBitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            hudCanvas = Canvas(hudBitmap!!)
            lastHudText = null
        }

        if (hudText != lastHudText || lastHudSurfaceW != surfaceWidth) {
            lastHudText = hudText
            lastHudSurfaceW = surfaceWidth
            val canvas = hudCanvas!!
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            hudPaint.textSize = textPx
            val textW = hudPaint.measureText(hudText)
            val pillPadX = (textPx * 0.45f).coerceAtLeast(10f)
            val pillLeft = sidePad
            val pillRight = (pillLeft + textW + pillPadX * 2f).coerceAtMost(bmpW - sidePad)
            val pillTop = (bmpH * 0.12f)
            val pillBot = (bmpH * 0.88f)
            val radius = (bmpH * 0.22f)
            canvas.drawRoundRect(pillLeft, pillTop, pillRight, pillBot, radius, radius, hudBgPaint)
            val fm = hudPaint.fontMetrics
            val baseline = (pillTop + pillBot) * 0.5f - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(hudText, pillLeft + pillPadX, baseline, hudPaint)

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTexId)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, hudBitmap, 0)
        }

        // Offset cleanly below the Android status bar / camera cutout (compact on flip cover screens)
        val safeTopPx = if (surfaceHeight <= surfaceWidth * 1.25f) {
            (surfaceHeight * 0.03f).coerceIn(18f, 44f)
        } else {
            (surfaceHeight * 0.055f).coerceIn(48f, 156f)
        }
        val ndcW = (bmpW.toFloat() / surfaceWidth.coerceAtLeast(1)) * 2f
        val ndcH = (bmpH.toFloat() / surfaceHeight.coerceAtLeast(1)) * 2f
        val left = -1f
        val right = (-1f + ndcW).coerceAtMost(1f)
        val top = 1f - (safeTopPx / surfaceHeight.coerceAtLeast(1)) * 2f
        val bottom = (top - ndcH).coerceAtLeast(-1f)

        hudQuadBuffer.clear()
        hudQuadBuffer.put(
            floatArrayOf(
                left, bottom, 0f, 1f,
                right, bottom, 1f, 1f,
                left, top, 0f, 0f,
                right, top, 1f, 0f
            )
        )
        hudQuadBuffer.position(0)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(hudProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTexId)
        GLES20.glUniform1i(uHudTexture, 0)

        hudQuadBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aHudPos)
        GLES20.glVertexAttribPointer(aHudPos, 2, GLES20.GL_FLOAT, false, 16, hudQuadBuffer)
        hudQuadBuffer.position(2)
        GLES20.glEnableVertexAttribArray(aHudTex)
        GLES20.glVertexAttribPointer(aHudTex, 2, GLES20.GL_FLOAT, false, 16, hudQuadBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aHudPos)
        GLES20.glDisableVertexAttribArray(aHudTex)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun initEglCore() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "Unable to initialize EGL14" }

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(
            EGL14.eglChooseConfig(display, attribList, 0, configs, 0, configs.size, numConfigs, 0) &&
                numConfigs[0] > 0 && configs[0] != null
        ) { "Unable to find RGB8888 ES2 EGLConfig" }

        val ctxAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        check(context != null && context != EGL14.EGL_NO_CONTEXT) { "Unable to create EGL context" }

        eglDisplay = display
        eglConfig = configs[0]
        eglContext = context
    }

    private fun recreateWindowSurface(surface: Surface) {
        releaseWindowSurface()
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        val winSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, surfaceAttribs, 0)
        check(winSurface != null && winSurface != EGL14.EGL_NO_SURFACE) { "Unable to create EGL window surface" }
        check(EGL14.eglMakeCurrent(eglDisplay, winSurface, winSurface, eglContext)) { "eglMakeCurrent failed" }
        eglSurface = winSurface
        attachedSurface = surface
    }

    private fun initGlResources() {
        sceneProgram = linkProgram(VERTEX_SHADER, SCENE_FRAGMENT_SHADER)
        aScenePos = GLES20.glGetAttribLocation(sceneProgram, "aPos")
        aSceneTex = GLES20.glGetAttribLocation(sceneProgram, "aTexCoord")
        uSceneTexture = GLES20.glGetUniformLocation(sceneProgram, "uTexture")
        uTexelSize = GLES20.glGetUniformLocation(sceneProgram, "uTexelSize")
        uEnhancedFx = GLES20.glGetUniformLocation(sceneProgram, "uEnhancedFx")
        uDamageFlash = GLES20.glGetUniformLocation(sceneProgram, "uDamageFlash")
        uPickupFlash = GLES20.glGetUniformLocation(sceneProgram, "uPickupFlash")
        uOverdrivePulse = GLES20.glGetUniformLocation(sceneProgram, "uOverdrivePulse")
        uViewRatio = GLES20.glGetUniformLocation(sceneProgram, "uViewRatio")
        uSwapRB = GLES20.glGetUniformLocation(sceneProgram, "uSwapRB")

        hudProgram = linkProgram(VERTEX_SHADER, HUD_FRAGMENT_SHADER)
        aHudPos = GLES20.glGetAttribLocation(hudProgram, "aPos")
        aHudTex = GLES20.glGetAttribLocation(hudProgram, "aTexCoord")
        uHudTexture = GLES20.glGetUniformLocation(hudProgram, "uTexture")

        val texIds = IntArray(2)
        GLES20.glGenTextures(2, texIds, 0)
        sceneTexId = texIds[0]
        hudTexId = texIds[1]

        for (id in texIds) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        lastLinearFilter = true
    }

    private fun linkProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (status[0] == 0) {
            val info = GLES20.glGetProgramInfoLog(prog)
            GLES20.glDeleteProgram(prog)
            throw IllegalStateException("GL program link failed: $info")
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val info = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("GL shader compile failed: $info")
        }
        return shader
    }

    fun releaseWindowSurface() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
        }
        attachedSurface = null
        surfaceWidth = 0
        surfaceHeight = 0
    }

    fun release() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            if (eglSurface != EGL14.EGL_NO_SURFACE && eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
                if (sceneTexId != 0) {
                    GLES20.glDeleteTextures(1, intArrayOf(sceneTexId), 0)
                    sceneTexId = 0
                }
                if (hudTexId != 0) {
                    GLES20.glDeleteTextures(1, intArrayOf(hudTexId), 0)
                    hudTexId = 0
                }
                if (sceneProgram != 0) {
                    GLES20.glDeleteProgram(sceneProgram)
                    sceneProgram = 0
                }
                if (hudProgram != 0) {
                    GLES20.glDeleteProgram(hudProgram)
                    hudProgram = 0
                }
            }
            releaseWindowSurface()
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        eglConfig = null
        sceneTexId = 0
        hudTexId = 0
        sceneProgram = 0
        hudProgram = 0
        texWidth = 0
        texHeight = 0
        lastQuadFrameW = 0
        lastQuadFrameH = 0
        lastQuadSurfW = 0
        lastQuadSurfH = 0
        hudBitmap?.recycle()
        hudBitmap = null
        hudCanvas = null
        lastHudText = null
    }
}
