package com.vagosolutions.doomwallpaper

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clearance-weighted 8-way NavMesh + funnel path smoother + position-tracking anti-stuck watchdog.
 *
 * - Builds a wall-clearance distance transform once per map load so paths hug corridor centerlines
 *   and avoid sharp corner lips.
 * - Uses 8-directional corner-safe Dijkstra (diagonal steps require both adjacent cardinal tiles
 *   to be passable) with a zero-allocation binary min-heap.
 * - Tracks a 120-tick ring buffer of (x, y) positions to detect stalls, micro-oscillations, and
 *   corner traps, returning a unified escape vector without double-rotating the player.
 */
class DoomNavMesh {

    data class NavMeshDiagnostics(
        val mapW: Int = 0,
        val mapH: Int = 0,
        val walkableCells: Int = 0,
        val doorPortals: Int = 0,
        val chokepointCells: Int = 0,
        val hazardCells: Int = 0,
        val connectedRegions: Int = 0,
        val avgClearance: Float = 0f,
        val generationMs: Double = 0.0
    )

    data class NavMeshOverlayData(
        val mapW: Int,
        val mapH: Int,
        val cellLayers: ByteArray, // 0=wall, 1=open(clr>=3), 2=mid(clr=2), 3=edge(clr=1), 4=door, 5=hazard, 6=chokepoint
        val playerX: Float,
        val playerY: Float,
        val goalX: Float,
        val goalY: Float,
        val pathCells: IntArray
    )

    data class NavRoute(
        val reachable: Boolean,
        val goalX: Double,
        val goalY: Double,
        val immediateCellX: Int,
        val immediateCellY: Int,
        val lookaheadCells: IntArray,
        val lookaheadCount: Int,
        val pathCost: Float
    )

    private var mapW = 0
    private var mapH = 0
    private var totalCells = 0
    private lateinit var baseMap: Array<IntArray>
    private var sectorGrid: SectorGrid? = null
    private var clearance = IntArray(0)
    private var hazardCost = FloatArray(0)
    private var chokepoint = BooleanArray(0)
    private var regionId = IntArray(0)
    private var layerCode = ByteArray(0)
    private var subCenterX = DoubleArray(0)
    private var subCenterY = DoubleArray(0)
    var diagnostics: NavMeshDiagnostics = NavMeshDiagnostics()
        private set

