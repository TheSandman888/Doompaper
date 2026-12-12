package com.vagosolutions.doomwallpaper

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * High-detail 128x128 1993 DOOM-style built-in wall textures, 64x64 flats/ceilings,
 * GZDoom-grade native-resolution WAD texture containers, automatic brightmaps (emissive masks),
 * bilinear filtering with edge clamping, 32-bit true-color lighting with dynamic point lights
 * & atmospheric fog, and 32-band COLORMAP fallback.
 */
object DoomTextures {
    const val TEX_SIZE = 64
    const val TEX_MASK = 63
    const val WALL_TEX_SIZE = 128
    const val WALL_TEX_MASK = 127

    class WallTexture(
        val w: Int,
        val h: Int,
        val pixels: IntArray,
        val brightMask: BooleanArray,
        val isWadNative: Boolean = false
    )

    const val WALL_STARTAN = 1
    const val WALL_STONE = 2
    const val WALL_SLAD = 3
    const val WALL_DOOR = 4
    const val WALL_COMP = 5
    const val WALL_EXIT = 6

    const val FLAT_FLOOR4_8 = 0
    const val FLAT_BLUE_CARPET = 1
    const val FLAT_NUKAGE = 2
    const val FLAT_BROWN_TECH = 3
    const val FLAT_MARBLE = 4

    const val CEIL_TECH = 0
    const val CEIL_LIGHTS = 1
    const val CEIL_HELL = 2
    const val CEIL_SKY = 3

    const val SKY_W = 256
    const val SKY_H = 128

    val wallStartan = IntArray(WALL_TEX_SIZE * WALL_TEX_SIZE)
    val wallStone = IntArray(WALL_TEX_SIZE * WALL_TEX_SIZE)
    val wallSlad = IntArray(WALL_TEX_SIZE * WALL_TEX_SIZE)
    val wallDoor = IntArray(WALL_TEX_SIZE * WALL_TEX_SIZE)
    val wallComp = IntArray(WALL_TEX_SIZE * WALL_TEX_SIZE)
    val wallExit = IntArray(WALL_TEX_SIZE * WALL_TEX_SIZE)

    val flatOctagon = IntArray(TEX_SIZE * TEX_SIZE)
    val flatBlueCarpet = IntArray(TEX_SIZE * TEX_SIZE)
    val flatBrownTech = IntArray(TEX_SIZE * TEX_SIZE)
    val flatMarble = IntArray(TEX_SIZE * TEX_SIZE)
    val flatNukageFrames = Array(3) { IntArray(TEX_SIZE * TEX_SIZE) }

    val ceilTech = IntArray(TEX_SIZE * TEX_SIZE)
    val ceilLights = IntArray(TEX_SIZE * TEX_SIZE)
    val ceilHell = IntArray(TEX_SIZE * TEX_SIZE)
    val skyPhobos = IntArray(SKY_W * SKY_H)

    @Volatile
    var extraWalls: List<IntArray> = emptyList()
    @Volatile
    var extraWallTextures: List<WallTexture> = emptyList()
    @Volatile
    var extraFlats: List<IntArray> = emptyList()
    @Volatile
    var extraFlatBrights: List<BooleanArray> = emptyList()
    @Volatile
    var activePackName: String = "Built-in Retro"
    @Volatile
    var assetRevision: Int = 0

    private lateinit var builtInWallTexStartan: WallTexture
    private lateinit var builtInWallTexStone: WallTexture
    private lateinit var builtInWallTexSlad: WallTexture
    private lateinit var builtInWallTexDoor: WallTexture
    private lateinit var builtInWallTexComp: WallTexture
    private lateinit var builtInWallTexExit: WallTexture
    private val builtInWallOverrides = arrayOfNulls<WallTexture>(8)
    private val builtInFlatBrights = Array(5) { BooleanArray(TEX_SIZE * TEX_SIZE) }
    private val builtInCeilBrights = Array(3) { BooleanArray(TEX_SIZE * TEX_SIZE) }

    init {
        resetBuiltIn()
    }

    fun clearBuiltInWallOverrides() {
        for (i in builtInWallOverrides.indices) builtInWallOverrides[i] = null
    }

    fun setBuiltInWallOverride(tile: Int, tex: WallTexture) {
        if (tile in builtInWallOverrides.indices) {
            builtInWallOverrides[tile] = tex
        }
    }

    fun resetBuiltIn() {
        clearBuiltInWallOverrides()
        extraWalls = emptyList()
        extraWallTextures = emptyList()
        extraFlats = emptyList()
        extraFlatBrights = emptyList()
        generateWallStartan()
        generateWallStone()
        generateWallSlad()
        generateWallDoor()
        generateWallComp()
        generateWallExit()
        generateFlats()
        generateCeilings()
        generatePhobosSky()
        rebuildBuiltInMetadata()
        activePackName = "Built-in Retro"
        assetRevision++
    }

