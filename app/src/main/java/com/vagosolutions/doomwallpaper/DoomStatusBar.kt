package com.vagosolutions.doomwallpaper

/**
 * Renders an authentic DOOM (1993) STBAR bottom HUD with metallic speckled stone panels,
 * shaded red bitmap numbers, keycard slots, ARMS indicators, and Doomguy's animated face.
 */
object DoomStatusBar {

    const val STBAR_HEIGHT = 32

    @Volatile var wadStbarPixels: IntArray? = null
    @Volatile var wadStbarW: Int = 0
    @Volatile var wadStbarH: Int = 0
    @Volatile var wadFaceIdle: DoomSprites.SpriteBitmap? = null
    @Volatile var wadFaceShoot: DoomSprites.SpriteBitmap? = null
    @Volatile var wadFaceHurt: DoomSprites.SpriteBitmap? = null
    @Volatile var wadFaceGrin: DoomSprites.SpriteBitmap? = null
    @Volatile var wadFaceGod: DoomSprites.SpriteBitmap? = null

    fun resetBuiltIn() {
        wadStbarPixels = null
        wadStbarW = 0
        wadStbarH = 0
        wadFaceIdle = null
        wadFaceShoot = null
        wadFaceHurt = null
        wadFaceGrin = null
        wadFaceGod = null
    }

    private val bigDigits = arrayOf(
        // 0
        intArrayOf(
            0b0111110, 0b1111111, 0b1100011, 0b1100011, 0b1100011,
            0b1100011, 0b1100011, 0b1100011, 0b1100011, 0b1111111, 0b0111110
        ),
        // 1
        intArrayOf(
            0b0001100, 0b0011100, 0b0111100, 0b0001100, 0b0001100,
            0b0001100, 0b0001100, 0b0001100, 0b0001100, 0b0111111, 0b0111111
        ),
        // 2
        intArrayOf(
            0b0111110, 0b1111111, 0b1100011, 0b0000011, 0b0000110,
            0b0011100, 0b0111000, 0b1110000, 0b1100000, 0b1111111, 0b1111111
        ),
        // 3
        intArrayOf(
            0b0111110, 0b1111111, 0b1100011, 0b0000011, 0b0011110,
            0b0011110, 0b0000011, 0b0000011, 0b1100011, 0b1111111, 0b0111110
        ),
        // 4
        intArrayOf(
            0b0001110, 0b0011110, 0b0110110, 0b1100110, 0b1100110,
            0b1111111, 0b1111111, 0b0000110, 0b0000110, 0b0000110, 0b0000110
        ),
        // 5
        intArrayOf(
            0b1111111, 0b1111111, 0b1100000, 0b1100000, 0b1111110,
            0b1111111, 0b0000011, 0b0000011, 0b1100011, 0b1111111, 0b0111110
        ),
        // 6
        intArrayOf(
            0b0111110, 0b1111111, 0b1100000, 0b1100000, 0b1111110,
            0b1111111, 0b1100011, 0b1100011, 0b1100011, 0b1111111, 0b0111110
        ),
        // 7
        intArrayOf(
            0b1111111, 0b1111111, 0b0000011, 0b0000110, 0b0001100,
            0b0001100, 0b0011000, 0b0011000, 0b0011000, 0b0011000, 0b0011000
        ),
        // 8
        intArrayOf(
            0b0111110, 0b1111111, 0b1100011, 0b1100011, 0b0111110,
            0b0111110, 0b1100011, 0b1100011, 0b1100011, 0b1111111, 0b0111110
        ),
        // 9
        intArrayOf(
            0b0111110, 0b1111111, 0b1100011, 0b1100011, 0b1100011,
            0b1111111, 0b0111111, 0b0000011, 0b0000011, 0b1111111, 0b0111110
        )
    )

    private val percentGlyph = intArrayOf(
        0b1100001, 0b1100011, 0b0000110, 0b0001100, 0b0011000,
        0b0011000, 0b0110000, 0b1100011, 0b1000011, 0b0000000, 0b0000000
    )