    // Reusable single-source Dijkstra workspace
    private var dist = FloatArray(0)
    private var parent = IntArray(0)
    private var closed = BooleanArray(0)
    private var heapNodes = IntArray(0)
    private var heapPos = IntArray(0)
    private var heapSize = 0
    private var pathScratch = IntArray(0)
    private var lastPathLen = 0
    private val lookaheadScratch = IntArray(4)
    private var cachedFlowStartIdx = -1
    private val dirX8 = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
    private val dirY8 = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)

    fun rebuild(
        map: Array<IntArray>,
        sectors: SectorGrid? = null,
        barrelPoints: List<GridPoint> = emptyList()
    ) {
        val t0 = System.nanoTime()
        mapH = map.size
        mapW = if (mapH > 0) map[0].size else 0
        totalCells = mapW * mapH
        baseMap = map
        sectorGrid = sectors

        clearance = IntArray(totalCells) { 99 }
        hazardCost = FloatArray(totalCells)
        chokepoint = BooleanArray(totalCells)
        regionId = IntArray(totalCells) { -1 }
        layerCode = ByteArray(totalCells)
        subCenterX = DoubleArray(totalCells)
        subCenterY = DoubleArray(totalCells)

        dist = FloatArray(totalCells) { Float.POSITIVE_INFINITY }
        parent = IntArray(totalCells) { -1 }
        closed = BooleanArray(totalCells)
        heapNodes = IntArray(totalCells + 1)
        heapPos = IntArray(totalCells) { -1 }
        pathScratch = IntArray(totalCells)
        lastPathLen = 0
        cachedFlowStartIdx = -1

        // Layer 1 & 2: Walkability + Wall-Clearance Distance Transform
        computeClearanceTransform()
        // Layer 3: Tactical Hazard (Nukage + Barrel Blast Zones) & Chokepoint Detection
        computeHazardAndChokepointLayer(sectors, barrelPoints)
        // Layer 4: Connected Region & Door Portal Connectivity Graph
        val (regionsCount, walkableCount, doorCount, chokeCount, hazardCount, avgClr) =
            computeRegionsAndLayerMap()
        // Layer 6 prep: Sub-cell safe centerline offsets
        computeSubCellSafeCenters()

        val genMs = (System.nanoTime() - t0) / 1_000_000.0
        diagnostics = NavMeshDiagnostics(
            mapW = mapW,
            mapH = mapH,
            walkableCells = walkableCount,
            doorPortals = doorCount,
            chokepointCells = chokeCount,
            hazardCells = hazardCount,
            connectedRegions = regionsCount,
            avgClearance = avgClr,
            generationMs = genMs
        )
    }

    private data class LayerSummary(
        val regions: Int,
        val walkable: Int,
        val doors: Int,
        val chokes: Int,
        val hazards: Int,
        val avgClearance: Float
    )

    private fun computeHazardAndChokepointLayer(
        sectors: SectorGrid?,
        barrelPoints: List<GridPoint>
    ) {
        for (r in 0 until mapH) {
            for (c in 0 until mapW) {
                val idx = r * mapW + c
                if (!isNavPassable(r, c)) continue
                var hCost = 0f
                if (sectors != null) {
                    val fTex = sectors.floorTex.getOrNull(r)?.getOrNull(c) ?: -1
                    if (fTex == DoomTextures.FLAT_NUKAGE) {
                        hCost += 1.65f
                    }
                    val ceilH = sectors.ceilH.getOrNull(r)?.getOrNull(c) ?: 1.0
                    val floorH = sectors.floorH.getOrNull(r)?.getOrNull(c) ?: 0.0
                    if (ceilH - floorH < 0.56) {
                        hCost += 2.5f
                    }
                }
                hazardCost[idx] = hCost

                val nsBlocked = !isNavPassable(r - 1, c) && !isNavPassable(r + 1, c)
                val ewBlocked = !isNavPassable(r, c - 1) && !isNavPassable(r, c + 1)
                chokepoint[idx] = (nsBlocked && (isNavPassable(r, c - 1) || isNavPassable(r, c + 1))) ||
                    (ewBlocked && (isNavPassable(r - 1, c) || isNavPassable(r + 1, c)))
            }
        }
        // Soft hazard weight near explosive barrels so AI doesn't hug live barrels during exploration
        for (bp in barrelPoints) {
            val br = floor(bp.y).toInt()
            val bc = floor(bp.x).toInt()
            for (dr in -1..1) {
                for (dc in -1..1) {
                    val nr = br + dr
                    val nc = bc + dc
                    if (nr in 0 until mapH && nc in 0 until mapW && isNavPassable(nr, nc)) {
                        val idx = nr * mapW + nc
                        hazardCost[idx] = max(hazardCost[idx], if (dr == 0 && dc == 0) 0.90f else 0.45f)
                    }
                }
            }
        }
    }

    private fun computeRegionsAndLayerMap(): LayerSummary {
        var regionCounter = 0
        var walkableCount = 0
        var doorCount = 0
        var chokeCount = 0
        var hazardCount = 0
        var clrSum = 0

        val q = IntArray(totalCells)
        val dxs = intArrayOf(1, -1, 0, 0)
        val dys = intArrayOf(0, 0, 1, -1)

        for (r in 0 until mapH) {
            for (c in 0 until mapW) {
                val idx = r * mapW + c
                if (!isNavPassable(r, c)) {
                    layerCode[idx] = 0
                    continue
                }
                walkableCount++
                val isDoor = baseMap[r][c] == 4
                if (isDoor) doorCount++
                if (chokepoint[idx]) chokeCount++
                if (hazardCost[idx] >= 0.85f) hazardCount++
                clrSum += clearance[idx].coerceAtMost(6)

                layerCode[idx] = when {
                    isDoor -> 4
                    hazardCost[idx] >= 0.85f -> 5
                    chokepoint[idx] -> 6
                    clearance[idx] <= 1 -> 3
                    clearance[idx] == 2 -> 2
                    else -> 1
                }.toByte()

                if (regionId[idx] == -1) {
                    var head = 0
                    var tail = 0
                    regionId[idx] = regionCounter
                    q[tail++] = idx
                    while (head < tail) {
                        val cur = q[head++]
                        val cr = cur / mapW
                        val cc = cur % mapW
                        for (d in 0 until 4) {
                            val nr = cr + dys[d]
                            val nc = cc + dxs[d]
                            if (!isNavPassable(nr, nc)) continue
                            val nIdx = nr * mapW + nc
                            if (regionId[nIdx] == -1) {
                                regionId[nIdx] = regionCounter
                                q[tail++] = nIdx
                            }
                        }
                    }
                    regionCounter++
                }
            }
        }

        val avgClr = if (walkableCount > 0) clrSum.toFloat() / walkableCount else 0f
        return LayerSummary(regionCounter, walkableCount, doorCount, chokeCount, hazardCount, avgClr)
    }

    fun buildOverlaySnapshot(playerX: Double, playerY: Double, goalX: Double, goalY: Double): NavMeshOverlayData {
        val pathCopy = IntArray(lastPathLen) { i -> pathScratch[i] }
        return NavMeshOverlayData(
            mapW = mapW,
            mapH = mapH,
            cellLayers = layerCode.copyOf(),
            playerX = playerX.toFloat(),
            playerY = playerY.toFloat(),
            goalX = goalX.toFloat(),
            goalY = goalY.toFloat(),
            pathCells = pathCopy
        )
    }

    private fun isNavPassable(r: Int, c: Int): Boolean {
        if (r !in 0 until mapH || c !in 0 until mapW) return false
        val t = baseMap[r][c]
        return t == 0 || t == 4
    }

    private fun computeClearanceTransform() {
        val queue = IntArray(totalCells)
        var head = 0
        var tail = 0
        for (r in 0 until mapH) {
            for (c in 0 until mapW) {
                val idx = r * mapW + c
                if (!isNavPassable(r, c)) {
                    clearance[idx] = 0
                    queue[tail++] = idx
                }
            }
        }
        val dxs = intArrayOf(1, -1, 0, 0)
        val dys = intArrayOf(0, 0, 1, -1)
        while (head < tail) {
            val cur = queue[head++]
            val cr = cur / mapW
            val cc = cur % mapW
            val nextDist = clearance[cur] + 1
            for (d in 0 until 4) {
                val nr = cr + dys[d]
                val nc = cc + dxs[d]
                if (nr !in 0 until mapH || nc !in 0 until mapW) continue
                val nIdx = nr * mapW + nc
                if (nextDist < clearance[nIdx]) {
                    clearance[nIdx] = nextDist
                    queue[tail++] = nIdx
                }
            }
        }
    }

    /**
     * Shifts each cell's waypoint slightly away from adjacent walls only along open cardinal axes,
     * keeping waypoints strictly inside standable space away from wall corners.
     */
    private fun computeSubCellSafeCenters() {
        for (r in 0 until mapH) {
            for (c in 0 until mapW) {
                val idx = r * mapW + c
                var ox = 0.0
                var oy = 0.0
                val leftOpen = isNavPassable(r, c - 1)
                val rightOpen = isNavPassable(r, c + 1)
                val upOpen = isNavPassable(r - 1, c)
                val downOpen = isNavPassable(r + 1, c)

                if (!leftOpen && rightOpen) ox = 0.10
                else if (!rightOpen && leftOpen) ox = -0.10

                if (!upOpen && downOpen) oy = 0.10
                else if (!downOpen && upOpen) oy = -0.10

                // Cancel diagonal shift if it pushes toward a blocked diagonal neighbor
                if (ox != 0.0 && oy != 0.0) {
                    val dc = if (ox > 0) 1 else -1
                    val dr = if (oy > 0) 1 else -1
                    if (!isNavPassable(r + dr, c + dc)) {
                        ox = 0.0
                        oy = 0.0
                    }
                }

                subCenterX[idx] = c + 0.5 + ox
                subCenterY[idx] = r + 0.5 + oy
            }
        }
    }

    fun computeFlowField(startX: Double, startY: Double) {
        if (totalCells == 0) return

        var sx = floor(startX).toInt().coerceIn(0, mapW - 1)
        var sy = floor(startY).toInt().coerceIn(0, mapH - 1)
        if (!isNavPassable(sy, sx)) {
            val fallback = findNearestPassableCell(sy, sx)
            if (fallback >= 0) {
                sy = fallback / mapW
                sx = fallback % mapW
            }
        }

        val startIdx = sy * mapW + sx
        if (startIdx == cachedFlowStartIdx) return
        cachedFlowStartIdx = startIdx

        dist.fill(Float.POSITIVE_INFINITY)
        parent.fill(-1)
        closed.fill(false)
        heapPos.fill(-1)
        heapSize = 0

        dist[startIdx] = 0f
        parent[startIdx] = startIdx
        heapPush(startIdx)

        val dxs = dirX8
        val dys = dirY8

        while (heapSize > 0) {
            val cur = heapPop()
            if (closed[cur]) continue
            closed[cur] = true

            val cr = cur / mapW
            val cc = cur % mapW
            val curD = dist[cur]

            for (d in 0 until 8) {
                val dx = dxs[d]
                val dy = dys[d]
                val nr = cr + dy
                val nc = cc + dx
                if (!isNavPassable(nr, nc)) continue

                // Corner-safe diagonal: both adjacent cardinal cells must be open
                if (dx != 0 && dy != 0) {
                    if (!isNavPassable(cr, nc) || !isNavPassable(nr, cc)) continue
                }

                val nIdx = nr * mapW + nc
                if (closed[nIdx]) continue

                val stepBase = if (dx != 0 && dy != 0) 1.4142f else 1.0f
                val clrPenalty = when (clearance[nIdx]) {
                    0 -> 50f
                    1 -> 0.40f
                    2 -> 0.08f
                    else -> 0f
                }
                val doorPenalty = if (baseMap[nr][nc] == 4) 0.45f else 0f
                val hazPenalty = hazardCost[nIdx]
                var heightPenalty = 0f
                val sec = sectorGrid
                if (sec != null) {
                    val hDiff = abs(sec.floorH[nr][nc] - sec.floorH[cr][cc])
                    if (hDiff > 0.34) heightPenalty = 1.4f
                }
                val nd = curD + stepBase + clrPenalty + doorPenalty + hazPenalty + heightPenalty

                if (nd < dist[nIdx]) {
                    dist[nIdx] = nd
                    parent[nIdx] = cur
                    if (heapPos[nIdx] >= 0) {
                        heapSiftUp(heapPos[nIdx])
                    } else {
                        heapPush(nIdx)
                    }
                }
            }
        }
    }

    fun navDistanceTo(x: Double, y: Double): Float {
        if (totalCells == 0) return Float.POSITIVE_INFINITY
        val tx = floor(x).toInt().coerceIn(0, mapW - 1)
        val ty = floor(y).toInt().coerceIn(0, mapH - 1)
        return dist[ty * mapW + tx]
    }

    fun extractRouteTo(
        playerX: Double,
        playerY: Double,
        targetX: Double,
        targetY: Double,
        corridorClearCheck: (Double, Double, Double, Double) -> Boolean
    ): NavRoute {
        if (totalCells == 0) {
            return NavRoute(false, targetX, targetY, 0, 0, lookaheadScratch, 0, Float.POSITIVE_INFINITY)
        }
        var tx = floor(targetX).toInt().coerceIn(0, mapW - 1)
        var ty = floor(targetY).toInt().coerceIn(0, mapH - 1)
        var targetIdx = ty * mapW + tx
        var goalEndX = targetX
        var goalEndY = targetY

        // If target cell is unreachable, route to the closest reachable open cell near it instead of hitting a wall
        if (!dist[targetIdx].isFinite() || parent[targetIdx] == -1) {
            val bestAlt = findClosestReachableCellTo(tx, ty)
            if (bestAlt < 0) {
                return NavRoute(false, targetX, targetY, tx, ty, lookaheadScratch, 0, Float.POSITIVE_INFINITY)
            }
            targetIdx = bestAlt
            tx = targetIdx % mapW
            ty = targetIdx / mapW
            goalEndX = subCenterX[targetIdx]
            goalEndY = subCenterY[targetIdx]
        }

        val cost = dist[targetIdx]
        var len = 0
        var step = targetIdx
        while (step != -1 && parent[step] != step && len < totalCells) {
            pathScratch[len++] = step
            step = parent[step]
        }
        lastPathLen = len
        if (len == 0) {
            return NavRoute(true, goalEndX, goalEndY, tx, ty, lookaheadScratch, 0, 0f)
        }

        val immediate = pathScratch[len - 1]
        val immX = immediate % mapW
        val immY = immediate / mapW

        val lookCount = min(len, lookaheadScratch.size)
        for (i in 0 until lookCount) {
            lookaheadScratch[i] = pathScratch[len - 1 - i]
        }

        // Conservative funnel string-pulling up to 6 steps ahead
        var chosenIdx = immediate
        val maxBackIdx = max(0, len - 6)
        for (i in maxBackIdx until len) {
            val cell = pathScratch[i]
            val wx = if (cell == targetIdx) goalEndX else subCenterX[cell]
            val wy = if (cell == targetIdx) goalEndY else subCenterY[cell]
            if (corridorClearCheck(playerX, playerY, wx, wy)) {
                chosenIdx = cell
                break
            }
        }

        val gx = if (chosenIdx == targetIdx && corridorClearCheck(playerX, playerY, goalEndX, goalEndY)) {
            goalEndX
        } else {
            subCenterX[chosenIdx]
        }
        val gy = if (chosenIdx == targetIdx && corridorClearCheck(playerX, playerY, goalEndX, goalEndY)) {
            goalEndY
        } else {
            subCenterY[chosenIdx]
        }

        return NavRoute(
            reachable = true,
            goalX = gx,
            goalY = gy,
            immediateCellX = immX,
            immediateCellY = immY,
            lookaheadCells = lookaheadScratch,
            lookaheadCount = lookCount,
            pathCost = cost
        )
    }

    private fun findClosestReachableCellTo(tx: Int, ty: Int): Int {
        var best = -1
        var bestD2 = Int.MAX_VALUE
        for (idx in 0 until totalCells) {
            if (!dist[idx].isFinite() || parent[idx] == -1) continue
            val r = idx / mapW
            val c = idx % mapW
            val d2 = (r - ty) * (r - ty) + (c - tx) * (c - tx)
            if (d2 < bestD2) {
                bestD2 = d2
                best = idx
            }
        }
        return best
    }

    fun findSafeRecoveryPoint(
        playerX: Double,
        playerY: Double,
        goalX: Double,
        goalY: Double,
        canStandCheck: (Double, Double) -> Boolean
    ): Pair<Double, Double>? {
        if (totalCells == 0) return null
        val px = floor(playerX).toInt().coerceIn(0, mapW - 1)
        val py = floor(playerY).toInt().coerceIn(0, mapH - 1)

        var bestX = 0.0
        var bestY = 0.0
        var bestScore = Double.NEGATIVE_INFINITY

        for (dr in -2..2) {
            for (dc in -2..2) {
                val r = py + dr
                val c = px + dc
                if (!isNavPassable(r, c)) continue
                val wx = subCenterX[r * mapW + c]
                val wy = subCenterY[r * mapW + c]
                if (!canStandCheck(wx, wy)) continue
                val idx = r * mapW + c
                if (!dist[idx].isFinite()) continue
                val dFromPlayer = sqrt((wx - playerX) * (wx - playerX) + (wy - playerY) * (wy - playerY))
                if (dFromPlayer < 0.20) continue
                val dToGoal = sqrt((wx - goalX) * (wx - goalX) + (wy - goalY) * (wy - goalY))
                val clr = clearance[idx].coerceAtMost(4)
                val score = clr * 2.2 - dToGoal * 0.7 - dFromPlayer * 0.45
                if (score > bestScore) {
                    bestScore = score
                    bestX = wx
                    bestY = wy
                }
            }
        }
        return if (bestScore > Double.NEGATIVE_INFINITY) bestX to bestY else null
    }

    private fun findNearestPassableCell(r: Int, c: Int): Int {
        var best = -1
        var bestD2 = Int.MAX_VALUE
        for (y in 0 until mapH) {
            for (x in 0 until mapW) {
                if (isNavPassable(y, x)) {
                    val d2 = (y - r) * (y - r) + (x - c) * (x - c)
                    if (d2 < bestD2) {
                        bestD2 = d2
                        best = y * mapW + x
                    }
                }
            }
        }
        return best
    }

    private fun heapPush(node: Int) {
        heapSize++
        heapNodes[heapSize] = node
        heapPos[node] = heapSize
        heapSiftUp(heapSize)
    }

    private fun heapPop(): Int {
        val top = heapNodes[1]
        heapPos[top] = -1
        val last = heapNodes[heapSize]
        heapSize--
        if (heapSize > 0) {
            heapNodes[1] = last
            heapPos[last] = 1
            heapSiftDown(1)
        }
        return top
    }

    private fun heapSiftUp(startPos: Int) {
        var idx = startPos
        val node = heapNodes[idx]
        val key = dist[node]
        while (idx > 1) {
            val parentIdx = idx ushr 1
            val pNode = heapNodes[parentIdx]
            if (key >= dist[pNode]) break
            heapNodes[idx] = pNode
            heapPos[pNode] = idx
            idx = parentIdx
        }
        heapNodes[idx] = node
        heapPos[node] = idx
    }

    private fun heapSiftDown(startPos: Int) {
        var idx = startPos
        val node = heapNodes[idx]
        val key = dist[node]
        val half = heapSize ushr 1
        while (idx <= half) {
            var childIdx = idx shl 1
            var childNode = heapNodes[childIdx]
            var childKey = dist[childNode]
            val rightIdx = childIdx + 1
            if (rightIdx <= heapSize) {
                val rNode = heapNodes[rightIdx]
                val rKey = dist[rNode]
                if (rKey < childKey) {
                    childIdx = rightIdx
                    childNode = rNode
                    childKey = rKey
                }
            }
            if (key <= childKey) break
            heapNodes[idx] = childNode
            heapPos[childNode] = idx
            idx = childIdx
        }
        heapNodes[idx] = node
        heapPos[node] = idx
    }
}

