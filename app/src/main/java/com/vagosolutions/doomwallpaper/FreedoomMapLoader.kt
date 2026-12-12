package com.vagosolutions.doomwallpaper

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.PriorityQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Parses classic DOOM map lumps (THINGS, LINEDEFS, SIDEDEFS, VERTEXES, SECTORS) from an IWAD/PWAD
 * and rasterizes real Freedoom/DOOM levels into walkable grids with per-wall WAD textures,
 * per-sector heights/flats/light levels, keycards, hostiles, barrels, pickups, and exits.
 */
object FreedoomMapLoader {

    private const val GRID_SIZE = 44

    data class WadLumpSlice(val name: String, val filePos: Long, val size: Int)

    private data class Vertex(val x: Double, val y: Double)
    private data class Sidedef(
        val upperTex: String,
        val lowerTex: String,
        val midTex: String,
        val sectorIdx: Int
    )
    private data class Linedef(
        val v1: Int,
        val v2: Int,
        val flags: Int,
        val special: Int,
        val rightSide: Int,
        val leftSide: Int
    )
    private data class Sector(
        val floorH: Int,
        val ceilH: Int,
        val floorPic: String,
        val ceilPic: String,
        val light: Int
    )
    private data class Thing(
        val x: Double,
        val y: Double,
        val angleDeg: Int,
        val type: Int
    )

    private val doorSpecials = setOf(
        1, 26, 27, 28, 31, 32, 33, 34, 46, 61, 63, 75, 76, 86, 90, 99, 103,
        105, 106, 107, 108, 109, 110, 111, 112, 113, 114, 115, 116, 117, 118,
        133, 134, 135, 136, 137
    )

    private val exitSpecials = setOf(11, 51, 52, 124, 197, 198)

    const val FACE_WEST = 0
    const val FACE_EAST = 1
    const val FACE_NORTH = 2
    const val FACE_SOUTH = 3

    fun extractMissions(
        raf: RandomAccessFile,
        orderedLumps: List<WadLumpSlice>,
        dehackedTitles: Map<String, String>,
        wallTexResolver: (String) -> Int,
        wallTexDimsLookup: (Int) -> Pair<Int, Int> = { 128 to 128 },
        flatTexResolver: (String) -> Int
    ): List<DoomMission> {
        val episodeRegex = Regex("^E([1-9])M([1-9])$")
        val mapRegex = Regex("^MAP(\\d\\d)$")

        val episodeMarkers = ArrayList<Pair<String, Int>>()
        val mapMarkers = ArrayList<Pair<String, Int>>()
        val seenCodes = HashSet<String>()

        for (i in orderedLumps.indices) {
            val name = orderedLumps[i].name
            if (name in seenCodes) continue
            if (episodeRegex.matches(name)) {
                seenCodes.add(name)
                episodeMarkers.add(name to i)
            } else if (mapRegex.matches(name)) {
                seenCodes.add(name)
                mapMarkers.add(name to i)
            }
        }

        val orderedTargets = if (episodeMarkers.isNotEmpty()) {
            episodeMarkers.sortedWith(compareBy({ it.first[1] }, { it.first[3] }))
        } else {
            mapMarkers.sortedBy { it.first.removePrefix("MAP").toIntOrNull() ?: 99 }
        }

        val out = ArrayList<DoomMission>(orderedTargets.size)
        for ((code, idx) in orderedTargets) {
            val mission = parseSingleMap(
                raf = raf,
                orderedLumps = orderedLumps,
                markerIndex = idx,
                code = code,
                title = dehackedTitles[code] ?: defaultTitleFor(code),
                wallTexResolver = wallTexResolver,
                wallTexDimsLookup = wallTexDimsLookup,
                flatTexResolver = flatTexResolver
            )
            if (mission != null) out.add(mission)
        }
        return out
    }