    fun render(
        pixels: IntArray,
        depthInternal: FloatArray,
        internalW: Int,
        internalH: Int,
        startY: Int,
        ammo: Int,
        health: Int,
        armor: Int,
        hasBlueKey: Boolean,
        hasYellowKey: Boolean,
        hasRedKey: Boolean,
        muzzleFlashTicks: Int,
        damageFlashTicks: Int,
        tickCount: Int,
        missionCode: String,
        ownedWeaponsMask: Int = 1,
        activeWeaponSlot: Int = 2,
        pickupGrinTicks: Int = 0,
        overdriveActive: Boolean = false
    ) {
        val barH = internalH - startY
        if (barH < 24 || internalW < 120) return

        // 1. Use Freedoom/WAD STBAR bitmap if loaded, otherwise procedural speckled metallic stone
        val customBar = wadStbarPixels
        val customW = wadStbarW
        val customH = wadStbarH
        if (customBar != null && customW > 0 && customH > 0) {
            for (y in startY until internalH) {
                val relY = y - startY
                val sy = ((relY * customH) / barH).coerceIn(0, customH - 1)
                for (x in 0 until internalW) {
                    val sx = ((x * customW) / internalW).coerceIn(0, customW - 1)
                    val pxCol = customBar[sy * customW + sx]
                    pixels[y * internalW + x] = if (pxCol != 0) pxCol else 0xFF28282A.toInt()
                    depthInternal[y * internalW + x] = 1.4f
                }
            }
        } else {
            for (y in startY until internalH) {
                val relY = y - startY
                for (x in 0 until internalW) {
                    val n = ((x * 37 + y * 91) xor (x * y * 13)) and 0x1F
                    val base = 66 + (n % 15) - 7
                    val col = when {
                        relY == 0 -> 0xFF8C8E90.toInt()
                        relY == 1 -> 0xFF56585A.toInt()
                        relY == barH - 1 -> 0xFF1E2022.toInt()
                        else -> (0xFF shl 24) or (base shl 16) or (base shl 8) or (base - 2).coerceAtLeast(0)
                    }
                    pixels[y * internalW + x] = col
                    depthInternal[y * internalW + x] = 1.4f
                }
            }
        }

        val cx = internalW / 2
        val compactDigits = internalW < 236 || barH < 28
        val digitH = if (compactDigits) 9 else 11
        val maxFaceW = (internalW / 5).coerceAtLeast(16)
        val faceH = (barH - 4).coerceIn(18, 34)
        val faceW = ((faceH * 24) / 26).coerceIn(16, maxFaceW.coerceAtMost(32))
        val faceY = startY + ((barH - faceH) / 2).coerceAtLeast(2)
        val labelY = (startY + barH - 6).coerceAtMost(internalH - 6)
        val numTopY = (startY + ((labelY - startY - digitH) / 2).coerceAtLeast(2)).coerceAtLeast(startY + 2)
        val keysTopY = startY + ((barH - 24) / 2).coerceAtLeast(2)

        val faceX: Int
        if (customBar != null) {
            // Exact proportional DOOM 320px STBAR alignment, safe at all widths >= 120px
            val ammoRight = ((internalW * 44) / 320).coerceIn(16, (internalW / 4).coerceAtLeast(16))
            val healthMin = ammoRight + (if (compactDigits) 20 else 30)
            val healthMax = (internalW / 2 - faceW / 2 - 2).coerceAtLeast(healthMin)
            val healthRight = ((internalW * 97) / 320).coerceIn(healthMin, healthMax)
            val faceSlotLeft = (internalW * 143) / 320
            val faceSlotW = ((internalW * 34) / 320).coerceAtLeast(faceW)
            val faceMinX = healthRight + 2
            val faceMaxX = (internalW - faceW - 28).coerceAtLeast(faceMinX).coerceAtMost((internalW - faceW).coerceAtLeast(0))
            faceX = (faceSlotLeft + (faceSlotW - faceW) / 2).coerceIn(faceMinX.coerceAtMost(faceMaxX), faceMaxX)
            val armorMin = faceX + faceW + (if (compactDigits) 18 else 28)
            val armorMax = (internalW - 14).coerceAtLeast(armorMin).coerceAtMost(internalW - 2)
            val armorRight = ((internalW * 228) / 320).coerceIn(armorMin.coerceAtMost(armorMax), armorMax)
            val keysMin = (armorRight + 2).coerceAtMost((internalW - 10).coerceAtLeast(0))
            val keysMax = (internalW - 10).coerceAtLeast(keysMin)
            val keysX = ((internalW * 239) / 320).coerceIn(keysMin, keysMax)

            drawBigNumberRight(pixels, internalW, internalH, ammoRight, numTopY, ammo, false, compactDigits)
            drawBigNumberRight(pixels, internalW, internalH, healthRight, numTopY, health, true, compactDigits)
            drawBigNumberRight(pixels, internalW, internalH, armorRight, numTopY, armor, true, compactDigits)
            drawKeySlots(pixels, internalW, internalH, keysX, keysTopY, hasBlueKey, hasYellowKey, hasRedKey)
        } else if (internalW >= 320) {
            // Wide proportional 6-panel 1993 DOOM STBAR layout (zero overlap at all widths >= 320)
            faceX = cx - faceW / 2
            val faceRight = faceX + faceW
            val panelW = internalW.coerceAtMost(380)
            val panelLeft = (internalW - panelW) / 2
            val panelRight = panelLeft + panelW

            val ammoEnd = panelLeft + (panelW * 0.165f).toInt()
            val hlthStart = ammoEnd + 2
            val hlthEnd = (hlthStart + (panelW * 0.215f).toInt()).coerceAtMost(faceX - 34)
            val armsStart = hlthEnd + 2
            val armsEnd = faceX - 2

            val armrStart = faceRight + 2
            val armrEnd = (armrStart + (panelW * 0.215f).toInt()).coerceAtMost(panelRight - 58)
            val keysStart = armrEnd + 2
            val keysEnd = keysStart + 18
            val tallyStart = keysEnd + 2

            drawBevelDivider(pixels, internalW, internalH, startY, ammoEnd)
            drawBevelDivider(pixels, internalW, internalH, startY, hlthEnd)
            drawBevelDivider(pixels, internalW, internalH, startY, faceX - 2)
            drawBevelDivider(pixels, internalW, internalH, startY, faceRight + 1)
            drawBevelDivider(pixels, internalW, internalH, startY, armrEnd)
            drawBevelDivider(pixels, internalW, internalH, startY, keysEnd)

            drawBigNumberRight(pixels, internalW, internalH, ammoEnd - 5, numTopY, ammo, false, false)
            drawTinyWhiteLabel(pixels, internalW, internalH, ((panelLeft + ammoEnd) / 2 - 10).coerceAtLeast(panelLeft + 2), labelY, "AMMO")

            drawBigNumberRight(pixels, internalW, internalH, hlthEnd - 5, numTopY, health, true, false)
            drawTinyWhiteLabel(pixels, internalW, internalH, ((hlthStart + hlthEnd) / 2 - 14).coerceAtLeast(hlthStart + 2), labelY, "HEALTH")

            if (armsEnd - armsStart >= 26) {
                drawArmsBox(
                    pixels, internalW, internalH,
                    armsStart + 2, faceY, armsEnd - armsStart - 4, faceH,
                    ownedWeaponsMask, activeWeaponSlot
                )
            }

            drawBigNumberRight(pixels, internalW, internalH, armrEnd - 5, numTopY, armor, true, false)
            drawTinyWhiteLabel(pixels, internalW, internalH, ((armrStart + armrEnd) / 2 - 12).coerceAtLeast(armrStart + 2), labelY, "ARMOR")

            drawKeySlots(pixels, internalW, internalH, keysStart + 4, keysTopY, hasBlueKey, hasYellowKey, hasRedKey)

            if (panelRight - tallyStart >= 28) {
                drawTinyYellowLabel(pixels, internalW, internalH, tallyStart + 3, startY + 5, "BULL $ammo")
                drawTinyYellowLabel(pixels, internalW, internalH, tallyStart + 3, startY + 13, "MAP")
                drawTinyYellowLabel(pixels, internalW, internalH, tallyStart + 3, startY + 21, missionCode)
            }
        } else {
            // Compact portrait/widget STBAR: AMMO | HEALTH% | DOOMGUY | ARMOR% | KEYS
            // Guaranteed non-overlapping and crash-safe at all widths >= 120px
            faceX = cx - faceW / 2
            val faceRight = faceX + faceW
            val leftAvail = (faceX - 2).coerceAtLeast(44)
            val ammoMax = (leftAvail - 24).coerceAtLeast(18)
            val ammoMin = 24.coerceAtMost(ammoMax)
            val ammoEnd = (leftAvail * 0.43f).toInt().coerceIn(ammoMin, ammoMax)
            val rightStart = faceRight + 2
            val keysW = 14
            val armorEnd = (internalW - keysW - 2).coerceAtLeast(rightStart + 22).coerceAtMost(internalW - 12)

            drawBevelDivider(pixels, internalW, internalH, startY, ammoEnd)
            drawBevelDivider(pixels, internalW, internalH, startY, faceX - 2)
            drawBevelDivider(pixels, internalW, internalH, startY, faceRight + 1)
            drawBevelDivider(pixels, internalW, internalH, startY, armorEnd)

            val pad = if (compactDigits) 2 else 4
            drawBigNumberRight(pixels, internalW, internalH, ammoEnd - pad, numTopY, ammo, false, compactDigits)
            val ammoLabel = if (ammoEnd < 26) "AM" else "AMMO"
            drawTinyWhiteLabel(pixels, internalW, internalH, ((ammoEnd - ammoLabel.length * 5) / 2).coerceAtLeast(2), labelY, ammoLabel)

            drawBigNumberRight(pixels, internalW, internalH, faceX - 2 - pad, numTopY, health, true, compactDigits)
            val hlthSlotW = (faceX - 2) - (ammoEnd + 2)
            val hlthLabel = if (hlthSlotW < 34) "HP" else "HEALTH"
            drawTinyWhiteLabel(
                pixels, internalW, internalH,
                (ammoEnd + 2 + (hlthSlotW - hlthLabel.length * 5) / 2).coerceAtLeast(ammoEnd + 2),
                labelY,
                hlthLabel
            )

            drawBigNumberRight(pixels, internalW, internalH, armorEnd - pad, numTopY, armor, true, compactDigits)
            val armrSlotW = armorEnd - rightStart
            val armrLabel = if (armrSlotW < 30) "ARM" else "ARMOR"
            drawTinyWhiteLabel(
                pixels, internalW, internalH,
                (rightStart + (armrSlotW - armrLabel.length * 5) / 2).coerceAtLeast(rightStart + 1),
                labelY,
                armrLabel
            )

            drawKeySlots(pixels, internalW, internalH, (armorEnd + 3).coerceAtMost(internalW - 11), keysTopY, hasBlueKey, hasYellowKey, hasRedKey)
        }

        // Center Doomguy Animated Portrait Box
        drawDoomguyFace(
            pixels = pixels,
            internalW = internalW,
            internalH = internalH,
            fx = faceX,
            fy = faceY,
            fw = faceW,
            fh = faceH,
            health = health,
            shooting = muzzleFlashTicks > 0,
            hurt = damageFlashTicks > 0,
            grinning = pickupGrinTicks > 0,
            overdrive = overdriveActive,
            tickCount = tickCount
        )
    }