/**
 * Tracks a rolling 120-tick history of player positions to detect stalls, micro-oscillations,
 * corner snags, and orbit traps, returning clean positional nudges and an optional escape heading
 * without fighting the main controller's yaw step.
 */
class PositionStuckTracker {
    companion object {
        private const val HISTORY_SIZE = 120
    }

    data class NudgeOutput(
        val newX: Double,
        val newY: Double,
        val desiredEscapeYaw: Double?,
        val snapYaw: Boolean,
        val nudgeActive: Boolean,
        val requestedDoorOpen: Boolean
    )

    private val histX = DoubleArray(HISTORY_SIZE)
    private val histY = DoubleArray(HISTORY_SIZE)
    private var sampleCount = 0
    private var writeIdx = 0

    private var consecLowMoveTicks = 0
    private var nudgeCooldown = 0
    private var escapeBurstTicks = 0
    private var escapeDirX = 0.0
    private var escapeDirY = 0.0
    private var ticksSinceCombatProgress = 0
    private var lastTrackedKills = 0

    fun reset(x: Double, y: Double, kills: Int = 0) {
        sampleCount = 0
        writeIdx = 0
        consecLowMoveTicks = 0
        nudgeCooldown = 0
        escapeBurstTicks = 0
        escapeDirX = 0.0
        escapeDirY = 0.0
        ticksSinceCombatProgress = 0
        lastTrackedKills = kills
        recordSample(x, y)
    }

