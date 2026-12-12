package com.vagosolutions.doomwallpaper

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Runtime graphics mode configuration shared across live preview and live wallpaper service.
 */
object DoomRenderSettings {
    @Volatile
    var gzdoomEnhanced: Boolean = true
}

/**
 * GZDoom GLDEFS-inspired spatial dynamic point light accumulator.
 * Bins active colored point lights into the map cell grid each frame so wall, floor,
 * ceiling, and sprite shaders evaluate nearby colored illumination in O(1) time.
 */
class DoomDynamicLights {

    data class PointLight(
        val x: Double,
        val y: Double,
        val radius: Double,
        val invRadiusSq: Double,
        val r: Float,
        val g: Float,
        val b: Float
    )

    private val lights = ArrayList<PointLight>(48)
    private var gridW = 24
    private var gridH = 24
    private var cellBuckets: Array<ArrayList<PointLight>> =
        Array(gridW * gridH) { ArrayList(3) }

    fun resizeIfNeeded(w: Int, h: Int) {
        if (w == gridW && h == gridH) return
        gridW = w.coerceAtLeast(1)
        gridH = h.coerceAtLeast(1)
        cellBuckets = Array(gridW * gridH) { ArrayList(3) }
    }

    fun clear() {
        lights.clear()
        for (bucket in cellBuckets) {
            bucket.clear()
        }
    }

    fun addLight(
        x: Double,
        y: Double,
        radius: Double,
        r: Float,
        g: Float,
        b: Float,
        intensity: Float = 1.0f
    ) {
        if (radius <= 0.05 || intensity <= 0.01f) return
        val light = PointLight(
            x = x,
            y = y,
            radius = radius,
            invRadiusSq = 1.0 / (radius * radius),
            r = r * intensity,
            g = g * intensity,
            b = b * intensity
        )
        lights.add(light)

        val minC = max(0, floor(x - radius).toInt())
        val maxC = min(gridW - 1, ceil(x + radius).toInt())
        val minR = max(0, floor(y - radius).toInt())
        val maxR = min(gridH - 1, ceil(y + radius).toInt())

        for (cy in minR..maxR) {
            val rowOff = cy * gridW
            for (cx in minC..maxC) {
                val bucket = cellBuckets[rowOff + cx]
                if (bucket.size < 4) {
                    bucket.add(light)
                }
            }
        }
    }

    fun cellLights(mx: Int, my: Int): List<PointLight> {
        if (mx !in 0 until gridW || my !in 0 until gridH) return emptyList()
        return cellBuckets[my * gridW + mx]
    }

    /**
     * Accumulates colored dynamic light RGB into [outRgb] (float[3]) for a world point (wx, wy).
     */
    fun sampleAt(wx: Double, wy: Double, cellList: List<PointLight>, outRgb: FloatArray) {
        var r = 0f
        var g = 0f
        var b = 0f
        for (i in 0 until cellList.size) {
            val l = cellList[i]
            val dx = wx - l.x
            val dy = wy - l.y
            val normSq = (dx * dx + dy * dy) * l.invRadiusSq
            if (normSq < 1.0) {
                val atten = (1.0 - normSq).toFloat()
                val smooth = atten * atten
                r += l.r * smooth
                g += l.g * smooth
                b += l.b * smooth
            }
        }
        outRgb[0] = r
        outRgb[1] = g
        outRgb[2] = b
    }

    fun sampleAllAt(wx: Double, wy: Double, outRgb: FloatArray) {
        val mx = floor(wx).toInt().coerceIn(0, gridW - 1)
        val my = floor(wy).toInt().coerceIn(0, gridH - 1)
        sampleAt(wx, wy, cellBuckets[my * gridW + mx], outRgb)
    }
}