    private fun drawBevelDivider(pixels: IntArray, w: Int, h: Int, startY: Int, x: Int) {
        if (x !in 1 until w - 1) return
        for (y in (startY + 2) until (h - 2)) {
            pixels[y * w + x - 1] = 0xFF222224.toInt()
            pixels[y * w + x] = 0xFF7A7C80.toInt()
        }
    }

    private fun drawBigNumberRight(
        pixels: IntArray,
        w: Int,
        h: Int,
        rightX: Int,
        topY: Int,
        value: Int,
        includePercent: Boolean,
        compact: Boolean = false
    ) {
        val text = value.coerceIn(0, 999).toString()
        val step = if (compact) 6 else 8
        var cursorX = rightX
        if (includePercent) {
            cursorX -= step
            if (compact) {
                drawGlyphCompact9(pixels, w, h, cursorX, topY, percentGlyph)
            } else {
                drawGlyph11(pixels, w, h, cursorX, topY, percentGlyph)
            }
        }
        for (i in text.length - 1 downTo 0) {
            val digit = text[i] - '0'
            cursorX -= step
            if (digit in 0..9) {
                if (compact) {
                    drawGlyphCompact9(pixels, w, h, cursorX, topY, bigDigits[digit])
                } else {
                    drawGlyph11(pixels, w, h, cursorX, topY, bigDigits[digit])
                }
            }
        }
    }