    private fun recordSample(x: Double, y: Double) {
        histX[writeIdx] = x
        histY[writeIdx] = y
        writeIdx = (writeIdx + 1) % HISTORY_SIZE
        if (sampleCount < HISTORY_SIZE) sampleCount++
    }

    private fun getSampleAgo(ticksAgo: Int): Pair<Double, Double> {
        val clamped = ticksAgo.coerceIn(0, sampleCount - 1)
        val idx = (writeIdx - 1 - clamped + HISTORY_SIZE * 2) % HISTORY_SIZE
        return histX[idx] to histY[idx]
    }

    private fun boundingSpanOver(windowTicks: Int): Double {
        val count = min(windowTicks, sampleCount)
        if (count <= 1) return 99.0
        var minX = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        for (i in 0 until count) {
            val (sx, sy) = getSampleAgo(i)
            if (sx < minX) minX = sx
            if (sx > maxX) maxX = sx
            if (sy < minY) minY = sy
            if (sy > maxY) maxY = sy
        }
        val dx = maxX - minX
        val dy = maxY - minY
        return sqrt(dx * dx + dy * dy)
    }

    fun trackAndNudge(
        playerX: Double,
        playerY: Double,
        stepDisp: Double,
        wantToMove: Boolean,
        waitingAtDoor: Boolean,
        activelyDueling: Boolean,
        currentKills: Int,
        goalX: Double,
        goalY: Double,
        navMesh: DoomNavMesh,
        isWalkable: (Double, Double) -> Boolean,
        canStandAt: (Double, Double) -> Boolean
    ): NudgeOutput {
        recordSample(playerX, playerY)

        if (currentKills > lastTrackedKills) {
            lastTrackedKills = currentKills
            ticksSinceCombatProgress = 0
        } else {
            ticksSinceCombatProgress++
        }

        if (nudgeCooldown > 0) nudgeCooldown--

        if (wantToMove && stepDisp < 0.020 && !waitingAtDoor) {
            consecLowMoveTicks++
        } else if (stepDisp >= 0.035) {
            consecLowMoveTicks = 0
        }

        var px = playerX
        var py = playerY

        // Active Tier-2 escape burst
        if (escapeBurstTicks > 0 && !waitingAtDoor) {
            escapeBurstTicks--
            val step = 0.095
            val nx = px + escapeDirX * step
            val ny = py + escapeDirY * step
            if (canStandAt(nx, py)) px = nx
            if (canStandAt(px, ny)) py = ny

            if (escapeBurstTicks <= 6 && boundingSpanOver(14) > 0.60) {
                escapeBurstTicks = 0
            }
            return NudgeOutput(
                newX = px,
                newY = py,
                desiredEscapeYaw = atan2(escapeDirY, escapeDirX),
                snapYaw = false,
                nudgeActive = true,
                requestedDoorOpen = true
            )
        }

        val span28 = boundingSpanOver(28)
        val span60 = boundingSpanOver(60)
        val span110 = boundingSpanOver(110)

        val combatExempt = activelyDueling && ticksSinceCombatProgress < 65

        val tier3Deadlock = !waitingAtDoor && sampleCount >= 110 && span110 < 0.85 && !combatExempt
        val tier2Oscillating = !waitingAtDoor && sampleCount >= 60 && span60 < 0.48 && !combatExempt
        val tier1CornerSnag = !waitingAtDoor && (
            consecLowMoveTicks >= 6 ||
                (sampleCount >= 28 && span28 < 0.24 && !combatExempt)
            )

        if (tier3Deadlock && nudgeCooldown == 0) {
            val safeSpot = navMesh.findSafeRecoveryPoint(px, py, goalX, goalY, canStandAt)
            if (safeSpot != null) {
                val dx = safeSpot.first - px
                val dy = safeSpot.second - py
                val d = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-4)
                val slideStep = min(0.35, d)
                val sx = px + (dx / d) * slideStep
                val sy = py + (dy / d) * slideStep
                if (canStandAt(sx, sy)) {
                    px = sx
                    py = sy
                } else {
                    if (canStandAt(sx, py)) px = sx
                    if (canStandAt(px, sy)) py = sy
                    if (px == playerX && py == playerY) {
                        px = safeSpot.first
                        py = safeSpot.second
                    }
                }
            }
            val gx = goalX - px
            val gy = goalY - py
            val escapeYaw = if (gx * gx + gy * gy > 1e-4) atan2(gy, gx) else null
            reset(px, py, currentKills)
            nudgeCooldown = 20
            return NudgeOutput(
                newX = px,
                newY = py,
                desiredEscapeYaw = escapeYaw,
                snapYaw = true,
                nudgeActive = true,
                requestedDoorOpen = true
            )
        }