    fun rebuildBuiltInMetadata() {
        builtInWallTexStartan = WallTexture(WALL_TEX_SIZE, WALL_TEX_SIZE, wallStartan, computeBrightMask(wallStartan))
        builtInWallTexStone = WallTexture(WALL_TEX_SIZE, WALL_TEX_SIZE, wallStone, computeBrightMask(wallStone))
        builtInWallTexSlad = WallTexture(WALL_TEX_SIZE, WALL_TEX_SIZE, wallSlad, computeBrightMask(wallSlad))
        builtInWallTexDoor = WallTexture(WALL_TEX_SIZE, WALL_TEX_SIZE, wallDoor, computeBrightMask(wallDoor))
        builtInWallTexComp = WallTexture(WALL_TEX_SIZE, WALL_TEX_SIZE, wallComp, computeBrightMask(wallComp))
        builtInWallTexExit = WallTexture(WALL_TEX_SIZE, WALL_TEX_SIZE, wallExit, computeBrightMask(wallExit))

        builtInFlatBrights[FLAT_FLOOR4_8] = computeBrightMask(flatOctagon)
        builtInFlatBrights[FLAT_BLUE_CARPET] = computeBrightMask(flatBlueCarpet)
        builtInFlatBrights[FLAT_NUKAGE] = computeBrightMask(flatNukageFrames[0])
        builtInFlatBrights[FLAT_BROWN_TECH] = computeBrightMask(flatBrownTech)
        builtInFlatBrights[FLAT_MARBLE] = computeBrightMask(flatMarble)

        builtInCeilBrights[CEIL_TECH] = computeBrightMask(ceilTech)
        builtInCeilBrights[CEIL_LIGHTS] = computeBrightMask(ceilLights)
        builtInCeilBrights[CEIL_HELL] = computeBrightMask(ceilHell)
    }