    private fun drawGlyphCompact9(pixels: IntArray, w: Int, h: Int, gx: Int, gy: Int, rows: IntArray) {
        // Crisp 5x9 scaled sampling of the 7x11 classic DOOM digits for portrait & widget status bars
        for (dy in 0 until 9) {
            val srcRow = (dy * rows.size) / 9
            val bits = rows[srcRow.coerceIn(0, rows.lastIndex)]
            val fg = when {
                dy <= 2 -> 0xFFFF4238.toInt()
                dy <= 5 -> 0xFFE62018.toInt()
                else -> 0xFFA8120C.toInt()
            }
            for (dx in 0 until 5) {
                val srcCol = (dx * 7) / 5
                if ((bits shr (6 - srcCol)) and 1 == 1) {
                    val px = gx + dx
                    val py = gy + dy
                    if (px + 1 in 0 until w && py + 1 in 0 until h) {
                        pixels[(py + 1) * w + (px + 1)] = 0xFF1A0606.toInt()
                    }
                    if (px in 0 until w && py in 0 until h) {
                        pixels[py * w + px] = fg
                    }
                }
            }
        }
    }

    private fun drawGlyph11(pixels: IntArray, w: Int, h: Int, gx: Int, gy: Int, rows: IntArray) {
        for (row in 0 until rows.size) {
            val bits = rows[row]
            // Classic DOOM red vertical gradient on big digits
            val fg = when {
                row <= 2 -> 0xFFFF4238.toInt()
                row <= 6 -> 0xFFE62018.toInt()
                else -> 0xFFA8120C.toInt()
            }
            for (col in 0 until 7) {
                if ((bits shr (6 - col)) and 1 == 1) {
                    val px = gx + col
                    val py = gy + row
                    if (px + 1 in 0 until w && py + 1 in 0 until h) {
                        pixels[(py + 1) * w + (px + 1)] = 0xFF1A0606.toInt()
                    }
                    if (px in 0 until w && py in 0 until h) {
                        pixels[py * w + px] = fg
                    }
                }
            }
        }
    }