        if (tier2Oscillating && nudgeCooldown == 0) {
            val bestDir = pickBestEscapeDirection(px, py, goalX, goalY, isWalkable, canStandAt)
            escapeDirX = bestDir.first
            escapeDirY = bestDir.second
            escapeBurstTicks = 14
            nudgeCooldown = 18
            consecLowMoveTicks = 0

            val nx = px + escapeDirX * 0.095
            val ny = py + escapeDirY * 0.095
            if (canStandAt(nx, py)) px = nx
            if (canStandAt(px, ny)) py = ny
            return NudgeOutput(
                newX = px,
                newY = py,
                desiredEscapeYaw = atan2(escapeDirY, escapeDirX),
                snapYaw = false,
                nudgeActive = true,
                requestedDoorOpen = true
            )
        }

        if (tier1CornerSnag) {
            val repulse = computeWallRepulsion(px, py, isWalkable)
            val gx = goalX - px
            val gy = goalY - py
            val gLen = sqrt(gx * gx + gy * gy).coerceAtLeast(1e-4)
            val combX = (gx / gLen) * 0.65 + repulse.first * 0.70
            val combY = (gy / gLen) * 0.65 + repulse.second * 0.70
            val cLen = sqrt(combX * combX + combY * combY).coerceAtLeast(1e-4)
            val nx = px + (combX / cLen) * 0.085
            val ny = py + (combY / cLen) * 0.085
            if (canStandAt(nx, py)) px = nx
            if (canStandAt(px, ny)) py = ny
            return NudgeOutput(
                newX = px,
                newY = py,
                desiredEscapeYaw = atan2(combY, combX),
                snapYaw = false,
                nudgeActive = true,
                requestedDoorOpen = true
            )
        }