    fun parseDehackedMapTitles(bytes: ByteArray): Map<String, String> {
        val text = String(bytes, Charsets.ISO_8859_1)
        val out = HashMap<String, String>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) continue
            val key = line.substring(0, eqIdx).trim()
            val value = line.substring(eqIdx + 1).trim()
            when {
                key.startsWith("HUSTR_E") && key.length >= 10 -> {
                    val code = key.removePrefix("HUSTR_")
                    val clean = value.substringAfter(": ", value).trim()
                    if (clean.isNotEmpty()) out[code] = clean
                }
                key.startsWith("HUSTR_") && key.removePrefix("HUSTR_").toIntOrNull() != null -> {
                    val num = key.removePrefix("HUSTR_").toInt()
                    val code = String.format("MAP%02d", num)
                    val clean = value.substringAfter(": ", value).trim()
                    if (clean.isNotEmpty()) out[code] = clean
                }
            }
        }
        return out
    }

    private fun parseSingleMap(
        raf: RandomAccessFile,
        orderedLumps: List<WadLumpSlice>,
        markerIndex: Int,
        code: String,
        title: String,
        wallTexResolver: (String) -> Int,
        wallTexDimsLookup: (Int) -> Pair<Int, Int>,
        flatTexResolver: (String) -> Int
    ): DoomMission? {
        val windowEnd = min(orderedLumps.size, markerIndex + 12)
        val mapLumps = HashMap<String, WadLumpSlice>()
        for (i in (markerIndex + 1) until windowEnd) {
            val lump = orderedLumps[i]
            if (i > markerIndex + 1 && (lump.name.matches(Regex("E\\dM\\d")) || lump.name.matches(Regex("MAP\\d\\d")))) {
                break
            }
            mapLumps[lump.name] = lump
        }

        val thingsLump = mapLumps["THINGS"] ?: return null
        val linedefsLump = mapLumps["LINEDEFS"] ?: return null
        val sidedefsLump = mapLumps["SIDEDEFS"] ?: return null
        val vertexesLump = mapLumps["VERTEXES"] ?: return null
        val sectorsLump = mapLumps["SECTORS"] ?: return null

        val things = parseThings(readSlice(raf, thingsLump))
        val vertices = parseVertices(readSlice(raf, vertexesLump))
        val sidedefs = parseSidedefs(readSlice(raf, sidedefsLump))
        val linedefs = parseLinedefs(readSlice(raf, linedefsLump))
        val sectors = parseSectors(readSlice(raf, sectorsLump))

        if (vertices.isEmpty() || linedefs.isEmpty() || sectors.isEmpty() || things.isEmpty()) return null

        // Bounding box of active vertices referenced by linedefs
        var minX = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        for (ld in linedefs) {
            val a = vertices.getOrNull(ld.v1) ?: continue
            val b = vertices.getOrNull(ld.v2) ?: continue
            minX = min(minX, min(a.x, b.x))
            maxX = max(maxX, max(a.x, b.x))
            minY = min(minY, min(a.y, b.y))
            maxY = max(maxY, max(a.y, b.y))
        }
        if (minX >= maxX || minY >= maxY) return null

        val span = max(maxX - minX, maxY - minY).coerceAtLeast(256.0)
        val innerSpan = (GRID_SIZE - 2).toDouble()
        val offsetX = (span - (maxX - minX)) * 0.5
        val offsetY = (span - (maxY - minY)) * 0.5

        fun worldToGridX(wx: Double): Double = 1.0 + ((wx - minX + offsetX) / span) * innerSpan
        fun worldToGridY(wy: Double): Double = 1.0 + ((maxY - wy + offsetY) / span) * innerSpan
        fun gridToWorldX(gx: Double): Double = minX - offsetX + ((gx - 1.0) / innerSpan) * span
        fun gridToWorldY(gy: Double): Double = maxY + offsetY - ((gy - 1.0) / innerSpan) * span

        val mapGrid = Array(GRID_SIZE) { IntArray(GRID_SIZE) { 1 } }
        val wallTexGrid = Array(GRID_SIZE) { IntArray(GRID_SIZE) { DoomTextures.WALL_STARTAN } }
        val wallTexScore = Array(GRID_SIZE) { DoubleArray(GRID_SIZE) { -1.0 } }
        val wallFaceTexMap = IntArray(GRID_SIZE * GRID_SIZE * 4) { -1 }
        val wallFaceScore = DoubleArray(GRID_SIZE * GRID_SIZE * 4) { -1.0 }
        val upperTexGrid = Array(GRID_SIZE) { IntArray(GRID_SIZE) { DoomTextures.WALL_STARTAN } }
        val lowerTexGrid = Array(GRID_SIZE) { IntArray(GRID_SIZE) { DoomTextures.WALL_STONE } }
        val wallTexStamped = Array(GRID_SIZE) { BooleanArray(GRID_SIZE) }
        val upperTexStamped = Array(GRID_SIZE) { BooleanArray(GRID_SIZE) }
        val lowerTexStamped = Array(GRID_SIZE) { BooleanArray(GRID_SIZE) }
        val solidWallLocked = Array(GRID_SIZE) { BooleanArray(GRID_SIZE) }
        val sectorGridIdx = Array(GRID_SIZE) { IntArray(GRID_SIZE) { -1 } }

        // 1. Determine sector at each cell center by casting horizontal ray to +infinity
        for (r in 1 until GRID_SIZE - 1) {
            val wy = gridToWorldY(r + 0.5)
            for (c in 1 until GRID_SIZE - 1) {
                val wx = gridToWorldX(c + 0.5)
                val secIdx = findSectorAt(wx, wy, linedefs, vertices, sidedefs)
                sectorGridIdx[r][c] = secIdx
                if (secIdx in sectors.indices) {
                    mapGrid[r][c] = 0
                }
            }
        }

        fun validTex(name: String?): String? = name?.trim()?.takeIf { it.isNotEmpty() && it != "-" }

        fun textureSuitability(texId: Int): Double {
            val (tw, th) = wallTexDimsLookup(texId)
            return when {
                tw >= 64 && th >= 96 -> 1.0
                tw >= 32 && th >= 64 -> 0.72
                tw >= 32 -> 0.35
                else -> 0.14 // Narrow trims like DOORTRAK (8x128) or LITE3 (16x128) shouldn't dominate room walls
            }
        }

        fun stampWallCell(r: Int, c: Int, texId: Int, score: Double, face: Int = -1) {
            if (r !in 0 until GRID_SIZE || c !in 0 until GRID_SIZE) return
            if (score > wallTexScore[r][c]) {
                wallTexScore[r][c] = score
                wallTexGrid[r][c] = texId
                wallTexStamped[r][c] = true
            }
            if (face in 0..3) {
                val fIdx = (r * GRID_SIZE + c) * 4 + face
                if (score > wallFaceScore[fIdx]) {
                    wallFaceScore[fIdx] = score
                    wallFaceTexMap[fIdx] = texId
                }
            }
        }

        fun dominantFaceForNormal(nxG: Double, nyG: Double): Int {
            return if (abs(nxG) >= abs(nyG)) {
                if (nxG >= 0.0) FACE_EAST else FACE_WEST
            } else {
                if (nyG >= 0.0) FACE_SOUTH else FACE_NORTH
            }
        }

        fun oppositeFace(face: Int): Int = when (face) {
            FACE_WEST -> FACE_EAST
            FACE_EAST -> FACE_WEST
            FACE_NORTH -> FACE_SOUTH
            else -> FACE_NORTH
        }

        // 2. Rasterize solid 1-sided walls, impassable cliffs, and doors along linedefs
        for (ld in linedefs) {
            val v1 = vertices.getOrNull(ld.v1) ?: continue
            val v2 = vertices.getOrNull(ld.v2) ?: continue
            val sdR = sidedefs.getOrNull(ld.rightSide)
            val sdL = if (ld.leftSide >= 0) sidedefs.getOrNull(ld.leftSide) else null

            val isExitLine = ld.special in exitSpecials
            val isDoorLine = ld.special in doorSpecials
            val isOneSided = sdL == null || sdR == null

            var isClosedDoor = isDoorLine
            var isImpassableStep = false
            if (!isOneSided && sdR != null && sdL != null) {
                val secR = sectors.getOrNull(sdR.sectorIdx)
                val secL = sectors.getOrNull(sdL.sectorIdx)
                if (secR != null && secL != null) {
                    val gap = min(secR.ceilH, secL.ceilH) - max(secR.floorH, secL.floorH)
                    if (gap <= 12 && (ld.special != 0 || validTex(sdR.upperTex) != null || validTex(sdL.upperTex) != null)) {
                        isClosedDoor = true
                    } else if (abs(secR.floorH - secL.floorH) > 40 || gap < 44) {
                        isImpassableStep = true
                    }
                }
            }

            val gx1 = worldToGridX(v1.x)
            val gy1 = worldToGridY(v1.y)
            val gx2 = worldToGridX(v2.x)
            val gy2 = worldToGridY(v2.y)
            val worldLen = sqrt((v2.x - v1.x) * (v2.x - v1.x) + (v2.y - v1.y) * (v2.y - v1.y)).coerceAtLeast(8.0)

            // Front (rightSide) normal in DOOM world is (dyW, -dxW); grid Y is inverted so nyG = dxW
            val dxW = v2.x - v1.x
            val dyW = v2.y - v1.y
            val frontFace = dominantFaceForNormal(dyW, dxW)
            val backFace = oppositeFace(frontFace)
            val backStepC = when (frontFace) {
                FACE_EAST -> -1
                FACE_WEST -> 1
                else -> 0
            }
            val backStepR = when (frontFace) {
                FACE_SOUTH -> -1
                FACE_NORTH -> 1
                else -> 0
            }

            val rightTexName = when {
                isClosedDoor -> validTex(sdR?.upperTex) ?: validTex(sdR?.midTex) ?: validTex(sdL?.upperTex) ?: validTex(sdL?.midTex)
                isImpassableStep -> validTex(sdR?.lowerTex) ?: validTex(sdR?.upperTex) ?: validTex(sdR?.midTex) ?: validTex(sdL?.lowerTex) ?: validTex(sdL?.upperTex)
                else -> validTex(sdR?.midTex) ?: validTex(sdR?.upperTex) ?: validTex(sdR?.lowerTex) ?: validTex(sdL?.midTex)
            }
            val leftTexName = when {
                isClosedDoor -> validTex(sdL?.upperTex) ?: validTex(sdL?.midTex) ?: rightTexName
                isImpassableStep -> validTex(sdL?.lowerTex) ?: validTex(sdL?.upperTex) ?: validTex(sdL?.midTex) ?: rightTexName
                else -> validTex(sdL?.midTex) ?: validTex(sdL?.upperTex) ?: validTex(sdL?.lowerTex) ?: rightTexName
            }

            val resolvedFrontTex = when {
                isExitLine -> DoomTextures.WALL_EXIT
                isClosedDoor -> rightTexName?.let(wallTexResolver) ?: DoomTextures.WALL_DOOR
                else -> wallTexResolver(rightTexName ?: "STARTAN2")
            }
            val resolvedBackTex = when {
                isExitLine -> DoomTextures.WALL_EXIT
                isClosedDoor -> leftTexName?.let(wallTexResolver) ?: resolvedFrontTex
                else -> leftTexName?.let(wallTexResolver) ?: resolvedFrontTex
            }

            val frontScore = if (isExitLine) {
                100_000.0
            } else if (isClosedDoor) {
                50_000.0 + worldLen
            } else {
                val baseWeight = if (isOneSided) 2.2 else 1.15
                worldLen * baseWeight * textureSuitability(resolvedFrontTex)
            }
            val backScore = if (isExitLine) {
                100_000.0
            } else if (isClosedDoor) {
                50_000.0 + worldLen
            } else {
                worldLen * 1.15 * textureSuitability(resolvedBackTex)
            }

            val upperName = validTex(sdR?.upperTex) ?: validTex(sdL?.upperTex)
            val lowerName = validTex(sdR?.lowerTex) ?: validTex(sdL?.lowerTex)
            val resolvedUpper = upperName?.let(wallTexResolver) ?: resolvedFrontTex
            val resolvedLower = lowerName?.let(wallTexResolver) ?: resolvedFrontTex

            if (isClosedDoor) {
                rasterizeLine(gx1, gy1, gx2, gy2) { c, r ->
                    if (r in 1 until GRID_SIZE - 1 && c in 1 until GRID_SIZE - 1) {
                        mapGrid[r][c] = 4
                        stampWallCell(r, c, resolvedFrontTex, frontScore, frontFace)
                        stampWallCell(r, c, resolvedBackTex, backScore, backFace)
                        upperTexGrid[r][c] = resolvedUpper
                        upperTexStamped[r][c] = true
                        lowerTexGrid[r][c] = resolvedLower
                        lowerTexStamped[r][c] = true
                    }
                }
            } else if (isOneSided || isImpassableStep) {
                rasterizeLine(gx1, gy1, gx2, gy2) { c, r ->
                    if (r in 0 until GRID_SIZE && c in 0 until GRID_SIZE) {
                        if (mapGrid[r][c] != 4) {
                            mapGrid[r][c] = 1
                            if (isOneSided) solidWallLocked[r][c] = true
                            stampWallCell(r, c, resolvedFrontTex, frontScore, frontFace)
                            if (!isOneSided) {
                                stampWallCell(r, c, resolvedBackTex, backScore, backFace)
                            } else {
                                // Also stamp the adjacent exterior void cell behind a 1-sided wall
                                val vr = r + backStepR
                                val vc = c + backStepC
                                if (vr in 0 until GRID_SIZE && vc in 0 until GRID_SIZE && sectorGridIdx[vr][vc] < 0) {
                                    stampWallCell(vr, vc, resolvedFrontTex, frontScore * 0.92, frontFace)
                                }
                            }
                            if (upperName != null || !upperTexStamped[r][c]) {
                                upperTexGrid[r][c] = resolvedUpper
                                upperTexStamped[r][c] = true
                            }
                            if (lowerName != null || !lowerTexStamped[r][c]) {
                                lowerTexGrid[r][c] = resolvedLower
                                lowerTexStamped[r][c] = true
                            }
                        }
                    }
                }
            } else {
                // Passable 2-sided portal (walkway / wide door opening): never erase locked 1-sided outer walls
                rasterizeLine(gx1, gy1, gx2, gy2) { c, r ->
                    if (r in 1 until GRID_SIZE - 1 && c in 1 until GRID_SIZE - 1 && sectorGridIdx[r][c] >= 0) {
                        if (mapGrid[r][c] != 4 && !solidWallLocked[r][c]) {
                            mapGrid[r][c] = 0
                        }
                        if (upperName != null) {
                            upperTexGrid[r][c] = resolvedUpper
                            upperTexStamped[r][c] = true
                            // Also stamp adjacent cell across portal so lookups from either side match
                            val nr = r + backStepR
                            val nc = c + backStepC
                            if (nr in 1 until GRID_SIZE - 1 && nc in 1 until GRID_SIZE - 1 && !upperTexStamped[nr][nc]) {
                                upperTexGrid[nr][nc] = resolvedUpper
                                upperTexStamped[nr][nc] = true
                            }
                        }
                        if (lowerName != null) {
                            lowerTexGrid[r][c] = resolvedLower
                            lowerTexStamped[r][c] = true
                            val nr = r + backStepR
                            val nc = c + backStepC
                            if (nr in 1 until GRID_SIZE - 1 && nc in 1 until GRID_SIZE - 1 && !lowerTexStamped[nr][nc]) {
                                lowerTexGrid[nr][nc] = resolvedLower
                                lowerTexStamped[nr][nc] = true
                            }
                        }
                    }
                }
            }
        }

        // 2b. Propagate real WAD linedef textures to any unstamped solid border/void cells & faces
        propagateStampedTextures(wallTexGrid, wallTexStamped)
        propagateFaceTextures(wallFaceTexMap, wallTexGrid)
        propagateStampedTextures(upperTexGrid, upperTexStamped, fallbackGrid = wallTexGrid)
        propagateStampedTextures(lowerTexGrid, lowerTexStamped, fallbackGrid = wallTexGrid)

        // 3. Player spawn (Thing 1)
        val spawnThing = things.firstOrNull { it.type == 1 } ?: return null
        val spawnC = floor(worldToGridX(spawnThing.x)).toInt().coerceIn(1, GRID_SIZE - 2)
        val spawnR = floor(worldToGridY(spawnThing.y)).toInt().coerceIn(1, GRID_SIZE - 2)
        mapGrid[spawnR][spawnC] = 0
        if (sectorGridIdx[spawnR][spawnC] < 0) {
            sectorGridIdx[spawnR][spawnC] = findNearestValidSector(spawnR, spawnC, sectorGridIdx)
        }
        val spawnSectorIdx = sectorGridIdx[spawnR][spawnC].coerceIn(0, sectors.lastIndex)
        val baseFloorUnits = sectors[spawnSectorIdx].floorH
        val spawnAngleRad = -Math.toRadians(spawnThing.angleDeg.toDouble())

        // Guarantee spawn cell has at least one walkable neighbor
        if (countOpenNeighbors4(mapGrid, spawnR, spawnC) == 0) {
            for ((dr, dc) in listOf(0 to 1, 1 to 0, 0 to -1, -1 to 0)) {
                val nr = (spawnR + dr).coerceIn(1, GRID_SIZE - 2)
                val nc = (spawnC + dc).coerceIn(1, GRID_SIZE - 2)
                if (sectorGridIdx[nr][nc] >= 0) {
                    mapGrid[nr][nc] = 0
                    break
                }
            }
        }

        // 4. Exit coordinate (prefer exit linedef midpoint, fallback to furthest open cell)
        val exitLine = linedefs.firstOrNull { it.special in exitSpecials }
        var exitR = spawnR
        var exitC = spawnC
        if (exitLine != null) {
            val a = vertices.getOrNull(exitLine.v1)
            val b = vertices.getOrNull(exitLine.v2)
            if (a != null && b != null) {
                val mx = (a.x + b.x) * 0.5
                val my = (a.y + b.y) * 0.5
                exitC = floor(worldToGridX(mx)).toInt().coerceIn(1, GRID_SIZE - 2)
                exitR = floor(worldToGridY(my)).toInt().coerceIn(1, GRID_SIZE - 2)
                // Step onto adjacent walkable cell if midpoint is on an outer wall
                if (mapGrid[exitR][exitC] != 0) {
                    val adj = findNearestCell(exitR, exitC, mapGrid) { r, c -> mapGrid[r][c] == 0 }
                    if (adj != null) {
                        exitR = adj.first
                        exitC = adj.second
                    }
                }
            }
        } else {
            var bestD2 = -1
            for (r in 1 until GRID_SIZE - 1) {
                for (c in 1 until GRID_SIZE - 1) {
                    if (mapGrid[r][c] == 0) {
                        val d2 = (r - spawnR) * (r - spawnR) + (c - spawnC) * (c - spawnC)
                        if (d2 > bestD2) {
                            bestD2 = d2
                            exitR = r
                            exitC = c
                        }
                    }
                }
            }
        }
        mapGrid[exitR][exitC] = 0

        // 5. Keycards & Reachability Carve
        val rawKeycards = ArrayList<KeycardSpec>()
        val rawEnemies = ArrayList<EnemySpec>()
        val rawPickups = ArrayList<PickupSpec>()
        val rawBarrels = ArrayList<GridPoint>()
        val occupiedCells = HashSet<Int>()

        for (t in things) {
            val tc = floor(worldToGridX(t.x)).toInt().coerceIn(1, GRID_SIZE - 2)
            val tr = floor(worldToGridY(t.y)).toInt().coerceIn(1, GRID_SIZE - 2)
            val key = tr * GRID_SIZE + tc
            val gx = tc + 0.5
            val gy = tr + 0.5

            when (t.type) {
                5, 40 -> {
                    mapGrid[tr][tc] = 0
                    rawKeycards.add(KeycardSpec(gx, gy, 0xFF3399FF.toInt(), "BLUE KEY"))
                }
                6, 39 -> {
                    mapGrid[tr][tc] = 0
                    rawKeycards.add(KeycardSpec(gx, gy, 0xFFFFD426.toInt(), "YELLOW KEY"))
                }
                13, 38 -> {
                    mapGrid[tr][tc] = 0
                    rawKeycards.add(KeycardSpec(gx, gy, 0xFFFF3A3A.toInt(), "RED KEY"))
                }
                3004, 9, 65, 84 -> if (occupiedCells.add(key)) {
                    val hp = when (t.type) {
                        65 -> 72
                        9 -> 58
                        else -> 48
                    }
                    rawEnemies.add(EnemySpec(gx, gy, hp = hp, speed = 0.032, kind = EnemyKind.ZOMBIE))
                }
                3001, 3006 -> if (occupiedCells.add(key)) {
                    rawEnemies.add(EnemySpec(gx, gy, hp = 68, speed = 0.036, kind = EnemyKind.IMP))
                }
                3002, 58 -> if (occupiedCells.add(key)) {
                    rawEnemies.add(EnemySpec(gx, gy, hp = 95, speed = 0.044, kind = EnemyKind.DEMON))
                }
                3003, 69, 3005, 64, 66, 67, 68, 71, 16, 7 -> if (occupiedCells.add(key)) {
                    val boss = t.type == 3003 || t.type == 16 || t.type == 7 || t.type == 64
                    val hp = when (t.type) {
                        16, 7 -> 260
                        3003, 64 -> 185
                        67, 68 -> 135
                        else -> 115
                    }
                    rawEnemies.add(
                        EnemySpec(
                            gx,
                            gy,
                            hp = hp,
                            speed = if (t.type == 66 || t.type == 64) 0.040 else 0.034,
                            isBoss = boss,
                            kind = EnemyKind.BARON
                        )
                    )
                }
                2011, 2012, 2014 -> rawPickups.add(PickupSpec(gx, gy, PickupKind.MEDIKIT))
                2007, 2008, 2048, 2049, 2047, 17 -> rawPickups.add(PickupSpec(gx, gy, PickupKind.AMMO_CLIP))
                2018 -> rawPickups.add(PickupSpec(gx, gy, PickupKind.GREEN_ARMOR))
                2019 -> rawPickups.add(PickupSpec(gx, gy, PickupKind.MEGA_ARMOR))
                2013, 83 -> rawPickups.add(PickupSpec(gx, gy, PickupKind.SOUL_SPHERE))
                2023, 2022 -> rawPickups.add(PickupSpec(gx, gy, PickupKind.BERSERK_PACK))
                2001, 82 -> rawPickups.add(PickupSpec(gx, gy, PickupKind.SHOTGUN))
                2002 -> rawPickups.add(PickupSpec(gx, gy, PickupKind.CHAINGUN))
                2004, 2006 -> rawPickups.add(PickupSpec(gx, gy, PickupKind.PLASMA_RIFLE))
                2035 -> rawBarrels.add(GridPoint(gx, gy))
            }
        }

        // Ensure all keycards and the exit are reachable from spawn by carving minimal doorways if separated
        for (k in rawKeycards) {
            ensureReachable(mapGrid, wallTexGrid, wallFaceTexMap, spawnR, spawnC, floor(k.y).toInt(), floor(k.x).toInt())
        }
        ensureReachable(mapGrid, wallTexGrid, wallFaceTexMap, spawnR, spawnC, exitR, exitC)

        // Stamp EXIT texture on walls next to exit
        for (dr in -1..1) {
            for (dc in -1..1) {
                val nr = (exitR + dr).coerceIn(0, GRID_SIZE - 1)
                val nc = (exitC + dc).coerceIn(0, GRID_SIZE - 1)
                if (mapGrid[nr][nc] == 1) {
                    wallTexGrid[nr][nc] = DoomTextures.WALL_EXIT
                    val base = (nr * GRID_SIZE + nc) * 4
                    for (f in 0..3) wallFaceTexMap[base + f] = DoomTextures.WALL_EXIT
                }
            }
        }

        val reachable = computeReachableSet(mapGrid, spawnR, spawnC)
        val filteredEnemies = rawEnemies.filter { e ->
            val r = floor(e.y).toInt()
            val c = floor(e.x).toInt()
            mapGrid[r][c] == 0 && (r * GRID_SIZE + c) in reachable
        }.take(26)
        val filteredPickups = rawPickups.filter { p ->
            val r = floor(p.y).toInt()
            val c = floor(p.x).toInt()
            mapGrid[r][c] == 0 && (r * GRID_SIZE + c) in reachable
        }.sortedByDescending { p ->
            when (p.kind) {
                PickupKind.SHOTGUN, PickupKind.CHAINGUN, PickupKind.PLASMA_RIFLE -> 3
                PickupKind.SOUL_SPHERE, PickupKind.MEGA_ARMOR, PickupKind.BERSERK_PACK -> 2
                else -> 1
            }
        }.take(36)
        val filteredBarrels = rawBarrels.filter { b ->
            val r = floor(b.y).toInt()
            val c = floor(b.x).toInt()
            mapGrid[r][c] == 0 && (r * GRID_SIZE + c) in reachable &&
                (r != spawnR || c != spawnC) && (r != exitR || c != exitC)
        }.take(16)

        // 6. Build SectorGrid from actual WAD sector heights, flats, and light levels
        val floorHArr = Array(GRID_SIZE) { DoubleArray(GRID_SIZE) { 0.0 } }
        val ceilHArr = Array(GRID_SIZE) { DoubleArray(GRID_SIZE) { 1.0 } }
        val floorTexArr = Array(GRID_SIZE) { IntArray(GRID_SIZE) { DoomTextures.FLAT_FLOOR4_8 } }
        val ceilTexArr = Array(GRID_SIZE) { IntArray(GRID_SIZE) { DoomTextures.CEIL_TECH } }
        val lightArr = Array(GRID_SIZE) { FloatArray(GRID_SIZE) { 0.85f } }

        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                var sIdx = sectorGridIdx[r][c]
                if (sIdx !in sectors.indices) {
                    sIdx = findNearestValidSector(r, c, sectorGridIdx).coerceIn(0, sectors.lastIndex)
                }
                val sec = sectors[sIdx]
                val fh = ((sec.floorH - baseFloorUnits) / 128.0).coerceIn(-0.45, 0.55)
                val ch = (fh + ((sec.ceilH - sec.floorH).coerceAtLeast(72) / 128.0)).coerceIn(fh + 0.65, 2.2)
                floorHArr[r][c] = fh
                ceilHArr[r][c] = if (mapGrid[r][c] == 4) min(ch, fh + 0.90) else ch
                floorTexArr[r][c] = flatTexResolver(sec.floorPic)
                ceilTexArr[r][c] = if (sec.ceilPic == "F_SKY1" || sec.ceilPic == "F_SKY") {
                    DoomTextures.CEIL_SKY
                } else {
                    flatTexResolver(sec.ceilPic)
                }
                lightArr[r][c] = (sec.light / 255f).coerceIn(0.32f, 1.0f)
            }
        }

        val reqKills = if (filteredEnemies.isEmpty()) 0 else max(1, (filteredEnemies.size * 0.55).roundToInt())

        return DoomMission(
            code = code,
            title = title,
            map = mapGrid,
            spawn = GridPoint(spawnC + 0.5, spawnR + 0.5),
            spawnAngle = spawnAngleRad,
            exit = GridPoint(exitC + 0.5, exitR + 0.5),
            keycards = rawKeycards,
            enemies = filteredEnemies,
            pickups = filteredPickups,
            requiredKills = reqKills,
            wallTexMap = wallTexGrid,
            wallFaceTexMap = wallFaceTexMap,
            upperTexMap = upperTexGrid,
            lowerTexMap = lowerTexGrid,
            precomputedSectors = SectorGrid(floorHArr, ceilHArr, floorTexArr, ceilTexArr, lightArr),
            barrels = filteredBarrels
        )
    }

    private fun findSectorAt(
        wx: Double,
        wy: Double,
        linedefs: List<Linedef>,
        vertices: List<Vertex>,
        sidedefs: List<Sidedef>
    ): Int {
        var bestT = Double.MAX_VALUE
        var bestLine: Linedef? = null
        var bestV1: Vertex? = null
        var bestV2: Vertex? = null

        for (ld in linedefs) {
            val v1 = vertices.getOrNull(ld.v1) ?: continue
            val v2 = vertices.getOrNull(ld.v2) ?: continue
            val minLy = min(v1.y, v2.y)
            val maxLy = max(v1.y, v2.y)
            if (wy <= minLy || wy > maxLy) continue
            val dy = v2.y - v1.y
            if (abs(dy) < 1e-9) continue
            val t = v1.x + ((wy - v1.y) * (v2.x - v1.x)) / dy
            val dx = t - wx
            if (dx > 0.0 && dx < bestT) {
                bestT = dx
                bestLine = ld
                bestV1 = v1
                bestV2 = v2
            }
        }

        val ld = bestLine ?: return -1
        val v1 = bestV1 ?: return -1
        val v2 = bestV2 ?: return -1
        // Cross product (v2 - v1) x (p - v1): < 0 means right side (front), > 0 means left side (back)
        val cross = (v2.x - v1.x) * (wy - v1.y) - (v2.y - v1.y) * (wx - v1.x)
        val sideIdx = if (cross <= 0.0) ld.rightSide else ld.leftSide
        if (sideIdx < 0) return -1
        return sidedefs.getOrNull(sideIdx)?.sectorIdx ?: -1
    }

    private fun rasterizeLine(x0: Double, y0: Double, x1: Double, y1: Double, plot: (Int, Int) -> Unit) {
        val dist = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
        val steps = (dist * 3.0).toInt().coerceAtLeast(1)
        var lastC = -999
        var lastR = -999
        for (i in 0..steps) {
            val t = i.toDouble() / steps
            val c = floor(x0 + (x1 - x0) * t).toInt()
            val r = floor(y0 + (y1 - y0) * t).toInt()
            if (c != lastC || r != lastR) {
                plot(c, r)
                lastC = c
                lastR = r
            }
        }
    }

    private fun propagateStampedTextures(
        texGrid: Array<IntArray>,
        stamped: Array<BooleanArray>,
        fallbackGrid: Array<IntArray>? = null
    ) {
        val queue = ArrayDeque<Int>(GRID_SIZE * GRID_SIZE)
        val visited = BooleanArray(GRID_SIZE * GRID_SIZE)
        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                if (stamped[r][c]) {
                    val idx = r * GRID_SIZE + c
                    visited[idx] = true
                    queue.add(idx)
                }
            }
        }
        if (queue.isEmpty()) {
            if (fallbackGrid != null) {
                for (r in 0 until GRID_SIZE) {
                    for (c in 0 until GRID_SIZE) {
                        texGrid[r][c] = fallbackGrid[r][c]
                    }
                }
            }
            return
        }
        val dirs = intArrayOf(1, 0, -1, 0, 0, 1, 0, -1)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val cr = cur / GRID_SIZE
            val cc = cur % GRID_SIZE
            val srcTex = texGrid[cr][cc]
            for (d in 0 until 4) {
                val nr = cr + dirs[d * 2 + 1]
                val nc = cc + dirs[d * 2]
                if (nr !in 0 until GRID_SIZE || nc !in 0 until GRID_SIZE) continue
                val nIdx = nr * GRID_SIZE + nc
                if (!visited[nIdx]) {
                    visited[nIdx] = true
                    texGrid[nr][nc] = srcTex
                    queue.add(nIdx)
                }
            }
        }
    }

    private fun propagateFaceTextures(faceMap: IntArray, cellFallback: Array<IntArray>) {
        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                val base = (r * GRID_SIZE + c) * 4
                val fallback = cellFallback[r][c]
                for (f in 0..3) {
                    if (faceMap[base + f] < 0) {
                        faceMap[base + f] = fallback
                    }
                }
            }
        }
    }

    private fun ensureReachable(
        mapGrid: Array<IntArray>,
        wallTexGrid: Array<IntArray>,
        wallFaceTexMap: IntArray,
        sr: Int,
        sc: Int,
        tr: Int,
        tc: Int
    ) {
        val start = sr * GRID_SIZE + sc
        val target = tr * GRID_SIZE + tc
        if (target in computeReachableSet(mapGrid, sr, sc)) return

        val total = GRID_SIZE * GRID_SIZE
        val dist = IntArray(total) { Int.MAX_VALUE }
        val parent = IntArray(total) { -1 }
        val pq = PriorityQueue<Int>(compareBy { dist[it] })
        dist[start] = 0
        parent[start] = start
        pq.add(start)

        val dirs = intArrayOf(1, 0, -1, 0, 0, 1, 0, -1)
        while (pq.isNotEmpty()) {
            val cur = pq.poll() ?: break
            if (cur == target) break
            val cr = cur / GRID_SIZE
            val cc = cur % GRID_SIZE
            for (d in 0 until 4) {
                val nr = cr + dirs[d * 2 + 1]
                val nc = cc + dirs[d * 2]
                if (nr !in 1 until GRID_SIZE - 1 || nc !in 1 until GRID_SIZE - 1) continue
                val cost = if (mapGrid[nr][nc] == 0 || mapGrid[nr][nc] == 4) 0 else 1
                val nd = dist[cur] + cost
                val nIdx = nr * GRID_SIZE + nc
                if (nd < dist[nIdx]) {
                    dist[nIdx] = nd
                    parent[nIdx] = cur
                    pq.add(nIdx)
                }
            }
        }

        if (parent[target] == -1) return
        var step = target
        while (step != start && step != -1) {
            val r = step / GRID_SIZE
            val c = step % GRID_SIZE
            if (mapGrid[r][c] != 0 && mapGrid[r][c] != 4) {
                mapGrid[r][c] = 4
                wallTexGrid[r][c] = DoomTextures.WALL_DOOR
                val base = (r * GRID_SIZE + c) * 4
                for (f in 0..3) wallFaceTexMap[base + f] = DoomTextures.WALL_DOOR
            }
            step = parent[step]
        }
        mapGrid[tr][tc] = 0
    }

    private fun computeReachableSet(mapGrid: Array<IntArray>, sr: Int, sc: Int): Set<Int> {
        val visited = HashSet<Int>(512)
        val queue = ArrayDeque<Int>()
        val start = sr * GRID_SIZE + sc
        visited.add(start)
        queue.add(start)
        val dirs = intArrayOf(1, 0, -1, 0, 0, 1, 0, -1)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val cr = cur / GRID_SIZE
            val cc = cur % GRID_SIZE
            for (d in 0 until 4) {
                val nr = cr + dirs[d * 2 + 1]
                val nc = cc + dirs[d * 2]
                if (nr !in 1 until GRID_SIZE - 1 || nc !in 1 until GRID_SIZE - 1) continue
                if (mapGrid[nr][nc] == 0 || mapGrid[nr][nc] == 4) {
                    val nIdx = nr * GRID_SIZE + nc
                    if (visited.add(nIdx)) queue.add(nIdx)
                }
            }
        }
        return visited
    }

    private fun countOpenNeighbors4(grid: Array<IntArray>, r: Int, c: Int): Int {
        var count = 0
        if (r > 0 && grid[r - 1][c] == 0) count++
        if (r < GRID_SIZE - 1 && grid[r + 1][c] == 0) count++
        if (c > 0 && grid[r][c - 1] == 0) count++
        if (c < GRID_SIZE - 1 && grid[r][c + 1] == 0) count++
        return count
    }

    private fun findNearestValidSector(r: Int, c: Int, sectorGrid: Array<IntArray>): Int {
        var best = 0
        var bestD2 = Int.MAX_VALUE
        for (y in 0 until GRID_SIZE) {
            for (x in 0 until GRID_SIZE) {
                val s = sectorGrid[y][x]
                if (s >= 0) {
                    val d2 = (y - r) * (y - r) + (x - c) * (x - c)
                    if (d2 < bestD2) {
                        bestD2 = d2
                        best = s
                    }
                }
            }
        }
        return best
    }

    private fun findNearestCell(
        r: Int,
        c: Int,
        grid: Array<IntArray>,
        pred: (Int, Int) -> Boolean
    ): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestD2 = Int.MAX_VALUE
        for (y in 1 until GRID_SIZE - 1) {
            for (x in 1 until GRID_SIZE - 1) {
                if (pred(y, x)) {
                    val d2 = (y - r) * (y - r) + (x - c) * (x - c)
                    if (d2 < bestD2) {
                        bestD2 = d2
                        best = y to x
                    }
                }
            }
        }
        return best
    }

    private fun readSlice(raf: RandomAccessFile, slice: WadLumpSlice): ByteArray {
        val fileLen = raf.length()
        if (slice.size <= 0 || slice.size > 16 * 1024 * 1024 ||
            slice.filePos < 0L || slice.filePos + slice.size.toLong() > fileLen
        ) {
            return ByteArray(0)
        }
        val out = ByteArray(slice.size)
        raf.seek(slice.filePos)
        raf.readFully(out)
        return out
    }

    private fun parseThings(bytes: ByteArray): List<Thing> {
        val count = bytes.size / 10
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val list = ArrayList<Thing>(count)
        for (i in 0 until count) {
            val ofs = i * 10
            list.add(
                Thing(
                    x = buf.getShort(ofs).toDouble(),
                    y = buf.getShort(ofs + 2).toDouble(),
                    angleDeg = buf.getShort(ofs + 4).toInt(),
                    type = buf.getShort(ofs + 6).toInt() and 0xFFFF
                )
            )
        }
        return list
    }

    private fun parseVertices(bytes: ByteArray): List<Vertex> {
        val count = bytes.size / 4
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val list = ArrayList<Vertex>(count)
        for (i in 0 until count) {
            val ofs = i * 4
            list.add(Vertex(buf.getShort(ofs).toDouble(), buf.getShort(ofs + 2).toDouble()))
        }
        return list
    }

    private fun parseSidedefs(bytes: ByteArray): List<Sidedef> {
        val count = bytes.size / 30
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val list = ArrayList<Sidedef>(count)
        for (i in 0 until count) {
            val ofs = i * 30
            list.add(
                Sidedef(
                    upperTex = readName(bytes, ofs + 4),
                    lowerTex = readName(bytes, ofs + 12),
                    midTex = readName(bytes, ofs + 20),
                    sectorIdx = buf.getShort(ofs + 28).toInt() and 0xFFFF
                )
            )
        }
        return list
    }

    private fun parseLinedefs(bytes: ByteArray): List<Linedef> {
        val count = bytes.size / 14
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val list = ArrayList<Linedef>(count)
        for (i in 0 until count) {
            val ofs = i * 14
            val rightRaw = buf.getShort(ofs + 10).toInt()
            val leftRaw = buf.getShort(ofs + 12).toInt()
            list.add(
                Linedef(
                    v1 = buf.getShort(ofs).toInt() and 0xFFFF,
                    v2 = buf.getShort(ofs + 2).toInt() and 0xFFFF,
                    flags = buf.getShort(ofs + 4).toInt() and 0xFFFF,
                    special = buf.getShort(ofs + 6).toInt() and 0xFFFF,
                    rightSide = if (rightRaw == -1) -1 else (rightRaw and 0xFFFF),
                    leftSide = if (leftRaw == -1) -1 else (leftRaw and 0xFFFF)
                )
            )
        }
        return list
    }

    private fun parseSectors(bytes: ByteArray): List<Sector> {
        val count = bytes.size / 26
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val list = ArrayList<Sector>(count)
        for (i in 0 until count) {
            val ofs = i * 26
            list.add(
                Sector(
                    floorH = buf.getShort(ofs).toInt(),
                    ceilH = buf.getShort(ofs + 2).toInt(),
                    floorPic = readName(bytes, ofs + 4),
                    ceilPic = readName(bytes, ofs + 12),
                    light = (buf.getShort(ofs + 20).toInt() and 0xFFFF).coerceIn(0, 255)
                )
            )
        }
        return list
    }

    private fun readName(buf: ByteArray, offset: Int): String {
        val sb = StringBuilder(8)
        for (i in 0 until 8) {
            val ch = buf[offset + i].toInt() and 0xFF
            if (ch == 0) break
            sb.append(ch.toChar().uppercaseChar())
        }
        return sb.toString()
    }

    private fun defaultTitleFor(code: String): String = when (code) {
        "E1M1" -> "Hangar"
        "E1M2" -> "Nuclear Plant"
        "E1M3" -> "Toxin Refinery"
        "E1M4" -> "Command Control"
        "E1M5" -> "Phobos Lab"
        "E1M6" -> "Central Processing"
        "E1M7" -> "Computer Station"
        "E1M8" -> "Phobos Anomaly"
        "E1M9" -> "Military Base"
        "E2M1" -> "Deimos Anomaly"
        "E2M2" -> "Containment Area"
        "E2M3" -> "Refinery"
        "E2M4" -> "Deimos Lab"
        "E2M5" -> "Command Center"
        "E2M6" -> "Halls of the Damned"
        "E2M7" -> "Spawning Vats"
        "E2M8" -> "Tower of Babel"
        "E2M9" -> "Fortress of Mystery"
        "E3M1" -> "Hell Keep"
        "E3M2" -> "Slough of Despair"
        "E3M3" -> "Pandemonium"
        "E3M4" -> "House of Pain"
        "E3M5" -> "Unholy Cathedral"
        "E3M6" -> "Mt. Erebus"
        "E3M7" -> "Limbo"
        "E3M8" -> "Dis"
        "E3M9" -> "Warrens"
        "E4M1" -> "Hell Beneath"
        "E4M2" -> "Perfect Hatred"
        "E4M3" -> "Sever the Wicked"
        "E4M4" -> "Unruly Evil"
        "E4M5" -> "They Will Repent"
        "E4M6" -> "Against Thee Wickedly"
        "E4M7" -> "And Hell Followed"
        "E4M8" -> "Unto the Cruel"
        "E4M9" -> "Fear"
        "MAP01" -> "Entryway"
        "MAP02" -> "Underhalls"
        "MAP03" -> "The Gantlet"
        "MAP04" -> "The Focus"
        "MAP05" -> "The Waste Tunnels"
        "MAP06" -> "The Crusher"
        "MAP07" -> "Dead Simple"
        "MAP08" -> "Tricks and Traps"
        "MAP09" -> "The Pit"
        "MAP10" -> "Refueling Base"
        "MAP11" -> "Circle of Death"
        "MAP12" -> "The Factory"
        "MAP13" -> "Downtown"
        "MAP14" -> "The Inmost Dens"
        "MAP15" -> "Industrial Zone"
        "MAP16" -> "Suburbs"
        "MAP17" -> "Tenements"
        "MAP18" -> "The Courtyard"
        "MAP19" -> "The Citadel"
        "MAP20" -> "Gotcha!"
        "MAP21" -> "Nirvana"
        "MAP22" -> "The Catacombs"
        "MAP23" -> "Barrels o' Fun"
        "MAP24" -> "The Chasm"
        "MAP25" -> "Bloodfalls"
        "MAP26" -> "The Abandoned Mines"
        "MAP27" -> "Monster Condo"
        "MAP28" -> "The Spirit World"
        "MAP29" -> "The Living End"
        "MAP30" -> "Icon of Sin"
        "MAP31" -> "Wolfenstein"
        "MAP32" -> "Grosse"
        else -> code
    }
}