    private fun drawArmsBox(
        pixels: IntArray,
        w: Int,
        h: Int,
        x: Int,
        y: Int,
        boxW: Int,
        boxH: Int,
        ownedWeaponsMask: Int,
        activeWeaponSlot: Int
    ) {
        val safeH = boxH.coerceAtLeast(24)
        for (dy in 0 until safeH) {
            for (dx in 0 until boxW) {
                val px = x + dx
                val py = y + dy
                if (px in 0 until w && py in 0 until h) {
                    pixels[py * w + px] = if (dy == 0 || dx == 0) 0xFF28282A.toInt() else 0xFF424448.toInt()
                }
            }
        }
        drawTinyWhiteLabel(pixels, w, h, x + 3, y + 2, "ARMS")
        fun slotColor(slot: Int, bit: Int): Int = when {
            activeWeaponSlot == slot -> 0xFF52FF7A.toInt()
            (ownedWeaponsMask and bit) != 0 -> 0xFFFFD038.toInt()
            else -> 0xFF6E7074.toInt()
        }
        drawTinyText(pixels, w, h, x + 4, y + 10, "2", slotColor(2, 1 shl 0))
        drawTinyText(pixels, w, h, x + 14, y + 10, "3", slotColor(3, 1 shl 1))
        drawTinyText(pixels, w, h, x + 4, y + 18, "4", slotColor(4, 1 shl 2))
        drawTinyText(pixels, w, h, x + 14, y + 18, "5", slotColor(5, 1 shl 3))
    }

