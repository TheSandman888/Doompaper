package com.vagosolutions.doomwallpaper

data class GridPoint(val x: Double, val y: Double)

enum class EnemyKind { ZOMBIE, IMP, DEMON, BARON }

data class EnemySpec(
    val x: Double,
    val y: Double,
    val hp: Int,
    val speed: Double,
    val isBoss: Boolean = false,
    val kind: EnemyKind = if (isBoss) EnemyKind.BARON else EnemyKind.IMP
)

data class KeycardSpec(
    val x: Double,
    val y: Double,
    val colorArgb: Int,
    val label: String
)

object PickupKind {
    const val MEDIKIT = 0
    const val AMMO_CLIP = 1
    const val GREEN_ARMOR = 2
    const val SHOTGUN = 3
    const val CHAINGUN = 4
    const val PLASMA_RIFLE = 5
    const val SOUL_SPHERE = 6
    const val MEGA_ARMOR = 7
    const val BERSERK_PACK = 8
}

data class PickupSpec(
    val x: Double,
    val y: Double,
    val kind: Int // See PickupKind
)

class SectorGrid(
    val floorH: Array<DoubleArray>,
    val ceilH: Array<DoubleArray>,
    val floorTex: Array<IntArray>,
    val ceilTex: Array<IntArray>,
    val lightLevel: Array<FloatArray>? = null
)

data class DoomMission(
    val code: String,
    val title: String,
    val map: Array<IntArray>,
    val spawn: GridPoint,
    val spawnAngle: Double,
    val exit: GridPoint,
    val keycards: List<KeycardSpec>,
    val enemies: List<EnemySpec>,
    val pickups: List<PickupSpec>,
    val requiredKills: Int,
    val wallTexMap: Array<IntArray>? = null,
    val wallFaceTexMap: IntArray? = null,
    val upperTexMap: Array<IntArray>? = null,
    val lowerTexMap: Array<IntArray>? = null,
    val precomputedSectors: SectorGrid? = null,
    val barrels: List<GridPoint> = emptyList()
) {
    fun buildSectors(): SectorGrid {
        precomputedSectors?.let { return it }
        val h = map.size
        val w = map[0].size
        val floorH = Array(h) { DoubleArray(w) { 0.0 } }
        val ceilH = Array(h) { DoubleArray(w) { 1.0 } }
        val floorTex = Array(h) { IntArray(w) { DoomTextures.FLAT_FLOOR4_8 } }
        val ceilTex = Array(h) { IntArray(w) { DoomTextures.CEIL_TECH } }

        val isBossArena = code == "E1M8"
        val hasOutdoorCourtyard = code == "E1M1" || code == "E1M3" || code == "E1M6" || code == "E1M8"

        for (r in 0 until h) {
            for (c in 0 until w) {
                val tile = map[r][c]

                // Base mission palette
                if (isBossArena) {
                    floorTex[r][c] = DoomTextures.FLAT_MARBLE
                    ceilTex[r][c] = DoomTextures.CEIL_HELL
                    ceilH[r][c] = 1.25
                } else if (tile == 2 || (r > 13 && c > 14)) {
                    floorTex[r][c] = DoomTextures.FLAT_BROWN_TECH
                }

                // Doorways get slightly lowered heavy blast-door lintels
                if (tile == 4) {
                    ceilH[r][c] = 0.88
                }

                // E1M1 iconic Hangar zones: UAC blue carpet start room, Phobos sky courtyard, sunken nukage pool
                if (code == "E1M1") {
                    if (r in 1..6 && c in 1..6) {
                        floorTex[r][c] = DoomTextures.FLAT_BLUE_CARPET
                        floorH[r][c] = 0.04
                        ceilTex[r][c] = DoomTextures.CEIL_LIGHTS
                        ceilH[r][c] = 1.08
                    } else if (r in 8..14 && c in 8..16) {
                        ceilTex[r][c] = DoomTextures.CEIL_SKY
                        ceilH[r][c] = 1.38
                        floorTex[r][c] = DoomTextures.FLAT_BROWN_TECH
                        floorH[r][c] = -0.06
                    } else if ((r in 16..21 && c in 1..5) || (r in 17..21 && c in 10..14)) {
                        floorTex[r][c] = DoomTextures.FLAT_NUKAGE
                        floorH[r][c] = -0.18
                        ceilTex[r][c] = DoomTextures.CEIL_LIGHTS
                    }
                } else {
                    // Procedural Episode 1 sector theming per map
                    val nearSlad = hasNeighborTile(r, c, 3)
                    if (nearSlad && tile == 0 && (r + c) % 3 != 0) {
                        floorTex[r][c] = DoomTextures.FLAT_NUKAGE
                        floorH[r][c] = -0.16
                    } else if (r in 1..4 && c in 1..6) {
                        floorTex[r][c] = DoomTextures.FLAT_BLUE_CARPET
                        ceilTex[r][c] = DoomTextures.CEIL_LIGHTS
                    } else if ((r + c) % 7 == 0 && tile == 0) {
                        ceilTex[r][c] = DoomTextures.CEIL_LIGHTS
                    }

                    // Outdoor sky courtyards looking out at Phobos mountains
                    if (hasOutdoorCourtyard && r in 9..13 && c in 7..16) {
                        ceilTex[r][c] = DoomTextures.CEIL_SKY
                        ceilH[r][c] = 1.42
                        floorH[r][c] = if (isBossArena) -0.08 else -0.05
                    }
                }
            }
        }
        return SectorGrid(floorH, ceilH, floorTex, ceilTex)
    }

    private fun hasNeighborTile(r: Int, c: Int, target: Int): Boolean {
        val h = map.size
        val w = map[0].size
        for (dr in -1..1) {
            for (dc in -1..1) {
                val nr = (r + dr).coerceIn(0, h - 1)
                val nc = (c + dc).coerceIn(0, w - 1)
                if (map[nr][nc] == target) return true
            }
        }
        return false
    }
}