    /**
     * Automatically detects emissive pixels (brightmaps) in textures: glowing nukage green,
     * crimson EXIT/LED dots, cyan/yellow CRT pixels, and ceiling light panels.
     * Tuned tightly so bright stone/tan wall bricks stay properly lit by distance and shadows.
     */
    fun computeBrightMask(pixels: IntArray): BooleanArray {
        val mask = BooleanArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val sat = maxC - minC
            val isGlowingGreen = g >= 175 && g > r + 55 && g > b + 55
            val isGlowingRed = r >= 200 && r > g + 85 && r > b + 85
            val isGlowingCyan = b >= 195 && g >= 175 && r < 125
            val isHotPanel = r >= 238 && g >= 230 && b >= 188
            val isHotAmber = r >= 220 && g >= 145 && b < 70 && sat > 125
            mask[i] = isGlowingGreen || isGlowingRed || isGlowingCyan || isHotPanel || isHotAmber
        }
        return mask
    }

    fun wallTexture(tile: Int): WallTexture {
        if (tile >= 100) {
            extraWallTextures.getOrNull(tile - 100)?.let { return it }
            extraWalls.getOrNull(tile - 100)?.let { arr ->
                val side = if (arr.size == WALL_TEX_SIZE * WALL_TEX_SIZE) WALL_TEX_SIZE else TEX_SIZE
                return WallTexture(side, side, arr, BooleanArray(arr.size))
            }
            return builtInWallOverrides[WALL_STARTAN] ?: builtInWallTexStartan
        }
        if (tile in builtInWallOverrides.indices) {
            builtInWallOverrides[tile]?.let { return it }
        }
        return when (tile) {
            WALL_STARTAN -> builtInWallTexStartan
            WALL_STONE -> builtInWallTexStone
            WALL_SLAD -> builtInWallTexSlad
            WALL_DOOR -> builtInWallTexDoor
            WALL_COMP -> builtInWallTexComp
            WALL_EXIT -> builtInWallTexExit
            else -> builtInWallOverrides[WALL_STARTAN] ?: builtInWallTexStartan
        }
    }

    fun wallArray(tile: Int): IntArray {
        return wallTexture(tile).pixels
    }

    fun floorArray(flatId: Int, animTick: Int): IntArray {
        if (flatId >= 100) {
            return extraFlats.getOrNull(flatId - 100) ?: flatOctagon
        }
        return when (flatId) {
            FLAT_BLUE_CARPET -> flatBlueCarpet
            FLAT_NUKAGE -> flatNukageFrames[(animTick / 6) % 3]
            FLAT_BROWN_TECH -> flatBrownTech
            FLAT_MARBLE -> flatMarble
            else -> flatOctagon
        }
    }

    fun floorBrightMask(flatId: Int): BooleanArray {
        if (flatId >= 100) {
            return extraFlatBrights.getOrNull(flatId - 100) ?: builtInFlatBrights[0]
        }
        return builtInFlatBrights.getOrNull(flatId) ?: builtInFlatBrights[0]
    }

    fun ceilArray(ceilId: Int): IntArray {
        if (ceilId >= 100) {
            return extraFlats.getOrNull(ceilId - 100) ?: ceilTech
        }
        return when (ceilId) {
            CEIL_LIGHTS -> ceilLights
            CEIL_HELL -> ceilHell
            else -> ceilTech
        }
    }

    fun ceilBrightMask(ceilId: Int): BooleanArray {
        if (ceilId >= 100) {
            return extraFlatBrights.getOrNull(ceilId - 100) ?: builtInCeilBrights[0]
        }
        return builtInCeilBrights.getOrNull(ceilId) ?: builtInCeilBrights[0]
    }

    /**
     * Fast integer fixed-point bilinear texel sampling with power-of-2 bitmask fast paths.
     */
    fun sampleBilinear(
        pixels: IntArray,
        w: Int,
        h: Int,
        uCoord: Double,
        vCoord: Double,
        clampV: Boolean = false,
        clampU: Boolean = false
    ): Int {
        val fx = uCoord - 0.5
        val fy = vCoord - 0.5
        val ix0 = floor(fx).toInt()
        val iy0 = floor(fy).toInt()
        val tx = ((fx - ix0) * 256.0).toInt().coerceIn(0, 256)
        val ty = ((fy - iy0) * 256.0).toInt().coerceIn(0, 256)
        val x0: Int
        val x1: Int
        if (clampU) {
            x0 = ix0.coerceIn(0, w - 1)
            x1 = (ix0 + 1).coerceIn(0, w - 1)
        } else if ((w and (w - 1)) == 0) {
            val mask = w - 1
            x0 = ix0 and mask
            x1 = (ix0 + 1) and mask
        } else {
            val m = ix0 % w
            x0 = if (m < 0) m + w else m
            x1 = if (x0 + 1 >= w) 0 else x0 + 1
        }
        val y0: Int
        val y1: Int
        if (clampV) {
            y0 = iy0.coerceIn(0, h - 1)
            y1 = (iy0 + 1).coerceIn(0, h - 1)
        } else if ((h and (h - 1)) == 0) {
            val mask = h - 1
            y0 = iy0 and mask
            y1 = (iy0 + 1) and mask
        } else {
            val m = iy0 % h
            y0 = if (m < 0) m + h else m
            y1 = if (y0 + 1 >= h) 0 else y0 + 1
        }

        val row0 = y0 * w
        val row1 = y1 * w
        val c00 = pixels[row0 + x0]
        val c10 = pixels[row0 + x1]
        val c01 = pixels[row1 + x0]
        val c11 = pixels[row1 + x1]

        val itx = 256 - tx
        val ity = 256 - ty

        // Horizontal lerp in 8-bit fixed point, then vertical lerp
        val r0 = (((c00 ushr 16) and 0xFF) * itx + ((c10 ushr 16) and 0xFF) * tx) ushr 8
        val r1 = (((c01 ushr 16) and 0xFF) * itx + ((c11 ushr 16) and 0xFF) * tx) ushr 8
        val r = (r0 * ity + r1 * ty) ushr 8

        val g0 = (((c00 ushr 8) and 0xFF) * itx + ((c10 ushr 8) and 0xFF) * tx) ushr 8
        val g1 = (((c01 ushr 8) and 0xFF) * itx + ((c11 ushr 8) and 0xFF) * tx) ushr 8
        val g = (g0 * ity + g1 * ty) ushr 8

        val b0 = ((c00 and 0xFF) * itx + (c10 and 0xFF) * tx) ushr 8
        val b1 = ((c01 and 0xFF) * itx + (c11 and 0xFF) * tx) ushr 8
        val b = (b0 * ity + b1 * ty) ushr 8

        return -0x1000000 or (r shl 16) or (g shl 8) or b
    }

    /**
     * Fast integer true-color fragment shading: smooth lighting + colored dynamic lights
     * + brightmap emissive preservation + distance atmospheric fog.
     */
    fun shadeGZDoom(
        argb: Int,
        baseLight: Float,
        dynR: Float,
        dynG: Float,
        dynB: Float,
        fogFactor: Float,
        fogR: Int,
        fogG: Int,
        fogB: Int,
        isEmissive: Boolean
    ): Int {
        val sr = (argb ushr 16) and 0xFF
        val sg = (argb ushr 8) and 0xFF
        val sb = argb and 0xFF

        if (isEmissive) {
            val r = ((sr * 266) ushr 8).coerceAtMost(255)
            val g = ((sg * 266) ushr 8).coerceAtMost(255)
            val b = ((sb * 266) ushr 8).coerceAtMost(255)
            return -0x1000000 or (r shl 16) or (g shl 8) or b
        }

        // Ultra-fast path when no dynamic lights or fog apply (most indoor foreground pixels)
        if (dynR == 0f && dynG == 0f && dynB == 0f && fogFactor <= 0.005f) {
            val l = (baseLight * 256f).toInt().coerceIn(15, 396)
            var r = (sr * l) ushr 8
            var g = (sg * l) ushr 8
            var b = (sb * l) ushr 8
            if (r > 255) r = 255
            if (g > 255) g = 255
            if (b > 255) b = 255
            return -0x1000000 or (r shl 16) or (g shl 8) or b
        }

        val lr = ((baseLight + dynR) * 256f).toInt().coerceIn(15, 396)
        val lg = ((baseLight + dynG) * 256f).toInt().coerceIn(15, 396)
        val lb = ((baseLight + dynB) * 256f).toInt().coerceIn(15, 396)

        var r = ((sr * lr) ushr 8) + (dynR * 26f).toInt()
        var g = ((sg * lg) ushr 8) + (dynG * 26f).toInt()
        var b = ((sb * lb) ushr 8) + (dynB * 26f).toInt()
        if (r > 255) r = 255 else if (r < 0) r = 0
        if (g > 255) g = 255 else if (g < 0) g = 0
        if (b > 255) b = 255 else if (b < 0) b = 0

        if (fogFactor > 0.005f) {
            val fogI = (fogFactor * 256f).toInt().coerceIn(0, 256)
            val invFogI = 256 - fogI
            r = (r * invFogI + fogR * fogI) ushr 8
            g = (g * invFogI + fogG * fogI) ushr 8
            b = (b * invFogI + fogB * fogI) ushr 8
        }
        return -0x1000000 or (r shl 16) or (g shl 8) or b
    }

    /**
     * Quantized 32-band classic COLORMAP light falloff using fast integer math.
     */
    fun applyColormap(argb: Int, lightFactor: Float): Int {
        val band = (lightFactor * 31f).toInt().coerceIn(2, 31)
        val qr = (band * 256) / 31
        val qg = (band * 246) / 31
        val qb = (band * 238) / 31
        val r = (((argb ushr 16) and 0xFF) * qr) ushr 8
        val g = (((argb ushr 8) and 0xFF) * qg) ushr 8
        val b = ((argb and 0xFF) * qb) ushr 8
        return -0x1000000 or (r shl 16) or (g shl 8) or b
    }

    private fun hashNoise(x: Int, y: Int, seed: Int): Int {
        var n = (x * 374761393) xor (y * 668265263) xor (seed * 1442695041)
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFF)
    }

    private fun smoothNoise(x: Int, y: Int, scale: Int, seed: Int): Int {
        val gx = x / scale
        val gy = y / scale
        val fx = (x % scale).toFloat() / scale
        val fy = (y % scale).toFloat() / scale
        val n00 = hashNoise(gx, gy, seed)
        val n10 = hashNoise(gx + 1, gy, seed)
        val n01 = hashNoise(gx, gy + 1, seed)
        val n11 = hashNoise(gx + 1, gy + 1, seed)
        val top = n00 * (1f - fx) + n10 * fx
        val bot = n01 * (1f - fx) + n11 * fx
        return (top * (1f - fy) + bot * fy).toInt()
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    // Authentic 128x128 OG DOOM STARTAN3: chamfered tan-olive armored tech panels with beveled seams,
    // recessed utility grooves, rivets, subtle metallic sheen, and oil/rust weathering.
    // Seamlessly tileable both horizontally and vertically!
    private fun generateWallStartan() {
        val s = WALL_TEX_SIZE
        for (y in 0 until s) {
            val rowMod = y % 64 // 2 seamless vertical panel tiers per 128px
            val tierIdx = y / 64
            for (x in 0 until s) {
                // Panel widths: 32px, 48px, 48px (authentic asymmetric DOOM STARTAN rhythm)
                val (localX, panelW, panelIdx) = when {
                    x < 32 -> Triple(x, 32, 0)
                    x < 80 -> Triple(x - 32, 48, 1)
                    else -> Triple(x - 80, 48, 2)
                }
                val fine = (hashNoise(x, y, 11) % 14) - 7
                val blotch = (smoothNoise(x, y, 8, 12) - 128) / 10
                val panelTint = ((hashNoise(panelIdx, tierIdx, 13) % 14) - 7)

                val isSeamX = localX == 0 || localX == panelW - 1
                val isSeamY = rowMod == 0 || rowMod == 63
                val isMidBand = rowMod in 28..35
                val isBandEdge = rowMod == 28 || rowMod == 35
                val isBevelHi = (!isSeamX && !isSeamY) && (localX == 1 || localX == 2 || rowMod == 1 || rowMod == 2 || rowMod == 36)
                val isBevelLo = (!isSeamX && !isSeamY) && (localX == panelW - 2 || localX == panelW - 3 || rowMod == 62 || rowMod == 61 || rowMod == 27)
                val isRib = !isSeamX && !isMidBand && (rowMod in 6..25 || rowMod in 39..58) && (localX in 5..(panelW - 6)) && (localX % 6 == 0)
                val isRibHi = !isSeamX && !isMidBand && (rowMod in 6..25 || rowMod in 39..58) && (localX in 5..(panelW - 6)) && (localX % 6 == 1)
                val isBolt = ((localX == 5 || localX == panelW - 6) && (rowMod == 6 || rowMod == 24 || rowMod == 39 || rowMod == 57))
                val isBoltShadow = ((localX == 6 || localX == panelW - 5) && (rowMod == 7 || rowMod == 25 || rowMod == 40 || rowMod == 58))
                val rust = smoothNoise(x, y, 6, 107) > 205 && rowMod > 38
                val streak = (hashNoise(x, 0, 109) > 222) && rowMod in 36..58

                val baseR = 132 + panelTint + fine + blotch
                val baseG = 114 + panelTint + fine + blotch
                val baseB = 84 + panelTint + fine + blotch

                val col = when {
                    isSeamX || isSeamY -> argb(26, 23, 18)
                    isBandEdge -> argb(34, 30, 24)
                    isMidBand -> {
                        val grooveShade = if (rowMod in 30..33) -16 else 4
                        argb(74 + grooveShade + fine, 66 + grooveShade + fine, 52 + grooveShade + fine)
                    }
                    isBolt -> argb(186, 174, 144)
                    isBoltShadow -> argb(44, 40, 32)
                    rust -> argb(104 + fine, 54 + fine / 2, 28)
                    isBevelHi -> argb(baseR + 28, baseG + 24, baseB + 18)
                    isBevelLo -> argb(baseR - 32, baseG - 28, baseB - 22)
                    isRib -> argb(baseR - 24, baseG - 22, baseB - 18)
                    isRibHi -> argb(baseR + 12, baseG + 10, baseB + 8)
                    streak -> argb(baseR - 18, baseG - 18, baseB - 14)
                    else -> argb(baseR, baseG, baseB)
                }
                wallStartan[y * s + x] = col
            }
        }
    }

    // Authentic 128x128 OG DOOM STONE2 / BROWN1: staggered rough-hewn masonry blocks with deep mortar,
    // chiseled highlights, stone grain, hairline cracks, and subtle dampness. Seamlessly tileable!
    private fun generateWallStone() {
        val s = WALL_TEX_SIZE
        val blockH = 21 // ~6 courses per 128px, wraps smoothly via mod
        for (y in 0 until s) {
            val rowIdx = (y * 6) / s
            val rowStart = (rowIdx * s) / 6
            val rowEnd = (((rowIdx + 1) * s) / 6) - 1
            val localY = y - rowStart
            val rowH = (rowEnd - rowStart + 1).coerceAtLeast(1)
            val xShift = (rowIdx * 32) and WALL_TEX_MASK

            for (x in 0 until s) {
                val sx = (x + xShift) and WALL_TEX_MASK
                val colIdx = sx / 64
                val localX = sx % 64
                val fine = (hashNoise(x, y, 21) % 16) - 8
                val coarse = (smoothNoise(x, y, 6, 22) - 128) / 7
                val blockTint = ((hashNoise(colIdx + rowIdx * 7, rowIdx, 23) % 28) - 14)

                val isMortar = localY == 0 || localX == 0 || (localY == rowH - 1 && (hashNoise(x, y, 24) > 195))
                val isTopHi = localY == 1 || localY == 2
                val isLeftHi = localX == 1 || localX == 2
                val isBotLo = localY == rowH - 1 || localY == rowH - 2
                val isRightLo = localX == 63 || localX == 62
                val crack = smoothNoise(x, y, 3, 25) > 224 && localX in 8..56 && localY in 4..(rowH - 4)
                val moss = smoothNoise(x, y, 10, 26) > 202

                val r = 104 + blockTint + fine + coarse - (if (moss) 14 else 0)
                val g = 92 + blockTint + fine + coarse + (if (moss) 4 else 0)
                val b = 78 + blockTint + fine + coarse - (if (moss) 12 else 0)

                val col = when {
                    isMortar -> argb(24, 21, 18)
                    crack -> argb(36, 32, 28)
                    isTopHi || isLeftHi -> argb(r + 24, g + 22, b + 18)
                    isBotLo || isRightLo -> argb(r - 28, g - 25, b - 22)
                    else -> argb(r, g, b)
                }
                wallStone[y * s + x] = col
            }
        }
    }

    // Authentic 128x128 OG DOOM SLADWALL: riveted dark olive-green industrial armor plates with
    // recessed intake vents, shaded horizontal conduit pipes, bolts, and glowing radioactive slime leaks.
    private fun generateWallSlad() {
        val s = WALL_TEX_SIZE
        for (y in 0 until s) {
            val ty = y % 64
            for (x in 0 until s) {
                val tx = x % 64
                val fine = (hashNoise(x, y, 31) % 14) - 7
                val blotch = (smoothNoise(x, y, 8, 32) - 128) / 12

                val frame = tx <= 1 || tx >= 62 || ty <= 1 || ty >= 62
                val bevelHi = !frame && (tx == 2 || ty == 2)
                val bevelLo = !frame && (tx == 61 || ty == 61)
                val ventSlot = ty in 8..16 && tx in 8..55 && ((tx - 8) % 8 in 0..4)
                val ventRim = !ventSlot && ty in 7..17 && tx in 7..56
                val pipe1 = ty in 24..34
                val pipe2 = ty in 46..55
                val bolt = (tx == 5 || tx == 58 || tx == 32) && (ty == 5 || ty == 21 || ty == 40 || ty == 58)
                val slimeLeak = (tx in 14..22 || tx in 42..49) && ty in 34..58 &&
                    smoothNoise(x, y, 4, 35) > 132

                val col = when {
                    frame -> argb(20, 26, 18)
                    ventSlot -> argb(10, 14, 10)
                    ventRim -> argb(34, 44, 30)
                    bolt -> argb(132, 146, 118)
                    slimeLeak -> {
                        val bright = smoothNoise(x, y, 3, 36) > 175
                        if (bright) argb(96, 232, 64) else argb(34 + fine, 188 + fine, 32)
                    }
                    pipe1 || pipe2 -> {
                        val center = if (pipe1) 29 else 50
                        val dy = abs(ty - center)
                        val curve = (26 - dy * 5).coerceAtLeast(-16)
                        val clampBand = (tx % 16 in 0..2)
                        if (clampBand) {
                            argb(36 + curve / 2, 46 + curve / 2, 34 + curve / 2)
                        } else {
                            argb(52 + curve + fine, 84 + curve + fine, 48 + curve / 2 + fine)
                        }
                    }
                    bevelHi -> argb(76 + fine, 94 + fine, 66 + fine)
                    bevelLo -> argb(30 + fine, 40 + fine, 26 + fine)
                    else -> argb(52 + fine + blotch, 68 + fine + blotch, 46 + fine + blotch)
                }
                wallSlad[y * s + x] = col
            }
        }
    }

    // Authentic 128x128 OG DOOM BIGDOOR2: heavy beveled UAC steel blast door with diagonal caution tracks,
    // octagonal recessed armor panels, center hydraulic lock seam, and warning lamps.
    private fun generateWallDoor() {
        val s = WALL_TEX_SIZE
        for (y in 0 until s) {
            for (x in 0 until s) {
                val fine = (hashNoise(x, y, 41) % 14) - 7
                val blotch = (smoothNoise(x, y, 8, 42) - 128) / 14

                val inHazardStrip = x in 2..9 || x in 118..125
                val isHazardYellow = inHazardStrip && (((x + y) / 6) % 2 == 0)
                val isTrack = x < 12 || x > 115
                val isCenterSplit = x in 62..65
                val isTopBotFrame = y < 8 || y > 119
                val inLeftCol = x in 20..56
                val inRightCol = x in 71..107
                val upperPanel = (inLeftCol || inRightCol) && y in 16..56
                val lowerPanel = (inLeftCol || inRightCol) && y in 68..108
                val inPanel = upperPanel || lowerPanel
                val panelBorder = ((x in 18..58 || x in 69..109) && (y in 14..58 || y in 66..110)) && !inPanel
                val diagBrace = inPanel && (abs(((x - 20) % 36) - ((y - 16) % 40)) <= 2 ||
                    abs((36 - ((x - 20) % 36)) - ((y - 16) % 40)) <= 2)
                val lockLight = (x in 28..48 || x in 79..99) && y in 60..64
                val rivet = (x == 15 || x == 59 || x == 68 || x == 112) && (y % 16 == 8)

                val col = when {
                    isHazardYellow -> argb(214, 164, 24)
                    inHazardStrip -> argb(22, 22, 24)
                    isTrack -> argb(30 + fine / 2, 32 + fine / 2, 34 + fine / 2)
                    isCenterSplit -> argb(14, 14, 16)
                    isTopBotFrame -> argb(52 + fine, 54 + fine, 58 + fine)
                    lockLight -> argb(232, 76, 26)
                    rivet -> argb(162, 160, 152)
                    panelBorder -> {
                        val isTopEdge = y == 14 || y == 15 || y == 66 || y == 67
                        if (isTopEdge) argb(136, 134, 126) else argb(28, 30, 32)
                    }
                    diagBrace -> argb(122 + fine, 120 + fine, 112 + fine)
                    inPanel -> argb(76 + fine + blotch, 74 + fine + blotch, 68 + fine + blotch)
                    else -> argb(102 + fine + blotch, 100 + fine + blotch, 94 + fine + blotch)
                }
                wallDoor[y * s + x] = col
            }
        }
    }

    // Authentic 128x128 OG DOOM COMPBLUE / COMPUTE1: dark steel UAC mainframe consoles with crisp
    // cyan oscilloscope CRT, red/amber telemetry matrix, blinking tape bays, and metallic chassis.
    private fun generateWallComp() {
        val s = WALL_TEX_SIZE
        for (y in 0 until s) {
            for (x in 0 until s) {
                val fine = (hashNoise(x, y, 51) % 10) - 5
                val chassisEdge = x < 5 || x > 122 || y < 5 || y > 122 || x in 62..65
                val crtLeft = x in 12..54 && y in 14..52
                val crtRight = x in 73..115 && y in 14..52
                val crtBezel = ((x in 9..57 || x in 70..118) && y in 11..55) && !crtLeft && !crtRight
                val rackBay = x in 12..115 && y in 66..114
                val rackBezel = x in 9..118 && y in 63..117 && !rackBay

                val col = when {
                    chassisEdge -> argb(20, 24, 32)
                    crtBezel || rackBezel -> argb(30, 36, 48)
                    crtLeft -> {
                        val scan = if (y % 2 == 0) 12 else -8
                        val grid = (x % 8 == 0 || y % 8 == 0)
                        val waveY = 33 + (sin(x * 0.24) * 9.0 + cos(x * 0.11) * 4.0).toInt()
                        val onWave = abs(y - waveY) <= 1
                        when {
                            onWave -> argb(104, 246, 255)
                            grid -> argb(20, 74 + scan, 152 + scan)
                            else -> argb(12, 48 + scan, 122 + scan)
                        }
                    }
                    crtRight -> {
                        val cellX = (x - 73) % 7
                        val cellY = (y - 14) % 7
                        val inLed = cellX in 1..4 && cellY in 1..4
                        val rnd = hashNoise((x - 73) / 7, (y - 14) / 7, 55)
                        when {
                            inLed && rnd > 196 -> argb(255, 64, 34)
                            inLed && rnd > 136 -> argb(255, 198, 44)
                            inLed && rnd > 96 -> argb(46, 212, 118)
                            else -> argb(14, 22, 42)
                        }
                    }
                    rackBay -> {
                        val rowLine = (y - 66) % 12 == 0 || (y - 66) % 12 == 1
                        val btn = ((x - 12) % 10 in 2..6) && ((y - 66) % 12 in 4..8)
                        val btnHash = hashNoise((x - 12) / 10, (y - 66) / 12, 57)
                        when {
                            rowLine -> argb(18, 22, 30)
                            btn && btnHash > 210 -> argb(236, 56, 44)
                            btn && btnHash > 165 -> argb(64, 184, 244)
                            btn -> argb(46, 98, 174)
                            else -> argb(34 + fine, 42 + fine, 58 + fine)
                        }
                    }
                    else -> argb(44 + fine, 54 + fine, 76 + fine)
                }
                wallComp[y * s + x] = col
            }
        }
    }

    // Authentic 128x128 OG DOOM EXITDOOR + crisp glowing crimson EXIT box and hazard chevron shutter
    private fun generateWallExit() {
        val s = WALL_TEX_SIZE
        for (y in 0 until s) {
            for (x in 0 until s) {
                val fine = (hashNoise(x, y, 61) % 12) - 6
                val signFrame = x in 24..103 && y in 10..36
                val signInner = x in 28..99 && y in 14..32
                val doorPanel = x in 18..109 && y in 44..122
                val centerSeam = x in 62..65 && y >= 44
                val chevronBand = doorPanel && y in 74..92
                val chevron = chevronBand && (((abs(x - 64) + y) / 6) % 2 == 0)

                val col = when {
                    signInner -> {
                        val gx = x - 34
                        val gy = y - 17
                        val glyphHit = gy in 0..12 && when (gx) {
                            // E
                            in 0..11 -> gx <= 2 || gy <= 2 || gy in 5..7 || gy >= 10
                            // X
                            in 16..27 -> abs((gx - 16) - gy) <= 2 || abs((27 - gx) - gy) <= 2
                            // I
                            in 32..41 -> gx in 35..38 || gy <= 2 || gy >= 10
                            // T
                            in 46..58 -> gy <= 2 || gx in 51..53
                            else -> false
                        }
                        if (glyphHit) argb(255, 52, 34) else argb(38, 10, 10)
                    }
                    signFrame -> argb(76, 78, 82)
                    centerSeam -> argb(14, 14, 16)
                    chevron -> argb(228, 148, 24)
                    chevronBand -> argb(28, 24, 22)
                    doorPanel -> {
                        val rim = x <= 21 || x >= 106 || y <= 47 || y >= 119
                        if (rim) argb(38, 24, 22) else argb(88 + fine, 42 + fine / 2, 34 + fine / 2)
                    }
                    else -> argb(48 + fine, 50 + fine, 54 + fine)
                }
                wallExit[y * s + x] = col
            }
        }
    }

    private fun generateFlats() {
        // FLOOR4_8: Iconic dark metallic octagonal floor tiles from E1M1
        for (y in 0 until TEX_SIZE) {
            for (x in 0 until TEX_SIZE) {
                val tx = x % 32
                val ty = y % 32
                val n = hashNoise(x, y, 10)
                val grain = (n % 16) - 8
                val distCenter = abs(tx - 16) + abs(ty - 16)
                val edge = tx == 0 || ty == 0 || distCenter == 22
                val innerBevel = distCenter == 21
                val bolt = (tx == 6 || tx == 26) && (ty == 6 || ty == 26)
                val col = when {
                    edge -> argb(22, 24, 26)
                    bolt -> argb(98, 100, 98)
                    innerBevel -> argb(88 + grain, 90 + grain, 86 + grain)
                    distCenter > 22 -> argb(44 + grain, 46 + grain, 48 + grain)
                    else -> argb(66 + grain, 68 + grain, 64 + grain)
                }
                flatOctagon[y * TEX_SIZE + x] = col
            }
        }

        // FLAT14: Iconic E1M1 deep cobalt-blue textured carpet
        for (y in 0 until TEX_SIZE) {
            for (x in 0 until TEX_SIZE) {
                val n = hashNoise(x, y, 11)
                val grain = (n % 20) - 10
                val weave = if (((x + y) and 1) == 0) 6 else -6
                val border = (x % 32 == 0) || (y % 32 == 0)
                flatBlueCarpet[y * TEX_SIZE + x] = if (border) {
                    argb(14, 24, 64)
                } else {
                    argb(22 + grain / 2, 42 + grain + weave, 118 + grain + weave)
                }
            }
        }

        // FLOOR7_1: Gritty brown industrial tiles
        for (y in 0 until TEX_SIZE) {
            for (x in 0 until TEX_SIZE) {
                val n = hashNoise(x, y, 12)
                val grain = (n % 18) - 9
                val seam = x % 16 == 0 || y % 32 == 0
                flatBrownTech[y * TEX_SIZE + x] = if (seam) {
                    argb(26, 20, 16)
                } else {
                    argb(74 + grain, 56 + grain, 42 + grain)
                }
            }
        }

        // MFLR8_1: Hellish Phobos Anomaly dark crimson stone
        for (y in 0 until TEX_SIZE) {
            for (x in 0 until TEX_SIZE) {
                val n = hashNoise(x, y, 13)
                val grain = (n % 24) - 12
                val crack = (hashNoise(x / 2, y / 2, 131) > 224)
                flatMarble[y * TEX_SIZE + x] = if (crack) {
                    argb(20, 10, 10)
                } else {
                    argb(66 + grain, 34 + grain, 28 + grain)
                }
            }
        }

        // NUKAGE1..3: Animated radioactive bubbling green slime
        for (frame in 0 until 3) {
            val phase = frame * (2.0 * PI / 3.0)
            for (y in 0 until TEX_SIZE) {
                for (x in 0 until TEX_SIZE) {
                    val wave = sin((x * 0.25) + phase) + cos((y * 0.25) - phase)
                    val n = hashNoise(x + frame * 7, y + frame * 11, 14)
                    val bubble = n > 234
                    val col = when {
                        bubble -> argb(176, 255, 88)
                        wave > 0.7 -> argb(44, 194, 30)
                        wave < -0.6 -> argb(18, 98, 14)
                        else -> argb(30, 144, 22)
                    }
                    flatNukageFrames[frame][y * TEX_SIZE + x] = col
                }
            }
        }
    }

    private fun generateCeilings() {
        for (y in 0 until TEX_SIZE) {
            for (x in 0 until TEX_SIZE) {
                val n = hashNoise(x, y, 20)
                val grain = (n % 14) - 7
                val beam = x % 32 < 2 || y % 32 < 2
                ceilTech[y * TEX_SIZE + x] = if (beam) {
                    argb(20, 22, 24)
                } else {
                    argb(46 + grain, 48 + grain, 48 + grain)
                }

                // TLITE6_4 glowing fixture
                val lx = x % 32
                val ly = y % 32
                val lightPanel = lx in 10..21 && ly in 10..21
                val lightRim = lx in 8..23 && ly in 8..23 && !lightPanel
                ceilLights[y * TEX_SIZE + x] = when {
                    lightPanel -> argb(242, 234, 196)
                    lightRim -> argb(24, 26, 28)
                    beam -> argb(18, 20, 22)
                    else -> argb(42 + grain, 44 + grain, 44 + grain)
                }

                ceilHell[y * TEX_SIZE + x] = argb(40 + grain, 20 + grain / 2, 18 + grain / 2)
            }
        }
    }

    // Authentic DOOM Episode 1 SKY1: storm clouds & jagged Phobos mountain peaks
    private fun generatePhobosSky() {
        for (x in 0 until SKY_W) {
            val angle = (x.toDouble() / SKY_W) * 2.0 * PI
            val ridge1 = 80.0 +
                sin(angle * 3.0) * 16.0 +
                sin(angle * 7.0 + 1.2) * 9.0 +
                cos(angle * 13.0) * 5.0 +
                ((hashNoise(x, 0, 99) % 5) - 2)
            val ridge2 = 95.0 +
                cos(angle * 4.0 + 0.7) * 10.0 +
                sin(angle * 11.0) * 4.5

            for (y in 0 until SKY_H) {
                val n = hashNoise(x, y, 77)
                val cloudWave = sin(x * 0.055 + sin(y * 0.12)) + cos(y * 0.09 + x * 0.02)
                val col = when {
                    y >= ridge2 -> {
                        val rock = (n % 22) - 11
                        argb(38 + rock, 34 + rock, 32 + rock)
                    }
                    y >= ridge1 -> {
                        val mist = ((y - ridge1) * 2.0).toInt()
                        val rock = (n % 20) - 10
                        argb(66 + rock - mist, 62 + rock - mist, 60 + rock - mist)
                    }
                    else -> {
                        val heightFade = (1.0f - (y / 92.0f)).coerceIn(0f, 1f)
                        val cloud = ((cloudWave * 18.0) + (n % 14 - 7)).toInt()
                        val base = (146 - heightFade * 54).toInt() + cloud
                        argb(base, base + 2, base + 6)
                    }
                }
                skyPhobos[y * SKY_W + x] = col
            }
        }
    }

    fun sampleSky(uNorm: Double, vNorm: Double, bilinear: Boolean = false): Int {
        val uWrapped = ((uNorm % 1.0) + 1.0) % 1.0
        val vClamped = vNorm.coerceIn(0.0, 0.999)
        if (bilinear) {
            return sampleBilinear(skyPhobos, SKY_W, SKY_H, uWrapped * SKY_W, vClamped * SKY_H, clampV = true)
        }
        val sx = (uWrapped * SKY_W).toInt().coerceIn(0, SKY_W - 1)
        val sy = (vClamped * SKY_H).toInt().coerceIn(0, SKY_H - 1)
        return skyPhobos[sy * SKY_W + sx]
    }
}
