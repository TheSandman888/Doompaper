package com.vagosolutions.doomwallpaper

import android.graphics.BitmapFactory
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Pure-Kotlin binary DOOM IWAD/PWAD graphics and level loader compatible with Freedoom
 * (freedoom1.wad, freedoom2.wad), classic DOOM/DOOM2 WADs, and modern TX_START/PNG PWADs.
 * Extracts PLAYPAL, native-resolution wall/flat pools, SKY1, sprites, STBAR, and Episode/MAP levels.
 */
object FreedoomWadLoader {

    data class LoadResult(
        val success: Boolean,
        val packLabel: String,
        val loadedWalls: Int = 0,
        val loadedFlats: Int = 0,
        val loadedSprites: Int = 0,
        val loadedLevels: Int = 0,
        val errorMessage: String? = null
    )

    private data class LumpEntry(val name: String, val filePos: Long, val size: Int)

    private data class TexDef(
        val name: String,
        val width: Int,
        val height: Int,
        val patches: List<TexPatch>
    )

    private data class TexPatch(
        val originX: Int,
        val originY: Int,
        val patchIndex: Int
    )

    fun loadIntoAssets(wadFile: File, packLabel: String): LoadResult {
        if (!wadFile.exists() || wadFile.length() < 64L) {
            return LoadResult(false, packLabel, errorMessage = "WAD file missing or empty")
        }

        return runCatching {
            RandomAccessFile(wadFile, "r").use { raf ->
                val headerBytes = ByteArray(12)
                raf.readFully(headerBytes)
                val magic = String(headerBytes, 0, 4, Charsets.US_ASCII)
                if (magic != "IWAD" && magic != "PWAD") {
                    return LoadResult(false, packLabel, errorMessage = "Invalid WAD header: $magic")
                }

                val hdrBuf = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
                val numLumps = hdrBuf.getInt(4)
                val infoTableOfs = hdrBuf.getInt(8).toLong() and 0xFFFFFFFFL
                if (numLumps <= 0 || numLumps > 65536 || infoTableOfs + numLumps * 16L > wadFile.length()) {
                    return LoadResult(false, packLabel, errorMessage = "Corrupt WAD directory")
                }

                val dirBytes = ByteArray(numLumps * 16)
                raf.seek(infoTableOfs)
                raf.readFully(dirBytes)
                val dirBuf = ByteBuffer.wrap(dirBytes).order(ByteOrder.LITTLE_ENDIAN)

                val allLumps = HashMap<String, LumpEntry>(numLumps)
                val nonFlatLumps = HashMap<String, LumpEntry>(numLumps)
                val patchLumps = HashMap<String, LumpEntry>()
                val txLumps = HashMap<String, LumpEntry>()
                val orderedLumps = ArrayList<FreedoomMapLoader.WadLumpSlice>(numLumps)
                val flatLumps = HashMap<String, LumpEntry>()
                val spriteLumps = HashMap<String, LumpEntry>()
                val spriteOrder = ArrayList<LumpEntry>()

                var inFlats = false
                var inSprites = false
                var inPatches = false
                var inSubPatches = false
                var inTx = false
                for (i in 0 until numLumps) {
                    val base = i * 16
                    val filePos = dirBuf.getInt(base).toLong() and 0xFFFFFFFFL
                    val size = dirBuf.getInt(base + 4)
                    val rawName = decodeLumpName(dirBytes, base + 8)
                    val entry = LumpEntry(rawName, filePos, size)
                    orderedLumps.add(FreedoomMapLoader.WadLumpSlice(rawName, filePos, size))

                    when (rawName) {
                        "F_START", "FF_START" -> inFlats = true
                        "F_END", "FF_END" -> inFlats = false
                        "S_START", "SS_START" -> inSprites = true
                        "S_END", "SS_END" -> inSprites = false
                        "P_START", "PP_START" -> inPatches = true
                        "P_END", "PP_END" -> {
                            inPatches = false
                            inSubPatches = false
                        }
                        "P1_START", "P2_START", "P3_START" -> inSubPatches = true
                        "P1_END", "P2_END", "P3_END" -> inSubPatches = false
                        "TX_START" -> inTx = true
                        "TX_END" -> inTx = false
                    }

                    if (size > 0) {
                        allLumps[rawName] = entry
                        if (inFlats && size == 4096) {
                            flatLumps[rawName] = entry
                        } else {
                            nonFlatLumps[rawName] = entry
                        }
                        if (inPatches || inSubPatches) {
                            patchLumps[rawName] = entry
                        }
                        if (inTx) {
                            txLumps[rawName] = entry
                        }
                        if (inSprites) {
                            spriteLumps[rawName] = entry
                            spriteOrder.add(entry)
                        }
                    }
                }

                val playpalEntry = allLumps["PLAYPAL"]
                    ?: return LoadResult(false, packLabel, errorMessage = "PLAYPAL lump missing")
                val palBytes = readLump(raf, playpalEntry)
                if (palBytes.size < 768) {
                    return LoadResult(false, packLabel, errorMessage = "PLAYPAL too small")
                }
                val palette = IntArray(256)
                for (i in 0 until 256) {
                    val r = palBytes[i * 3].toInt() and 0xFF
                    val g = palBytes[i * 3 + 1].toInt() and 0xFF
                    val b = palBytes[i * 3 + 2].toInt() and 0xFF
                    palette[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }

                var loadedFlats = 0
                fun loadFlatInto(dst: IntArray, vararg names: String) {
                    val entry = names.firstNotNullOfOrNull { flatLumps[it] ?: allLumps[it] } ?: return
                    if (entry.size < 4096) return
                    val data = readLump(raf, entry)
                    for (i in 0 until 4096) {
                        dst[i] = palette[data[i].toInt() and 0xFF]
                    }
                    loadedFlats++
                }

                loadFlatInto(DoomTextures.flatOctagon, "FLOOR4_8", "FLOOR0_1", "FLOOR0_3")
                loadFlatInto(DoomTextures.flatBlueCarpet, "FLAT14", "FLAT5_4", "FLAT10")
                loadFlatInto(DoomTextures.flatBrownTech, "FLOOR7_1", "FLOOR3_3", "FLOOR1_1")
                loadFlatInto(DoomTextures.flatMarble, "MFLR8_1", "FLOOR6_1", "FLAT5_7")
                loadFlatInto(DoomTextures.flatNukageFrames[0], "NUKAGE1", "FWATER1", "SLIME01")
                loadFlatInto(DoomTextures.flatNukageFrames[1], "NUKAGE2", "FWATER2", "SLIME02")
                loadFlatInto(DoomTextures.flatNukageFrames[2], "NUKAGE3", "FWATER3", "SLIME03")
                loadFlatInto(DoomTextures.ceilTech, "CEIL3_5", "CEIL5_1", "FLAT19")
                loadFlatInto(DoomTextures.ceilLights, "TLITE6_4", "TLITE6_1", "TLITE6_5")
                loadFlatInto(DoomTextures.ceilHell, "CEIL4_1", "FLOOR6_2", "FLAT1_1")

                val pnames = allLumps["PNAMES"]?.let { parsePnames(readLump(raf, it)) } ?: emptyList()
                val texDefs = HashMap<String, TexDef>()
                allLumps["TEXTURE1"]?.let { parseTextures(readLump(raf, it), texDefs) }
                allLumps["TEXTURE2"]?.let { parseTextures(readLump(raf, it), texDefs) }

                var loadedWalls = 0
                fun buildNativeWallTexture(rendered: IntArray, srcW: Int, srcH: Int): DoomTextures.WallTexture {
                    val targetW = srcW.coerceIn(16, 512)
                    val targetH = srcH.coerceIn(16, 256)
                    val nativePixels = if (targetW == srcW && targetH == srcH) {
                        IntArray(rendered.size) { i ->
                            val c = rendered[i]
                            if (c != 0) c else 0xFF22201E.toInt()
                        }
                    } else {
                        IntArray(targetW * targetH).also { out ->
                            resampleInto(rendered, srcW, srcH, out, targetW, targetH)
                        }
                    }
                    return DoomTextures.WallTexture(
                        w = targetW,
                        h = targetH,
                        pixels = nativePixels,
                        brightMask = DoomTextures.computeBrightMask(nativePixels),
                        isWadNative = true
                    )
                }

                fun decodeWallByName(name: String): DoomTextures.WallTexture? {
                    val def = texDefs[name]
                    if (def != null && pnames.isNotEmpty()) {
                        val rendered = compositeTexture(raf, def, pnames, patchLumps, txLumps, nonFlatLumps, allLumps, palette)
                        if (rendered != null) {
                            return buildNativeWallTexture(rendered, def.width, def.height)
                        }
                    }
                    val direct = txLumps[name] ?: patchLumps[name] ?: nonFlatLumps[name]
                    if (direct != null) {
                        val bmp = decodePicture(readLump(raf, direct), palette, trim = false)
                        if (bmp != null) {
                            val filled = fillTransparentGaps(bmp.pixels, bmp.w, bmp.h)
                            return buildNativeWallTexture(filled, bmp.w, bmp.h)
                        }
                    }
                    return null
                }

                fun loadWallInto(
                    dst: IntArray,
                    dstW: Int,
                    dstH: Int,
                    builtInTileId: Int? = null,
                    vararg names: String
                ): Boolean {
                    for (name in names) {
                        val tex = decodeWallByName(name)
                        if (tex != null) {
                            resampleInto(tex.pixels, tex.w, tex.h, dst, dstW, dstH)
                            if (builtInTileId != null) {
                                DoomTextures.setBuiltInWallOverride(builtInTileId, tex)
                            }
                            loadedWalls++
                            return true
                        }
                    }
                    return false
                }

                val ws = DoomTextures.WALL_TEX_SIZE
                DoomTextures.clearBuiltInWallOverrides()
                loadWallInto(DoomTextures.wallStartan, ws, ws, DoomTextures.WALL_STARTAN, "STARTAN3", "STARTAN2", "STARTAN1")
                loadWallInto(DoomTextures.wallStone, ws, ws, DoomTextures.WALL_STONE, "STONE2", "STONE3", "STONE")
                loadWallInto(DoomTextures.wallSlad, ws, ws, DoomTextures.WALL_SLAD, "SLADWALL", "PIPE2", "BROWNGRN")
                loadWallInto(DoomTextures.wallDoor, ws, ws, DoomTextures.WALL_DOOR, "BIGDOOR2", "BIGDOOR1", "BIGDOOR3", "DOOR3")
                loadWallInto(DoomTextures.wallComp, ws, ws, DoomTextures.WALL_COMP, "COMPBLUE", "COMPUTE1", "COMPTALL")
                loadWallInto(DoomTextures.wallExit, ws, ws, DoomTextures.WALL_EXIT, "EXITDOOR", "SW1EXIT", "EXITSIGN", "DOOR3")
                loadWallInto(DoomTextures.skyPhobos, DoomTextures.SKY_W, DoomTextures.SKY_H, null, "SKY1", "RSKY1")

                DoomTextures.rebuildBuiltInMetadata()

                // Dynamic native-resolution texture & flat pools for every real WAD level surface
                val extraWallTexList = ArrayList<DoomTextures.WallTexture>()
                val extraWallsCompat = ArrayList<IntArray>()
                val extraWallCache = HashMap<String, Int>()
                val extraFlatsList = ArrayList<IntArray>()
                val extraFlatBrightsList = ArrayList<BooleanArray>()
                val extraFlatCache = HashMap<String, Int>()

                val wallTexResolver: (String) -> Int = { rawName ->
                    val name = rawName.trim().uppercase()
                    if (name.isEmpty() || name == "-") {
                        DoomTextures.WALL_STARTAN
                    } else {
                        extraWallCache[name] ?: run {
                            val wallTex = decodeWallByName(name)
                            val id = if (wallTex != null) {
                                val compat = IntArray(ws * ws)
                                resampleInto(wallTex.pixels, wallTex.w, wallTex.h, compat, ws, ws)
                                val assigned = 100 + extraWallTexList.size
                                extraWallTexList.add(wallTex)
                                extraWallsCompat.add(compat)
                                loadedWalls++
                                assigned
                            } else {
                                DoomTextures.WALL_STARTAN
                            }
                            extraWallCache[name] = id
                            id
                        }
                    }
                }

                val wallTexDimsLookup: (Int) -> Pair<Int, Int> = { tileId ->
                    if (tileId >= 100) {
                        extraWallTexList.getOrNull(tileId - 100)?.let { it.w to it.h } ?: (128 to 128)
                    } else {
                        val t = DoomTextures.wallTexture(tileId)
                        t.w to t.h
                    }
                }

                val flatTexResolver: (String) -> Int = { rawName ->
                    val name = rawName.trim().uppercase()
                    when (name) {
                        "NUKAGE1", "NUKAGE2", "NUKAGE3" -> DoomTextures.FLAT_NUKAGE
                        "F_SKY1", "F_SKY" -> DoomTextures.CEIL_SKY
                        else -> extraFlatCache[name] ?: run {
                            val entry = flatLumps[name] ?: allLumps[name]
                            val id = if (entry != null && entry.size >= 4096) {
                                val data = readLump(raf, entry)
                                val out64 = IntArray(4096)
                                for (i in 0 until 4096) {
                                    out64[i] = palette[data[i].toInt() and 0xFF]
                                }
                                val assigned = 100 + extraFlatsList.size
                                extraFlatsList.add(out64)
                                extraFlatBrightsList.add(DoomTextures.computeBrightMask(out64))
                                loadedFlats++
                                assigned
                            } else {
                                DoomTextures.FLAT_FLOOR4_8
                            }
                            extraFlatCache[name] = id
                            id
                        }
                    }
                }

                var loadedSprites = 0
                fun loadSprite(vararg names: String): DoomSprites.SpriteBitmap? {
                    for (n in names) {
                        val entry = spriteLumps[n] ?: allLumps[n]
                            ?: spriteOrder.firstOrNull { it.name.startsWith(n) }
                        if (entry != null) {
                            val bmp = decodePicture(readLump(raf, entry), palette, trim = true)
                            if (bmp != null) {
                                loadedSprites++
                                return bmp
                            }
                        }
                    }
                    return null
                }

                loadSprite("TROOA1", "TROOA")?.let { DoomSprites.impIdle = it }
                loadSprite("TROOG1", "TROOE1", "TROOF1", "TROOG")?.let { DoomSprites.impAttack = it }
                loadSprite("TROOL0", "TROOK0", "TROOM0", "TROOL")?.let { DoomSprites.impDead = it }
                loadSprite("POSSA1", "POSSA")?.let { DoomSprites.zombieIdle = it }
                loadSprite("POSSF1", "POSSE1", "POSSF")?.let { DoomSprites.zombieAttack = it }
                loadSprite("POSSL0", "POSSK0", "POSSM0", "POSSL")?.let { DoomSprites.zombieDead = it }
                DoomSprites.demonIdle = loadSprite("SARGA1", "SARGA")
                DoomSprites.demonAttack = loadSprite("SARGG1", "SARGE1", "SARGF1", "SARGG")
                DoomSprites.demonDead = loadSprite("SARGN0", "SARGM0", "SARGL0", "SARGN")
                loadSprite("BOSSA1", "BOS2A1C1", "BOSSA", "BOS2A")?.let { DoomSprites.baronIdle = it }
                loadSprite("BOSSG1", "BOSSE1", "BOS2E1", "BOSSG", "BOS2E")?.let { DoomSprites.baronAttack = it }
                loadSprite("BOSSO0", "BOSSN0", "BOSSM0", "BOS2O0", "BOSSO")?.let { DoomSprites.baronDead = it }
                loadSprite("BAR1A0", "BAR1B0", "BAR1A")?.let { DoomSprites.barrel = it }

                loadSprite("BAL1A0", "BAL1B0", "BAL1A")?.let { DoomSprites.impFireball = it }
                loadSprite("BAL7A0", "BAL7B0", "BAL2A0", "BAL7A")?.let { DoomSprites.baronPlasma = it }
                loadSprite("PUFFA0", "PUFFB0", "PUFFA")?.let { DoomSprites.bulletPuff = it }
                loadSprite("BLUDA0", "BLUDB0", "BLUDCA0", "BLUDA")?.let { DoomSprites.bloodSplat = it }

                val explosionFrames = listOfNotNull(
                    loadSprite("BEXPA0", "BEXPA"),
                    loadSprite("BEXPB0", "BEXPB"),
                    loadSprite("BEXPC0", "BEXPC"),
                    loadSprite("BEXPD0", "BEXPD"),
                    loadSprite("BEXPE0", "BEXPE")
                )
                DoomSprites.barrelExplosion = explosionFrames

                loadSprite("MEDIA0", "STIMA0", "MEDIA")?.let { DoomSprites.medikit = it }
                loadSprite("CLIPA0", "AMMOA0", "CLIPA")?.let { DoomSprites.ammoClip = it }
                loadSprite("ARM1A0", "ARM1A")?.let { DoomSprites.greenArmor = it }
                loadSprite("ARM2A0", "ARM2B0", "ARM2A")?.let { DoomSprites.megaArmor = it }
                loadSprite("SOULA0", "SOULB0", "SOULA")?.let { DoomSprites.soulSphere = it }
                loadSprite("PSTRA0", "PINVA0", "PSTRA")?.let { DoomSprites.berserkPack = it }
                loadSprite("SHOTA0", "SGN2A0", "SHOTA")?.let { DoomSprites.shotgunPickup = it }
                loadSprite("MGUNA0", "MGUNA")?.let { DoomSprites.chaingunPickup = it }
                loadSprite("PLASA0", "BFUGA0", "PLASA")?.let { DoomSprites.plasmaPickup = it }
                loadSprite("PLSSA0", "PLSSB0", "PLSBA0", "PLSSA")?.let { DoomSprites.playerPlasma = it }
                DoomSprites.keyBlue = loadSprite("BKEYA0", "BKEYB0", "BKEYA")
                DoomSprites.keyYellow = loadSprite("YKEYA0", "YKEYB0", "YKEYA")
                DoomSprites.keyRed = loadSprite("RKEYA0", "RKEYB0", "RKEYA")

                loadSprite("PISGA0", "PISGA")?.let { DoomSprites.pistolIdle = it }
                loadSprite("PISGB0", "PISGC0", "PISGB")?.let { DoomSprites.pistolRecoil = it }
                loadSprite("PISFA0", "PISFA")?.let { DoomSprites.muzzleFlash = it }
                loadSprite("SHTGA0", "SHTGA")?.let { DoomSprites.shotgunIdle = it }
                loadSprite("SHTFA0", "SHTGB0", "SHTFA")?.let { DoomSprites.shotgunFire = it }
                loadSprite("SHTGC0", "SHTGD0", "SHTGC")?.let { DoomSprites.shotgunPump = it }
                loadSprite("CHGGA0", "CHGGA")?.let { DoomSprites.chaingunIdle = it }
                loadSprite("CHGFA0", "CHGGB0", "CHGFA")?.let { DoomSprites.chaingunFire = it }
                loadSprite("PLSGA0", "PLSGA")?.let { DoomSprites.plasmaIdle = it }
                loadSprite("PLSFA0", "PLSGB0", "PLSFA")?.let { DoomSprites.plasmaFire = it }

                allLumps["STBAR"]?.let { stEntry ->
                    decodePicture(readLump(raf, stEntry), palette, trim = false)?.let { st ->
                        DoomStatusBar.wadStbarPixels = st.pixels
                        DoomStatusBar.wadStbarW = st.w
                        DoomStatusBar.wadStbarH = st.h
                    }
                }
                allLumps["STFST01"]?.let { e ->
                    DoomStatusBar.wadFaceIdle = decodePicture(readLump(raf, e), palette, trim = true)
                }
                allLumps["STFKILL0"]?.let { e ->
                    DoomStatusBar.wadFaceShoot = decodePicture(readLump(raf, e), palette, trim = true)
                }
                allLumps["STFOUCH0"]?.let { e ->
                    DoomStatusBar.wadFaceHurt = decodePicture(readLump(raf, e), palette, trim = true)
                }
                allLumps["STFEVL0"]?.let { e ->
                    DoomStatusBar.wadFaceGrin = decodePicture(readLump(raf, e), palette, trim = true)
                }
                allLumps["STFGOD0"]?.let { e ->
                    DoomStatusBar.wadFaceGod = decodePicture(readLump(raf, e), palette, trim = true)
                }

                // Extract real Episode/MAP levels from WAD
                val dehackedTitles = allLumps["DEHACKED"]?.let {
                    FreedoomMapLoader.parseDehackedMapTitles(readLump(raf, it))
                } ?: emptyMap()
                val wadMissions = FreedoomMapLoader.extractMissions(
                    raf = raf,
                    orderedLumps = orderedLumps,
                    dehackedTitles = dehackedTitles,
                    wallTexResolver = wallTexResolver,
                    wallTexDimsLookup = wallTexDimsLookup,
                    flatTexResolver = flatTexResolver
                )

                DoomTextures.extraWallTextures = extraWallTexList
                DoomTextures.extraWalls = extraWallsCompat
                DoomTextures.extraFlats = extraFlatsList
                DoomTextures.extraFlatBrights = extraFlatBrightsList
                if (wadMissions.isNotEmpty()) {
                    DoomMissionCatalog.missions = wadMissions
                }
                DoomTextures.activePackName = packLabel
                DoomTextures.assetRevision++

                LoadResult(
                    success = loadedWalls > 0 || loadedFlats > 0 || loadedSprites > 0 || wadMissions.isNotEmpty(),
                    packLabel = packLabel,
                    loadedWalls = loadedWalls,
                    loadedFlats = loadedFlats,
                    loadedSprites = loadedSprites,
                    loadedLevels = wadMissions.size
                )
            }
        }.getOrElse { t ->
            LoadResult(false, packLabel, errorMessage = t.message ?: "Failed to parse WAD")
        }
    }

    private fun decodeLumpName(buf: ByteArray, offset: Int): String {
        val sb = StringBuilder(8)
        for (i in 0 until 8) {
            val ch = buf[offset + i].toInt() and 0xFF
            if (ch == 0) break
            sb.append(ch.toChar().uppercaseChar())
        }
        return sb.toString()
    }

    private fun readLump(raf: RandomAccessFile, entry: LumpEntry): ByteArray {
        val fileLen = raf.length()
        if (entry.size <= 0 || entry.size > 32 * 1024 * 1024 ||
            entry.filePos < 0L || entry.filePos + entry.size.toLong() > fileLen
        ) {
            return ByteArray(0)
        }
        val out = ByteArray(entry.size)
        raf.seek(entry.filePos)
        raf.readFully(out)
        return out
    }

    private fun parsePnames(bytes: ByteArray): List<String> {
        if (bytes.size < 4) return emptyList()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.getInt(0).coerceIn(0, (bytes.size - 4) / 8)
        val list = ArrayList<String>(count)
        for (i in 0 until count) {
            list.add(decodeLumpName(bytes, 4 + i * 8))
        }
        return list
    }

    private fun parseTextures(bytes: ByteArray, out: MutableMap<String, TexDef>) {
        if (bytes.size < 8) return
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val numTextures = buf.getInt(0).coerceIn(0, 4096)
        for (i in 0 until numTextures) {
            if (4 + i * 4 + 4 > bytes.size) break
            val ofs = buf.getInt(4 + i * 4)
            if (ofs < 0 || ofs + 22 > bytes.size) continue
            val name = decodeLumpName(bytes, ofs)
            val w = buf.getShort(ofs + 12).toInt() and 0xFFFF
            val h = buf.getShort(ofs + 14).toInt() and 0xFFFF
            val patchCount = buf.getShort(ofs + 20).toInt() and 0xFFFF
            val patches = ArrayList<TexPatch>(patchCount)
            var pOfs = ofs + 22
            for (p in 0 until patchCount) {
                if (pOfs + 10 > bytes.size) break
                val ox = buf.getShort(pOfs).toInt()
                val oy = buf.getShort(pOfs + 2).toInt()
                val pIdx = buf.getShort(pOfs + 4).toInt() and 0xFFFF
                patches.add(TexPatch(ox, oy, pIdx))
                pOfs += 10
            }
            if (w in 1..2048 && h in 1..1024 && name.isNotEmpty()) {
                out[name] = TexDef(name, w, h, patches)
            }
        }
    }

    private fun compositeTexture(
        raf: RandomAccessFile,
        def: TexDef,
        pnames: List<String>,
        patchLumps: Map<String, LumpEntry>,
        txLumps: Map<String, LumpEntry>,
        nonFlatLumps: Map<String, LumpEntry>,
        allLumps: Map<String, LumpEntry>,
        palette: IntArray
    ): IntArray? {
        val canvas = IntArray(def.width * def.height) { 0 }
        var paintedPixels = 0
        for (tp in def.patches) {
            val patchName = pnames.getOrNull(tp.patchIndex) ?: continue
            val entry = patchLumps[patchName] ?: txLumps[patchName] ?: nonFlatLumps[patchName] ?: allLumps[patchName] ?: continue
            val patchBmp = decodePicture(readLump(raf, entry), palette, trim = false) ?: continue
            // Respect DOOM patch originY while keeping patches that would sit wholly off-canvas visible
            val baseOy = if (tp.originY < 0 && tp.originY + patchBmp.h <= 0) 0 else tp.originY
            for (py in 0 until patchBmp.h) {
                val dy = baseOy + py
                if (dy !in 0 until def.height) continue
                for (px in 0 until patchBmp.w) {
                    val dx = tp.originX + px
                    if (dx !in 0 until def.width) continue
                    val col = patchBmp.pixels[py * patchBmp.w + px]
                    if (col != 0) {
                        canvas[dy * def.width + dx] = col
                        paintedPixels++
                    }
                }
            }
        }
        if (paintedPixels == 0) return null
        return fillTransparentGaps(canvas, def.width, def.height)
    }

    private fun fillTransparentGaps(canvas: IntArray, w: Int, h: Int): IntArray {
        val colHasPixel = BooleanArray(w)
        for (x in 0 until w) {
            var firstCol = 0
            for (y in 0 until h) {
                val c = canvas[y * w + x]
                if (c != 0) {
                    firstCol = c
                    break
                }
            }
            if (firstCol != 0) {
                colHasPixel[x] = true
                var lastCol = firstCol
                for (y in 0 until h) {
                    val idx = y * w + x
                    val c = canvas[idx]
                    if (c != 0) lastCol = c else canvas[idx] = lastCol
                }
            }
        }
        // Any completely empty columns copy from the nearest populated column instead of turning flat brown
        var lastGoodX = -1
        for (x in 0 until w) {
            if (colHasPixel[x]) {
                lastGoodX = x
            } else if (lastGoodX >= 0) {
                for (y in 0 until h) canvas[y * w + x] = canvas[y * w + lastGoodX]
                colHasPixel[x] = true
            }
        }
        var nextGoodX = -1
        for (x in w - 1 downTo 0) {
            if (colHasPixel[x]) {
                nextGoodX = x
            } else if (nextGoodX >= 0) {
                for (y in 0 until h) canvas[y * w + x] = canvas[y * w + nextGoodX]
            }
        }
        return canvas
    }

    private fun resampleInto(src: IntArray, srcW: Int, srcH: Int, dst: IntArray, dstW: Int, dstH: Int) {
        if (srcW <= 0 || srcH <= 0) return
        for (y in 0 until dstH) {
            val sy = ((y * srcH) / dstH).coerceIn(0, srcH - 1)
            for (x in 0 until dstW) {
                val sx = ((x * srcW) / dstW).coerceIn(0, srcW - 1)
                val col = src[sy * srcW + sx]
                dst[y * dstW + x] = if (col != 0) col else 0xFF22201E.toInt()
            }
        }
    }

    private fun decodePicture(
        data: ByteArray,
        palette: IntArray,
        trim: Boolean
    ): DoomSprites.SpriteBitmap? {
        if (data.size < 12) return null

        // Support modern GZDoom / PWAD PNG lumps automatically
        if (data[0] == 0x89.toByte() && data[1] == 0x50.toByte() &&
            data[2] == 0x4E.toByte() && data[3] == 0x47.toByte()
        ) {
            val bmp = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
            val bw = bmp.width.coerceIn(1, 2048)
            val bh = bmp.height.coerceIn(1, 1024)
            val raw = IntArray(bw * bh)
            bmp.getPixels(raw, 0, bw, 0, 0, bw, bh)
            bmp.recycle()
            for (i in raw.indices) {
                if (((raw[i] ushr 24) and 0xFF) < 128) raw[i] = 0
            }
            return finalizePicture(raw, bw, bh, trim)
        }

        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val w = buf.getShort(0).toInt() and 0xFFFF
        val h = buf.getShort(2).toInt() and 0xFFFF
        val headerBytes = 8 + w * 4
        if (w !in 1..2048 || h !in 1..1024 || headerBytes > data.size) return null

        // Sanity-check column offset table so non-picture lumps are rejected cleanly
        val firstOfs = buf.getInt(8)
        if (firstOfs < headerBytes || firstOfs >= data.size) return null

        val pixels = IntArray(w * h)
        var decodedPixels = 0
        for (x in 0 until w) {
            var pos = buf.getInt(8 + x * 4)
            if (pos < headerBytes || pos >= data.size) continue
            var lastTop = -1
            while (pos < data.size) {
                val topDelta = data[pos++].toInt() and 0xFF
                if (topDelta == 0xFF) break
                val yStart = if (h > 254 && topDelta <= lastTop) lastTop + topDelta else topDelta
                lastTop = yStart
                if (pos >= data.size) break
                val len = data[pos++].toInt() and 0xFF
                if (pos >= data.size) break
                pos++ // pre-pad byte
                for (i in 0 until len) {
                    if (pos >= data.size) break
                    val idx = data[pos++].toInt() and 0xFF
                    val py = yStart + i
                    if (py in 0 until h) {
                        pixels[py * w + x] = palette[idx]
                        decodedPixels++
                    }
                }
                if (pos < data.size) pos++ // post-pad byte
            }
        }

        if (decodedPixels == 0) return null
        return finalizePicture(pixels, w, h, trim)
    }

    private fun finalizePicture(
        pixels: IntArray,
        w: Int,
        h: Int,
        trim: Boolean
    ): DoomSprites.SpriteBitmap? {
        if (!trim) return DoomSprites.SpriteBitmap(w, h, pixels)

        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (pixels[y * w + x] != 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        val tw = max(1, maxX - minX + 1)
        val th = max(1, maxY - minY + 1)
        val trimmed = IntArray(tw * th)
        for (y in 0 until th) {
            System.arraycopy(pixels, (minY + y) * w + minX, trimmed, y * tw, tw)
        }
        return DoomSprites.SpriteBitmap(tw, th, trimmed)
    }
}