object DoomMissionCatalog {

    // Tile legend:
    // 0 = walkable floor
    // 1 = techbase STARTAN3 wall
    // 2 = rusted STONE2 masonry
    // 3 = toxic SLADWALL slime wall
    // 4 = BIGDOOR2 blast door
    // 5 = UAC COMPBLUE console pillar

    val builtInMissions: List<DoomMission> = listOf(
        // E1M1: Hangar
        DoomMission(
            code = "E1M1",
            title = "Hangar",
            map = parseGrid(
                "222222221111111122222222",
                "200000020000000040000002",
                "205005020010010010033002",
                "200000040000000040000002",
                "200000020000000010033002",
                "205005021410014110000002",
                "200000020000000022422002",
                "222422220000000000000002",
                "100000000050050000000001",
                "100000000000000000110001",
                "101001000000000000100001",
                "100000000000000000400501",
                "100000000000000000100001",
                "101001000050050000110001",
                "100000000000000000000001",
                "334330000000000022242223",
                "300030010000000020000003",
                "300040010033330040005003",
                "300030010030030020000003",
                "300030040040040020000003",
                "300000010030030020500503",
                "300000010000000020000003",
                "333333311111111122222223",
                "333333311111111122222223"
            ),
            spawn = GridPoint(3.5, 3.5),
            spawnAngle = 0.0,
            exit = GridPoint(21.5, 21.5),
            keycards = emptyList(),
            enemies = listOf(
                EnemySpec(11.5, 3.5, 40, 0.032, kind = EnemyKind.ZOMBIE),
                EnemySpec(12.5, 11.5, 45, 0.034, kind = EnemyKind.IMP),
                EnemySpec(20.5, 3.5, 45, 0.032, kind = EnemyKind.ZOMBIE),
                EnemySpec(19.5, 18.5, 50, 0.034, kind = EnemyKind.IMP)
            ),
            pickups = listOf(
                PickupSpec(4.5, 4.5, PickupKind.SHOTGUN),
                PickupSpec(5.5, 1.5, PickupKind.AMMO_CLIP),
                PickupSpec(14.5, 3.5, PickupKind.MEDIKIT),
                PickupSpec(19.5, 4.5, PickupKind.CHAINGUN),
                PickupSpec(8.5, 11.5, PickupKind.GREEN_ARMOR),
                PickupSpec(12.5, 9.5, PickupKind.SOUL_SPHERE),
                PickupSpec(3.5, 18.5, PickupKind.MEGA_ARMOR),
                PickupSpec(18.5, 17.5, PickupKind.AMMO_CLIP)
            ),
            requiredKills = 3
        ),

        // E1M2: Nuclear Plant
        DoomMission(
            code = "E1M2",
            title = "Nuclear Plant",
            map = parseGrid(
                "111111111111111111111111",
                "100000040000000400000001",
                "105005010033300100500501",
                "100000010030300400000001",
                "100000040033300100000001",
                "111411110000000111411111",
                "100000000000000000000001",
                "103300011410014110003301",
                "103300010000000010003301",
                "100000040005500040000001",
                "100000010005500010000001",
                "114111110000000011111411",
                "200000000000000000000002",
                "200220001141141100022002",
                "200220001000000100022002",
                "200000004000000400000002",
                "200000001005500100000002",
                "224222221000000122222422",
                "300000000000000000000003",
                "300500033430034330005003",
                "300000030000000030000003",
                "300000040000000040000003",
                "333333333333333333333333",
                "333333333333333333333333"
            ),
            spawn = GridPoint(3.5, 2.5),
            spawnAngle = 0.0,
            exit = GridPoint(21.5, 20.5),
            keycards = listOf(
                KeycardSpec(20.5, 2.5, 0xFF3399FF.toInt(), "BLUE KEY")
            ),
            enemies = listOf(
                EnemySpec(11.5, 1.5, 45, 0.032, kind = EnemyKind.ZOMBIE),
                EnemySpec(11.5, 8.5, 50, 0.034, kind = EnemyKind.IMP),
                EnemySpec(20.5, 9.5, 50, 0.034, kind = EnemyKind.ZOMBIE),
                EnemySpec(11.5, 14.5, 55, 0.035, kind = EnemyKind.IMP),
                EnemySpec(4.5, 20.5, 50, 0.032, kind = EnemyKind.ZOMBIE)
            ),
            pickups = listOf(
                PickupSpec(4.5, 3.5, PickupKind.SHOTGUN),
                PickupSpec(5.5, 4.5, PickupKind.AMMO_CLIP),
                PickupSpec(11.5, 6.5, PickupKind.CHAINGUN),
                PickupSpec(12.5, 6.5, PickupKind.MEDIKIT),
                PickupSpec(11.5, 11.5, PickupKind.SOUL_SPHERE),
                PickupSpec(3.5, 15.5, PickupKind.GREEN_ARMOR),
                PickupSpec(19.5, 15.5, PickupKind.AMMO_CLIP),
                PickupSpec(19.5, 20.5, PickupKind.MEGA_ARMOR)
            ),
            requiredKills = 4
        ),

        // E1M3: Toxin Refinery
        DoomMission(
            code = "E1M3",
            title = "Toxin Refinery",
            map = parseGrid(
                "333333333333333333333333",
                "300000300000000030000003",
                "305000400330033040005003",
                "300000300000000030000003",
                "300000300000000030000003",
                "334333300114411033343333",
                "300000000100001000000003",
                "300330000400004000033003",
                "300330000100001000033003",
                "300000000111111000000003",
                "333433300000000000334333",
                "200000200050050000200002",
                "200000400000000000400002",
                "202000200000000000200202",
                "200000222420024222200002",
                "200000000000000000000002",
                "224220001100001100022422",
                "100010001000000100010001",
                "100040004005500400040001",
                "100010001000000100010001",
                "100010001114411100010001",
                "100000000000000000000001",
                "111111111111111111111111",
                "111111111111111111111111"
            ),
            spawn = GridPoint(3.5, 2.5),
            spawnAngle = 0.0,
            exit = GridPoint(11.5, 19.5),
            keycards = listOf(
                KeycardSpec(20.5, 3.5, 0xFFFFD426.toInt(), "YELLOW KEY")
            ),
            enemies = listOf(
                EnemySpec(11.5, 3.5, 50, 0.033),
                EnemySpec(11.5, 7.5, 55, 0.035),
                EnemySpec(20.5, 12.5, 55, 0.035),
                EnemySpec(3.5, 12.5, 50, 0.033),
                EnemySpec(11.5, 17.5, 60, 0.036)
            ),
            pickups = listOf(
                PickupSpec(4.5, 1.5, PickupKind.SHOTGUN),
                PickupSpec(4.5, 3.5, PickupKind.AMMO_CLIP),
                PickupSpec(11.5, 10.5, PickupKind.CHAINGUN),
                PickupSpec(15.5, 11.5, PickupKind.MEDIKIT),
                PickupSpec(19.5, 15.5, PickupKind.SOUL_SPHERE),
                PickupSpec(2.5, 19.5, PickupKind.GREEN_ARMOR),
                PickupSpec(4.5, 19.5, PickupKind.BERSERK_PACK),
                PickupSpec(21.5, 19.5, PickupKind.AMMO_CLIP)
            ),
            requiredKills = 5
        ),

        // E1M4: Command Control
        DoomMission(
            code = "E1M4",
            title = "Command Control",
            map = parseGrid(
                "111111111111111111111111",
                "100000001000000100000001",
                "105005004000000400500501",
                "100000001001100100000001",
                "114111411001100114111411",
                "100000000000000000000001",
                "100220001410014100022001",
                "100220001000000100022001",
                "100000004005500400000001",
                "111411111000000111114111",
                "200000000000000000000002",
                "200500222420024222005002",
                "200000200000000002000002",
                "200000400000000004000002",
                "200000200011110002000002",
                "222422200010010002224222",
                "100000000040040000000001",
                "100110000010010000011001",
                "100110000011110000011001",
                "100000000000000000000001",
                "105000000000000000000501",
                "100000000000000000000001",
                "111111111111111111111111",
                "111111111111111111111111"
            ),
            spawn = GridPoint(3.5, 2.5),
            spawnAngle = 0.0,
            exit = GridPoint(11.5, 16.5),
            keycards = listOf(
                KeycardSpec(20.5, 2.5, 0xFFFF3A3A.toInt(), "RED KEY")
            ),
            enemies = listOf(
                EnemySpec(11.5, 1.5, 55, 0.034),
                EnemySpec(11.5, 7.5, 60, 0.036),
                EnemySpec(20.5, 12.5, 55, 0.034),
                EnemySpec(3.5, 13.5, 55, 0.034),
                EnemySpec(11.5, 20.5, 65, 0.037)
            ),
            pickups = listOf(
                PickupSpec(5.5, 1.5, PickupKind.SHOTGUN),
                PickupSpec(5.5, 5.5, PickupKind.AMMO_CLIP),
                PickupSpec(11.5, 5.5, PickupKind.CHAINGUN),
                PickupSpec(18.5, 5.5, PickupKind.MEDIKIT),
                PickupSpec(11.5, 13.5, PickupKind.PLASMA_RIFLE),
                PickupSpec(3.5, 19.5, PickupKind.GREEN_ARMOR),
                PickupSpec(18.5, 20.5, PickupKind.SOUL_SPHERE),
                PickupSpec(20.5, 19.5, PickupKind.AMMO_CLIP)
            ),
            requiredKills = 5
        ),

        // E1M5: Phobos Lab
        DoomMission(
            code = "E1M5",
            title = "Phobos Lab",
            map = parseGrid(
                "111111111111111111111111",
                "100000100000000001000001",
                "105000400033330004000501",
                "100000100030030001000001",
                "114111100040040001111411",
                "100000000030030000000001",
                "100050000033330000050001",
                "100000000000000000000001",
                "334333001141141100333433",
                "300003001000000100300003",
                "300004004005500400400003",
                "300003001000000100300003",
                "300003001114411100300003",
                "333433000000000000334333",
                "200000000000000000000002",
                "200220002242242200022002",
                "200220002000000200022002",
                "200000004000000400000002",
                "200000002005500200000002",
                "224222222000000222222422",
                "100000000000000000000001",
                "100000000000000000000001",
                "111111111111111111111111",
                "111111111111111111111111"
            ),
            spawn = GridPoint(3.5, 2.5),
            spawnAngle = 0.0,
            exit = GridPoint(11.5, 17.5),
            keycards = listOf(
                KeycardSpec(20.5, 3.5, 0xFF3399FF.toInt(), "BLUE KEY")
            ),
            enemies = listOf(
                EnemySpec(11.5, 1.5, 55, 0.034),
                EnemySpec(10.5, 10.5, 65, 0.036),
                EnemySpec(2.5, 10.5, 55, 0.034),
                EnemySpec(20.5, 10.5, 55, 0.034),
                EnemySpec(5.5, 20.5, 60, 0.036),
                EnemySpec(18.5, 20.5, 60, 0.036)
            ),
            pickups = listOf(
                PickupSpec(4.5, 1.5, PickupKind.SHOTGUN),
                PickupSpec(3.5, 6.5, PickupKind.AMMO_CLIP),
                PickupSpec(11.5, 7.5, PickupKind.CHAINGUN),
                PickupSpec(18.5, 6.5, PickupKind.MEDIKIT),
                PickupSpec(11.5, 14.5, PickupKind.GREEN_ARMOR),
                PickupSpec(19.5, 14.5, PickupKind.PLASMA_RIFLE),
                PickupSpec(4.5, 20.5, PickupKind.MEGA_ARMOR),
                PickupSpec(11.5, 21.5, PickupKind.AMMO_CLIP)
            ),
            requiredKills = 6
        ),

        // E1M6: Central Processing
        DoomMission(
            code = "E1M6",
            title = "Central Processing",
            map = parseGrid(
                "222222221111111122222222",
                "200000040000000040000002",
                "200500020011110020005002",
                "200000020010010020000002",
                "224222220040040022222422",
                "100000000010010000000001",
                "100110000011110000011001",
                "100110000000000000011001",
                "100000001141141100000001",
                "111411101000000101114111",
                "300000104005500401000003",
                "300300401000000104003003",
                "300300101000000101003003",
                "300000101114411101000003",
                "334333100000000001333433",
                "200000000000000000000002",
                "200222000224220002220002",
                "200202000200020002020002",
                "200404000400040004040002",
                "200202000200020002020002",
                "200000000000000000000002",
                "200000000000000000000002",
                "222222222222222222222222",
                "222222222222222222222222"
            ),
            spawn = GridPoint(3.5, 1.5),
            spawnAngle = 0.0,
            exit = GridPoint(11.5, 18.5),
            keycards = listOf(
                KeycardSpec(20.5, 3.5, 0xFF3399FF.toInt(), "BLUE KEY"),
                KeycardSpec(4.5, 12.5, 0xFFFFD426.toInt(), "YELLOW KEY")
            ),
            enemies = listOf(
                EnemySpec(11.5, 1.5, 60, 0.034),
                EnemySpec(11.5, 11.5, 65, 0.036),
                EnemySpec(21.5, 11.5, 60, 0.035),
                EnemySpec(2.5, 11.5, 60, 0.035),
                EnemySpec(6.5, 20.5, 65, 0.037),
                EnemySpec(16.5, 20.5, 65, 0.037)
            ),
            pickups = listOf(
                PickupSpec(5.5, 2.5, PickupKind.SHOTGUN),
                PickupSpec(11.5, 3.5, PickupKind.AMMO_CLIP),
                PickupSpec(5.5, 6.5, PickupKind.MEDIKIT),
                PickupSpec(11.5, 7.5, PickupKind.CHAINGUN),
                PickupSpec(18.5, 6.5, PickupKind.GREEN_ARMOR),
                PickupSpec(11.5, 15.5, PickupKind.AMMO_CLIP),
                PickupSpec(18.5, 15.5, PickupKind.PLASMA_RIFLE),
                PickupSpec(11.5, 21.5, PickupKind.SOUL_SPHERE)
            ),
            requiredKills = 6
        ),

        // E1M7: Computer Station
        DoomMission(
            code = "E1M7",
            title = "Computer Station",
            map = parseGrid(
                "111111111111111111111111",
                "100000001000000100000001",
                "105005004005500400500501",
                "100000001000000100000001",
                "111411111001100111114111",
                "100000000001100000000001",
                "100111411000000114111001",
                "100100001000000100001001",
                "100400004001100400004001",
                "100100001001100100001001",
                "100111111000000111111001",
                "100000000000000000000001",
                "224222001141141100222422",
                "200002001000000100200002",
                "205004004000000400400502",
                "200002001000000100200002",
                "200002001114411100200002",
                "222422000000000000224222",
                "300000000000000000000003",
                "300330000334433000033003",
                "300330000300003000033003",
                "300000000400004000000003",
                "333333333333333333333333",
                "333333333333333333333333"
            ),
            spawn = GridPoint(2.5, 1.5),
            spawnAngle = 0.0,
            exit = GridPoint(11.5, 20.5),
            keycards = listOf(
                KeycardSpec(20.5, 14.5, 0xFFFF3A3A.toInt(), "RED KEY")
            ),
            enemies = listOf(
                EnemySpec(11.5, 1.5, 60, 0.035),
                EnemySpec(6.5, 8.5, 65, 0.036),
                EnemySpec(17.5, 8.5, 65, 0.036),
                EnemySpec(11.5, 14.5, 70, 0.037),
                EnemySpec(3.5, 14.5, 60, 0.035),
                EnemySpec(19.5, 14.5, 65, 0.036),
                EnemySpec(11.5, 18.5, 70, 0.038)
            ),
            pickups = listOf(
                PickupSpec(4.5, 2.5, PickupKind.SHOTGUN),
                PickupSpec(5.5, 5.5, PickupKind.AMMO_CLIP),
                PickupSpec(11.5, 6.5, PickupKind.CHAINGUN),
                PickupSpec(18.5, 5.5, PickupKind.MEDIKIT),
                PickupSpec(11.5, 11.5, PickupKind.PLASMA_RIFLE),
                PickupSpec(18.5, 18.5, PickupKind.BERSERK_PACK),
                PickupSpec(5.5, 20.5, PickupKind.AMMO_CLIP)
            ),
            requiredKills = 6
        ),

        // E1M8: Phobos Anomaly (Boss Arena)
        DoomMission(
            code = "E1M8",
            title = "Phobos Anomaly",
            map = parseGrid(
                "222222222222222222222222",
                "200000000000000000000002",
                "200220000000000000022002",
                "200220000050050000022002",
                "200000000000000000000002",
                "200000022420024220000002",
                "200000020000000020000002",
                "205000040000000040000502",
                "200000020000000020000002",
                "200000022242242220000002",
                "200000000000000000000002",
                "200000000500005000000002",
                "200000000000000000000002",
                "200000000500005000000002",
                "200000000000000000000002",
                "202242200000000000224222",
                "202000200000000000200002",
                "204000400033330000400002",
                "202000200030030000200002",
                "200000000040040000000002",
                "200500000030030000005002",
                "200000000000000000000002",
                "222222222222222222222222",
                "222222222222222222222222"
            ),
            spawn = GridPoint(11.5, 2.5),
            spawnAngle = Math.PI * 0.5,
            exit = GridPoint(11.5, 20.5),
            keycards = emptyList(),
            enemies = listOf(
                EnemySpec(10.5, 11.5, 140, 0.036, isBoss = true),
                EnemySpec(13.5, 11.5, 140, 0.036, isBoss = true),
                EnemySpec(11.5, 7.5, 65, 0.036),
                EnemySpec(4.5, 12.5, 65, 0.035),
                EnemySpec(19.5, 12.5, 65, 0.035)
            ),
            pickups = listOf(
                PickupSpec(9.5, 2.5, PickupKind.SHOTGUN),
                PickupSpec(14.5, 2.5, PickupKind.CHAINGUN),
                PickupSpec(4.5, 4.5, PickupKind.GREEN_ARMOR),
                PickupSpec(19.5, 4.5, PickupKind.AMMO_CLIP),
                PickupSpec(11.5, 6.5, PickupKind.PLASMA_RIFLE),
                PickupSpec(6.5, 10.5, PickupKind.SOUL_SPHERE),
                PickupSpec(17.5, 10.5, PickupKind.MEGA_ARMOR),
                PickupSpec(11.5, 14.5, PickupKind.BERSERK_PACK),
                PickupSpec(4.5, 17.5, PickupKind.MEDIKIT),
                PickupSpec(19.5, 17.5, PickupKind.AMMO_CLIP)
            ),
            requiredKills = 5
        ),

        // E1M9: Military Base
        DoomMission(
            code = "E1M9",
            title = "Military Base",
            map = parseGrid(
                "111111111111111111111111",
                "100000010000000010000001",
                "105005040010010040050501",
                "100000010000000010000001",
                "114111110000000011111411",
                "100000000022422000000001",
                "100110000020002000011001",
                "100110000040004000011001",
                "100000000020002000000001",
                "111141100022422000114111",
                "300000100000000000100003",
                "300300400500005000400303",
                "300300100000000000100303",
                "300000100000000000100003",
                "334333100114411000133433",
                "200000000100001000000002",
                "200220000400004000022002",
                "200220000100001000022002",
                "200000000111111000000002",
                "205000000000000000005002",
                "200000000000000000000002",
                "200000000000000000000002",
                "222222222222222222222222",
                "222222222222222222222222"
            ),
            spawn = GridPoint(3.5, 2.5),
            spawnAngle = 0.0,
            exit = GridPoint(11.5, 16.5),
            keycards = listOf(
                KeycardSpec(20.5, 12.5, 0xFFFFD426.toInt(), "YELLOW KEY")
            ),
            enemies = listOf(
                EnemySpec(11.5, 2.5, 65, 0.035),
                EnemySpec(11.5, 7.5, 70, 0.036),
                EnemySpec(2.5, 12.5, 65, 0.035),
                EnemySpec(20.5, 12.5, 70, 0.036),
                EnemySpec(11.5, 12.5, 70, 0.037),
                EnemySpec(5.5, 20.5, 65, 0.035),
                EnemySpec(18.5, 20.5, 65, 0.035)
            ),
            pickups = listOf(
                PickupSpec(4.5, 1.5, PickupKind.SHOTGUN),
                PickupSpec(5.5, 5.5, PickupKind.AMMO_CLIP),
                PickupSpec(11.5, 4.5, PickupKind.CHAINGUN),
                PickupSpec(18.5, 5.5, PickupKind.MEDIKIT),
                PickupSpec(11.5, 10.5, PickupKind.GREEN_ARMOR),
                PickupSpec(11.5, 13.5, PickupKind.PLASMA_RIFLE),
                PickupSpec(4.5, 20.5, PickupKind.SOUL_SPHERE),
                PickupSpec(11.5, 20.5, PickupKind.AMMO_CLIP)
            ),
            requiredKills = 6
        )
    )

    @Volatile
    var missions: List<DoomMission> = builtInMissions

    fun resetBuiltIn() {
        missions = builtInMissions
    }

    private fun parseGrid(vararg rows: String): Array<IntArray> {
        require(rows.size == 24) { "Expected 24 rows, got ${rows.size}" }
        return Array(24) { r ->
            val row = rows[r]
            require(row.length == 24) { "Expected 24 cols in row $r, got ${row.length}" }
            IntArray(24) { c -> row[c] - '0' }
        }
    }
}