    private fun drawKeySlots(
        pixels: IntArray,
        w: Int,
        h: Int,
        x: Int,
        y: Int,
        blue: Boolean,
        yellow: Boolean,
        red: Boolean
    ) {
        drawKeyBadge(pixels, w, h, x, y + 1, if (blue) 0xFF3399FF.toInt() else 0xFF202226.toInt(), blue)
        drawKeyBadge(pixels, w, h, x, y + 10, if (yellow) 0xFFFFD426.toInt() else 0xFF202226.toInt(), yellow)
        drawKeyBadge(pixels, w, h, x, y + 19, if (red) 0xFFFF3A3A.toInt() else 0xFF202226.toInt(), red)
    }

    private fun drawKeyBadge(pixels: IntArray, w: Int, h: Int, x: Int, y: Int, color: Int, lit: Boolean) {
        for (dy in 0 until 7) {
            for (dx in 0 until 10) {
                val px = x + dx
                val py = y + dy
                if (px !in 0 until w || py !in 0 until h) continue
                val border = dx == 0 || dy == 0 || dx == 9 || dy == 6
                val stripe = dy == 2 && dx in 2..7
                pixels[py * w + px] = when {
                    border -> 0xFF141416.toInt()
                    lit && stripe -> 0xFFFFFFFF.toInt()
                    else -> color
                }
            }
        }
    }

