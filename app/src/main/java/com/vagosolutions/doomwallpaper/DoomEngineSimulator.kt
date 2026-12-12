package com.vagosolutions.doomwallpaper

import android.content.Context
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan
import kotlin.math.sqrt

class DoomEngineSimulator(
    context: Context,
    wadAssetName: String = "doom1.wad"
) {
    companion object {
        const val DEFAULT_WIDTH = 640
        const val DEFAULT_HEIGHT = 400
        const val GRID_W = 40
        const val GRID_H = 25
    }

    data class FrameData(
        val argbPixels: IntArray,
        val width: Int,
        val height: Int,
        val depthBuffer: FloatArray,
        val asciiFrame: String,
        val health: Int,
        val ammo: Int,
        val armor: Int,
        val kills: Int,
        val missionIndex: Int,
        val missionCode: String,
        val missionTitle: String,
        val objectiveSummary: String,
        val keycardsCollected: Int,
        val keycardsTotal: Int,
        val missionKills: Int,
        val requiredKills: Int,
        val exitUnlocked: Boolean,
        val levelCompleteBanner: Boolean,
        val objectiveBearingError: Float,
        val movedLastStep: Boolean,
        val centerWallDist: Float,
        val leftWallDist: Float,
        val rightWallDist: Float,
        val waitingAtDoor: Boolean = false,
        val stuckNudgeActive: Boolean = false,
        val combatTargetBearing: Float = 0f,
        val hasCombatTarget: Boolean = false,
        val combatTargetDist: Float = 99f,
        val activeWeaponLabel: String = "PISTOL",
        val navDiagnostics: DoomNavMesh.NavMeshDiagnostics = DoomNavMesh.NavMeshDiagnostics(),
        val damageFlashStrength: Float = 0f,
        val pickupFlashStrength: Float = 0f,
        val overdrivePulse: Float = 0f,
        val viewportHeightRatio: Float = 1f
    )

    private enum class WeaponType(
        val slot: Int,
        val bit: Int,
        val label: String,
        val cooldown: Int,
        val ammoCost: Int
    ) {
        PISTOL(slot = 2, bit = 1 shl 0, label = "PISTOL", cooldown = 8, ammoCost = 1),
        SHOTGUN(slot = 3, bit = 1 shl 1, label = "SHOTGUN", cooldown = 16, ammoCost = 2),
        CHAINGUN(slot = 4, bit = 1 shl 2, label = "CHAINGUN", cooldown = 4, ammoCost = 1),
        PLASMA(slot = 5, bit = 1 shl 3, label = "PLASMA RIFLE", cooldown = 6, ammoCost = 2)
    }

    private data class CombatTarget(
        val x: Double,
        val y: Double,
        val dist: Double,
        val bearingErr: Double,
        val isBoss: Boolean = false,
        val isBarrel: Boolean = false,
        val visibleEnemyCount: Int = 1
    )

    private data class Enemy(
        var x: Double,
        var y: Double,
        var hp: Int,
        var maxHp: Int,
        var speed: Double,
        val isBoss: Boolean,
        val kind: EnemyKind,
        var cooldown: Int,
        var hurtTicks: Int = 0,
        var deadTicks: Int = 0,
        var phase: Double = 0.0
    )

    private data class KeycardState(
        val spec: KeycardSpec,
        var collected: Boolean = false
    )

    private data class Pickup(
        var x: Double,
        var y: Double,
        val kind: Int,
        var respawnTicks: Int = 0
    )

    private data class Barrel(
        val x: Double,
        val y: Double,
        var intact: Boolean = true,
        var explodeTicks: Int = 0
    )

    private data class DoorState(
        var openFrac: Float = 0f, // 0f = closed, 1f = fully raised
        var opening: Boolean = false,
        var holdTicks: Int = 0
    )

    private data class Projectile(
        var x: Double,
        var y: Double,
        var z: Double,
        val vx: Double,
        val vy: Double,
        val vz: Double,
        val isBaronPlasma: Boolean,
        var life: Int,
        val isPlayerPlasma: Boolean = false
    )

    private data class Particle(
        var x: Double,
        var y: Double,
        var z: Double,
        var vx: Double,
        var vy: Double,
        var vz: Double,
        val kind: Int, // 0 = bullet puff, 1 = blood splat, 2 = explosion ember, 3 = plasma spark
        var life: Int,
        val maxLife: Int
    )

    private data class BloomSpot(
        val sx: Int,
        val sy: Int,
        val radius: Int,
        val r: Int,
        val g: Int,
        val b: Int
    )

    private var internalW = 288
    private var internalH = 180
    private var hudH = 26
    private var viewH = internalH - hudH
    private var outputW = internalW
    private var outputH = internalH
    private var focalPx = computeFocalPx(internalW, viewH)

    private var internalPixels = IntArray(internalW * internalH)
    private var zBuffer = FloatArray(internalW) { 8f }
    private var depthInternal = FloatArray(internalW * internalH)
    private val depthBuffer = FloatArray(GRID_W * GRID_H)
    private val asciiChars = CharArray(GRID_W * GRID_H)
    private val dynRgbScratch = FloatArray(3)
    private val spriteDynScratch = FloatArray(3)
    private val weaponDynScratch = FloatArray(3)
    private val asciiBuilder = StringBuilder(GRID_H * (GRID_W + 1))

    // Multi-core column raycasting pool (calling thread + up to 2 daemon workers = 3 parallel stripes)
    private val raycastStripeCount = Runtime.getRuntime().availableProcessors().coerceIn(1, 3)
    private val raycastDynRgb = Array(raycastStripeCount) { FloatArray(3) }
    private val raycastPool: ExecutorService? = if (raycastStripeCount > 1) {
        Executors.newFixedThreadPool(raycastStripeCount - 1) { r ->
            Thread(r, "DoomRaycastWorker").apply { isDaemon = true }
        }
    } else {
        null
    }

    private var mapW = 24
    private var mapH = 24
    private var map = Array(mapH) { IntArray(mapW) }
    private var sectors = DoomMissionCatalog.missions[0].buildSectors()
    private val doorStates = HashMap<Int, DoorState>()
    private val dynamicLights = DoomDynamicLights()
    private val bloomSpots = ArrayList<BloomSpot>(24)
    private var loadedAssetRevision = -1

    private var currentMissionIdx = 0
    private var playerX = 3.5
    private var playerY = 3.5
    private var playerFloorH = 0.0
    private var playerAngle = 0.0
    private var health = 100
    private var ammo = 60
    private var armor = 50
    private var totalKills = 0
    private var missionKills = 0

    private var bobPhase = 0.0
    private var muzzleFlashTicks = 0
    private var shootCooldown = 0
    private var damageFlashTicks = 0
    private var levelTransitionTicks = 0
    private var stuckTicks = 0
    private var tickCount = 0
    private var movedLastStep = true
    private var navGoalX = 3.5
    private var navGoalY = 3.5
    private var waitingAtDoor = false
    private var stuckNudgeActive = false
    private var strafeDir = 1
    private var strafeFlipTicks = 0
    private var jukeBoostTicks = 0
    private var activeCombatTargetBearing = 0f
    private var activeHasCombatTarget = false
    private var activeCombatTargetDist = 99f
    private var ownedWeaponsMask = WeaponType.PISTOL.bit
    private var activeWeapon = WeaponType.PISTOL
    private var pendingWeapon: WeaponType? = null
    private var weaponSwitchTicks = 0
    private var weaponHoldTicks = 0
    private var shotgunPumpTicks = 0
    private var overdriveTicks = 0
    private var pickupFlashTicks = 0
    private var pickupGrinTicks = 0
    private var pickupBannerText = ""
    private var pickupBannerTicks = 0
    private var yawVelocity = 0.0
    private var glanceOffset = 0.0
    private var glanceTarget = 0.0
    private var glanceTimer = 45
    private var lockedLootIdx = -1
    private var lockedLootTicks = 0
    private var activeLootLabel: String? = null
    private val navMesh = DoomNavMesh()
    private val stuckTracker = PositionStuckTracker()

    private var actionShoot = false
    private var actionForward = false
    private var actionTurnLeft = false
    private var actionTurnRight = false

    private val enemies = mutableListOf<Enemy>()
    private val keycards = mutableListOf<KeycardState>()
    private val pickups = mutableListOf<Pickup>()
    private val barrels = mutableListOf<Barrel>()
    private val projectiles = mutableListOf<Projectile>()
    private val particles = mutableListOf<Particle>()

    val wadLoaded: Boolean

    init {
        val wadFile = File(context.filesDir, wadAssetName)
        wadLoaded = runCatching {
            if (!wadFile.exists()) {
                context.assets.open(wadAssetName).use { input ->
                    wadFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
            wadFile.exists() && wadFile.length() > 0L
        }.getOrDefault(false)
        FreedoomRepoSync.ensureLoadedIfCached(context)
        loadMission(0, resetTotals = true)
    }

    private fun computeFocalPx(w: Int, vh: Int): Double {
        return max(w * 0.72, vh * 0.48)
    }

    /**
     * Dynamically adapts the internal raycaster resolution to match the target surface/container
     * aspect ratio (portrait or landscape) within a fast CPU pixel budget so live wallpaper and
     * home screen widgets stay fluid on high-DPI phones with zero letterboxing.
     */
    @Synchronized
    fun setViewportSize(
        targetWidth: Int,
        targetHeight: Int,
        maxPixels: Int = 68_000,
        exactSize: Boolean = false
    ) {
        if (targetWidth <= 0 || targetHeight <= 0) return
        val aspect = (targetWidth.toDouble() / targetHeight.toDouble()).coerceIn(0.35, 3.40)

        val newInternalW: Int
        val newInternalH: Int
        if (exactSize) {
            newInternalW = ((targetWidth.coerceIn(144, 384) + 1) / 2) * 2
            newInternalH = ((targetHeight.coerceIn(96, 384) + 1) / 2) * 2
        } else {
            val budget = maxPixels.coerceIn(22_000, 120_000)
            var idealH = sqrt(budget / aspect)
            var idealW = idealH * aspect

            // Scale BOTH axes together when hitting min/max bounds so aspect ratio stays exact
            val minW = 192.0
            val minH = 120.0
            val maxW = 384.0
            val maxH = 420.0

            if (idealW < minW) {
                val s = minW / idealW
                idealW *= s
                idealH *= s
            }
            if (idealH < minH) {
                val s = minH / idealH
                idealW *= s
                idealH *= s
            }
            if (idealW > maxW) {
                val s = maxW / idealW
                idealW *= s
                idealH *= s
            }
            if (idealH > maxH) {
                val s = maxH / idealH
                idealW *= s
                idealH *= s
            }

            newInternalW = ((idealW.roundToInt().coerceIn(160, 384) + 1) / 2) * 2
            newInternalH = ((idealH.roundToInt().coerceIn(112, 420) + 1) / 2) * 2
        }

        // Always >= 26px so the classic DOOM status bar never drops below DoomStatusBar's minimum height
        val newHudH = if (aspect >= 1.0) {
            (newInternalH * 0.17).roundToInt().coerceIn(26, 36)
        } else {
            (newInternalW * 0.16).roundToInt().coerceIn(26, 34)
        }

        if (newInternalW == internalW && newInternalH == internalH && newHudH == hudH) return

        internalW = newInternalW
        internalH = newInternalH
        hudH = newHudH
        viewH = (internalH - hudH).coerceAtLeast(68)
        outputW = internalW
        outputH = internalH
        focalPx = computeFocalPx(internalW, viewH)

        internalPixels = IntArray(internalW * internalH)
        zBuffer = FloatArray(internalW) { 8f }
        depthInternal = FloatArray(internalW * internalH)
    }

    @Synchronized
    fun reset() {
        loadMission(currentMissionIdx, resetTotals = false)
    }

    @Synchronized
    fun selectMission(index: Int) {
        val safeIdx = ((index % DoomMissionCatalog.missions.size) + DoomMissionCatalog.missions.size) %
            DoomMissionCatalog.missions.size
        loadMission(safeIdx, resetTotals = false)
    }

    @Synchronized
    fun nextMission() {
        val total = DoomMissionCatalog.missions.size.coerceAtLeast(1)
        loadMission((currentMissionIdx + 1) % total, resetTotals = false)
    }

    private fun loadMission(index: Int, resetTotals: Boolean) {
        val missionsList = DoomMissionCatalog.missions
        currentMissionIdx = index.coerceIn(0, missionsList.lastIndex)
        loadedAssetRevision = DoomTextures.assetRevision
        val mission = missionsList[currentMissionIdx]
        mapH = mission.map.size
        mapW = mission.map[0].size
        map = Array(mapH) { r -> IntArray(mapW) { c -> mission.map[r][c] } }
        sectors = mission.buildSectors()
        dynamicLights.resizeIfNeeded(mapW, mapH)
        doorStates.clear()
        for (r in 0 until mapH) {
            for (c in 0 until mapW) {
                if (map[r][c] == 4) {
                    doorStates[r * mapW + c] = DoorState(openFrac = 0f, opening = false, holdTicks = 0)
                }
            }
        }
        playerX = mission.spawn.x
        playerY = mission.spawn.y
        playerFloorH = sectors.floorH[floor(playerY).toInt().coerceIn(0, mapH - 1)][floor(playerX).toInt().coerceIn(0, mapW - 1)]
        playerAngle = mission.spawnAngle

        if (resetTotals) {
            health = 100
            ammo = 60
            armor = 50
            totalKills = 0
            ownedWeaponsMask = WeaponType.PISTOL.bit
            activeWeapon = WeaponType.PISTOL
        } else {
            health = max(health, 80)
            ammo = max(ammo, 45)
        }
        missionKills = 0
        bobPhase = 0.0
        muzzleFlashTicks = 0
        shootCooldown = 0
        damageFlashTicks = 0
        levelTransitionTicks = 0
        stuckTicks = 0
        tickCount = 0
        movedLastStep = true
        navGoalX = playerX
        navGoalY = playerY
        waitingAtDoor = false
        stuckNudgeActive = false
        strafeDir = 1
        strafeFlipTicks = 0
        jukeBoostTicks = 0
        activeCombatTargetBearing = 0f
        activeHasCombatTarget = false
        activeCombatTargetDist = 99f
        pendingWeapon = null
        weaponSwitchTicks = 0
        weaponHoldTicks = 0
        shotgunPumpTicks = 0
        overdriveTicks = 0
        pickupFlashTicks = 0
        pickupGrinTicks = 0
        pickupBannerText = ""
        pickupBannerTicks = 0
        yawVelocity = 0.0
        glanceOffset = 0.0
        glanceTarget = 0.0
        glanceTimer = 45
        lockedLootIdx = -1
        lockedLootTicks = 0
        activeLootLabel = null
        stuckTracker.reset(playerX, playerY, 0)
        actionShoot = false
        actionForward = false
        actionTurnLeft = false
        actionTurnRight = false

        keycards.clear()
        mission.keycards.forEach { keycards.add(KeycardState(it, collected = false)) }

        enemies.clear()
        mission.enemies.forEachIndexed { i, spec ->
            enemies.add(
                Enemy(
                    x = spec.x,
                    y = spec.y,
                    hp = spec.hp,
                    maxHp = spec.hp,
                    speed = spec.speed,
                    isBoss = spec.isBoss,
                    kind = spec.kind,
                    cooldown = 20 + i * 7,
                    phase = i * 0.9
                )
            )
        }

        pickups.clear()
        mission.pickups.forEach { spec ->
            pickups.add(Pickup(spec.x, spec.y, spec.kind))
        }

        projectiles.clear()
        particles.clear()

        if (mission.barrels.isNotEmpty()) {
            barrels.clear()
            mission.barrels.forEach { pt -> barrels.add(Barrel(pt.x, pt.y)) }
        } else {
            spawnBarrelsForMission(mission)
        }

        // Build full 6-layer NavMesh (walkability/height, clearance, hazards/chokepoints, regions/portals)
        navMesh.rebuild(map, sectors, barrels.map { GridPoint(it.x, it.y) })
    }

    private fun spawnBarrelsForMission(mission: DoomMission) {
        barrels.clear()
        for (r in 2 until mapH - 2) {
            for (c in 2 until mapW - 2) {
                if (barrels.size >= 3) return
                if (map[r][c] != 0) continue
                val wx = c + 0.5
                val wy = r + 0.5
                if (distSq(wx, wy, mission.spawn.x, mission.spawn.y) < 6.0) continue
                if (distSq(wx, wy, mission.exit.x, mission.exit.y) < 4.5) continue
                if (keycards.any { distSq(wx, wy, it.spec.x, it.spec.y) < 2.2 }) continue
                if (pickups.any { distSq(wx, wy, it.x, it.y) < 1.8 }) continue
                if (enemies.any { distSq(wx, wy, it.x, it.y) < 1.6 }) continue
                if (barrels.any { distSq(wx, wy, it.x, it.y) < 12.0 }) continue

                var wallAdj = false
                var doorAdj = false
                var openNeighbors = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val t = map[r + dy][c + dx]
                        if (t == 4) doorAdj = true
                        if (t == 0) openNeighbors++
                        if ((dx == 0 || dy == 0) && t in 1..3) wallAdj = true
                    }
                }
                if (wallAdj && !doorAdj && openNeighbors >= 4 && ((r * 7 + c * 13 + currentMissionIdx) % 5 == 0)) {
                    barrels.add(Barrel(wx, wy))
                }
            }
        }
    }

    private fun distSq(x0: Double, y0: Double, x1: Double, y1: Double): Double {
        val dx = x0 - x1
        val dy = y0 - y1
        return dx * dx + dy * dy
    }

    @Synchronized
    fun applyAction(action: IntArray) {
        actionShoot = action.getOrElse(0) { 0 } != 0
        actionForward = action.getOrElse(1) { 0 } != 0
        actionTurnLeft = action.getOrElse(2) { 0 } != 0
        actionTurnRight = action.getOrElse(3) { 0 } != 0

        if (actionForward) {
            stuckTicks++
            if (stuckTicks >= 12) {
                tryOpenNearbyDoor()
                if (stuckTicks >= 36) stuckTicks = 0
            }
        } else {
            stuckTicks = 0
        }
    }

    @Synchronized
    fun captureNavMeshOverlay(): DoomNavMesh.NavMeshOverlayData {
        return navMesh.buildOverlaySnapshot(playerX, playerY, navGoalX, navGoalY)
    }

    /**
     * Advances simulation physics & AI navigation by one tick without raycasting pixels.
     * Used by the standalone home-screen widget to step multiple gameplay ticks per visible frame
     * at a fraction of the CPU cost.
     */
    @Synchronized
    fun stepSimulationOnly(): FrameData {
        if (loadedAssetRevision != DoomTextures.assetRevision) {
            loadMission(0, resetTotals = true)
        }
        tickCount++
        updateSimulation()
        return buildFrameMetadata()
    }

    @Synchronized
    fun nextFrame(gpuPostProcess: Boolean = false): FrameData {
        if (loadedAssetRevision != DoomTextures.assetRevision) {
            // Auto-start cleanly at Map 1 whenever a new WAD campaign is loaded
            loadMission(0, resetTotals = true)
        }
        tickCount++
        updateSimulation()
        renderFrame(gpuPostProcess)
        downsampleDepthAndAscii()
        return buildFrameMetadata()
    }

    @Synchronized
    fun close() {
        runCatching { raycastPool?.shutdownNow() }
    }

    private fun buildFrameMetadata(): FrameData {
        val mission = DoomMissionCatalog.missions[currentMissionIdx]
        val keysDone = keycards.count { it.collected }
        val keysTotal = keycards.size
        val exitUnlocked = isExitUnlocked(mission)
        navMesh.computeFlowField(playerX, playerY)
        val objTarget = selectPlayerNavigationTarget(mission, exitUnlocked)
        val route = navMesh.extractRouteTo(playerX, playerY, objTarget.x, objTarget.y) { x0, y0, x1, y1 ->
            hasWideWalkableCorridor(x0, y0, x1, y1)
        }
        navGoalX = route.goalX
        navGoalY = route.goalY
        val bearingError = normalizeAngle(atan2(navGoalY - playerY, navGoalX - playerX) - playerAngle).toFloat()
        val postCombat = scanBestCombatTarget()
        activeHasCombatTarget = postCombat != null
        activeCombatTargetBearing = (postCombat?.bearingErr ?: 0.0).toFloat()
        activeCombatTargetDist = (postCombat?.dist ?: 99.0).toFloat()
        val objSummary = buildObjectiveSummary(mission, keysDone, keysTotal, exitUnlocked)

        var minCenterWall = 16.0f
        var leftSum = 0.0f
        var leftCount = 0
        var rightSum = 0.0f
        var rightCount = 0
        val cStart = (internalW * 0.485f).toInt()
        val cEnd = (internalW * 0.515f).toInt().coerceAtLeast(cStart + 1)
        val lEnd = (internalW * 0.30f).toInt().coerceAtLeast(1)
        val rStart = (internalW * 0.70f).toInt().coerceAtMost(internalW - 1)
        for (x in 0 until internalW) {
            val d = zBuffer[x]
            if (x in cStart..cEnd && d < minCenterWall) minCenterWall = d
            if (x < lEnd) {
                leftSum += d
                leftCount++
            } else if (x >= rStart) {
                rightSum += d
                rightCount++
            }
        }
        val leftWall = if (leftCount > 0) leftSum / leftCount else 8.0f
        val rightWall = if (rightCount > 0) rightSum / rightCount else 8.0f

        return FrameData(
            argbPixels = internalPixels,
            width = outputW,
            height = outputH,
            depthBuffer = depthBuffer,
            asciiFrame = buildAsciiString(),
            health = health,
            ammo = ammo,
            armor = armor,
            kills = totalKills,
            missionIndex = currentMissionIdx,
            missionCode = mission.code,
            missionTitle = mission.title,
            objectiveSummary = objSummary,
            keycardsCollected = keysDone,
            keycardsTotal = keysTotal,
            missionKills = missionKills,
            requiredKills = mission.requiredKills,
            exitUnlocked = exitUnlocked,
            levelCompleteBanner = levelTransitionTicks > 0,
            objectiveBearingError = bearingError,
            movedLastStep = movedLastStep,
            centerWallDist = minCenterWall,
            leftWallDist = leftWall,
            rightWallDist = rightWall,
            waitingAtDoor = waitingAtDoor,
            stuckNudgeActive = stuckNudgeActive,
            combatTargetBearing = activeCombatTargetBearing,
            hasCombatTarget = activeHasCombatTarget,
            combatTargetDist = activeCombatTargetDist,
            activeWeaponLabel = activeWeapon.label,
            navDiagnostics = navMesh.diagnostics,
            damageFlashStrength = if (damageFlashTicks > 0) (damageFlashTicks / 6f).coerceIn(0.35f, 1f) else 0f,
            pickupFlashStrength = if (pickupFlashTicks > 0) (pickupFlashTicks / 10f).coerceIn(0f, 1f) else 0f,
            overdrivePulse = if (overdriveTicks > 0) (0.55f + 0.35f * sin(tickCount * 0.25).toFloat()).coerceIn(0.2f, 1f) else 0f,
            viewportHeightRatio = viewH.toFloat() / internalH.coerceAtLeast(1)
        )
    }

    private fun isExitUnlocked(mission: DoomMission): Boolean {
        return keycards.all { it.collected } && missionKills >= mission.requiredKills
    }

    private fun currentObjectiveTarget(mission: DoomMission, exitUnlocked: Boolean): GridPoint {
        var nearestKey: KeycardState? = null
        var bestKeyCost = Float.POSITIVE_INFINITY
        for (k in keycards) {
            if (k.collected) continue
            val cost = navMesh.navDistanceTo(k.spec.x, k.spec.y)
            if (cost < bestKeyCost) {
                bestKeyCost = cost
                nearestKey = k
            }
        }
        if (nearestKey != null) {
            return GridPoint(nearestKey.spec.x, nearestKey.spec.y)
        }

        if (missionKills < mission.requiredKills) {
            var nearestEnemy: Enemy? = null
            var bestEnemyCost = Float.POSITIVE_INFINITY
            for (e in enemies) {
                if (e.hp <= 0) continue
                val cost = navMesh.navDistanceTo(e.x, e.y)
                if (cost < bestEnemyCost) {
                    bestEnemyCost = cost
                    nearestEnemy = e
                }
            }
            if (nearestEnemy != null) {
                return GridPoint(nearestEnemy.x, nearestEnemy.y)
            }
        }

        return mission.exit
    }

    private fun pickupDisplayName(kind: Int): String = when (kind) {
        PickupKind.MEDIKIT -> "MEDIKIT"
        PickupKind.AMMO_CLIP -> "AMMO"
        PickupKind.GREEN_ARMOR -> "ARMOR"
        PickupKind.SHOTGUN -> "SHOTGUN"
        PickupKind.CHAINGUN -> "CHAINGUN"
        PickupKind.PLASMA_RIFLE -> "PLASMA RIFLE"
        PickupKind.SOUL_SPHERE -> "SOUL SPHERE"
        PickupKind.MEGA_ARMOR -> "MEGA ARMOR"
        PickupKind.BERSERK_PACK -> "BERSERK"
        else -> "SUPPLY"
    }

    private fun canBenefitFromPickup(kind: Int): Boolean = when (kind) {
        PickupKind.MEDIKIT -> health < 100
        PickupKind.AMMO_CLIP -> ammo < 160
        PickupKind.GREEN_ARMOR -> armor < 100
        PickupKind.MEGA_ARMOR -> armor < 200
        PickupKind.SOUL_SPHERE -> health < 200
        PickupKind.BERSERK_PACK -> health < 100 || overdriveTicks < 120
        PickupKind.SHOTGUN -> (ownedWeaponsMask and WeaponType.SHOTGUN.bit) == 0 || ammo < 150
        PickupKind.CHAINGUN -> (ownedWeaponsMask and WeaponType.CHAINGUN.bit) == 0 || ammo < 150
        PickupKind.PLASMA_RIFLE -> (ownedWeaponsMask and WeaponType.PLASMA.bit) == 0 || ammo < 150
        else -> false
    }

    private fun evaluatePickupUtility(p: Pickup, navDist: Float): Float {
        if (p.respawnTicks > 0 || !navDist.isFinite() || !canBenefitFromPickup(p.kind)) return 0f
        return when (p.kind) {
            PickupKind.SHOTGUN -> {
                val unowned = (ownedWeaponsMask and WeaponType.SHOTGUN.bit) == 0
                when {
                    unowned && navDist <= 18f -> 110f - navDist * 3.5f
                    ammo < 45 && navDist <= 8f -> 58f - navDist * 4.5f
                    navDist <= 3.5f -> 45f - navDist * 5f
                    else -> 0f
                }
            }
            PickupKind.CHAINGUN -> {
                val unowned = (ownedWeaponsMask and WeaponType.CHAINGUN.bit) == 0
                when {
                    unowned && navDist <= 18f -> 118f - navDist * 3.5f
                    ammo < 55 && navDist <= 9f -> 64f - navDist * 4.5f
                    navDist <= 3.5f -> 48f - navDist * 5f
                    else -> 0f
                }
            }
            PickupKind.PLASMA_RIFLE -> {
                val unowned = (ownedWeaponsMask and WeaponType.PLASMA.bit) == 0
                when {
                    unowned && navDist <= 20f -> 132f - navDist * 3.5f
                    ammo < 65 && navDist <= 9f -> 70f - navDist * 4.5f
                    navDist <= 3.8f -> 52f - navDist * 5f
                    else -> 0f
                }
            }
            PickupKind.SOUL_SPHERE -> when {
                health < 60 && navDist <= 18f -> 145f - navDist * 4.0f
                health < 175 && navDist <= 13f -> 104f - navDist * 4.5f
                navDist <= 4.0f -> 68f - navDist * 6f
                else -> 0f
            }
            PickupKind.MEGA_ARMOR -> when {
                armor < 70 && navDist <= 15f -> 106f - navDist * 4.2f
                armor < 165 && navDist <= 11f -> 88f - navDist * 4.8f
                navDist <= 3.8f -> 60f - navDist * 6f
                else -> 0f
            }
            PickupKind.BERSERK_PACK -> when {
                health < 55 && navDist <= 16f -> 136f - navDist * 4.0f
                overdriveTicks == 0 && navDist <= 12f -> 94f - navDist * 4.6f
                navDist <= 3.8f -> 58f - navDist * 6f
                else -> 0f
            }
            PickupKind.MEDIKIT -> when {
                health < 45 && navDist <= 16f -> 140f - navDist * 4.5f
                health < 72 && navDist <= 10.5f -> 92f - navDist * 5.2f
                health < 88 && navDist <= 5.5f -> 62f - navDist * 6.5f
                else -> 0f
            }
            PickupKind.GREEN_ARMOR -> when {
                armor < 35 && navDist <= 11f -> 84f - navDist * 5.0f
                armor < 75 && navDist <= 7.0f -> 64f - navDist * 5.8f
                else -> 0f
            }
            PickupKind.AMMO_CLIP -> when {
                ammo < 24 && navDist <= 15f -> 112f - navDist * 4.5f
                ammo < 55 && navDist <= 8.5f -> 72f - navDist * 5.5f
                ammo < 95 && navDist <= 3.6f -> 46f - navDist * 7.0f
                else -> 0f
            }
            else -> 0f
        }
    }

    private fun selectPlayerNavigationTarget(mission: DoomMission, exitUnlocked: Boolean): GridPoint {
        val baseObjective = currentObjectiveTarget(mission, exitUnlocked)

        // Keep sticky commitment to a chosen loot item until grabbed or expired
        if (lockedLootIdx in pickups.indices && lockedLootTicks > 0) {
            val locked = pickups[lockedLootIdx]
            val lockedDist = navMesh.navDistanceTo(locked.x, locked.y)
            if (evaluatePickupUtility(locked, lockedDist) > 12f) {
                activeLootLabel = pickupDisplayName(locked.kind)
                return GridPoint(locked.x, locked.y)
            } else {
                lockedLootIdx = -1
                lockedLootTicks = 0
            }
        }

        // If right next to the unlocked exit or an uncollected keycard, finish that first unless critically hurt
        val objNavDist = navMesh.navDistanceTo(baseObjective.x, baseObjective.y)
        val urgencyThreshold = if (objNavDist < 3.0f && health >= 55) 95f else 28f

        var bestIdx = -1
        var bestScore = urgencyThreshold
        for (i in pickups.indices) {
            val p = pickups[i]
            if (p.respawnTicks > 0) continue
            val navDist = navMesh.navDistanceTo(p.x, p.y)
            val score = evaluatePickupUtility(p, navDist)
            if (score > bestScore) {
                bestScore = score
                bestIdx = i
            }
        }

        if (bestIdx >= 0) {
            lockedLootIdx = bestIdx
            lockedLootTicks = 95
            val chosen = pickups[bestIdx]
            activeLootLabel = pickupDisplayName(chosen.kind)
            return GridPoint(chosen.x, chosen.y)
        }

        activeLootLabel = null
        return baseObjective
    }

    private fun buildObjectiveSummary(
        mission: DoomMission,
        keysDone: Int,
        keysTotal: Int,
        exitUnlocked: Boolean
    ): String {
        if (levelTransitionTicks > 0) return "${mission.code} CLEARED - ADVANCING"
        val loot = activeLootLabel
        if (loot != null) return "LOOT: Grabbing $loot (${activeWeapon.label})"
        val nextKey = keycards.firstOrNull { !it.collected }
        return when {
            nextKey != null -> "OBJ: Recover ${nextKey.spec.label} ($keysDone/$keysTotal)"
            missionKills < mission.requiredKills ->
                "OBJ: Neutralize hostiles ($missionKills/${mission.requiredKills})"
            exitUnlocked -> "OBJ: Reach ${mission.code} EXIT portal"
            else -> "OBJ: Secure sector"
        }
    }

    private fun updateSimulation() {
        val mission = DoomMissionCatalog.missions[currentMissionIdx]

        if (levelTransitionTicks > 0) {
            levelTransitionTicks--
            if (levelTransitionTicks == 0) {
                val nextIdx = (currentMissionIdx + 1) % DoomMissionCatalog.missions.size
                loadMission(nextIdx, resetTotals = false)
            }
            return
        }

        // Tick timers for arsenal, powerups, and feedback effects
        if (lockedLootTicks > 0) lockedLootTicks--
        if (jukeBoostTicks > 0) jukeBoostTicks--
        if (weaponHoldTicks > 0) weaponHoldTicks--
        if (shotgunPumpTicks > 0) shotgunPumpTicks--
        if (overdriveTicks > 0) overdriveTicks--
        if (pickupFlashTicks > 0) pickupFlashTicks--
        if (pickupGrinTicks > 0) pickupGrinTicks--
        if (pickupBannerTicks > 0) pickupBannerTicks--

        if (weaponSwitchTicks > 0) {
            weaponSwitchTicks--
            if (weaponSwitchTicks == 5 && pendingWeapon != null) {
                activeWeapon = pendingWeapon!!
                pendingWeapon = null
            }
        }

        // Update NavMesh route (integrating player-like looting for weapons, health, powerups, armor & ammo)
        navMesh.computeFlowField(playerX, playerY)
        val earlyTarget = selectPlayerNavigationTarget(mission, isExitUnlocked(mission))
        val route = navMesh.extractRouteTo(playerX, playerY, earlyTarget.x, earlyTarget.y) { x0, y0, x1, y1 ->
            hasWideWalkableCorridor(x0, y0, x1, y1)
        }
        navGoalX = route.goalX
        navGoalY = route.goalY
        tryOpenNearbyDoor(route)
        waitingAtDoor = isWaitingForOpeningDoor(route)

        val combatTarget = scanBestCombatTarget()
        val engageCombat = combatTarget != null && !stuckNudgeActive &&
            (combatTarget.dist < 6.0 || abs(combatTarget.bearingErr) < 0.92)

        // Smart arsenal selection like a seasoned DOOM player
        if (combatTarget != null) {
            chooseBestWeaponForCombat(combatTarget)
        } else if (activeWeapon == WeaponType.PISTOL && weaponSwitchTicks == 0 && ammo >= 12) {
            // Keep our best acquired primary weapon out while exploring
            val explorePref = when {
                (ownedWeaponsMask and WeaponType.SHOTGUN.bit) != 0 -> WeaponType.SHOTGUN
                (ownedWeaponsMask and WeaponType.CHAINGUN.bit) != 0 -> WeaponType.CHAINGUN
                (ownedWeaponsMask and WeaponType.PLASMA.bit) != 0 -> WeaponType.PLASMA
                else -> WeaponType.PISTOL
            }
            if (explorePref != activeWeapon) requestWeaponSwitch(explorePref)
        }

        strafeFlipTicks++
        val flipPeriod = if (jukeBoostTicks > 0) 28 else 46
        if (strafeFlipTicks >= flipPeriod) {
            strafeDir = -strafeDir
            strafeFlipTicks = 0
        }

        val navDx = navGoalX - playerX
        val navDy = navGoalY - playerY
        val navDist = sqrt(navDx * navDx + navDy * navDy)
        val navDirX = if (navDist > 1e-4) navDx / navDist else cos(playerAngle)
        val navDirY = if (navDist > 1e-4) navDy / navDist else sin(playerAngle)
        val navYaw = atan2(navDirY, navDirX)

        val prevX = playerX
        val prevY = playerY

        // Unified movement vector (NavMesh forward + combat circle-strafe + shotgun pump footwork + fireball dodging)
        val (dodgeX, dodgeY) = computeProjectileDodgeVector()
        val speedBoost = (if (overdriveTicks > 0) 1.10 else 1.0) * (if (jukeBoostTicks > 0) 1.08 else 1.0)
        var moveVecX = 0.0
        var moveVecY = 0.0
        var targetSpeed = 0.0

        if (waitingAtDoor) {
            moveVecX = navDirX
            moveVecY = navDirY
            targetSpeed = 0.045
        } else if (engageCombat && combatTarget != null) {
            val edx = combatTarget.x - playerX
            val edy = combatTarget.y - playerY
            val eLen = sqrt(edx * edx + edy * edy).coerceAtLeast(1e-4)
            val eDirX = edx / eLen
            val eDirY = edy / eLen
            var tanX = -eDirY * strafeDir
            var tanY = eDirX * strafeDir
            if (!canStandAt(playerX + tanX * 0.25, playerY + tanY * 0.25)) {
                strafeDir = -strafeDir
                tanX = -eDirY * strafeDir
                tanY = eDirX * strafeDir
            }

            // If low on health and actively hunting a medikit/powerup, prioritize reaching it while firing
            val urgentLootRun = activeLootLabel != null && health < 55
            val pumpingShotgunClose = activeWeapon == WeaponType.SHOTGUN && shotgunPumpTicks > 0 && combatTarget.dist < 2.9

            when {
                urgentLootRun -> {
                    moveVecX = navDirX * 0.95 + tanX * 0.42 + dodgeX * 1.05
                    moveVecY = navDirY * 0.95 + tanY * 0.42 + dodgeY * 1.05
                    targetSpeed = 0.132 * speedBoost
                }
                combatTarget.dist < 1.95 || pumpingShotgunClose -> {
                    // Close-quarters backpedal & circle-strafe rhythm
                    moveVecX = -eDirX * 0.58 + tanX * 0.92 + dodgeX * 0.95
                    moveVecY = -eDirY * 0.58 + tanY * 0.92 + dodgeY * 0.95
                    targetSpeed = 0.118 * speedBoost
                }
                combatTarget.dist <= 5.2 -> {
                    // Optimal combat pocket: circle-strafe + steady NavMesh drift toward loot/objectives
                    moveVecX = tanX * 0.85 + navDirX * 0.56 + dodgeX * 0.95
                    moveVecY = tanY * 0.85 + navDirY * 0.56 + dodgeY * 0.95
                    targetSpeed = 0.122 * speedBoost
                }
                else -> {
                    moveVecX = navDirX * 0.88 + tanX * 0.36 + dodgeX * 0.85
                    moveVecY = navDirY * 0.88 + tanY * 0.36 + dodgeY * 0.85
                    targetSpeed = 0.130 * speedBoost
                }
            }
        } else {
            val navAngleErr = abs(normalizeAngle(navYaw - playerAngle))
            val turnScale = if (navAngleErr > 1.95) 0.55 else if (navAngleErr > 1.10) 0.82 else 1.0
            moveVecX = navDirX + dodgeX * 0.80
            moveVecY = navDirY + dodgeY * 0.80
            targetSpeed = 0.132 * turnScale * speedBoost
        }

        val vecLen = sqrt(moveVecX * moveVecX + moveVecY * moveVecY)
        if (vecLen > 1e-4 && targetSpeed > 0.0) {
            moveWithWallSliding((moveVecX / vecLen) * targetSpeed, (moveVecY / vecLen) * targetSpeed)
            bobPhase += 0.32
        } else {
            bobPhase *= 0.85
        }

        val stepDisp = sqrt((playerX - prevX) * (playerX - prevX) + (playerY - prevY) * (playerY - prevY))
        val activelyDueling = combatTarget != null && combatTarget.dist < 5.5

        // Position-tracking watchdog + 3-tier escalating nudge & escape script
        val nudge = stuckTracker.trackAndNudge(
            playerX = playerX,
            playerY = playerY,
            stepDisp = stepDisp,
            wantToMove = !waitingAtDoor,
            waitingAtDoor = waitingAtDoor,
            activelyDueling = activelyDueling,
            currentKills = totalKills,
            goalX = navGoalX,
            goalY = navGoalY,
            navMesh = navMesh,
            isWalkable = { x, y -> isWalkable(x, y) },
            canStandAt = { x, y -> canStandAt(x, y) }
        )
        playerX = nudge.newX
        playerY = nudge.newY
        stuckNudgeActive = nudge.nudgeActive
        if (nudge.requestedDoorOpen) {
            tryOpenNearbyDoor(route)
        }

        // Human-like curiosity room-glance when cruising open hallways safely
        if (!engageCombat && !waitingAtDoor && !nudge.nudgeActive && navDist > 2.0) {
            glanceTimer--
            if (glanceTimer <= 0) {
                glanceTimer = 42 + ((tickCount * 17) % 52)
                glanceTarget = when ((tickCount / 23) % 4) {
                    0 -> 0.17
                    1 -> -0.17
                    2 -> 0.08
                    else -> 0.0
                }
            }
            glanceOffset += (glanceTarget - glanceOffset) * 0.07
        } else {
            glanceOffset *= 0.72
            glanceTarget = 0.0
        }

        // Single unified smooth S-curve mouse-like yaw controller incorporating automatic 1.3M SLM steering
        val slmYawNudge = when {
            nudge.nudgeActive || waitingAtDoor -> 0.0
            actionTurnLeft && !actionTurnRight -> -0.14
            actionTurnRight && !actionTurnLeft -> 0.14
            else -> 0.0
        }
        val desiredYaw = when {
            nudge.nudgeActive && nudge.desiredEscapeYaw != null -> nudge.desiredEscapeYaw
            engageCombat && combatTarget != null -> normalizeAngle(atan2(combatTarget.y - playerY, combatTarget.x - playerX) + slmYawNudge * 0.45)
            else -> normalizeAngle(navYaw + glanceOffset + slmYawNudge)
        }
        if (nudge.snapYaw) {
            playerAngle = desiredYaw
            yawVelocity = 0.0
        } else {
            val yawErr = normalizeAngle(desiredYaw - playerAngle)
            val maxYawRate = if (engageCombat) 0.18 else 0.145
            val targetYawVel = (yawErr * 0.46).coerceIn(-maxYawRate, maxYawRate)
            yawVelocity += (targetYawVel - yawVelocity) * 0.48
            playerAngle = normalizeAngle(playerAngle + yawVelocity.coerceIn(-maxYawRate, maxYawRate))
        }

        val totalDisp = sqrt((playerX - prevX) * (playerX - prevX) + (playerY - prevY) * (playerY - prevY))
        movedLastStep = totalDisp > 0.018 || waitingAtDoor

        for (b in barrels) {
            if (b.explodeTicks > 0) b.explodeTicks--
        }

        val pCellX = floor(playerX).toInt().coerceIn(0, mapW - 1)
        val pCellY = floor(playerY).toInt().coerceIn(0, mapH - 1)
        val targetFloorH = sectors.floorH[pCellY][pCellX]
        playerFloorH += (targetFloorH - playerFloorH) * 0.25

        if (shootCooldown > 0) shootCooldown--
        if (muzzleFlashTicks > 0) muzzleFlashTicks--
        if (damageFlashTicks > 0) damageFlashTicks--

        val postTurnAimErr = if (combatTarget != null) {
            abs(normalizeAngle(atan2(combatTarget.y - playerY, combatTarget.x - playerX) - playerAngle))
        } else {
            99.0
        }
        val aimTolerance = if (activeWeapon == WeaponType.SHOTGUN) 0.38 else 0.32
        val wantShoot = actionShoot || (combatTarget != null && postTurnAimErr < aimTolerance)
        if (wantShoot && shootCooldown == 0 && weaponSwitchTicks == 0 && ammo > 0) {
            fireActiveWeapon()
        } else if (ammo == 0 && tickCount % 75 == 0) {
            ammo = 24
        }

        for (k in keycards) {
            if (k.collected) continue
            val dx = playerX - k.spec.x
            val dy = playerY - k.spec.y
            if (dx * dx + dy * dy < 0.72) {
                k.collected = true
                pickupFlashTicks = 6
                pickupGrinTicks = 28
                pickupBannerText = "GOT ${k.spec.label.uppercase()}!"
                pickupBannerTicks = 80
            }
        }

        if (isExitUnlocked(mission)) {
            val dx = playerX - mission.exit.x
            val dy = playerY - mission.exit.y
            if (dx * dx + dy * dy < 0.85) {
                levelTransitionTicks = 36
                return
            }
        }

        for ((key, ds) in doorStates) {
            val r = key / mapW
            val c = key % mapW
            val dx = playerX - (c + 0.5)
            val dy = playerY - (r + 0.5)
            val nearPlayer = dx * dx + dy * dy <= 2.6
            val inDoorway = abs(dx) < 0.78 && abs(dy) < 0.78
            if (inDoorway) {
                ds.opening = true
                ds.holdTicks = 170
                ds.openFrac = max(ds.openFrac, 0.70f)
            } else if (ds.opening) {
                if (ds.openFrac < 1.0f) {
                    ds.openFrac = min(1.0f, ds.openFrac + 0.10f)
                } else if (ds.holdTicks > 0 && !nearPlayer) {
                    ds.holdTicks--
                } else if (!nearPlayer && ds.holdTicks <= 0) {
                    ds.opening = false
                }
            } else if (ds.openFrac > 0f) {
                if (nearPlayer) {
                    ds.opening = true
                    ds.holdTicks = 170
                } else {
                    ds.openFrac = max(0f, ds.openFrac - 0.06f)
                }
            }
            map[r][c] = if (ds.openFrac >= 0.65f) 0 else 4
        }

        for (i in pickups.indices) {
            val p = pickups[i]
            if (p.respawnTicks > 0) {
                p.respawnTicks--
                continue
            }
            val dx = playerX - p.x
            val dy = playerY - p.y
            if (dx * dx + dy * dy < 0.76 && canBenefitFromPickup(p.kind)) {
                collectPickup(p)
                if (lockedLootIdx == i) {
                    lockedLootIdx = -1
                    lockedLootTicks = 0
                    activeLootLabel = null
                }
            }
        }

        for (e in enemies) {
            if (e.hp <= 0) {
                if (e.deadTicks > 0) e.deadTicks--
                continue
            }
            if (e.hurtTicks > 0) e.hurtTicks--
            e.phase += 0.14

            val dx = playerX - e.x
            val dy = playerY - e.y
            val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001)

            if (dist < 10.5 && hasLineOfSight(e.x, e.y, playerX, playerY)) {
                if (dist > 1.8) {
                    val stepX = (dx / dist) * e.speed
                    val stepY = (dy / dist) * e.speed
                    if (isWalkable(e.x + stepX, e.y)) e.x += stepX
                    if (isWalkable(e.x, e.y + stepY)) e.y += stepY
                }
                if (e.cooldown > 0) {
                    e.cooldown--
                } else if (dist < 8.2) {
                    e.cooldown = if (e.isBoss) 34 else 45
                    if (e.kind == EnemyKind.ZOMBIE || dist < 1.35) {
                        spawnParticle(e.x + (dx / dist) * 0.25, e.y + (dy / dist) * 0.25, sectorFloorAt(e.x, e.y) + 0.45, 0.0, 0.0, 0.01, kind = 0, life = 7)
                        applyPlayerDamage(if (e.isBoss) 9 else 5)
                    } else {
                        val pSpeed = if (e.isBoss) 0.17 else 0.14
                        val ez = sectorFloorAt(e.x, e.y) + 0.48
                        val targetZ = playerFloorH + 0.48
                        val dz = targetZ - ez
                        projectiles.add(
                            Projectile(
                                x = e.x + (dx / dist) * 0.28,
                                y = e.y + (dy / dist) * 0.28,
                                z = ez,
                                vx = (dx / dist) * pSpeed,
                                vy = (dy / dist) * pSpeed,
                                vz = (dz / dist) * pSpeed,
                                isBaronPlasma = e.isBoss,
                                life = 75,
                                isPlayerPlasma = false
                            )
                        )
                    }
                }
            } else {
                val wanderAngle = e.phase * 0.35
                val wx = e.x + cos(wanderAngle) * (e.speed * 0.45)
                val wy = e.y + sin(wanderAngle) * (e.speed * 0.45)
                if (isWalkable(wx, e.y)) e.x = wx
                if (isWalkable(e.x, wy)) e.y = wy
            }
        }

        // Update 3D enemy projectiles & player Plasma Rifle bolts
        val projIter = projectiles.iterator()
        while (projIter.hasNext()) {
            val pr = projIter.next()
            pr.x += pr.vx
            pr.y += pr.vy
            pr.z += pr.vz
            pr.life--
            if (pr.isPlayerPlasma) {
                var hitSomething = false
                for (e in enemies) {
                    if (e.hp <= 0) continue
                    val hitR = if (e.isBoss) 0.58 else 0.46
                    if (distSq(pr.x, pr.y, e.x, e.y) < hitR * hitR) {
                        val dmg = if (overdriveTicks > 0) 52 else 34
                        damageEnemy(e, dmg)
                        repeat(3) { idx ->
                            spawnParticle(
                                x = pr.x,
                                y = pr.y,
                                z = pr.z,
                                vx = (idx - 1) * 0.025,
                                vy = (1 - idx) * 0.02,
                                vz = 0.02 + idx * 0.008,
                                kind = if (idx == 0) 1 else 3,
                                life = 10
                            )
                        }
                        hitSomething = true
                        break
                    }
                }
                if (!hitSomething) {
                    for (b in barrels) {
                        if (!b.intact) continue
                        if (distSq(pr.x, pr.y, b.x, b.y) < 0.45 * 0.45) {
                            detonateBarrel(b)
                            hitSomething = true
                            break
                        }
                    }
                }
                if (hitSomething) {
                    projIter.remove()
                    continue
                }
                if (pr.life <= 0 || !isWalkable(pr.x, pr.y)) {
                    spawnParticle(pr.x - pr.vx * 0.4, pr.y - pr.vy * 0.4, pr.z, 0.0, 0.0, 0.01, kind = 3, life = 9)
                    projIter.remove()
                }
            } else {
                val pDistSq = distSq(pr.x, pr.y, playerX, playerY)
                if (pDistSq < 0.28 * 0.28) {
                    applyPlayerDamage(if (pr.isBaronPlasma) 10 else 6)
                    spawnParticle(pr.x, pr.y, pr.z, 0.0, 0.0, 0.01, kind = 2, life = 9)
                    projIter.remove()
                    continue
                }
                if (pr.life <= 0 || !isWalkable(pr.x, pr.y)) {
                    spawnParticle(pr.x - pr.vx * 0.5, pr.y - pr.vy * 0.5, pr.z, 0.0, 0.0, 0.01, kind = 2, life = 10)
                    projIter.remove()
                }
            }
        }

        // Update world particles (sparks, blood splats, explosion embers, plasma bursts)
        val partIter = particles.iterator()
        while (partIter.hasNext()) {
            val pt = partIter.next()
            pt.x += pt.vx
            pt.y += pt.vy
            pt.z += pt.vz
            if (pt.kind == 1) pt.vz -= 0.008
            val floorZ = sectorFloorAt(pt.x, pt.y) + 0.06
            if (pt.z < floorZ) {
                pt.z = floorZ
                pt.vz = 0.0
                pt.vx *= 0.4
                pt.vy *= 0.4
            }
            pt.life--
            if (pt.life <= 0) partIter.remove()
        }
    }

    private fun collectPickup(p: Pickup) {
        when (p.kind) {
            PickupKind.MEDIKIT -> {
                health = min(100, health + 28)
                pickupBannerText = "PICKED UP A MEDIKIT!"
                pickupGrinTicks = max(pickupGrinTicks, 20)
                p.respawnTicks = 300
            }
            PickupKind.AMMO_CLIP -> {
                ammo = min(160, ammo + 22)
                pickupBannerText = "PICKED UP AMMO!"
                pickupGrinTicks = max(pickupGrinTicks, 14)
                p.respawnTicks = 280
            }
            PickupKind.GREEN_ARMOR -> {
                armor = max(armor, 100)
                pickupBannerText = "PICKED UP ARMOR!"
                pickupGrinTicks = max(pickupGrinTicks, 24)
                p.respawnTicks = 380
            }
            PickupKind.MEGA_ARMOR -> {
                armor = max(armor, 200)
                pickupBannerText = "GOT THE MEGA ARMOR!"
                pickupGrinTicks = max(pickupGrinTicks, 45)
                p.respawnTicks = 620
            }
            PickupKind.SOUL_SPHERE -> {
                health = min(200, health + 100)
                pickupBannerText = "SUPERCHARGE!"
                pickupGrinTicks = max(pickupGrinTicks, 52)
                p.respawnTicks = 680
            }
            PickupKind.BERSERK_PACK -> {
                health = max(health, 100)
                overdriveTicks = 460
                pickupBannerText = "BERSERK OVERDRIVE!"
                pickupGrinTicks = max(pickupGrinTicks, 55)
                p.respawnTicks = 660
            }
            PickupKind.SHOTGUN -> {
                val isNew = (ownedWeaponsMask and WeaponType.SHOTGUN.bit) == 0
                ownedWeaponsMask = ownedWeaponsMask or WeaponType.SHOTGUN.bit
                ammo = min(160, ammo + 18)
                pickupBannerText = if (isNew) "GOT THE SHOTGUN!" else "SHOTGUN SHELLS!"
                pickupGrinTicks = max(pickupGrinTicks, if (isNew) 52 else 22)
                if (isNew || activeWeapon == WeaponType.PISTOL) {
                    requestWeaponSwitch(WeaponType.SHOTGUN, force = true)
                }
                p.respawnTicks = 560
            }
            PickupKind.CHAINGUN -> {
                val isNew = (ownedWeaponsMask and WeaponType.CHAINGUN.bit) == 0
                ownedWeaponsMask = ownedWeaponsMask or WeaponType.CHAINGUN.bit
                ammo = min(160, ammo + 32)
                pickupBannerText = if (isNew) "GOT THE CHAINGUN!" else "CHAINGUN AMMO!"
                pickupGrinTicks = max(pickupGrinTicks, if (isNew) 56 else 22)
                if (isNew || activeWeapon == WeaponType.PISTOL) {
                    requestWeaponSwitch(WeaponType.CHAINGUN, force = true)
                }
                p.respawnTicks = 600
            }
            PickupKind.PLASMA_RIFLE -> {
                val isNew = (ownedWeaponsMask and WeaponType.PLASMA.bit) == 0
                ownedWeaponsMask = ownedWeaponsMask or WeaponType.PLASMA.bit
                ammo = min(160, ammo + 38)
                pickupBannerText = if (isNew) "GOT THE PLASMA RIFLE!" else "ENERGY CELLS!"
                pickupGrinTicks = max(pickupGrinTicks, if (isNew) 60 else 24)
                if (isNew || activeWeapon != WeaponType.PLASMA) {
                    requestWeaponSwitch(WeaponType.PLASMA, force = true)
                }
                p.respawnTicks = 660
            }
        }
        pickupFlashTicks = 6
        pickupBannerTicks = 82
    }

    private fun requestWeaponSwitch(target: WeaponType, force: Boolean = false) {
        if (target == activeWeapon && pendingWeapon == null) return
        if (!force && (weaponSwitchTicks > 0 || weaponHoldTicks > 0)) return
        if ((ownedWeaponsMask and target.bit) == 0) return
        pendingWeapon = target
        weaponSwitchTicks = 10
        weaponHoldTicks = 38
    }

    private fun chooseBestWeaponForCombat(target: CombatTarget) {
        val hasShotgun = (ownedWeaponsMask and WeaponType.SHOTGUN.bit) != 0 && ammo >= WeaponType.SHOTGUN.ammoCost
        val hasChaingun = (ownedWeaponsMask and WeaponType.CHAINGUN.bit) != 0 && ammo >= WeaponType.CHAINGUN.ammoCost
        val hasPlasma = (ownedWeaponsMask and WeaponType.PLASMA.bit) != 0 && ammo >= WeaponType.PLASMA.ammoCost

        val desired = when {
            hasPlasma && (target.isBoss || target.visibleEnemyCount >= 2 || (target.dist in 3.2..9.5 && ammo >= 16)) ->
                WeaponType.PLASMA
            hasShotgun && target.dist < 4.9 ->
                WeaponType.SHOTGUN
            hasChaingun ->
                WeaponType.CHAINGUN
            hasShotgun ->
                WeaponType.SHOTGUN
            hasPlasma ->
                WeaponType.PLASMA
            else ->
                WeaponType.PISTOL
        }
        val mustForce = ammo < activeWeapon.ammoCost
        requestWeaponSwitch(desired, force = mustForce)
    }

    private fun spawnParticle(
        x: Double,
        y: Double,
        z: Double,
        vx: Double,
        vy: Double,
        vz: Double,
        kind: Int,
        life: Int
    ) {
        if (particles.size >= 52) particles.removeAt(0)
        particles.add(Particle(x, y, z, vx, vy, vz, kind, life, life))
    }

    private fun applyPlayerDamage(amount: Int) {
        val absorbed = min(armor, amount / 2)
        armor -= absorbed
        health -= (amount - absorbed)
        damageFlashTicks = 4
        // Human-like reactive juke when hit!
        strafeDir = -strafeDir
        strafeFlipTicks = 0
        jukeBoostTicks = 16
        if (health <= 0) {
            health = 100
            armor = 50
            ammo = max(ammo, 40)
            overdriveTicks = 0
        }
    }

    private fun scanBestCombatTarget(): CombatTarget? {
        var best: CombatTarget? = null
        var bestScore = Double.POSITIVE_INFINITY
        var visibleCount = 0

        for (e in enemies) {
            if (e.hp <= 0) continue
            val dx = e.x - playerX
            val dy = e.y - playerY
            val dist = sqrt(dx * dx + dy * dy)
            if (dist > 11.5) continue
            if (!hasLineOfSight(playerX, playerY, e.x, e.y)) continue
            visibleCount++
            val err = normalizeAngle(atan2(dy, dx) - playerAngle)
            val bossBias = if (e.isBoss) 0.55 else 0.0
            val score = dist - cos(err) * 1.4 - bossBias
            if (score < bestScore) {
                bestScore = score
                best = CombatTarget(e.x, e.y, dist, err, isBoss = e.isBoss, isBarrel = false)
            }
        }

        // Opportunistically detonate barrels near living enemies
        for (b in barrels) {
            if (!b.intact) continue
            val nearEnemy = enemies.any { it.hp > 0 && distSq(it.x, it.y, b.x, b.y) <= 2.6 * 2.6 }
            if (!nearEnemy) continue
            val dx = b.x - playerX
            val dy = b.y - playerY
            val dist = sqrt(dx * dx + dy * dy)
            if (dist > 10.5 || !hasLineOfSight(playerX, playerY, b.x, b.y)) continue
            val err = normalizeAngle(atan2(dy, dx) - playerAngle)
            val score = dist - cos(err) * 1.8 - 0.6
            if (score < bestScore) {
                bestScore = score
                best = CombatTarget(b.x, b.y, dist, err, isBoss = false, isBarrel = true)
            }
        }

        return best?.copy(visibleEnemyCount = visibleCount)
    }

    private fun computeProjectileDodgeVector(): Pair<Double, Double> {
        var dodgeX = 0.0
        var dodgeY = 0.0
        for (pr in projectiles) {
            if (pr.isPlayerPlasma) continue
            val toPlayerX = playerX - pr.x
            val toPlayerY = playerY - pr.y
            val distSq = toPlayerX * toPlayerX + toPlayerY * toPlayerY
            if (distSq > 3.2 * 3.2 || distSq < 0.04) continue
            if (toPlayerX * pr.vx + toPlayerY * pr.vy <= 0.0) continue

            val pLen = sqrt(pr.vx * pr.vx + pr.vy * pr.vy).coerceAtLeast(1e-4)
            val lx = -pr.vy / pLen
            val ly = pr.vx / pLen
            val sideScoreA = if (canStandAt(playerX + lx * 0.35, playerY + ly * 0.35)) 1 else 0
            val sideScoreB = if (canStandAt(playerX - lx * 0.35, playerY - ly * 0.35)) 1 else 0
            when {
                sideScoreA > sideScoreB -> {
                    dodgeX += lx
                    dodgeY += ly
                }
                sideScoreB > sideScoreA -> {
                    dodgeX -= lx
                    dodgeY -= ly
                }
                else -> {
                    dodgeX += lx * strafeDir
                    dodgeY += ly * strafeDir
                }
            }
        }
        val len = sqrt(dodgeX * dodgeX + dodgeY * dodgeY)
        return if (len > 1e-4) (dodgeX / len) to (dodgeY / len) else 0.0 to 0.0
    }

    private fun moveWithWallSliding(totalDx: Double, totalDy: Double) {
        val subDx = totalDx * 0.5
        val subDy = totalDy * 0.5
        repeat(2) {
            val nx = playerX + subDx
            val ny = playerY + subDy
            if (canStandAt(nx, ny)) {
                playerX = nx
                playerY = ny
                return@repeat
            }
            val movedX = canStandAt(nx, playerY)
            val movedY = canStandAt(playerX, ny)
            if (movedX) playerX = nx
            if (movedY) playerY = ny

            if (!movedX) {
                val cellCenterY = floor(playerY) + 0.5
                val targetY = if (abs(navGoalY - playerY) > 0.14) navGoalY else cellCenterY
                val prefSign = if (targetY >= playerY) 1.0 else -1.0
                val slideA = prefSign * 0.055
                val slideB = -prefSign * 0.055
                when {
                    canStandAt(nx, playerY + slideA) -> {
                        playerX = nx
                        playerY += slideA
                    }
                    canStandAt(nx, playerY + slideB) -> {
                        playerX = nx
                        playerY += slideB
                    }
                    canStandAt(playerX, playerY + slideA) -> playerY += slideA
                }
            }
            if (!movedY) {
                val cellCenterX = floor(playerX) + 0.5
                val targetX = if (abs(navGoalX - playerX) > 0.14) navGoalX else cellCenterX
                val prefSign = if (targetX >= playerX) 1.0 else -1.0
                val slideA = prefSign * 0.055
                val slideB = -prefSign * 0.055
                when {
                    canStandAt(playerX + slideA, ny) -> {
                        playerX += slideA
                        playerY = ny
                    }
                    canStandAt(playerX + slideB, ny) -> {
                        playerX += slideB
                        playerY = ny
                    }
                    canStandAt(playerX + slideA, playerY) -> playerX += slideA
                }
            }
        }
    }

    private fun fireActiveWeapon() {
        val weapon = if (ammo >= activeWeapon.ammoCost) activeWeapon else WeaponType.PISTOL
        ammo = (ammo - weapon.ammoCost).coerceAtLeast(0)
        shootCooldown = weapon.cooldown
        muzzleFlashTicks = if (weapon == WeaponType.CHAINGUN) 2 else 3
        val overdriveMult = if (overdriveTicks > 0) 1.55 else 1.0

        when (weapon) {
            WeaponType.PISTOL -> {
                fireHitscanRay(playerAngle, (22 * overdriveMult).toInt(), spawnWallPuff = true)
            }
            WeaponType.SHOTGUN -> {
                shotgunPumpTicks = 12
                val spreads = doubleArrayOf(-0.11, -0.055, 0.0, 0.055, 0.11)
                val pelletDmg = (14 * overdriveMult).toInt()
                for (i in spreads.indices) {
                    fireHitscanRay(
                        aimAngle = normalizeAngle(playerAngle + spreads[i]),
                        damage = pelletDmg,
                        spawnWallPuff = (i % 2 == 0)
                    )
                }
            }
            WeaponType.CHAINGUN -> {
                val jitter = ((tickCount % 3) - 1) * 0.022
                fireHitscanRay(normalizeAngle(playerAngle + jitter), (17 * overdriveMult).toInt(), spawnWallPuff = true)
            }
            WeaponType.PLASMA -> {
                val pSpeed = 0.32
                val dx = cos(playerAngle)
                val dy = sin(playerAngle)
                projectiles.add(
                    Projectile(
                        x = playerX + dx * 0.34,
                        y = playerY + dy * 0.34,
                        z = playerFloorH + 0.44,
                        vx = dx * pSpeed,
                        vy = dy * pSpeed,
                        vz = 0.0,
                        isBaronPlasma = false,
                        life = 55,
                        isPlayerPlasma = true
                    )
                )
            }
        }
    }

    private fun fireHitscanRay(aimAngle: Double, damage: Int, spawnWallPuff: Boolean) {
        var bestEnemy: Enemy? = null
        var bestDist = 14.0
        for (e in enemies) {
            if (e.hp <= 0) continue
            val dx = e.x - playerX
            val dy = e.y - playerY
            val dist = sqrt(dx * dx + dy * dy)
            if (dist > bestDist) continue
            val angleToEnemy = atan2(dy, dx)
            val diff = normalizeAngle(angleToEnemy - aimAngle)
            val angularRadius = ((if (e.isBoss) 0.66 else 0.54) / dist).coerceIn(0.11, 0.42)
            if (abs(diff) <= angularRadius && hasLineOfSight(playerX, playerY, e.x, e.y)) {
                bestDist = dist
                bestEnemy = e
            }
        }

        var bestBarrel: Barrel? = null
        var bestBarrelDist = bestDist
        for (b in barrels) {
            if (!b.intact) continue
            val dx = b.x - playerX
            val dy = b.y - playerY
            val dist = sqrt(dx * dx + dy * dy)
            if (dist > bestBarrelDist) continue
            val diff = normalizeAngle(atan2(dy, dx) - aimAngle)
            val angularRadius = (0.36 / dist).coerceIn(0.08, 0.34)
            if (abs(diff) <= angularRadius && hasLineOfSight(playerX, playerY, b.x, b.y)) {
                bestBarrelDist = dist
                bestBarrel = b
            }
        }

        if (bestBarrel != null && (bestEnemy == null || bestBarrelDist < bestDist)) {
            detonateBarrel(bestBarrel)
            return
        }

        if (bestEnemy != null) {
            val hitZ = sectorFloorAt(bestEnemy.x, bestEnemy.y) + 0.46
            repeat(2) { idx ->
                val spread = (idx - 0.5) * 0.025
                spawnParticle(
                    x = bestEnemy.x,
                    y = bestEnemy.y,
                    z = hitZ,
                    vx = cos(aimAngle + spread) * 0.025,
                    vy = sin(aimAngle + spread) * 0.025,
                    vz = 0.025 + idx * 0.01,
                    kind = 1,
                    life = 11
                )
            }
            damageEnemy(bestEnemy, damage)
        } else if (spawnWallPuff) {
            val rdx = cos(aimAngle)
            val rdy = sin(aimAngle)
            var d = 0.4
            while (d < 12.0) {
                val wx = playerX + rdx * d
                val wy = playerY + rdy * d
                if (!isWalkable(wx, wy)) {
                    spawnParticle(
                        x = wx - rdx * 0.14,
                        y = wy - rdy * 0.14,
                        z = playerFloorH + 0.48,
                        vx = 0.0,
                        vy = 0.0,
                        vz = 0.015,
                        kind = 0,
                        life = 8
                    )
                    break
                }
                d += 0.25
            }
        }
    }

    private fun detonateBarrel(barrel: Barrel) {
        barrel.intact = false
        barrel.explodeTicks = 14
        val bz = sectorFloorAt(barrel.x, barrel.y) + 0.35
        for (i in 0 until 8) {
            val a = i * (PI * 0.25)
            spawnParticle(
                x = barrel.x,
                y = barrel.y,
                z = bz,
                vx = cos(a) * 0.055,
                vy = sin(a) * 0.055,
                vz = 0.035 + (i % 3) * 0.015,
                kind = 2,
                life = 14
            )
        }
        for (e in enemies) {
            if (e.hp <= 0) continue
            if (distSq(e.x, e.y, barrel.x, barrel.y) <= 2.6 * 2.6) {
                damageEnemy(e, 45)
            }
        }
    }

    private fun damageEnemy(target: Enemy, amount: Int) {
        target.hp -= amount
        target.hurtTicks = 5
        if (target.hp <= 0) {
            target.deadTicks = 140
            missionKills++
            totalKills++
        }
    }

    private fun tryOpenNearbyDoor(route: DoomNavMesh.NavRoute? = null) {
        val baseX = floor(playerX).toInt()
        val baseY = floor(playerY).toInt()
        for (dy in -2..2) {
            for (dx in -2..2) {
                val r = (baseY + dy).coerceIn(0, mapH - 1)
                val c = (baseX + dx).coerceIn(0, mapW - 1)
                val key = r * mapW + c
                val ds = doorStates[key]
                if (ds != null) {
                    val ddx = (c + 0.5) - playerX
                    val ddy = (r + 0.5) - playerY
                    if (ddx * ddx + ddy * ddy <= 4.2) {
                        ds.opening = true
                        ds.holdTicks = 190
                    }
                }
            }
        }
        if (route != null) {
            for (i in 0 until route.lookaheadCount) {
                val key = route.lookaheadCells[i]
                val ds = doorStates[key] ?: continue
                val r = key / mapW
                val c = key % mapW
                val ddx = (c + 0.5) - playerX
                val ddy = (r + 0.5) - playerY
                if (ddx * ddx + ddy * ddy <= 6.25) {
                    ds.opening = true
                    ds.holdTicks = 190
                }
            }
        }
    }

    private fun isWaitingForOpeningDoor(route: DoomNavMesh.NavRoute): Boolean {
        if (route.lookaheadCount <= 0) return false
        val checkCount = min(2, route.lookaheadCount)
        for (i in 0 until checkCount) {
            val key = route.lookaheadCells[i]
            val ds = doorStates[key] ?: continue
            if (ds.opening && ds.openFrac < 0.65f) {
                val r = key / mapW
                val c = key % mapW
                if (distSq(playerX, playerY, c + 0.5, r + 0.5) <= 2.8) {
                    return true
                }
            }
        }
        return false
    }

    private fun canStandAt(x: Double, y: Double, margin: Double = 0.19): Boolean {
        return isWalkable(x - margin, y - margin) &&
            isWalkable(x + margin, y - margin) &&
            isWalkable(x - margin, y + margin) &&
            isWalkable(x + margin, y + margin)
    }

    private fun isWalkable(x: Double, y: Double): Boolean {
        val mx = floor(x).toInt()
        val my = floor(y).toInt()
        if (mx < 0 || mx >= mapW || my < 0 || my >= mapH) return false
        return map[my][mx] == 0
    }

    private fun hasWideWalkableCorridor(x0: Double, y0: Double, x1: Double, y1: Double): Boolean {
        val dx = x1 - x0
        val dy = y1 - y0
        val dist = sqrt(dx * dx + dy * dy)
        val steps = (dist * 6.0).toInt().coerceAtLeast(2)
        for (i in 1..steps) {
            val t = i.toDouble() / steps
            if (!canStandAt(x0 + dx * t, y0 + dy * t, margin = 0.24)) return false
        }
        return true
    }

    private fun hasLineOfSight(x0: Double, y0: Double, x1: Double, y1: Double): Boolean {
        val dx = x1 - x0
        val dy = y1 - y0
        val dist = sqrt(dx * dx + dy * dy)
        val steps = (dist * 5.0).toInt().coerceAtLeast(1)
        for (i in 1 until steps) {
            val t = i.toDouble() / steps
            if (!isWalkable(x0 + dx * t, y0 + dy * t)) return false
        }
        return true
    }

    private fun populateDynamicLights(mission: DoomMission, gzdoomMode: Boolean) {
        dynamicLights.clear()
        bloomSpots.clear()
        if (!gzdoomMode) return

        // Player weapon muzzle flash light (cyan for Plasma Rifle, warm fire for ballistic weapons)
        if (muzzleFlashTicks > 0) {
            val isPlasma = activeWeapon == WeaponType.PLASMA
            dynamicLights.addLight(
                x = playerX + cos(playerAngle) * 0.45,
                y = playerY + sin(playerAngle) * 0.45,
                radius = if (isPlasma) 3.8 else 3.4,
                r = if (isPlasma) 0.22f else 1.0f,
                g = if (isPlasma) 0.86f else 0.72f,
                b = if (isPlasma) 1.0f else 0.28f,
                intensity = (muzzleFlashTicks / 3f).coerceIn(0.4f, 1.0f)
            )
        }

        // Glowing powerups and weapon pickups
        for (p in pickups) {
            if (p.respawnTicks > 0) continue
            if (distSq(p.x, p.y, playerX, playerY) > 100.0) continue
            when (p.kind) {
                PickupKind.SOUL_SPHERE -> dynamicLights.addLight(p.x, p.y, 2.2, 0.24f, 0.62f, 1.0f, 0.78f)
                PickupKind.PLASMA_RIFLE -> dynamicLights.addLight(p.x, p.y, 2.0, 0.20f, 0.90f, 1.0f, 0.72f)
                PickupKind.MEGA_ARMOR -> dynamicLights.addLight(p.x, p.y, 1.85, 0.25f, 0.55f, 1.0f, 0.58f)
                PickupKind.BERSERK_PACK -> dynamicLights.addLight(p.x, p.y, 1.9, 1.0f, 0.26f, 0.18f, 0.64f)
                PickupKind.SHOTGUN, PickupKind.CHAINGUN -> dynamicLights.addLight(p.x, p.y, 1.65, 1.0f, 0.84f, 0.42f, 0.44f)
            }
        }

        // Keycard beacons
        for (k in keycards) {
            if (k.collected) continue
            val col = k.spec.colorArgb
            dynamicLights.addLight(
                x = k.spec.x,
                y = k.spec.y,
                radius = 1.85,
                r = ((col ushr 16) and 0xFF) / 255f,
                g = ((col ushr 8) and 0xFF) / 255f,
                b = (col and 0xFF) / 255f,
                intensity = 0.72f
            )
        }

        // Exit beacon light
        val exitUnlocked = isExitUnlocked(mission)
        dynamicLights.addLight(
            x = mission.exit.x,
            y = mission.exit.y,
            radius = 2.6,
            r = if (exitUnlocked) 0.22f else 1.0f,
            g = if (exitUnlocked) 1.0f else 0.22f,
            b = if (exitUnlocked) 0.42f else 0.18f,
            intensity = (0.72f + 0.16f * sin(tickCount * 0.18).toFloat())
        )

        // Explosive barrels (subtle green slime glow or massive explosion flash)
        for (b in barrels) {
            if (b.intact) {
                if (distSq(b.x, b.y, playerX, playerY) < 100.0) {
                    dynamicLights.addLight(b.x, b.y, 1.65, 0.22f, 1.0f, 0.26f, 0.36f)
                }
            } else if (b.explodeTicks > 0) {
                dynamicLights.addLight(
                    x = b.x,
                    y = b.y,
                    radius = 4.6,
                    r = 1.0f,
                    g = 0.56f,
                    b = 0.14f,
                    intensity = (b.explodeTicks / 12f).coerceIn(0.25f, 1.25f)
                )
            }
        }

        // Flying fireballs, Baron plasma, and player Plasma Rifle bolts
        for (pr in projectiles) {
            when {
                pr.isPlayerPlasma -> dynamicLights.addLight(pr.x, pr.y, 2.5, 0.22f, 0.88f, 1.0f, 1.0f)
                pr.isBaronPlasma -> dynamicLights.addLight(pr.x, pr.y, 2.4, 0.24f, 1.0f, 0.36f, 0.95f)
                else -> dynamicLights.addLight(pr.x, pr.y, 2.2, 1.0f, 0.46f, 0.12f, 0.95f)
            }
        }

        // Spark, ember & plasma burst particles
        for (pt in particles) {
            if (pt.kind == 0 || pt.kind == 2) {
                val frac = pt.life.toFloat() / max(1, pt.maxLife)
                dynamicLights.addLight(pt.x, pt.y, 1.45, 1.0f, 0.72f, 0.24f, frac * 0.65f)
            } else if (pt.kind == 3) {
                val frac = pt.life.toFloat() / max(1, pt.maxLife)
                dynamicLights.addLight(pt.x, pt.y, 1.65, 0.22f, 0.88f, 1.0f, frac * 0.80f)
            }
        }

        // Overhead CEIL_LIGHTS and glowing NUKAGE pools near the player
        val px = floor(playerX).toInt()
        val py = floor(playerY).toInt()
        val rMin = max(0, py - 8)
        val rMax = min(mapH - 1, py + 8)
        val cMin = max(0, px - 8)
        val cMax = min(mapW - 1, px + 8)
        for (r in rMin..rMax) {
            for (c in cMin..cMax) {
                if (map[r][c] != 0) continue
                if (sectors.ceilTex[r][c] == DoomTextures.CEIL_LIGHTS && ((r + c) % 2 == 0)) {
                    dynamicLights.addLight(c + 0.5, r + 0.5, 2.05, 0.55f, 0.52f, 0.40f, 0.42f)
                } else if (sectors.floorTex[r][c] == DoomTextures.FLAT_NUKAGE && ((r * 3 + c) % 3 == 0)) {
                    dynamicLights.addLight(c + 0.5, r + 0.5, 1.85, 0.14f, 0.72f, 0.14f, 0.38f)
                }
            }
        }
    }

    private fun renderFrame(gpuPostProcess: Boolean = false) {
        val mission = DoomMissionCatalog.missions[currentMissionIdx]
        val gzdoom = DoomRenderSettings.gzdoomEnhanced
        populateDynamicLights(mission, gzdoom)

        val halfView = viewH * 0.5
        val halfW = internalW * 0.5
        val eyeZ = playerFloorH + 0.52 + sin(bobPhase) * 0.014
        val flashBoost = if (muzzleFlashTicks > 0) 0.16f else 0f
        val startCellX = floor(playerX).toInt().coerceIn(0, mapW - 1)
        val startCellY = floor(playerY).toInt().coerceIn(0, mapH - 1)

        val isHellArena = mission.code == "E1M8" || mission.code == "MAP08"
        val fogR = if (isHellArena) 28 else 12
        val fogG = if (isHellArena) 10 else 15
        val fogB = if (isHellArena) 10 else 20

        val pool = raycastPool
        if (pool != null && !pool.isShutdown && raycastStripeCount > 1 && internalW >= 140) {
            val stripes = raycastStripeCount
            val latch = CountDownLatch(stripes - 1)
            val colsPerStripe = (internalW + stripes - 1) / stripes
            for (s in 1 until stripes) {
                val xStart = s * colsPerStripe
                val xEnd = min(internalW, xStart + colsPerStripe)
                val stripeRgb = raycastDynRgb[s]
                try {
                    pool.execute {
                        try {
                            if (xStart < xEnd) {
                                renderColumnRange(
                                    xStart = xStart,
                                    xEnd = xEnd,
                                    mission = mission,
                                    gzdoom = gzdoom,
                                    halfView = halfView,
                                    halfW = halfW,
                                    eyeZ = eyeZ,
                                    flashBoost = flashBoost,
                                    startCellX = startCellX,
                                    startCellY = startCellY,
                                    fogR = fogR,
                                    fogG = fogG,
                                    fogB = fogB,
                                    dynRgb = stripeRgb
                                )
                            }
                        } finally {
                            latch.countDown()
                        }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    if (xStart < xEnd) {
                        renderColumnRange(
                            xStart = xStart,
                            xEnd = xEnd,
                            mission = mission,
                            gzdoom = gzdoom,
                            halfView = halfView,
                            halfW = halfW,
                            eyeZ = eyeZ,
                            flashBoost = flashBoost,
                            startCellX = startCellX,
                            startCellY = startCellY,
                            fogR = fogR,
                            fogG = fogG,
                            fogB = fogB,
                            dynRgb = stripeRgb
                        )
                    }
                    latch.countDown()
                }
            }
            // Calling thread executes stripe 0 concurrently with worker threads
            renderColumnRange(
                xStart = 0,
                xEnd = min(internalW, colsPerStripe),
                mission = mission,
                gzdoom = gzdoom,
                halfView = halfView,
                halfW = halfW,
                eyeZ = eyeZ,
                flashBoost = flashBoost,
                startCellX = startCellX,
                startCellY = startCellY,
                fogR = fogR,
                fogG = fogG,
                fogB = fogB,
                dynRgb = raycastDynRgb[0]
            )
            try {
                latch.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        } else {
            renderColumnRange(
                xStart = 0,
                xEnd = internalW,
                mission = mission,
                gzdoom = gzdoom,
                halfView = halfView,
                halfW = halfW,
                eyeZ = eyeZ,
                flashBoost = flashBoost,
                startCellX = startCellX,
                startCellY = startCellY,
                fogR = fogR,
                fogG = fogG,
                fogB = fogB,
                dynRgb = dynRgbScratch
            )
        }

        renderPickups(eyeZ, gzdoom)
        renderKeycards(eyeZ, gzdoom)
        renderExitBeacon(mission, eyeZ, gzdoom)
        renderEnemies(eyeZ, gzdoom)
        renderBarrels(eyeZ, gzdoom)
        renderProjectilesAndParticles(eyeZ, gzdoom)
        renderWeapon(gzdoom)

        if (gzdoom) {
            if (!gpuPostProcess) {
                applyBloomPass()
            }
            renderCrosshair()
        }

        if (!gpuPostProcess) {
            if (damageFlashTicks > 0) {
                for (i in 0 until viewH * internalW) {
                    val p = internalPixels[i]
                    val r = min(255, ((p ushr 16) and 0xFF) + 82)
                    val g = ((p ushr 8) and 0xFF) * 2 / 3
                    val b = (p and 0xFF) * 2 / 3
                    internalPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            } else if (pickupFlashTicks > 0) {
                // Classic DOOM golden item pickup screen flash
                val boost = pickupFlashTicks * 9
                for (i in 0 until viewH * internalW) {
                    val p = internalPixels[i]
                    val r = min(255, ((p ushr 16) and 0xFF) + boost)
                    val g = min(255, ((p ushr 8) and 0xFF) + (boost * 3) / 4)
                    val b = min(255, (p and 0xFF) + boost / 4)
                    internalPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            } else if (overdriveTicks > 0) {
                // Subtle Berserk Overdrive warm crimson edge aura
                val pulse = (14 + (sin(tickCount * 0.25) * 6.0).toInt()).coerceAtLeast(6)
                for (y in 0 until viewH) {
                    val edgeY = min(y, viewH - 1 - y)
                    val rowOff = y * internalW
                    for (x in 0 until internalW) {
                        val edgeX = min(x, internalW - 1 - x)
                        val edge = min(edgeX, edgeY)
                        if (edge < 14) {
                            val tint = ((14 - edge) * pulse) / 14
                            val p = internalPixels[rowOff + x]
                            val r = min(255, ((p ushr 16) and 0xFF) + tint)
                            val g = ((p ushr 8) and 0xFF)
                            val b = (p and 0xFF)
                            internalPixels[rowOff + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
            }
        }

        if (pickupBannerTicks > 0 && pickupBannerText.isNotEmpty() && levelTransitionTicks == 0) {
            // Classic DOOM top-left pickup toast
            val bgW = (pickupBannerText.length * 5 + 8).coerceAtMost(internalW - 8)
            for (y in 4..13) {
                if (y >= viewH) break
                val rowOff = y * internalW
                for (x in 4 until (4 + bgW).coerceAtMost(internalW)) {
                    val dst = internalPixels[rowOff + x]
                    val r = ((dst ushr 16) and 0xFF) / 3
                    val g = ((dst ushr 8) and 0xFF) / 3
                    val b = (dst and 0xFF) / 3
                    internalPixels[rowOff + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            drawTinyLabel(7, 6, pickupBannerText, 0xFFFFD84A.toInt())
        }

        if (levelTransitionTicks > 0) {
            val boxLeft = (internalW * 0.16).toInt()
            val boxRight = internalW - boxLeft
            val boxTop = (viewH * 0.34).toInt()
            val boxBot = (viewH * 0.64).toInt().coerceAtLeast(boxTop + 34)
            for (y in boxTop..boxBot.coerceAtMost(viewH - 1)) {
                for (x in boxLeft until boxRight) {
                    internalPixels[y * internalW + x] = 0xCC160808.toInt()
                }
            }
            val cx = internalW / 2
            drawTinyLabel((cx - 26).coerceAtLeast(4), boxTop + 8, "${mission.code} CLEAR", 0xFF39FF6E.toInt())
            drawTinyLabel((cx - 30).coerceAtLeast(4), boxTop + 20, "NEXT MISSION", 0xFFFFB300.toInt())
        }

        renderStatusBar(mission)
    }

    private fun renderColumnRange(
        xStart: Int,
        xEnd: Int,
        mission: DoomMission,
        gzdoom: Boolean,
        halfView: Double,
        halfW: Double,
        eyeZ: Double,
        flashBoost: Float,
        startCellX: Int,
        startCellY: Int,
        fogR: Int,
        fogG: Int,
        fogB: Int,
        dynRgb: FloatArray
    ) {
        for (x in xStart until xEnd) {
            val cameraOffset = (x + 0.5) - halfW
            val relAngle = atan2(cameraOffset, focalPx)
            val rayAngle = playerAngle + relAngle
            val cosRel = cos(relAngle).coerceAtLeast(0.15)
            val rayDirX = cos(rayAngle)
            val rayDirY = sin(rayAngle)
            // Authentic DOOM/GZDoom 4x horizontal sky wrap (256px per 90 degrees)
            val skyU = rayAngle / (PI * 0.5)

            var mapX = startCellX
            var mapY = startCellY
            val deltaDistX = if (abs(rayDirX) < 1e-6) 1e6 else abs(1.0 / rayDirX)
            val deltaDistY = if (abs(rayDirY) < 1e-6) 1e6 else abs(1.0 / rayDirY)

            val stepX: Int
            var sideDistX: Double
            if (rayDirX < 0) {
                stepX = -1
                sideDistX = (playerX - mapX) * deltaDistX
            } else {
                stepX = 1
                sideDistX = (mapX + 1.0 - playerX) * deltaDistX
            }

            val stepY: Int
            var sideDistY: Double
            if (rayDirY < 0) {
                stepY = -1
                sideDistY = (playerY - mapY) * deltaDistY
            } else {
                stepY = 1
                sideDistY = (mapY + 1.0 - playerY) * deltaDistY
            }

            var curPerpDist = 0.06
            var clipTop = 0
            var clipBot = viewH - 1
            var steps = 0
            var hitSolidWall = false
            zBuffer[x] = 16.0f

            while (steps++ < 76 && clipTop <= clipBot) {
                val nextRawDist: Double
                val side: Int
                val nextMx: Int
                val nextMy: Int

                if (sideDistX < sideDistY) {
                    nextRawDist = sideDistX
                    sideDistX += deltaDistX
                    nextMx = mapX + stepX
                    nextMy = mapY
                    side = 0
                } else {
                    nextRawDist = sideDistY
                    sideDistY += deltaDistY
                    nextMx = mapX
                    nextMy = mapY + stepY
                    side = 1
                }

                val nextPerpDist = (nextRawDist * cosRel).coerceAtLeast(curPerpDist + 0.005)
                val curFloorH = sectors.floorH[mapY][mapX]
                val curCeilH = sectors.ceilH[mapY][mapX]
                val curFloorTexId = sectors.floorTex[mapY][mapX]
                val curCeilTexId = sectors.ceilTex[mapY][mapX]
                val curLight = sectors.lightLevel?.getOrNull(mapY)?.getOrNull(mapX) ?: 1.0f
                val curIsSky = curCeilTexId == DoomTextures.CEIL_SKY
                val floorArr = DoomTextures.floorArray(curFloorTexId, tickCount)
                val floorBright = DoomTextures.floorBrightMask(curFloorTexId)
                val ceilArr = if (curIsSky) null else DoomTextures.ceilArray(curCeilTexId)
                val ceilBright = if (curIsSky) null else DoomTextures.ceilBrightMask(curCeilTexId)
                val isNukage = curFloorTexId == DoomTextures.FLAT_NUKAGE
                val isReflectiveFloor = isNukage ||
                    curFloorTexId == DoomTextures.FLAT_BLUE_CARPET ||
                    curFloorTexId == DoomTextures.FLAT_FLOOR4_8
                val cellLights = if (gzdoom) dynamicLights.cellLights(mapX, mapY) else emptyList()
                val hasCellLights = cellLights.isNotEmpty()
                val sectorFlicker = if (curCeilTexId == DoomTextures.CEIL_LIGHTS) {
                    val pulse = sin(tickCount * 0.23 + mapX * 1.7 + mapY * 2.3)
                    val dip = ((tickCount + mapX * 11 + mapY * 19) % 47) < 3
                    if (dip) -0.18f else (pulse * 0.08).toFloat()
                } else {
                    0f
                }

                // 1. Floor span for current cell
                val yFloorFar = floor(halfView + ((eyeZ - curFloorH) * focalPx / nextPerpDist)).toInt()
                val floorDrawStart = max(clipTop, yFloorFar)
                if (floorDrawStart <= clipBot) {
                    val dz = eyeZ - curFloorH
                    for (y in floorDrawStart..clipBot) {
                        val denom = (y - halfView + 0.5)
                        val pDist = if (denom > 0.02) ((dz * focalPx) / denom).coerceIn(0.1, 16.0) else 16.0
                        val rDist = pDist / cosRel
                        val wx = playerX + rayDirX * rDist
                        val wy = playerY + rayDirY * rDist
                        val uCoord = wx * 64.0
                        val vCoord = wy * 64.0
                        val tx = floor(uCoord).toInt() and DoomTextures.TEX_MASK
                        val ty = floor(vCoord).toInt() and DoomTextures.TEX_MASK
                        val texIdx = ty * DoomTextures.TEX_SIZE + tx
                        val texel = if (gzdoom && pDist < 4.5) {
                            DoomTextures.sampleBilinear(floorArr, DoomTextures.TEX_SIZE, DoomTextures.TEX_SIZE, uCoord, vCoord)
                        } else {
                            floorArr[texIdx]
                        }
                        val baseLight = if (isNukage) {
                            (1.06f - pDist.toFloat() / 16f).coerceIn(0.60f, 1.0f)
                        } else {
                            ((1.05f - pDist.toFloat() / 12.2f) * curLight + flashBoost + sectorFlicker).coerceIn(0.08f, 1.0f)
                        }

                        if (gzdoom) {
                            if (hasCellLights) {
                                dynamicLights.sampleAt(wx, wy, cellLights, dynRgb)
                                if (isReflectiveFloor) {
                                    dynRgb[0] *= 1.25f
                                    dynRgb[1] *= 1.25f
                                    dynRgb[2] *= 1.25f
                                }
                            } else {
                                dynRgb[0] = 0f; dynRgb[1] = 0f; dynRgb[2] = 0f
                            }
                            val fogFactor = ((pDist.toFloat() - 3.5f) / 13.5f).coerceIn(0f, 0.72f)
                            val isEmissive = isNukage || floorBright[texIdx]
                            internalPixels[y * internalW + x] = DoomTextures.shadeGZDoom(
                                argb = texel,
                                baseLight = baseLight,
                                dynR = dynRgb[0],
                                dynG = dynRgb[1],
                                dynB = dynRgb[2],
                                fogFactor = fogFactor,
                                fogR = fogR,
                                fogG = fogG,
                                fogB = fogB,
                                isEmissive = isEmissive
                            )
                        } else {
                            internalPixels[y * internalW + x] = DoomTextures.applyColormap(texel, baseLight)
                        }
                        depthInternal[y * internalW + x] = pDist.toFloat()
                    }
                }
                if (yFloorFar - 1 < clipBot) clipBot = yFloorFar - 1

                // 2. Ceiling / Sky span for current cell
                val yCeilFar = ceil(halfView + ((eyeZ - curCeilH) * focalPx / nextPerpDist)).toInt()
                val ceilDrawEnd = min(clipBot, yCeilFar)
                if (clipTop <= ceilDrawEnd) {
                    if (curIsSky) {
                        for (y in clipTop..ceilDrawEnd) {
                            val vNorm = (y.toDouble() / viewH) * 0.92 + 0.04
                            internalPixels[y * internalW + x] = DoomTextures.sampleSky(skyU, vNorm, bilinear = gzdoom)
                            depthInternal[y * internalW + x] = 16.0f
                        }
                    } else if (ceilArr != null) {
                        val dz = curCeilH - eyeZ
                        for (y in clipTop..ceilDrawEnd) {
                            val denom = (halfView - y + 0.5)
                            val pDist = if (denom > 0.02) ((dz * focalPx) / denom).coerceIn(0.1, 16.0) else 16.0
                            val rDist = pDist / cosRel
                            val wx = playerX + rayDirX * rDist
                            val wy = playerY + rayDirY * rDist
                            val uCoord = wx * 64.0
                            val vCoord = wy * 64.0
                            val tx = floor(uCoord).toInt() and DoomTextures.TEX_MASK
                            val ty = floor(vCoord).toInt() and DoomTextures.TEX_MASK
                            val texIdx = ty * DoomTextures.TEX_SIZE + tx
                            val texel = if (gzdoom && pDist < 4.5) {
                                DoomTextures.sampleBilinear(ceilArr, DoomTextures.TEX_SIZE, DoomTextures.TEX_SIZE, uCoord, vCoord)
                            } else {
                                ceilArr[texIdx]
                            }
                            val baseLight = ((1.02f - pDist.toFloat() / 12.2f) * curLight + flashBoost * 0.7f + sectorFlicker)
                                .coerceIn(0.08f, 1.0f)

                            if (gzdoom) {
                                if (hasCellLights) {
                                    dynamicLights.sampleAt(wx, wy, cellLights, dynRgb)
                                } else {
                                    dynRgb[0] = 0f; dynRgb[1] = 0f; dynRgb[2] = 0f
                                }
                                val fogFactor = ((pDist.toFloat() - 3.5f) / 13.5f).coerceIn(0f, 0.72f)
                                val isEmissive = ceilBright?.get(texIdx) == true
                                internalPixels[y * internalW + x] = DoomTextures.shadeGZDoom(
                                    argb = texel,
                                    baseLight = baseLight,
                                    dynR = dynRgb[0],
                                    dynG = dynRgb[1],
                                    dynB = dynRgb[2],
                                    fogFactor = fogFactor,
                                    fogR = fogR,
                                    fogG = fogG,
                                    fogB = fogB,
                                    isEmissive = isEmissive
                                )
                            } else {
                                internalPixels[y * internalW + x] = DoomTextures.applyColormap(texel, baseLight)
                            }
                            depthInternal[y * internalW + x] = pDist.toFloat()
                        }
                    }
                }
                if (yCeilFar + 1 > clipTop) clipTop = yCeilFar + 1

                if (clipTop > clipBot) {
                    zBuffer[x] = nextPerpDist.toFloat()
                    hitSolidWall = true
                    break
                }

                // 3. Check boundary into next cell
                val inBounds = nextMx in 0 until mapW && nextMy in 0 until mapH
                val hitTile = if (inBounds) map[nextMy][nextMx] else 1
                val doorState = if (inBounds) doorStates[nextMy * mapW + nextMx] else null
                val doorOpenFrac = doorState?.openFrac ?: 0f
                val isAnimatedDoor = doorState != null && doorOpenFrac < 0.98f
                val hitFace = if (side == 0) {
                    if (rayDirX > 0.0) FreedoomMapLoader.FACE_WEST else FreedoomMapLoader.FACE_EAST
                } else {
                    if (rayDirY > 0.0) FreedoomMapLoader.FACE_NORTH else FreedoomMapLoader.FACE_SOUTH
                }
                val customFaceWall = if (inBounds) {
                    mission.wallFaceTexMap?.getOrNull((nextMy * mapW + nextMx) * 4 + hitFace)?.takeIf { it >= 0 }
                        ?: mission.wallTexMap?.getOrNull(nextMy)?.getOrNull(nextMx)
                } else {
                    null
                }

                if (hitTile == 1 || (hitTile > 0 && !isAnimatedDoor)) {
                    val effectiveTile = when {
                        hitTile == 4 -> customFaceWall ?: DoomTextures.WALL_DOOR
                        customFaceWall != null -> customFaceWall
                        hitTile == 1 &&
                            abs(nextMx + 0.5 - mission.exit.x) <= 2.2 &&
                            abs(nextMy + 0.5 - mission.exit.y) <= 2.2 -> DoomTextures.WALL_EXIT
                        else -> hitTile
                    }

                    val wallTopZ = if (curIsSky && hitTile != DoomTextures.WALL_DOOR) {
                        min(curCeilH, curFloorH + 1.0)
                    } else {
                        curCeilH
                    }
                    val exactWallTopY = halfView + ((eyeZ - wallTopZ) * focalPx / nextPerpDist)
                    val exactWallBotY = halfView + ((eyeZ - curFloorH) * focalPx / nextPerpDist)
                    val wallTopY = floor(exactWallTopY).toInt()
                    val wallBotY = ceil(exactWallBotY).toInt()

                    if (curIsSky && wallTopY > clipTop) {
                        val skyEnd = min(clipBot, wallTopY - 1)
                        for (y in clipTop..skyEnd) {
                            val vNorm = (y.toDouble() / viewH) * 0.92 + 0.04
                            internalPixels[y * internalW + x] = DoomTextures.sampleSky(skyU, vNorm, bilinear = gzdoom)
                            depthInternal[y * internalW + x] = 16.0f
                        }
                        clipTop = skyEnd + 1
                    }

                    val drawStart = if (curIsSky) max(clipTop, wallTopY) else clipTop
                    val drawEnd = clipBot
                    if (drawStart <= drawEnd) {
                        val hitWx = playerX + nextRawDist * rayDirX
                        val hitWy = playerY + nextRawDist * rayDirY
                        val wallX = if (side == 0) hitWy else hitWx
                        val flipU = (side == 0 && rayDirX < 0.0) || (side == 1 && rayDirY > 0.0)
                        val wallTex = DoomTextures.wallTexture(effectiveTile)
                        val isFramedSingleTile = hitTile == 4 ||
                            effectiveTile == DoomTextures.WALL_EXIT ||
                            (!wallTex.isWadNative && effectiveTile == DoomTextures.WALL_COMP)
                        // Prevent pathological micro-tiling on narrow trim or short step textures
                        val texelsPerUnitX = if (wallTex.w < 32) wallTex.w.toDouble() else 128.0
                        val texelsPerUnitY = if (wallTex.h < 64) wallTex.h.toDouble() else 128.0
                        val uCoord = if (isFramedSingleTile) {
                            val uFrac = wallX - floor(wallX)
                            val uAligned = if (flipU) 1.0 - uFrac else uFrac
                            (uAligned * wallTex.w).coerceIn(0.0, wallTex.w - 0.001)
                        } else {
                            val signedWallX = if (flipU) -wallX else wallX
                            val rawU = signedWallX * texelsPerUnitX
                            ((rawU % wallTex.w) + wallTex.w) % wallTex.w
                        }
                        val texU = floor(uCoord).toInt().coerceIn(0, wallTex.w - 1)
                        val sideShade = if (gzdoom) {
                            if (side == 1) 0.84f else 1.0f
                        } else {
                            if (side == 1) 0.72f else 1.0f
                        }
                        val distShade = (1.06f - (nextPerpDist.toFloat() / 12.5f)).coerceIn(0.10f, 1.0f)
                        val totalShade = (sideShade * distShade * curLight + flashBoost + sectorFlicker * 0.6f).coerceIn(0.08f, 1.0f)
                        val exactSpanH = (exactWallBotY - exactWallTopY).coerceAtLeast(1e-4)
                        val worldZPerPx = nextPerpDist / focalPx
                        val texStepV = if (isFramedSingleTile) wallTex.h / exactSpanH else worldZPerPx * texelsPerUnitY

                        if (gzdoom) {
                            if (hasCellLights) {
                                dynamicLights.sampleAt(hitWx - rayDirX * 0.05, hitWy - rayDirY * 0.05, cellLights, dynRgb)
                            } else {
                                dynRgb[0] = 0f; dynRgb[1] = 0f; dynRgb[2] = 0f
                            }
                        }
                        val fogFactor = if (gzdoom) ((nextPerpDist.toFloat() - 3.5f) / 13.5f).coerceIn(0f, 0.72f) else 0f
                        val useBilinearWall = gzdoom && texStepV <= 2.1

                        for (y in drawStart..drawEnd) {
                            val vNorm = ((y + 0.5) - exactWallTopY) / exactSpanH
                            val vCoord = if (isFramedSingleTile) {
                                (vNorm * wallTex.h).coerceIn(0.0, wallTex.h - 0.001)
                            } else {
                                // World-space Z anchoring keeps brick courses and wall panels aligned across sector heights
                                val worldZ = eyeZ - ((y + 0.5) - halfView) * worldZPerPx
                                val rawV = (1.0 - worldZ) * texelsPerUnitY
                                ((rawV % wallTex.h) + wallTex.h) % wallTex.h
                            }
                            val texV = floor(vCoord).toInt().coerceIn(0, wallTex.h - 1)
                            val texIdx = texV * wallTex.w + texU
                            val texColor = if (useBilinearWall) {
                                DoomTextures.sampleBilinear(
                                    wallTex.pixels, wallTex.w, wallTex.h, uCoord, vCoord,
                                    clampV = isFramedSingleTile, clampU = isFramedSingleTile
                                )
                            } else {
                                wallTex.pixels[texIdx]
                            }
                            if (gzdoom) {
                                // GZDoom-style wall-floor & wall-ceiling ambient occlusion contact shadow
                                val ao = when {
                                    vNorm < 0.06 -> (0.78f + (vNorm.toFloat() / 0.06f) * 0.22f)
                                    vNorm > 0.93 -> (0.76f + ((1.0f - vNorm.toFloat()) / 0.07f) * 0.24f)
                                    else -> 1.0f
                                }
                                internalPixels[y * internalW + x] = DoomTextures.shadeGZDoom(
                                    argb = texColor,
                                    baseLight = totalShade * ao,
                                    dynR = dynRgb[0],
                                    dynG = dynRgb[1],
                                    dynB = dynRgb[2],
                                    fogFactor = fogFactor,
                                    fogR = fogR,
                                    fogG = fogG,
                                    fogB = fogB,
                                    isEmissive = wallTex.brightMask[texIdx]
                                )
                            } else {
                                internalPixels[y * internalW + x] = DoomTextures.applyColormap(texColor, totalShade)
                            }
                            depthInternal[y * internalW + x] = nextPerpDist.toFloat().coerceIn(0.05f, 16.0f)
                        }
                    }
                    zBuffer[x] = nextPerpDist.toFloat()
                    clipTop = clipBot + 1
                    hitSolidWall = true
                    break
                } else {
                    // Open portal or raising DOOM door into next sector
                    val nextFloorH = sectors.floorH[nextMy][nextMx]
                    val nextCeilH = sectors.ceilH[nextMy][nextMx]
                    val nextIsSky = sectors.ceilTex[nextMy][nextMx] == DoomTextures.CEIL_SKY

                    val hitWx = playerX + nextRawDist * rayDirX
                    val hitWy = playerY + nextRawDist * rayDirY
                    val wallX = if (side == 0) hitWy else hitWx
                    val flipU = (side == 0 && rayDirX < 0.0) || (side == 1 && rayDirY > 0.0)
                    val uFrac = wallX - floor(wallX)
                    val uAligned = if (flipU) 1.0 - uFrac else uFrac
                    val signedWallX = if (flipU) -wallX else wallX
                    val worldZPerPx = nextPerpDist / focalPx
                    val sideShade = if (gzdoom) {
                        if (side == 1) 0.84f else 1.0f
                    } else {
                        if (side == 1) 0.72f else 1.0f
                    }
                    val distShade = (1.05f - (nextPerpDist.toFloat() / 11.8f)).coerceIn(0.10f, 1.0f)
                    val totalShade = (sideShade * distShade * curLight + flashBoost + sectorFlicker * 0.6f).coerceIn(0.08f, 1.0f)
                    if (gzdoom) {
                        dynamicLights.sampleAt(hitWx - rayDirX * 0.05, hitWy - rayDirY * 0.05, cellLights, dynRgb)
                    }
                    val fogFactor = if (gzdoom) ((nextPerpDist.toFloat() - 3.5f) / 13.5f).coerceIn(0f, 0.72f) else 0f

                    // Render partially raised hydraulic door hanging down from ceiling, then keep tracing underneath!
                    if (isAnimatedDoor) {
                        val doorCeilZ = max(curCeilH, nextCeilH)
                        val doorBottomZ = curFloorH + doorOpenFrac * (doorCeilZ - curFloorH)
                        val exactDoorTopY = halfView + ((eyeZ - doorCeilZ) * focalPx / nextPerpDist)
                        val exactDoorBotY = halfView + ((eyeZ - doorBottomZ) * focalPx / nextPerpDist)
                        val yDoorTop = floor(exactDoorTopY).toInt()
                        val yDoorBot = ceil(exactDoorBotY).toInt()
                        val dStart = max(clipTop, yDoorTop)
                        val dEnd = if (doorOpenFrac < 0.06f) clipBot else min(clipBot, yDoorBot)
                        if (dStart <= dEnd) {
                            val doorTile = customFaceWall ?: DoomTextures.WALL_DOOR
                            val doorTex = DoomTextures.wallTexture(doorTile)
                            val uCoord = (uAligned * doorTex.w).coerceIn(0.0, doorTex.w - 0.001)
                            val texU = floor(uCoord).toInt().coerceIn(0, doorTex.w - 1)
                            val fullDoorSpan = (halfView + ((eyeZ - curFloorH) * focalPx / nextPerpDist) - exactDoorTopY)
                                .coerceAtLeast(1e-4)
                            // Shift V upward as door slides into ceiling so rivets & hazard bars visibly rise!
                            val vShift = doorOpenFrac * doorTex.h
                            for (y in dStart..dEnd) {
                                val vCoord = ((((y + 0.5) - exactDoorTopY) / fullDoorSpan) * doorTex.h + vShift)
                                    .coerceIn(0.0, doorTex.h - 0.001)
                                val texV = floor(vCoord).toInt().coerceIn(0, doorTex.h - 1)
                                val texIdx = texV * doorTex.w + texU
                                val col = if (gzdoom && nextPerpDist < 10.0) {
                                    DoomTextures.sampleBilinear(
                                        doorTex.pixels, doorTex.w, doorTex.h, uCoord, vCoord,
                                        clampV = true, clampU = true
                                    )
                                } else {
                                    doorTex.pixels[texIdx]
                                }
                                internalPixels[y * internalW + x] = if (gzdoom) {
                                    DoomTextures.shadeGZDoom(
                                        argb = col,
                                        baseLight = totalShade,
                                        dynR = dynRgb[0],
                                        dynG = dynRgb[1],
                                        dynB = dynRgb[2],
                                        fogFactor = fogFactor,
                                        fogR = fogR,
                                        fogG = fogG,
                                        fogB = fogB,
                                        isEmissive = doorTex.brightMask[texIdx]
                                    )
                                } else {
                                    DoomTextures.applyColormap(col, totalShade)
                                }
                                depthInternal[y * internalW + x] = nextPerpDist.toFloat().coerceIn(0.05f, 16.0f)
                            }
                        }
                        if (yDoorBot + 1 > clipTop) clipTop = yDoorBot + 1
                        if (doorOpenFrac < 0.06f || clipTop > clipBot) {
                            zBuffer[x] = nextPerpDist.toFloat()
                            clipTop = clipBot + 1
                            hitSolidWall = true
                            break
                        }
                    }

                    if (nextFloorH > curFloorH) {
                        val exactNextFloorY = halfView + ((eyeZ - nextFloorH) * focalPx / nextPerpDist)
                        val yNextFloor = floor(exactNextFloorY).toInt()
                        val stepStart = max(clipTop, yNextFloor)
                        val stepEnd = min(clipBot, yFloorFar)
                        if (stepStart <= stepEnd) {
                            val lowerTile = mission.lowerTexMap?.getOrNull(nextMy)?.getOrNull(nextMx) ?: DoomTextures.WALL_STONE
                            val lowerTex = DoomTextures.wallTexture(lowerTile)
                            val texelsX = if (lowerTex.w < 32) lowerTex.w.toDouble() else 128.0
                            val texelsY = if (lowerTex.h < 64) lowerTex.h.toDouble() else 128.0
                            val uCoord = (((signedWallX * texelsX) % lowerTex.w) + lowerTex.w) % lowerTex.w
                            val texU = floor(uCoord).toInt().coerceIn(0, lowerTex.w - 1)
                            for (y in stepStart..stepEnd) {
                                val worldZ = eyeZ - ((y + 0.5) - halfView) * worldZPerPx
                                val rawV = (nextFloorH - worldZ) * texelsY
                                val vCoord = ((rawV % lowerTex.h) + lowerTex.h) % lowerTex.h
                                val texV = floor(vCoord).toInt().coerceIn(0, lowerTex.h - 1)
                                val texIdx = texV * lowerTex.w + texU
                                val col = if (gzdoom && nextPerpDist < 10.0) {
                                    DoomTextures.sampleBilinear(lowerTex.pixels, lowerTex.w, lowerTex.h, uCoord, vCoord)
                                } else {
                                    lowerTex.pixels[texIdx]
                                }
                                internalPixels[y * internalW + x] = if (gzdoom) {
                                    DoomTextures.shadeGZDoom(
                                        argb = col,
                                        baseLight = totalShade * 0.94f,
                                        dynR = dynRgb[0],
                                        dynG = dynRgb[1],
                                        dynB = dynRgb[2],
                                        fogFactor = fogFactor,
                                        fogR = fogR,
                                        fogG = fogG,
                                        fogB = fogB,
                                        isEmissive = lowerTex.brightMask[texIdx]
                                    )
                                } else {
                                    DoomTextures.applyColormap(col, totalShade)
                                }
                                depthInternal[y * internalW + x] = nextPerpDist.toFloat().coerceIn(0.05f, 16.0f)
                            }
                        }
                        if (yNextFloor - 1 < clipBot) clipBot = yNextFloor - 1
                        if (clipTop > clipBot) {
                            zBuffer[x] = nextPerpDist.toFloat()
                            hitSolidWall = true
                            break
                        }
                    }

                    if (!(curIsSky && nextIsSky) && nextCeilH < curCeilH) {
                        val exactNextCeilY = halfView + ((eyeZ - nextCeilH) * focalPx / nextPerpDist)
                        val yNextCeil = ceil(exactNextCeilY).toInt()
                        val upperStart = max(clipTop, yCeilFar)
                        val upperEnd = min(clipBot, yNextCeil)
                        if (upperStart <= upperEnd) {
                            val upperTile = mission.upperTexMap?.getOrNull(nextMy)?.getOrNull(nextMx) ?: DoomTextures.WALL_STARTAN
                            val upperTex = DoomTextures.wallTexture(upperTile)
                            val texelsX = if (upperTex.w < 32) upperTex.w.toDouble() else 128.0
                            val texelsY = if (upperTex.h < 64) upperTex.h.toDouble() else 128.0
                            val uCoord = (((signedWallX * texelsX) % upperTex.w) + upperTex.w) % upperTex.w
                            val texU = floor(uCoord).toInt().coerceIn(0, upperTex.w - 1)
                            for (y in upperStart..upperEnd) {
                                // Authentic DOOM bottom-pegged upper wall so lintel trim meets the opening cleanly
                                val worldZ = eyeZ - ((y + 0.5) - halfView) * worldZPerPx
                                val rawV = upperTex.h - (worldZ - nextCeilH) * texelsY
                                val vCoord = ((rawV % upperTex.h) + upperTex.h) % upperTex.h
                                val texV = floor(vCoord).toInt().coerceIn(0, upperTex.h - 1)
                                val texIdx = texV * upperTex.w + texU
                                val col = if (gzdoom && nextPerpDist < 10.0) {
                                    DoomTextures.sampleBilinear(upperTex.pixels, upperTex.w, upperTex.h, uCoord, vCoord)
                                } else {
                                    upperTex.pixels[texIdx]
                                }
                                internalPixels[y * internalW + x] = if (gzdoom) {
                                    DoomTextures.shadeGZDoom(
                                        argb = col,
                                        baseLight = totalShade * 0.95f,
                                        dynR = dynRgb[0],
                                        dynG = dynRgb[1],
                                        dynB = dynRgb[2],
                                        fogFactor = fogFactor,
                                        fogR = fogR,
                                        fogG = fogG,
                                        fogB = fogB,
                                        isEmissive = upperTex.brightMask[texIdx]
                                    )
                                } else {
                                    DoomTextures.applyColormap(col, totalShade)
                                }
                                depthInternal[y * internalW + x] = nextPerpDist.toFloat().coerceIn(0.05f, 16.0f)
                            }
                        }
                        if (yNextCeil + 1 > clipTop) clipTop = yNextCeil + 1
                        if (clipTop > clipBot) {
                            zBuffer[x] = nextPerpDist.toFloat()
                            hitSolidWall = true
                            break
                        }
                    }

                    mapX = nextMx
                    mapY = nextMy
                    curPerpDist = nextPerpDist
                }
            }

            if (!hitSolidWall && clipTop <= clipBot) {
                zBuffer[x] = 16.0f
                val bgCol = if (gzdoom) ((0xFF shl 24) or (fogR shl 16) or (fogG shl 8) or fogB) else 0xFF0E0A08.toInt()
                for (y in clipTop..clipBot) {
                    internalPixels[y * internalW + x] = bgCol
                    depthInternal[y * internalW + x] = 16.0f
                }
            }
        }
    }

    private fun shadeSpriteColor(
        rawTexel: Int,
        dynR: Float,
        dynG: Float,
        dynB: Float,
        baseShade: Float,
        gzdoom: Boolean,
        isEmissive: Boolean
    ): Int {
        if (!gzdoom) return DoomTextures.applyColormap(rawTexel, baseShade)
        if (isEmissive) return rawTexel
        return DoomTextures.shadeGZDoom(
            argb = rawTexel,
            baseLight = baseShade,
            dynR = dynR,
            dynG = dynG,
            dynB = dynB,
            fogFactor = 0f,
            fogR = 0,
            fogG = 0,
            fogB = 0,
            isEmissive = false
        )
    }

    private fun projectScreenX(relAngle: Double): Int {
        return (internalW * 0.5 + tan(relAngle) * focalPx).toInt()
    }

    private fun sectorFloorAt(wx: Double, wy: Double): Double {
        val mx = floor(wx).toInt().coerceIn(0, mapW - 1)
        val my = floor(wy).toInt().coerceIn(0, mapH - 1)
        return sectors.floorH[my][mx]
    }

    private fun isBloomVisible(sx: Int, sy: Int, depthF: Float): Boolean {
        if (sx !in 0 until internalW || sy !in 0 until viewH) return false
        return depthF < zBuffer[sx] && depthF <= depthInternal[sy * internalW + sx] + 0.04f
    }

    private fun renderKeycards(eyeZ: Double, gzdoom: Boolean) {
        val pulse = (0.82 + 0.18 * sin(tickCount * 0.22)).toFloat()
        val halfView = viewH * 0.5
        val halfW = internalW * 0.5
        val cosP = cos(playerAngle)
        val sinP = sin(playerAngle)
        for (k in keycards) {
            if (k.collected) continue
            val dx = k.spec.x - playerX
            val dy = k.spec.y - playerY
            val perpDist = dx * cosP + dy * sinP
            if (perpDist < 0.25 || perpDist > 13.0) continue
            val camRight = -dx * sinP + dy * cosP
            val screenX = (halfW + (camRight / perpDist) * focalPx).toInt()
            if (screenX < -64 || screenX >= internalW + 64) continue

            val keySprite = when {
                k.spec.label.contains("BLUE", ignoreCase = true) -> DoomSprites.keyBlue
                k.spec.label.contains("YELLOW", ignoreCase = true) -> DoomSprites.keyYellow
                else -> DoomSprites.keyRed
            }

            val floorY = halfView + ((eyeZ - sectorFloorAt(k.spec.x, k.spec.y)) * focalPx / perpDist)
            val h = (focalPx / perpDist * 0.36).toInt().coerceIn(6, 56)
            val w = if (keySprite != null) {
                (h * (keySprite.w.toFloat() / keySprite.h.toFloat())).toInt().coerceIn(5, 56)
            } else {
                (h * 0.78).toInt().coerceIn(5, 44)
            }
            val bob = (sin(tickCount * 0.18) * 3.0).toInt()
            val rawBotY = floorY.toInt() - (h * 0.25).toInt() + bob
            val rawTopY = rawBotY - h
            val topY = rawTopY.coerceAtLeast(0)
            val botY = rawBotY.coerceAtMost(viewH - 1)
            val leftX = (screenX - w / 2).coerceAtLeast(0)
            val rightX = (screenX + w / 2).coerceAtMost(internalW - 1)
            if (topY > botY || leftX > rightX) continue

            val depthF = perpDist.toFloat()
            val depthStore = depthF.coerceIn(0.05f, 16.0f)
            val bloomSy = ((topY + botY) / 2).coerceIn(0, viewH - 1)
            if (gzdoom && isBloomVisible(screenX, bloomSy, depthF)) {
                val c = k.spec.colorArgb
                bloomSpots.add(
                    BloomSpot(
                        sx = screenX,
                        sy = bloomSy,
                        radius = (h * 0.7).toInt().coerceIn(5, 22),
                        r = (c ushr 16) and 0xFF,
                        g = (c ushr 8) and 0xFF,
                        b = c and 0xFF
                    )
                )
            }

            for (x in leftX..rightX) {
                if (depthF >= zBuffer[x]) continue
                val u = (x - (screenX - w / 2)).toFloat() / max(1, w)
                for (y in topY..botY) {
                    val idx = y * internalW + x
                    if (depthF >= depthInternal[idx]) continue
                    val v = (y - rawTopY).toFloat() / max(1, h)
                    val col = if (keySprite != null) {
                        val texel = if (gzdoom) DoomSprites.sampleSpriteSmooth(keySprite, u, v) else DoomSprites.sampleSprite(keySprite, u, v)
                        if (texel == 0) continue else texel
                    } else {
                        val isFrame = u < 0.12f || u > 0.88f || v < 0.1f || v > 0.9f
                        val isStripe = v in 0.24f..0.40f
                        val isChip = u in 0.24f..0.48f && v in 0.56f..0.76f
                        when {
                            isFrame -> 0xFF1A1C20.toInt()
                            isStripe -> 0xFFEAEAEA.toInt()
                            isChip -> 0xFFFFE57F.toInt()
                            else -> k.spec.colorArgb
                        }
                    }
                    internalPixels[idx] = if (gzdoom) col else DoomTextures.applyColormap(col, pulse)
                    depthInternal[idx] = depthStore
                }
            }
        }
    }

    private fun renderExitBeacon(mission: DoomMission, eyeZ: Double, gzdoom: Boolean) {
        val dx = mission.exit.x - playerX
        val dy = mission.exit.y - playerY
        val cosP = cos(playerAngle)
        val sinP = sin(playerAngle)
        val perpDist = dx * cosP + dy * sinP
        if (perpDist < 0.25 || perpDist > 15.0) return
        val camRight = -dx * sinP + dy * cosP
        val screenX = (internalW * 0.5 + (camRight / perpDist) * focalPx).toInt()
        if (screenX < -96 || screenX >= internalW + 96) return

        val unlocked = isExitUnlocked(mission)
        val floorY = viewH * 0.5 + ((eyeZ - sectorFloorAt(mission.exit.x, mission.exit.y)) * focalPx / perpDist)
        val h = (focalPx / perpDist * 0.82).toInt().coerceIn(10, viewH)
        val w = (h * 0.46).toInt().coerceIn(6, 90)
        val rawBotY = floorY.toInt()
        val rawTopY = rawBotY - h
        val topY = rawTopY.coerceAtLeast(0)
        val botY = rawBotY.coerceAtMost(viewH - 1)
        val leftX = (screenX - w / 2).coerceAtLeast(0)
        val rightX = (screenX + w / 2).coerceAtMost(internalW - 1)
        if (topY > botY || leftX > rightX) return

        val coreColor = if (unlocked) 0xFF39FF6E.toInt() else 0xFFFF3B30.toInt()
        val shade = (1.0f - perpDist.toFloat() / 13.0f).coerceIn(0.28f, 1.0f)
        val depthF = perpDist.toFloat()
        val depthStore = depthF.coerceIn(0.05f, 16.0f)
        val bloomSy = (rawTopY + (h * 0.38).toInt()).coerceIn(0, viewH - 1)

        if (gzdoom && isBloomVisible(screenX, bloomSy, depthF)) {
            bloomSpots.add(
                BloomSpot(
                    sx = screenX,
                    sy = bloomSy,
                    radius = (h * 0.42).toInt().coerceIn(6, 26),
                    r = if (unlocked) 57 else 255,
                    g = if (unlocked) 255 else 59,
                    b = if (unlocked) 110 else 48
                )
            )
        }

        if (gzdoom) {
            dynamicLights.sampleAllAt(mission.exit.x, mission.exit.y, spriteDynScratch)
        } else {
            spriteDynScratch[0] = 0f; spriteDynScratch[1] = 0f; spriteDynScratch[2] = 0f
        }
        val exitDynR = spriteDynScratch[0]
        val exitDynG = spriteDynScratch[1]
        val exitDynB = spriteDynScratch[2]

        for (x in leftX..rightX) {
            if (depthF >= zBuffer[x]) continue
            val u = (x - (screenX - w / 2)).toFloat() / max(1, w)
            for (y in topY..botY) {
                val idx = y * internalW + x
                val feetEps = if (y >= rawBotY - 1) 0.03f else 0f
                if (depthF >= depthInternal[idx] + feetEps) continue
                val v = (y - rawTopY).toFloat() / max(1, h)
                val isSwitch = u in 0.28f..0.72f && v in 0.24f..0.52f
                val isBorder = u < 0.10f || u > 0.90f || v < 0.06f || v > 0.94f
                val isTrim = v in 0.58f..0.64f && u in 0.20f..0.80f
                val col = when {
                    isSwitch -> coreColor
                    isTrim -> 0xFFE6B822.toInt()
                    isBorder -> 0xFF282C30.toInt()
                    else -> 0xFF5A626A.toInt()
                }
                internalPixels[idx] = shadeSpriteColor(
                    col,
                    exitDynR,
                    exitDynG,
                    exitDynB,
                    shade,
                    gzdoom,
                    isEmissive = isSwitch
                )
                depthInternal[idx] = depthStore
            }
        }
    }

    private fun renderBarrels(eyeZ: Double, gzdoom: Boolean) {
        val halfView = viewH * 0.5
        val halfW = internalW * 0.5
        val cosP = cos(playerAngle)
        val sinP = sin(playerAngle)
        for (b in barrels) {
            if (!b.intact && b.explodeTicks <= 0) continue
            val dx = b.x - playerX
            val dy = b.y - playerY
            val perpDist = dx * cosP + dy * sinP
            if (perpDist < 0.25 || perpDist > 13.0) continue
            val camRight = -dx * sinP + dy * cosP
            val screenX = (halfW + (camRight / perpDist) * focalPx).toInt()
            if (screenX < -128 || screenX >= internalW + 128) continue

            val floorY = halfView + ((eyeZ - sectorFloorAt(b.x, b.y)) * focalPx / perpDist)
            val shade = (1.02f - perpDist.toFloat() / 12.0f).coerceIn(0.20f, 1.0f)
            val depthF = perpDist.toFloat()
            val depthStore = depthF.coerceIn(0.05f, 16.0f)

            if (b.intact) {
                val bmp = DoomSprites.barrel
                val h = (focalPx / perpDist * 0.48).toInt().coerceIn(8, viewH)
                val w = (h * (bmp.w.toFloat() / bmp.h.toFloat())).toInt().coerceIn(6, 96)
                val rawBotY = floorY.toInt()
                val rawTopY = rawBotY - h
                val topY = rawTopY.coerceAtLeast(0)
                val botY = rawBotY.coerceAtMost(viewH - 1)
                val leftX = (screenX - w / 2).coerceAtLeast(0)
                val rightX = (screenX + w / 2).coerceAtMost(internalW - 1)
                if (topY > botY || leftX > rightX) continue
                if (gzdoom) {
                    dynamicLights.sampleAllAt(b.x, b.y, spriteDynScratch)
                } else {
                    spriteDynScratch[0] = 0f; spriteDynScratch[1] = 0f; spriteDynScratch[2] = 0f
                }
                val barrelDynR = spriteDynScratch[0]
                val barrelDynG = spriteDynScratch[1]
                val barrelDynB = spriteDynScratch[2]
                for (x in leftX..rightX) {
                    if (depthF >= zBuffer[x]) continue
                    val u = (x - (screenX - w / 2)).toFloat() / max(1, w)
                    for (y in topY..botY) {
                        val idx = y * internalW + x
                        val feetEps = if (y >= rawBotY - 1) 0.03f else 0f
                        if (depthF >= depthInternal[idx] + feetEps) continue
                        val v = (y - rawTopY).toFloat() / max(1, h)
                        val texel = if (gzdoom) DoomSprites.sampleSpriteSmooth(bmp, u, v) else DoomSprites.sampleSprite(bmp, u, v)
                        if (texel != 0) {
                            internalPixels[idx] = shadeSpriteColor(
                                texel,
                                barrelDynR,
                                barrelDynG,
                                barrelDynB,
                                shade,
                                gzdoom,
                                isEmissive = gzdoom && DoomSprites.isEmissiveTexel(texel)
                            )
                            depthInternal[idx] = depthStore
                        }
                    }
                }
            } else {
                val expFrames = DoomSprites.barrelExplosion
                val bloomSy = (floorY.toInt() - 14).coerceIn(0, viewH - 1)
                if (gzdoom && isBloomVisible(screenX, bloomSy, depthF)) {
                    bloomSpots.add(
                        BloomSpot(
                            sx = screenX,
                            sy = bloomSy,
                            radius = (focalPx / perpDist * 0.55).toInt().coerceIn(10, 44),
                            r = 255,
                            g = 148,
                            b = 42
                        )
                    )
                }
                if (expFrames.isNotEmpty()) {
                    val fIdx = (((14 - b.explodeTicks) * expFrames.size) / 14).coerceIn(0, expFrames.lastIndex)
                    val bmp = expFrames[fIdx]
                    val h = (focalPx / perpDist * 0.85).toInt().coerceIn(10, viewH)
                    val w = (h * (bmp.w.toFloat() / bmp.h.toFloat())).toInt().coerceIn(8, 120)
                    val rawBotY = floorY.toInt()
                    val rawTopY = rawBotY - h
                    val topY = rawTopY.coerceAtLeast(0)
                    val botY = rawBotY.coerceAtMost(viewH - 1)
                    val leftX = (screenX - w / 2).coerceAtLeast(0)
                    val rightX = (screenX + w / 2).coerceAtMost(internalW - 1)
                    if (topY > botY || leftX > rightX) continue
                    for (x in leftX..rightX) {
                        if (depthF >= zBuffer[x]) continue
                        val u = (x - (screenX - w / 2)).toFloat() / max(1, w)
                        for (y in topY..botY) {
                            val idx = y * internalW + x
                            if (depthF >= depthInternal[idx]) continue
                            val v = (y - rawTopY).toFloat() / max(1, h)
                            val texel = if (gzdoom) DoomSprites.sampleSpriteSmooth(bmp, u, v) else DoomSprites.sampleSprite(bmp, u, v)
                            if (texel != 0) {
                                internalPixels[idx] = texel
                                depthInternal[idx] = depthStore
                            }
                        }
                    }
                } else {
                    val blastSize = (focalPx / perpDist * (0.65 + (14 - b.explodeTicks) * 0.04)).toInt().coerceIn(10, viewH)
                    val rawBotY = floorY.toInt()
                    val rawTopY = rawBotY - blastSize
                    val topY = rawTopY.coerceAtLeast(0)
                    val botY = rawBotY.coerceAtMost(viewH - 1)
                    val leftX = (screenX - blastSize / 2).coerceAtLeast(0)
                    val rightX = (screenX + blastSize / 2).coerceAtMost(internalW - 1)
                    if (topY > botY || leftX > rightX) continue
                    for (x in leftX..rightX) {
                        if (depthF >= zBuffer[x]) continue
                        val u = ((x - screenX).toFloat() / max(1, blastSize / 2))
                        for (y in topY..botY) {
                            val idx = y * internalW + x
                            if (depthF >= depthInternal[idx]) continue
                            val v = ((y - (rawTopY + blastSize / 2)).toFloat() / max(1, blastSize / 2))
                            val r2 = u * u + v * v
                            if (r2 < 0.9f) {
                                val col = when {
                                    r2 < 0.25f -> 0xFFFFFF99.toInt()
                                    r2 < 0.55f -> 0xFFFF8818.toInt()
                                    else -> 0xFFD02612.toInt()
                                }
                                internalPixels[idx] = col
                                depthInternal[idx] = depthStore
                            }
                        }
                    }
                }
            }
        }
    }

    private fun renderPickups(eyeZ: Double, gzdoom: Boolean) {
        val halfView = viewH * 0.5
        val halfW = internalW * 0.5
        val cosP = cos(playerAngle)
        val sinP = sin(playerAngle)
        for (p in pickups) {
            if (p.respawnTicks > 0) continue
            val dx = p.x - playerX
            val dy = p.y - playerY
            val perpDist = dx * cosP + dy * sinP
            if (perpDist < 0.25 || perpDist > 13.0) continue
            val camRight = -dx * sinP + dy * cosP
            val screenX = (halfW + (camRight / perpDist) * focalPx).toInt()
            if (screenX < -96 || screenX >= internalW + 96) continue

            val bmp = when (p.kind) {
                PickupKind.MEDIKIT -> DoomSprites.medikit
                PickupKind.AMMO_CLIP -> DoomSprites.ammoClip
                PickupKind.GREEN_ARMOR -> DoomSprites.greenArmor
                PickupKind.MEGA_ARMOR -> DoomSprites.megaArmor
                PickupKind.SOUL_SPHERE -> DoomSprites.soulSphere
                PickupKind.BERSERK_PACK -> DoomSprites.berserkPack
                PickupKind.SHOTGUN -> DoomSprites.shotgunPickup
                PickupKind.CHAINGUN -> DoomSprites.chaingunPickup
                PickupKind.PLASMA_RIFLE -> DoomSprites.plasmaPickup
                else -> DoomSprites.medikit
            }
            val isWeapon = p.kind == PickupKind.SHOTGUN || p.kind == PickupKind.CHAINGUN || p.kind == PickupKind.PLASMA_RIFLE
            val isSuperPowerup = p.kind == PickupKind.SOUL_SPHERE || p.kind == PickupKind.MEGA_ARMOR || p.kind == PickupKind.BERSERK_PACK
            val heightFactor = when {
                p.kind == PickupKind.SOUL_SPHERE -> 0.42
                isWeapon -> 0.30
                isSuperPowerup -> 0.38
                else -> 0.34
            }
            val floorY = halfView + ((eyeZ - sectorFloorAt(p.x, p.y)) * focalPx / perpDist)
            val h = (focalPx / perpDist * heightFactor).toInt().coerceIn(5, 62)
            val w = (h * (bmp.w.toFloat() / bmp.h.toFloat())).toInt().coerceIn(5, 92)
            val bob = if (p.kind == PickupKind.SOUL_SPHERE || isWeapon) {
                (sin(tickCount * 0.16 + p.x + p.y) * 3.0).toInt()
            } else 0
            val lift = if (p.kind == PickupKind.SOUL_SPHERE) (h * 0.22).toInt() else if (isWeapon) (h * 0.14).toInt() else 0
            val rawBotY = floorY.toInt() - lift + bob
            val rawTopY = rawBotY - h
            val topY = rawTopY.coerceAtLeast(0)
            val botY = rawBotY.coerceAtMost(viewH - 1)
            val leftX = (screenX - w / 2).coerceAtLeast(0)
            val rightX = (screenX + w / 2).coerceAtMost(internalW - 1)
            if (topY > botY || leftX > rightX) continue

            val shade = (1.0f - perpDist.toFloat() / 13.0f).coerceIn(0.26f, 1.0f)
            val depthF = perpDist.toFloat()
            val depthStore = depthF.coerceIn(0.05f, 16.0f)
            val bloomSy = ((topY + botY) / 2).coerceIn(0, viewH - 1)

            if (gzdoom && isBloomVisible(screenX, bloomSy, depthF)) {
                when (p.kind) {
                    PickupKind.SOUL_SPHERE -> bloomSpots.add(
                        BloomSpot(screenX, bloomSy, (h * 0.72).toInt().coerceIn(6, 26), 72, 168, 255)
                    )
                    PickupKind.PLASMA_RIFLE -> bloomSpots.add(
                        BloomSpot(screenX, bloomSy, (h * 0.75).toInt().coerceIn(6, 24), 56, 224, 255)
                    )
                    PickupKind.MEGA_ARMOR -> bloomSpots.add(
                        BloomSpot(screenX, bloomSy, (h * 0.58).toInt().coerceIn(5, 20), 64, 150, 255)
                    )
                    PickupKind.BERSERK_PACK -> bloomSpots.add(
                        BloomSpot(screenX, bloomSy, (h * 0.60).toInt().coerceIn(5, 20), 255, 76, 52)
                    )
                }
            }

            if (gzdoom) {
                dynamicLights.sampleAllAt(p.x, p.y, spriteDynScratch)
            } else {
                spriteDynScratch[0] = 0f; spriteDynScratch[1] = 0f; spriteDynScratch[2] = 0f
            }
            val pickupDynR = spriteDynScratch[0]
            val pickupDynG = spriteDynScratch[1]
            val pickupDynB = spriteDynScratch[2]

            for (x in leftX..rightX) {
                if (depthF >= zBuffer[x]) continue
                val u = (x - (screenX - w / 2)).toFloat() / max(1, w)
                for (y in topY..botY) {
                    val idx = y * internalW + x
                    val feetEps = if (lift == 0 && y >= rawBotY - 1) 0.03f else 0f
                    if (depthF >= depthInternal[idx] + feetEps) continue
                    val v = (y - rawTopY).toFloat() / max(1, h)
                    val texel = if (gzdoom) DoomSprites.sampleSpriteSmooth(bmp, u, v) else DoomSprites.sampleSprite(bmp, u, v)
                    if (texel != 0) {
                        val emissive = p.kind == PickupKind.SOUL_SPHERE ||
                            (gzdoom && (isSuperPowerup || p.kind == PickupKind.PLASMA_RIFLE) && DoomSprites.isEmissiveTexel(texel))
                        internalPixels[idx] = shadeSpriteColor(texel, pickupDynR, pickupDynG, pickupDynB, shade, gzdoom, isEmissive = emissive)
                        depthInternal[idx] = depthStore
                    }
                }
            }
        }
    }

    private fun renderEnemies(eyeZ: Double, gzdoom: Boolean) {
        val sorted = enemies.filter { it.hp > 0 || it.deadTicks > 40 }
            .sortedBy {
                val dx = it.x - playerX
                val dy = it.y - playerY
                dx * dx + dy * dy
            }
        val halfView = viewH * 0.5
        val halfW = internalW * 0.5
        val cosP = cos(playerAngle)
        val sinP = sin(playerAngle)
        val dynRgb = FloatArray(3)

        for (e in sorted) {
            val dx = e.x - playerX
            val dy = e.y - playerY
            val perpDist = dx * cosP + dy * sinP
            if (perpDist < 0.28 || perpDist > 14.0) continue
            val camRight = -dx * sinP + dy * cosP
            val screenX = (halfW + (camRight / perpDist) * focalPx).toInt()
            if (screenX < -180 || screenX >= internalW + 180) continue

            val isDying = e.hp <= 0
            val isAttacking = !isDying && e.cooldown in 1..8
            val bmp = when {
                isDying -> when (e.kind) {
                    EnemyKind.ZOMBIE -> DoomSprites.zombieDead
                    EnemyKind.DEMON -> DoomSprites.demonDead ?: DoomSprites.impDead
                    EnemyKind.BARON -> DoomSprites.baronDead
                    else -> DoomSprites.impDead
                }
                e.kind == EnemyKind.BARON -> if (isAttacking) DoomSprites.baronAttack else DoomSprites.baronIdle
                e.kind == EnemyKind.DEMON -> {
                    if (isAttacking) (DoomSprites.demonAttack ?: DoomSprites.impAttack)
                    else (DoomSprites.demonIdle ?: DoomSprites.impIdle)
                }
                e.kind == EnemyKind.ZOMBIE -> if (isAttacking) DoomSprites.zombieAttack else DoomSprites.zombieIdle
                else -> if (isAttacking) DoomSprites.impAttack else DoomSprites.impIdle
            }

            val scale = if (e.isBoss) 1.02 else 0.78
            val floorY = halfView + ((eyeZ - sectorFloorAt(e.x, e.y)) * focalPx / perpDist)
            val spriteH = (focalPx / perpDist * scale).toInt().coerceIn(8, viewH * 2)
            val spriteW = (spriteH * (bmp.w.toFloat() / bmp.h.toFloat())).toInt().coerceIn(6, 220)
            val rawBotY = floorY.toInt()
            val rawTopY = rawBotY - spriteH
            val drawStartY = rawTopY.coerceAtLeast(0)
            val drawEndY = rawBotY.coerceAtMost(viewH - 1)
            val drawStartX = (screenX - spriteW / 2).coerceAtLeast(0)
            val drawEndX = (screenX + spriteW / 2).coerceAtMost(internalW - 1)
            if (drawStartY > drawEndY || drawStartX > drawEndX) continue

            val sectorL = sectors.lightLevel?.getOrNull(floor(e.y).toInt().coerceIn(0, mapH - 1))
                ?.getOrNull(floor(e.x).toInt().coerceIn(0, mapW - 1)) ?: 1.0f
            val shade = ((1.05f - perpDist.toFloat() / 12.2f) * sectorL).coerceIn(0.18f, 1.0f)
            val strideBob = if (isDying) 0 else ((sin(e.phase) * spriteH * 0.025).toInt())
            val depthF = perpDist.toFloat()
            val depthStore = depthF.coerceIn(0.05f, 16.0f)

            if (gzdoom) {
                dynamicLights.sampleAllAt(e.x, e.y, dynRgb)
                val bloomSy = (rawTopY + spriteH * 0.35).toInt().coerceIn(0, viewH - 1)
                if (isAttacking && isBloomVisible(screenX, bloomSy, depthF)) {
                    bloomSpots.add(
                        BloomSpot(
                            sx = screenX,
                            sy = bloomSy,
                            radius = (spriteH * 0.30).toInt().coerceIn(4, 18),
                            r = if (e.isBoss) 72 else 255,
                            g = if (e.isBoss) 255 else 132,
                            b = if (e.isBoss) 96 else 36
                        )
                    )
                }
            }

            for (x in drawStartX..drawEndX) {
                if (depthF >= zBuffer[x]) continue
                val u = (x - (screenX - spriteW / 2)).toFloat() / max(1, spriteW)
                for (y in drawStartY..drawEndY) {
                    val idx = y * internalW + x
                    val feetEps = if (y >= rawBotY - 1) 0.03f else 0f
                    if (depthF >= depthInternal[idx] + feetEps) continue
                    val v = (y - rawTopY + strideBob).toFloat() / max(1, spriteH)
                    val rawTexel = if (gzdoom) DoomSprites.sampleSpriteSmooth(bmp, u, v) else DoomSprites.sampleSprite(bmp, u, v)
                    if (rawTexel == 0) continue
                    val col = when {
                        e.hurtTicks > 0 -> 0xFFFFFFFF.toInt()
                        gzdoom -> DoomTextures.shadeGZDoom(
                            argb = rawTexel,
                            baseLight = shade,
                            dynR = dynRgb[0],
                            dynG = dynRgb[1],
                            dynB = dynRgb[2],
                            fogFactor = 0f,
                            fogR = 0,
                            fogG = 0,
                            fogB = 0,
                            isEmissive = !isDying && DoomSprites.isEmissiveTexel(rawTexel)
                        )
                        else -> DoomTextures.applyColormap(rawTexel, shade)
                    }
                    internalPixels[idx] = col
                    depthInternal[idx] = depthStore
                }
            }
        }
    }

    private fun renderProjectilesAndParticles(eyeZ: Double, gzdoom: Boolean) {
        val halfView = viewH * 0.5
        val halfW = internalW * 0.5
        val cosP = cos(playerAngle)
        val sinP = sin(playerAngle)

        for (pr in projectiles) {
            val dx = pr.x - playerX
            val dy = pr.y - playerY
            val perpDist = dx * cosP + dy * sinP
            if (perpDist < 0.22 || perpDist > 14.0) continue
            val camRight = -dx * sinP + dy * cosP
            val screenX = (halfW + (camRight / perpDist) * focalPx).toInt()
            if (screenX < -56 || screenX >= internalW + 56) continue

            val bmp = when {
                pr.isPlayerPlasma -> DoomSprites.playerPlasma
                pr.isBaronPlasma -> DoomSprites.baronPlasma
                else -> DoomSprites.impFireball
            }
            val centerY = (halfView + ((eyeZ - pr.z) * focalPx / perpDist)).toInt()
            val size = (focalPx / perpDist * (if (pr.isPlayerPlasma) 0.30 else 0.28)).toInt().coerceIn(5, 44)
            val topY = (centerY - size / 2).coerceAtLeast(0)
            val botY = (centerY + size / 2).coerceAtMost(viewH - 1)
            val leftX = (screenX - size / 2).coerceAtLeast(0)
            val rightX = (screenX + size / 2).coerceAtMost(internalW - 1)
            if (topY > botY || leftX > rightX) continue

            val depthF = perpDist.toFloat()
            val depthStore = depthF.coerceIn(0.05f, 16.0f)

            if (gzdoom && isBloomVisible(screenX, centerY, depthF)) {
                bloomSpots.add(
                    BloomSpot(
                        sx = screenX,
                        sy = centerY,
                        radius = (size * 1.15f).toInt().coerceIn(6, 28),
                        r = when {
                            pr.isPlayerPlasma -> 64
                            pr.isBaronPlasma -> 68
                            else -> 255
                        },
                        g = when {
                            pr.isPlayerPlasma -> 225
                            pr.isBaronPlasma -> 255
                            else -> 135
                        },
                        b = when {
                            pr.isPlayerPlasma -> 255
                            pr.isBaronPlasma -> 98
                            else -> 32
                        }
                    )
                )
            }

            for (x in leftX..rightX) {
                if (depthF >= zBuffer[x]) continue
                val u = (x - (screenX - size / 2)).toFloat() / max(1, size)
                for (y in topY..botY) {
                    val idx = y * internalW + x
                    if (depthF >= depthInternal[idx]) continue
                    val v = (y - (centerY - size / 2)).toFloat() / max(1, size)
                    val texel = if (gzdoom) DoomSprites.sampleSpriteSmooth(bmp, u, v) else DoomSprites.sampleSprite(bmp, u, v)
                    if (texel != 0) {
                        internalPixels[idx] = texel
                        depthInternal[idx] = depthStore
                    }
                }
            }
        }

        for (pt in particles) {
            val dx = pt.x - playerX
            val dy = pt.y - playerY
            val perpDist = dx * cosP + dy * sinP
            if (perpDist < 0.22 || perpDist > 12.0) continue
            val camRight = -dx * sinP + dy * cosP
            val screenX = (halfW + (camRight / perpDist) * focalPx).toInt()
            if (screenX < -36 || screenX >= internalW + 36) continue

            val bmp = when (pt.kind) {
                1 -> DoomSprites.bloodSplat
                2 -> DoomSprites.impFireball
                3 -> DoomSprites.playerPlasma
                else -> DoomSprites.bulletPuff
            }
            val centerY = (halfView + ((eyeZ - pt.z) * focalPx / perpDist)).toInt()
            val scale = if (pt.kind == 2 || pt.kind == 3) 0.20 else 0.16
            val size = (focalPx / perpDist * scale).toInt().coerceIn(3, 28)
            val topY = (centerY - size / 2).coerceAtLeast(0)
            val botY = (centerY + size / 2).coerceAtMost(viewH - 1)
            val leftX = (screenX - size / 2).coerceAtLeast(0)
            val rightX = (screenX + size / 2).coerceAtMost(internalW - 1)
            if (topY > botY || leftX > rightX) continue

            val depthF = perpDist.toFloat()
            val depthStore = depthF.coerceIn(0.05f, 16.0f)

            for (x in leftX..rightX) {
                if (depthF >= zBuffer[x]) continue
                val u = (x - (screenX - size / 2)).toFloat() / max(1, size)
                for (y in topY..botY) {
                    val idx = y * internalW + x
                    if (depthF >= depthInternal[idx]) continue
                    val v = (y - (centerY - size / 2)).toFloat() / max(1, size)
                    val texel = DoomSprites.sampleSprite(bmp, u, v)
                    if (texel != 0) {
                        internalPixels[idx] = texel
                        depthInternal[idx] = depthStore
                    }
                }
            }
        }
    }

    private fun renderWeapon(gzdoom: Boolean) {
        val firing = muzzleFlashTicks > 0
        val pumping = activeWeapon == WeaponType.SHOTGUN && !firing && shotgunPumpTicks in 2..9
        val chaingunJitter = if (activeWeapon == WeaponType.CHAINGUN && firing) ((tickCount % 2) * 2 - 1) else 0
        val switchDrop = if (weaponSwitchTicks > 0) {
            val phase = if (weaponSwitchTicks > 5) (10 - weaponSwitchTicks) else weaponSwitchTicks
            phase * 11
        } else 0

        val bobX = (cos(bobPhase * 0.5) * 6.0).toInt() + chaingunJitter
        val bobY = (abs(sin(bobPhase)) * 5.0).toInt() +
            (if (firing) 5 else 0) +
            (if (pumping) 3 else 0) +
            switchDrop

        val weaponBmp = when (activeWeapon) {
            WeaponType.PISTOL -> if (firing) DoomSprites.pistolRecoil else DoomSprites.pistolIdle
            WeaponType.SHOTGUN -> when {
                firing -> DoomSprites.shotgunFire
                pumping -> DoomSprites.shotgunPump
                else -> DoomSprites.shotgunIdle
            }
            WeaponType.CHAINGUN -> if (firing) DoomSprites.chaingunFire else DoomSprites.chaingunIdle
            WeaponType.PLASMA -> if (firing) DoomSprites.plasmaFire else DoomSprites.plasmaIdle
        }
        val heightRatio = when (activeWeapon) {
            WeaponType.PISTOL -> 0.36
            WeaponType.SHOTGUN -> 0.40
            WeaponType.CHAINGUN -> 0.39
            WeaponType.PLASMA -> 0.41
        }
        val bmpAspect = weaponBmp.w.toFloat() / weaponBmp.h.coerceAtLeast(1).toFloat()
        val maxWeaponH = (viewH * heightRatio).toInt().coerceIn(44, 132)
        val maxWeaponW = (internalW * 0.62).toInt().coerceAtLeast(48)
        var weaponH = maxWeaponH
        var weaponW = (weaponH * bmpAspect).roundToInt()
        if (weaponW > maxWeaponW) {
            weaponW = maxWeaponW
            weaponH = (weaponW / bmpAspect).roundToInt().coerceAtLeast(32)
        }
        val leftX = internalW / 2 - weaponW / 2 + bobX
        val topY = viewH - weaponH + bobY
        val pDyn = weaponDynScratch
        if (gzdoom) {
            dynamicLights.sampleAllAt(playerX, playerY, pDyn)
        } else {
            pDyn[0] = 0f; pDyn[1] = 0f; pDyn[2] = 0f
        }

        if (firing) {
            val isPlasma = activeWeapon == WeaponType.PLASMA
            val flashBmp = if (isPlasma) DoomSprites.playerPlasma else DoomSprites.muzzleFlash
            val flashScale = when (activeWeapon) {
                WeaponType.SHOTGUN -> 0.80
                WeaponType.CHAINGUN -> 0.68
                WeaponType.PLASMA -> 0.56
                WeaponType.PISTOL -> 0.72
            }
            val flashW = (weaponW * flashScale).toInt().coerceAtLeast(18)
            val flashH = (flashW * (flashBmp.h.toFloat() / flashBmp.w.toFloat())).toInt().coerceAtLeast(14)
            val fLeft = internalW / 2 - flashW / 2 + bobX
            val fTop = topY - (flashH * if (isPlasma) 0.35 else 0.50).toInt()
            if (gzdoom) {
                bloomSpots.add(
                    BloomSpot(
                        sx = internalW / 2 + bobX,
                        sy = (fTop + flashH / 2).coerceIn(0, viewH - 1),
                        radius = (flashW * 0.75).toInt().coerceIn(10, 38),
                        r = if (isPlasma) 64 else 255,
                        g = if (isPlasma) 224 else 178,
                        b = if (isPlasma) 255 else 58
                    )
                )
            }
            for (dy in 0 until flashH) {
                val py = fTop + dy
                if (py !in 0 until viewH) continue
                val v = dy.toFloat() / max(1, flashH)
                for (dx in 0 until flashW) {
                    val px = fLeft + dx
                    if (px !in 0 until internalW) continue
                    val texel = if (gzdoom) {
                        DoomSprites.sampleSpriteSmooth(flashBmp, dx.toFloat() / max(1, flashW), v)
                    } else {
                        DoomSprites.sampleSprite(flashBmp, dx.toFloat() / max(1, flashW), v)
                    }
                    if (texel != 0) internalPixels[py * internalW + px] = texel
                }
            }
        }

        for (dy in 0 until weaponH) {
            val py = topY + dy
            if (py !in 0 until viewH) continue
            val v = dy.toFloat() / max(1, weaponH)
            for (dx in 0 until weaponW) {
                val px = leftX + dx
                if (px !in 0 until internalW) continue
                val texel = if (gzdoom) {
                    DoomSprites.sampleSpriteSmooth(weaponBmp, dx.toFloat() / max(1, weaponW), v)
                } else {
                    DoomSprites.sampleSprite(weaponBmp, dx.toFloat() / max(1, weaponW), v)
                }
                if (texel != 0) {
                    val emissiveCoil = activeWeapon == WeaponType.PLASMA && DoomSprites.isEmissiveTexel(texel)
                    internalPixels[py * internalW + px] = when {
                        emissiveCoil -> texel
                        firing -> shadeColor(texel, 1.18f)
                        gzdoom -> DoomTextures.shadeGZDoom(
                            argb = texel,
                            baseLight = 0.96f,
                            dynR = pDyn[0] * 0.65f,
                            dynG = pDyn[1] * 0.65f,
                            dynB = pDyn[2] * 0.65f,
                            fogFactor = 0f,
                            fogR = 0,
                            fogG = 0,
                            fogB = 0,
                            isEmissive = false
                        )
                        else -> texel
                    }
                }
            }
        }
    }

    private fun applyBloomPass() {
        for (spot in bloomSpots) {
            val r = spot.radius.coerceIn(3, 40)
            val rSq = (r * r).toFloat()
            val y0 = max(0, spot.sy - r)
            val y1 = min(viewH - 1, spot.sy + r)
            val x0 = max(0, spot.sx - r)
            val x1 = min(internalW - 1, spot.sx + r)
            for (y in y0..y1) {
                val dy = y - spot.sy
                val dySq = dy * dy
                val rowOff = y * internalW
                for (x in x0..x1) {
                    val dx = x - spot.sx
                    val dSq = dx * dx + dySq
                    if (dSq >= rSq) continue
                    val falloff = 1f - (dSq / rSq)
                    val strength = falloff * falloff * 0.34f
                    val dst = internalPixels[rowOff + x]
                    val nr = min(255, ((dst ushr 16) and 0xFF) + (spot.r * strength).toInt())
                    val ng = min(255, ((dst ushr 8) and 0xFF) + (spot.g * strength).toInt())
                    val nb = min(255, (dst and 0xFF) + (spot.b * strength).toInt())
                    internalPixels[rowOff + x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
            }
        }
    }

    private fun renderCrosshair() {
        val cx = internalW / 2
        val cy = viewH / 2
        val col = if (muzzleFlashTicks > 0) 0xFFFFD050.toInt() else 0xCC99FFAA.toInt()
        for (d in -2..2) {
            if (d == 0) continue
            if (cx + d in 0 until internalW && cy in 0 until viewH) {
                internalPixels[cy * internalW + (cx + d)] = col
            }
            if (cx in 0 until internalW && cy + d in 0 until viewH) {
                internalPixels[(cy + d) * internalW + cx] = col
            }
        }
    }

    private fun renderStatusBar(mission: DoomMission) {
        val hasBlue = keycards.any { it.collected && it.spec.label.contains("BLUE", ignoreCase = true) }
        val hasYellow = keycards.any { it.collected && it.spec.label.contains("YELLOW", ignoreCase = true) }
        val hasRed = keycards.any { it.collected && it.spec.label.contains("RED", ignoreCase = true) }
        DoomStatusBar.render(
            pixels = internalPixels,
            depthInternal = depthInternal,
            internalW = internalW,
            internalH = internalH,
            startY = viewH,
            ammo = ammo,
            health = health,
            armor = armor,
            hasBlueKey = hasBlue,
            hasYellowKey = hasYellow,
            hasRedKey = hasRed,
            muzzleFlashTicks = muzzleFlashTicks,
            damageFlashTicks = damageFlashTicks,
            tickCount = tickCount,
            missionCode = mission.code,
            ownedWeaponsMask = ownedWeaponsMask,
            activeWeaponSlot = activeWeapon.slot,
            pickupGrinTicks = pickupGrinTicks,
            overdriveActive = overdriveTicks > 0
        )
    }

    private fun drawTinyLabel(x: Int, y: Int, text: String, color: Int) {
        for ((idx, ch) in text.withIndex()) {
            val gx = x + idx * 5
            val pattern = tinyGlyph(ch.uppercaseChar())
            for (row in 0 until 5) {
                val bits = pattern[row]
                for (col in 0 until 4) {
                    if ((bits shr (3 - col)) and 1 == 1) {
                        val px = gx + col
                        val py = y + row
                        if (px in 0 until internalW && py in 0 until internalH) {
                            internalPixels[py * internalW + px] = color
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
        'D' -> intArrayOf(0b1110, 0b1001, 0b1001, 0b1001, 0b1110)
        'E' -> intArrayOf(0b1111, 0b1000, 0b1110, 0b1000, 0b1111)
        'F' -> intArrayOf(0b1111, 0b1000, 0b1110, 0b1000, 0b1000)
        'G' -> intArrayOf(0b0111, 0b1000, 0b1011, 0b1001, 0b0111)
        'H' -> intArrayOf(0b1001, 0b1001, 0b1111, 0b1001, 0b1001)
        'I' -> intArrayOf(0b1110, 0b0100, 0b0100, 0b0100, 0b1110)
        'J' -> intArrayOf(0b0011, 0b0001, 0b0001, 0b1001, 0b0110)
        'K' -> intArrayOf(0b1001, 0b1010, 0b1100, 0b1010, 0b1001)
        'L' -> intArrayOf(0b1000, 0b1000, 0b1000, 0b1000, 0b1111)
        'M' -> intArrayOf(0b1001, 0b1111, 0b1111, 0b1001, 0b1001)
        'N' -> intArrayOf(0b1001, 0b1101, 0b1011, 0b1001, 0b1001)
        'O' -> intArrayOf(0b0110, 0b1001, 0b1001, 0b1001, 0b0110)
        'P' -> intArrayOf(0b1110, 0b1001, 0b1110, 0b1000, 0b1000)
        'Q' -> intArrayOf(0b0110, 0b1001, 0b1001, 0b1010, 0b0101)
        'R' -> intArrayOf(0b1110, 0b1001, 0b1110, 0b1010, 0b1001)
        'S' -> intArrayOf(0b0111, 0b1000, 0b0110, 0b0001, 0b1110)
        'T' -> intArrayOf(0b1111, 0b0100, 0b0100, 0b0100, 0b0100)
        'U' -> intArrayOf(0b1001, 0b1001, 0b1001, 0b1001, 0b0110)
        'V' -> intArrayOf(0b1001, 0b1001, 0b1001, 0b0110, 0b0110)
        'W' -> intArrayOf(0b1001, 0b1001, 0b1111, 0b1111, 0b1001)
        'X' -> intArrayOf(0b1001, 0b0110, 0b0110, 0b0110, 0b1001)
        'Y' -> intArrayOf(0b1001, 0b1001, 0b0110, 0b0100, 0b0100)
        'Z' -> intArrayOf(0b1111, 0b0010, 0b0100, 0b1000, 0b1111)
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
        '!' -> intArrayOf(0b0100, 0b0100, 0b0100, 0b0000, 0b0100)
        '+' -> intArrayOf(0b0000, 0b0100, 0b1110, 0b0100, 0b0000)
        '-' -> intArrayOf(0b0000, 0b0000, 0b1110, 0b0000, 0b0000)
        else -> intArrayOf(0, 0, 0, 0, 0)
    }

    private fun shadeColor(argb: Int, factor: Float): Int {
        val r = (((argb ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = (((argb ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((argb and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun downsampleDepthAndAscii() {
        val ramp = " .:-=+*#%@"
        val rampMax = ramp.length - 1
        val maxX = internalW - 1
        val maxY = internalH - 1
        for (gy in 0 until GRID_H) {
            val yA = ((gy * 4 + 1) * internalH) / (GRID_H * 4)
            val yB = (((gy * 4 + 3) * internalH) / (GRID_H * 4)).coerceAtMost(maxY)
            val rowA = yA.coerceAtMost(maxY) * internalW
            val rowB = yB * internalW
            val outRow = gy * GRID_W
            for (gx in 0 until GRID_W) {
                val xA = (((gx * 4 + 1) * internalW) / (GRID_W * 4)).coerceAtMost(maxX)
                val xB = (((gx * 4 + 3) * internalW) / (GRID_W * 4)).coerceAtMost(maxX)
                val avgD = (
                    depthInternal[rowA + xA] +
                    depthInternal[rowA + xB] +
                    depthInternal[rowB + xA] +
                    depthInternal[rowB + xB]
                ) * 0.25f
                val idx = outRow + gx
                depthBuffer[idx] = avgD
                val norm = (1.0f - (avgD / 16.0f)).coerceIn(0f, 1f)
                val rampIdx = (norm * rampMax).toInt().coerceIn(0, rampMax)
                asciiChars[idx] = ramp[rampIdx]
            }
        }

        val halfHorizLimit = atan2(internalW * 0.55, focalPx)

        for (k in keycards) {
            if (k.collected) continue
            val dx = k.spec.x - playerX
            val dy = k.spec.y - playerY
            val dist = sqrt(dx * dx + dy * dy)
            if (dist > 11.5 || !hasLineOfSight(playerX, playerY, k.spec.x, k.spec.y)) continue
            val relAngle = normalizeAngle(atan2(dy, dx) - playerAngle)
            if (abs(relAngle) > halfHorizLimit) continue
            val sx = projectScreenX(relAngle).toFloat() / internalW
            val gx = (sx * GRID_W).toInt().coerceIn(0, GRID_W - 1)
            val gy = (GRID_H / 2 - 2).coerceIn(0, GRID_H - 1)
            asciiChars[gy * GRID_W + gx] = 'K'
        }

        for (e in enemies) {
            if (e.hp <= 0) continue
            val dx = e.x - playerX
            val dy = e.y - playerY
            val dist = sqrt(dx * dx + dy * dy)
            if (dist > 11.5 || !hasLineOfSight(playerX, playerY, e.x, e.y)) continue
            val relAngle = normalizeAngle(atan2(dy, dx) - playerAngle)
            if (abs(relAngle) > halfHorizLimit) continue
            val sx = projectScreenX(relAngle).toFloat() / internalW
            val gx = (sx * GRID_W).toInt().coerceIn(0, GRID_W - 1)
            val gy = (GRID_H / 2 - 2).coerceIn(0, GRID_H - 1)
            for (oy in -1..1) {
                for (ox in -1..1) {
                    val tx = (gx + ox).coerceIn(0, GRID_W - 1)
                    val ty = (gy + oy).coerceIn(0, GRID_H - 1)
                    asciiChars[ty * GRID_W + tx] = 'E'
                }
            }
        }
    }

    private fun buildAsciiString(): String {
        val sb = asciiBuilder
        sb.setLength(0)
        for (r in 0 until GRID_H) {
            val start = r * GRID_W
            sb.append(asciiChars, start, GRID_W)
            if (r < GRID_H - 1) sb.append('\n')
        }
        return sb.toString()
    }

    private fun blend50(a: Int, b: Int): Int {
        val rb = (((a and 0x00FF00FF) + (b and 0x00FF00FF)) ushr 1) and 0x00FF00FF
        val g = (((a and 0x0000FF00) + (b and 0x0000FF00)) ushr 1) and 0x0000FF00
        return (0xFF shl 24) or rb or g
    }

    private fun blend25x4(a: Int, b: Int, c: Int, d: Int): Int {
        val rb = (((a and 0x00FF00FF) + (b and 0x00FF00FF) + (c and 0x00FF00FF) + (d and 0x00FF00FF)) ushr 2) and 0x00FF00FF
        val g = (((a and 0x0000FF00) + (b and 0x0000FF00) + (c and 0x0000FF00) + (d and 0x0000FF00)) ushr 2) and 0x0000FF00
        return (0xFF shl 24) or rb or g
    }

    private fun normalizeAngle(a: Double): Double {
        var r = a
        while (r > PI) r -= 2.0 * PI
        while (r < -PI) r += 2.0 * PI
        return r
    }
}