        return NudgeOutput(
            newX = px,
            newY = py,
            desiredEscapeYaw = null,
            snapYaw = false,
            nudgeActive = false,
            requestedDoorOpen = false
        )
    }

    private fun computeWallRepulsion(
        px: Double,
        py: Double,
        isWalkable: (Double, Double) -> Boolean
    ): Pair<Double, Double> {
        var rx = 0.0
        var ry = 0.0
        val probeR = 0.34
        for (i in 0 until 8) {
            val a = i * (PI * 0.25)
            val cx = cos(a)
            val cy = sin(a)
            if (!isWalkable(px + cx * probeR, py + cy * probeR)) {
                rx -= cx
                ry -= cy
            }
        }
        val len = sqrt(rx * rx + ry * ry)
        return if (len > 1e-4) (rx / len) to (ry / len) else 0.0 to 0.0
    }

    private fun pickBestEscapeDirection(
        px: Double,
        py: Double,
        goalX: Double,
        goalY: Double,
        isWalkable: (Double, Double) -> Boolean,
        canStandAt: (Double, Double) -> Boolean
    ): Pair<Double, Double> {
        val gx = goalX - px
        val gy = goalY - py
        val gLen = sqrt(gx * gx + gy * gy).coerceAtLeast(1e-4)
        val gDirX = gx / gLen
        val gDirY = gy / gLen

        var bestX = gDirX
        var bestY = gDirY
        var bestScore = Double.NEGATIVE_INFINITY

        for (i in 0 until 12) {
            val a = i * (PI / 6.0)
            val dx = cos(a)
            val dy = sin(a)

            var freeDist = 0.0
            for (step in 1..6) {
                val d = step * 0.20
                if (!canStandAt(px + dx * d, py + dy * d)) break
                freeDist = d
            }
            if (freeDist < 0.20 && !isWalkable(px + dx * 0.22, py + dy * 0.22)) continue

            val alignGoal = dx * gDirX + dy * gDirY
            val score = freeDist * 2.4 + alignGoal * 1.15
            if (score > bestScore) {
                bestScore = score
                bestX = dx
                bestY = dy
            }
        }
        return bestX to bestY
    }
}