    private fun drawDoomguyFace(
        pixels: IntArray,
        internalW: Int,
        internalH: Int,
        fx: Int,
        fy: Int,
        fw: Int,
        fh: Int,
        health: Int,
        shooting: Boolean,
        hurt: Boolean,
        grinning: Boolean,
        overdrive: Boolean,
        tickCount: Int
    ) {
        val faceSprite = when {
            hurt -> wadFaceHurt ?: wadFaceIdle
            grinning -> wadFaceGrin ?: wadFaceShoot ?: wadFaceIdle
            overdrive -> wadFaceGod ?: wadFaceIdle
            shooting -> wadFaceShoot ?: wadFaceIdle
            else -> wadFaceIdle
        }
        if (faceSprite != null && faceSprite.w > 0 && faceSprite.h > 0) {
            for (dy in 0 until fh) {
                for (dx in 0 until fw) {
                    val px = fx + dx
                    val py = fy + dy
                    if (px !in 0 until internalW || py !in 0 until internalH) continue
                    val border = dx == 0 || dy == 0 || dx == fw - 1 || dy == fh - 1
                    if (border) {
                        pixels[py * internalW + px] =
                            if (dx == 0 || dy == 0) 0xFF202022.toInt() else 0xFF8C8E92.toInt()
                    } else {
                        val texel = DoomSprites.sampleSprite(
                            faceSprite,
                            (dx - 1).toFloat() / (fw - 2).coerceAtLeast(1),
                            (dy - 1).toFloat() / (fh - 2).coerceAtLeast(1)
                        )
                        pixels[py * internalW + px] = if (texel != 0) texel else 0xFF1C1E22.toInt()
                    }
                }
            }
            return
        }

        val lookOffset = when ((tickCount / 40) % 4) {
            1 -> -1
            3 -> 1
            else -> 0
        }
        val bloodLevel = when {
            health < 30 -> 3
            health < 55 -> 2
            health < 80 -> 1
            else -> 0
        }

        for (rawDy in 0 until fh) {
            for (rawDx in 0 until fw) {
                val px = fx + rawDx
                val py = fy + rawDy
                if (px !in 0 until internalW || py !in 0 until internalH) continue

                val border = rawDx == 0 || rawDy == 0 || rawDx == fw - 1 || rawDy == fh - 1
                if (border) {
                    pixels[py * internalW + px] =
                        if (rawDx == 0 || rawDy == 0) 0xFF202022.toInt() else 0xFF8C8E92.toInt()
                    continue
                }
                // Map scaled portrait box cleanly back to canonical 24x26 procedural face coordinates
                val dx = ((rawDx * 24) / fw).coerceIn(1, 22)
                val dy = ((rawDy * 26) / fh).coerceIn(1, 24)

                // Neck & armor collar
                val inNeck = dy in 21..24 && dx in 7..16
                val inCollar = dy in 22..24 && (dx in 4..6 || dx in 17..19)
                // Head oval
                val cx = dx - 11.5f
                val cy = dy - 12.0f
                val inHead = (cx * cx) / 56f + (cy * cy) / 88f <= 1.0f
                val inHair = inHead && (dy <= 5 || (dy == 6 && (dx < 8 || dx > 15)) || (dy in 7..9 && (dx <= 5 || dx >= 18)))

                if (!inHead && !inNeck && !inCollar) {
                    pixels[py * internalW + px] = 0xFF1E2022.toInt()
                    continue
                }

                if (inCollar) {
                    pixels[py * internalW + px] = 0xFF3E5238.toInt()
                    continue
                }
                if (inHair) {
                    pixels[py * internalW + px] = if ((dx + dy) % 3 == 0) 0xFF3E2618.toInt() else 0xFF563420.toInt()
                    continue
                }

                // Facial features
                val eyeY = 10
                val leftEyeX = 8 + lookOffset
                val rightEyeX = 14 + lookOffset
                val isBrow = dy == 8 && (dx in 6..10 || dx in 13..17)
                val isEyeWhite = (dy in eyeY..eyeY + 1) && (dx in 7..9 || dx in 14..16)
                val isPupil = (dy in eyeY..eyeY + 1) && (dx == leftEyeX || dx == rightEyeX)
                val isNose = (dy in 12..14 && dx in 11..12) || (dy == 14 && dx in 10..13)
                val isMouth = when {
                    hurt -> dy in 17..19 && dx in 8..15
                    grinning -> (dy == 17 && dx in 8..15) || (dy == 18 && dx in 9..14) || (dy == 16 && (dx == 7 || dx == 16))
                    shooting -> dy in 17..18 && dx in 7..16
                    else -> dy == 17 && dx in 9..14
                }
                val isTeeth = when {
                    grinning -> dy == 17 && dx in 8..15
                    shooting || hurt -> dy == 17 && dx in 9..14 && (dx % 2 == 0)
                    else -> false
                }
                val isBruise = (bloodLevel >= 1 && dy in 13..15 && dx in 14..16) ||
                    (bloodLevel >= 2 && dy in 7..9 && dx in 7..9) ||
                    (bloodLevel >= 3 && (dy in 16..20 && (dx in 6..8 || dx in 15..16)))

                var col = when {
                    isPupil -> when {
                        overdrive -> 0xFFFFE048.toInt()
                        shooting -> 0xFF1A0E08.toInt()
                        else -> 0xFF1A2844.toInt()
                    }
                    isEyeWhite -> when {
                        overdrive -> 0xFFFFB820.toInt()
                        hurt -> 0xFFFFB0B0.toInt()
                        else -> 0xFFF0EDE6.toInt()
                    }
                    isBrow -> 0xFF422818.toInt()
                    isTeeth -> 0xFFECE8DC.toInt()
                    isMouth -> if (hurt) 0xFF4A0A0A.toInt() else 0xFF703224.toInt()
                    isNose -> 0xFFB87856.toInt()
                    isBruise -> 0xFFB0221C.toInt()
                    inNeck -> 0xFF9C6648.toInt()
                    else -> {
                        val shade = if (dx < 7 || dx > 16 || dy > 18) 0xFFB67856.toInt() else 0xFFD2926C.toInt()
                        shade
                    }
                }
                if (hurt) {
                    val r = (((col ushr 16) and 0xFF) + 55).coerceAtMost(255)
                    val g = ((col ushr 8) and 0xFF) * 3 / 4
                    val b = (col and 0xFF) * 3 / 4
                    col = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                pixels[py * internalW + px] = col
            }
        }
    }

    private fun drawTinyWhiteLabel(pixels: IntArray, w: Int, h: Int, x: Int, y: Int, text: String) {
        drawTinyText(pixels, w, h, x, y, text, 0xFFE8E6DC.toInt())
    }

    private fun drawTinyYellowLabel(pixels: IntArray, w: Int, h: Int, x: Int, y: Int, text: String) {
        drawTinyText(pixels, w, h, x, y, text, 0xFFFFD038.toInt())
    }

    private fun drawTinyText(pixels: IntArray, w: Int, h: Int, x: Int, y: Int, text: String, color: Int) {
        for ((idx, ch) in text.withIndex()) {
            val gx = x + idx * 5
            val pattern = tinyGlyph(ch)
            for (row in 0 until 5) {
                val bits = pattern[row]
                for (col in 0 until 4) {
                    if ((bits shr (3 - col)) and 1 == 1) {
                        val px = gx + col
                        val py = y + row
                        if (px in 0 until w && py in 0 until h) {
                            pixels[py * w + px] = color
                        }
                    }
                }
            }
        }
    }

    private fun tinyGlyph(ch: Char): IntArray = when (ch) {
        'A' -> intArrayOf(0b0110, 0b1001, 0b1111, 0b1001, 0b1001)
        'B' -> intArrayOf(0b1110, 0b1001, 0b1110, 0b1001, 0b1110)
        'C' -> intArrayOf(0b0111, 0b1000, 0b1000, 0b1000, 0b0111)
        'E' -> intArrayOf(0b1111, 0b1000, 0b1110, 0b1000, 0b1111)
        'H' -> intArrayOf(0b1001, 0b1001, 0b1111, 0b1001, 0b1001)
        'L' -> intArrayOf(0b1000, 0b1000, 0b1000, 0b1000, 0b1111)
        'M' -> intArrayOf(0b1001, 0b1111, 0b1111, 0b1001, 0b1001)
        'O' -> intArrayOf(0b0110, 0b1001, 0b1001, 0b1001, 0b0110)
        'P' -> intArrayOf(0b1110, 0b1001, 0b1110, 0b1000, 0b1000)
        'R' -> intArrayOf(0b1110, 0b1001, 0b1110, 0b1010, 0b1001)
        'S' -> intArrayOf(0b0111, 0b1000, 0b0110, 0b0001, 0b1110)
        'T' -> intArrayOf(0b1111, 0b0100, 0b0100, 0b0100, 0b0100)
        'U' -> intArrayOf(0b1001, 0b1001, 0b1001, 0b1001, 0b0110)
        '0' -> intArrayOf(0b0110, 0b1001, 0b1001, 0b1001, 0b0110)
        '1' -> intArrayOf(0b0100, 0b1100, 0b0100, 0b0100, 0b1110)
        '2' -> intArrayOf(0b1110, 0b0001, 0b0110, 0b1000, 0b1111)
        '3' -> intArrayOf(0b1110, 0b0001, 0b0110, 0b0001, 0b1110)
        '4' -> intArrayOf(0b1001, 0b1001, 0b1111, 0b0001, 0b0001)
        '5' -> intArrayOf(0b1111, 0b1000, 0b1110, 0b0001, 0b1110)
        '6' -> intArrayOf(0b0111, 0b1000, 0b1111, 0b1001, 0b1111)
        '7' -> intArrayOf(0b1111, 0b0001, 0b0010, 0b0100, 0b0100)
        '8' -> intArrayOf(0b1111, 0b1001, 0b1111, 0b1001, 0b1111)
        '9' -> intArrayOf(0b1111, 0b1001, 0b1111, 0b0001, 0b1110)
        else -> intArrayOf(0, 0, 0, 0, 0)
    }
}
