package com.vagosolutions.doomwallpaper

/**
 * Detailed 1993 DOOM pixel-art sprites for Zombiemen, Imps, Barons of Hell,
 * explosive Nukage Barrels, pickups, and Doomguy's centered weapon with muzzle flash.
 */
object DoomSprites {

    class SpriteBitmap(val w: Int, val h: Int, val pixels: IntArray)

    @Volatile var impIdle: SpriteBitmap
    @Volatile var impAttack: SpriteBitmap
    @Volatile var impDead: SpriteBitmap
    @Volatile var zombieIdle: SpriteBitmap
    @Volatile var zombieAttack: SpriteBitmap
    @Volatile var zombieDead: SpriteBitmap
    @Volatile var demonIdle: SpriteBitmap? = null
    @Volatile var demonAttack: SpriteBitmap? = null
    @Volatile var demonDead: SpriteBitmap? = null
    @Volatile var baronIdle: SpriteBitmap
    @Volatile var baronAttack: SpriteBitmap
    @Volatile var baronDead: SpriteBitmap
    @Volatile var barrel: SpriteBitmap
    @Volatile var barrelExplosion: List<SpriteBitmap> = emptyList()

    @Volatile var impFireball: SpriteBitmap
    @Volatile var baronPlasma: SpriteBitmap
    @Volatile var bulletPuff: SpriteBitmap
    @Volatile var bloodSplat: SpriteBitmap

    @Volatile var medikit: SpriteBitmap
    @Volatile var ammoClip: SpriteBitmap
    @Volatile var greenArmor: SpriteBitmap
    @Volatile var megaArmor: SpriteBitmap
    @Volatile var soulSphere: SpriteBitmap
    @Volatile var berserkPack: SpriteBitmap
    @Volatile var shotgunPickup: SpriteBitmap
    @Volatile var chaingunPickup: SpriteBitmap
    @Volatile var plasmaPickup: SpriteBitmap
    @Volatile var playerPlasma: SpriteBitmap
    @Volatile var keyBlue: SpriteBitmap? = null
    @Volatile var keyYellow: SpriteBitmap? = null
    @Volatile var keyRed: SpriteBitmap? = null

    @Volatile var pistolIdle: SpriteBitmap
    @Volatile var pistolRecoil: SpriteBitmap
    @Volatile var shotgunIdle: SpriteBitmap
    @Volatile var shotgunFire: SpriteBitmap
    @Volatile var shotgunPump: SpriteBitmap
    @Volatile var chaingunIdle: SpriteBitmap
    @Volatile var chaingunFire: SpriteBitmap
    @Volatile var plasmaIdle: SpriteBitmap
    @Volatile var plasmaFire: SpriteBitmap
    @Volatile var muzzleFlash: SpriteBitmap

    private val builtInImpIdle: SpriteBitmap
    private val builtInImpAttack: SpriteBitmap
    private val builtInImpDead: SpriteBitmap
    private val builtInZombieIdle: SpriteBitmap
    private val builtInZombieAttack: SpriteBitmap
    private val builtInZombieDead: SpriteBitmap
    private val builtInBaronIdle: SpriteBitmap
    private val builtInBaronAttack: SpriteBitmap
    private val builtInBaronDead: SpriteBitmap
    private val builtInBarrel: SpriteBitmap
    private val builtInImpFireball: SpriteBitmap
    private val builtInBaronPlasma: SpriteBitmap
    private val builtInBulletPuff: SpriteBitmap
    private val builtInBloodSplat: SpriteBitmap
    private val builtInMedikit: SpriteBitmap
    private val builtInAmmoClip: SpriteBitmap
    private val builtInGreenArmor: SpriteBitmap
    private val builtInMegaArmor: SpriteBitmap
    private val builtInSoulSphere: SpriteBitmap
    private val builtInBerserkPack: SpriteBitmap
    private val builtInShotgunPickup: SpriteBitmap
    private val builtInChaingunPickup: SpriteBitmap
    private val builtInPlasmaPickup: SpriteBitmap
    private val builtInPlayerPlasma: SpriteBitmap
    private val builtInPistolIdle: SpriteBitmap
    private val builtInPistolRecoil: SpriteBitmap
    private val builtInShotgunIdle: SpriteBitmap
    private val builtInShotgunFire: SpriteBitmap
    private val builtInShotgunPump: SpriteBitmap
    private val builtInChaingunIdle: SpriteBitmap
    private val builtInChaingunFire: SpriteBitmap
    private val builtInPlasmaIdle: SpriteBitmap
    private val builtInPlasmaFire: SpriteBitmap
    private val builtInMuzzleFlash: SpriteBitmap

    init {
        val impPalette = mapOf(
            '.' to 0,
            'k' to 0xFF140B07.toInt(),
            'd' to 0xFF472517.toInt(),
            'b' to 0xFF633724.toInt(),
            'm' to 0xFF844B31.toInt(),
            'l' to 0xFFA66644.toInt(),
            't' to 0xFFC79468.toInt(),
            's' to 0xFFE3CEA8.toInt(),
            'r' to 0xFFFF2412.toInt(),
            'f' to 0xFFFF8818.toInt(),
            'y' to 0xFFFFE66D.toInt()
        )

        impIdle = compile(
            impPalette,
            "....................................",
            "............s..........s............",
            "...........ks..........sk...........",
            "...........kdb...kk...bdk...........",
            "...........kbmbbmmmmbbmbk...........",
            "..........kbmrrbmbbmrrbmkk..........",
            "..........kdlmmmbttbmmmdlk..........",
            "...........kbbtssssssbbk............",
            ".........kkdmmlmmmmmmlmddkk.........",
            ".......kksllmmbttttttbmmlsskk.......",
            "......kmmlmmbtmmmmmmmmtbmmlmmk......",
            ".....kmmk.kbmtttmmmmtttbk.kmmk......",
            "....kmmk..kbmmttttttttmbk..kmmk.....",
            "...kssk...kdbmmmmmmmmbbdk...kssk....",
            "...k.k....kdbmllmmmmllmdk....k.k....",
            "...........kbmttttttttmbk...........",
            "...........kbmmbddddbmmbk...........",
            "..........kbbmk......kmbbk..........",
            "..........kmmk........kmmk..........",
            ".........kmmlk........klmmk.........",
            ".........kmmk..........kmmk.........",
            ".........kdbk..........kbdk.........",
            "........kmmlk..........klmmk........",
            "........kdbk............kbdk........",
            ".......ksskk............kkssk.......",
            ".......kkkk..............kkkk.......",
            "...................................."
        )

        impAttack = compile(
            impPalette,
            "....................................",
            "............s..........s............",
            "...........ks..........sk...........",
            "...........kdb...kk...bdk...........",
            "...........kbmbbmmmmbbmbk...........",
            "..........kbmrrbmbbmrrbmkk..........",
            "..........kdlmmmbttbmmmdlk..........",
            "...........kbbtssssssbbk............",
            ".........kkdmmlmmmmmmlmddkk.........",
            ".....kkksllmmbtttttttbmmlsskkk......",
            "...kkmmmlmmbtmmmmmmmmmtbmmlmmmkk....",
            "..kfffmmk.kbmtttmmmmtttbk.kmmfffk...",
            ".kfyffk...kbmmttttttttmbk...kffyf...",
            ".kfffk....kdbmmmmmmmmbbdk....kfffk..",
            "..........kdbmllmmmmllmdk...........",
            "...........kbmttttttttmbk...........",
            "...........kbmmbddddbmmbk...........",
            "..........kbbmk......kmbbk..........",
            "..........kmmk........kmmk..........",
            ".........kmmlk........klmmk.........",
            ".........kmmk..........kmmk.........",
            ".........kdbk..........kbdk.........",
            "........kmmlk..........klmmk........",
            "........kdbk............kbdk........",
            ".......ksskk............kkssk.......",
            ".......kkkk..............kkkk.......",
            "...................................."
        )

        val deadPalette = mapOf(
            '.' to 0,
            'k' to 0xFF1A0505.toInt(),
            'd' to 0xFF560C0C.toInt(),
            'r' to 0xFF9C1616.toInt(),
            'b' to 0xFFD9261E.toInt(),
            't' to 0xFF6E3B28.toInt(),
            's' to 0xFFD2BE9A.toInt()
        )
        impDead = compile(
            deadPalette,
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "...........kkk....kk............",
            ".........kkdrdk..krrk...........",
            ".......kkdrbrrdkkrrbrdk.........",
            "......kdrbbtrrbrrrbtbbdk........",
            ".....kdrbrstttbrrrttrbrdk.......",
            "....kdrbrrrrrbbrbbrrrrbrdk......",
            "...kddrrrbbbddrrrrddbbbrddk.....",
            "..kkddddddddkkkkkkkkdddddkkk....",
            "................................"
        )

        val zombiePalette = mapOf(
            '.' to 0,
            'k' to 0xFF121610.toInt(),
            'h' to 0xFF4C5E42.toInt(),
            'f' to 0xFF9EA68A.toInt(),
            'r' to 0xFFE8241C.toInt(),
            'g' to 0xFF4A6E38.toInt(),
            'l' to 0xFF6E9256.toInt(),
            'd' to 0xFF2C4024.toInt(),
            'w' to 0xFF3E4248.toInt(),
            's' to 0xFF7C848E.toInt(),
            'y' to 0xFFFFD84A.toInt(),
            'p' to 0xFF544232.toInt()
        )

        zombieIdle = compile(
            zombiePalette,
            "................................",
            "............kkkkkk..............",
            "...........khhhhhhk.............",
            "...........khhffhhk.............",
            "...........kfrffrfk.............",
            "...........kffffffk.............",
            "............kffffk..............",
            "..........kkddddddkk............",
            ".........kggggllggggk...........",
            "........kgllggrrggllgk..........",
            ".......kgggkggggggkgggk.........",
            "......kffk.kggddggk.kffk........",
            "......kffkkwwwsswwwkkffk........",
            "..........kwwwwwwwwk............",
            "..........kddggggddk............",
            "...........kppppppk.............",
            "...........kppkkppk.............",
            "..........kppk..kppk............",
            "..........kppk..kppk............",
            ".........kppk....kppk...........",
            ".........kddk....kddk...........",
            "........kpppk....kpppk..........",
            "........kdddk....kdddk..........",
            "........kkkk......kkkk..........",
            "................................"
        )

        zombieAttack = compile(
            zombiePalette,
            "................................",
            "............kkkkkk..............",
            "...........khhhhhhk.............",
            "...........khhffhhk.............",
            "...........kfrffrfk.............",
            "...........kffffffk.............",
            "............kffffk..............",
            "..........kkddddddkk............",
            ".........kggggllggggk...........",
            "........kgllggrrggllgk..........",
            ".......kgggkggggggkgggk.........",
            "......kffk.kggddggk.kffk........",
            "......kffkssswyywsss.kff........",
            "..........kwwyyyywwk............",
            "..........kddggggddk............",
            "...........kppppppk.............",
            "...........kppkkppk.............",
            "..........kppk..kppk............",
            "..........kppk..kppk............",
            ".........kppk....kppk...........",
            ".........kddk....kddk...........",
            "........kpppk....kpppk..........",
            "........kdddk....kdddk..........",
            "........kkkk......kkkk..........",
            "................................"
        )

        val baronPalette = mapOf(
            '.' to 0,
            'k' to 0xFF1A0808.toInt(),
            's' to 0xFFE6D6AC.toInt(),
            'd' to 0xFF6B1A1A.toInt(),
            'c' to 0xFFA82C2C.toInt(),
            'h' to 0xFFD94A4A.toInt(),
            't' to 0xFF9C7654.toInt(),
            'l' to 0xFFC29870.toInt(),
            'g' to 0xFF42FF6E.toInt(),
            'w' to 0xFFC4FFCF.toInt()
        )

        baronIdle = compile(
            baronPalette,
            "......sss..............sss......",
            ".....ksssk............ksssk.....",
            "......ksssk...kkkk...ksssk......",
            ".......ksskkkdccccdkkkssk.......",
            "........kddccccccccccddk........",
            "........kdccggccccggccdk........",
            "........kcccccccccccccck........",
            ".......kkdddccccccccdddkk.......",
            ".....kkchhhccddddddccchhckk.....",
            "....kcchhccddccccccddccchhck....",
            "...kchhcck.kdccccccdk.kcchhck...",
            "..kcchck...kdchhhccdk...kchcck..",
            "..kggck....kdccccccdk....kcggk..",
            "..kwgk.....kddccccddk.....kgwk..",
            "...........kcccccccck...........",
            "..........kddccccccddk..........",
            "..........ktttddddtttk..........",
            ".........kttltkk..kklttk........",
            ".........kttlk......klttk.......",
            "........ktttk........ktttk......",
            "........kddtk........ktddk......",
            "........ktttk........ktttk......",
            ".......kssssk........kssssk.....",
            ".......kkkkkk........kkkkkk....."
        )

        baronAttack = compile(
            baronPalette,
            "......sss..............sss......",
            ".....ksssk............ksssk.....",
            "......ksssk...kkkk...ksssk......",
            ".......ksskkkdccccdkkkssk.......",
            "........kddccccccccccddk........",
            "........kdccggccccggccdk........",
            "........kcccccccccccccck........",
            ".......kkdddccccccccdddkk.......",
            "....kkkchhhccddddddccchhckkk....",
            "..kkggchhccddccccccddccchhggkk..",
            ".kgwwgchck.kdccccccdk.kchcgwwgk.",
            ".kggggggk..kdchhhccdk..kggggggk.",
            "..kggggk...kdccccccdk...kggggk..",
            "...........kddccccddk...........",
            "...........kcccccccck...........",
            "..........kddccccccddk..........",
            "..........ktttddddtttk..........",
            ".........kttltkk..kklttk........",
            ".........kttlk......klttk.......",
            "........ktttk........ktttk......",
            "........kddtk........ktddk......",
            "........ktttk........ktttk......",
            ".......kssssk........kssssk.....",
            ".......kkkkkk........kkkkkk....."
        )

        // Classic DOOM Explosive Nukage Barrel (BAR1A0)
        val barrelPalette = mapOf(
            '.' to 0,
            'k' to 0xFF16181A.toInt(),
            'd' to 0xFF3A4046.toInt(),
            'm' to 0xFF5A626A.toInt(),
            'l' to 0xFF848D96.toInt(),
            'g' to 0xFF30C828.toInt(),
            'n' to 0xFF72FF48.toInt(),
            'y' to 0xFFCCFF88.toInt()
        )
        barrel = compile(
            barrelPalette,
            "................",
            "....kkkkkkkk....",
            "...kgggnnyngk...",
            "...kgnnyynggk...",
            "..kllllllllllk..",
            "..kddmmllmmddk..",
            "..kddmmllmmddk..",
            "..kkkkkkkkkkkk..",
            "..kddmmllmmddk..",
            "..kddmmllmmddk..",
            "..kddmmllmmddk..",
            "..kddmmllmmddk..",
            "..kllllllllllk..",
            "..kddmmllmmddk..",
            "..kddmmllmmddk..",
            "..kddmmllmmddk..",
            "..kkkkkkkkkkkk..",
            "................"
        )

        val medPalette = mapOf(
            '.' to 0,
            'k' to 0xFF202224.toInt(),
            'g' to 0xFF9FA4AA.toInt(),
            'w' to 0xFFECEEF0.toInt(),
            'r' to 0xFFD92424.toInt()
        )
        medikit = compile(
            medPalette,
            "................",
            ".....kkkkkk.....",
            "....kggggggk....",
            "..kkkkkkkkkkkk..",
            ".kwwwwwwwwwwwwk.",
            ".kwwwwwrrwwwwwk.",
            ".kwwwwwrrwwwwwk.",
            ".kwwwrrrrrrwwwk.",
            ".kwwwrrrrrrwwwk.",
            ".kwwwwwrrwwwwwk.",
            ".kwwwwwrrwwwwwk.",
            ".kwwwwwwwwwwwwk.",
            ".kggggggggggggk.",
            "..kkkkkkkkkkkk..",
            "................"
        )

        val ammoPalette = mapOf(
            '.' to 0,
            'k' to 0xFF1A1A1A.toInt(),
            'y' to 0xFFD4A426.toInt(),
            'h' to 0xFFFFDA66.toInt(),
            'g' to 0xFF545A62.toInt(),
            'l' to 0xFF808892.toInt()
        )
        ammoClip = compile(
            ammoPalette,
            "................",
            ".....kkkkkk.....",
            "....kyhyyhgk....",
            "....kyhyyhgk....",
            "....kggggggk....",
            "....kgllllgk....",
            "....kggggggk....",
            "....kggllggk....",
            "....kggggggk....",
            "....kggllggk....",
            "....kggggggk....",
            "....kkkkkkkk....",
            "................"
        )

        val armorPalette = mapOf(
            '.' to 0,
            'k' to 0xFF102412.toInt(),
            'd' to 0xFF225C28.toInt(),
            'g' to 0xFF39A844.toInt(),
            'h' to 0xFF72EA7E.toInt(),
            's' to 0xFF2E343A.toInt()
        )
        greenArmor = compile(
            armorPalette,
            "................",
            "..kkkk....kkkk..",
            ".kggggkkkkggggk.",
            ".kghgggggggghgk.",
            ".kggghhhhhhgggk.",
            "..kggghhhhgggk..",
            "..kggggddggggk..",
            "..kgggdssdgGGk..".lowercase(),
            "..kgggddddgggk..",
            "...kggggggggk...",
            "...kddggggddk...",
            "....kkkkkkkk....",
            "................"
        )

        // Detailed 56x36 shaded OG DOOM Pistol (PISGA0) with gunmetal slide, wood grip, and gloved hands
        val pistolPalette = mapOf(
            '.' to 0,
            'k' to 0xFF101012.toInt(),
            'a' to 0xFF22252A.toInt(), // deep gunmetal
            'd' to 0xFF383D44.toInt(), // dark steel
            'g' to 0xFF5E6570.toInt(), // mid steel
            'l' to 0xFF8C95A2.toInt(), // steel highlight
            'w' to 0xFFD2DCE8.toInt(), // bright metallic rim
            'b' to 0xFF3E2212.toInt(), // dark grip shadow
            'm' to 0xFF663B22.toInt(), // wood grip
            'r' to 0xFF885232.toInt(), // grip highlight
            'n' to 0xFF8E5B3E.toInt(), // skin shadow
            's' to 0xFFBC825E.toInt(), // Doomguy skin
            'h' to 0xFFE0A882.toInt(), // skin highlight
            'u' to 0xFF2D3826.toInt(), // dark glove cuff
            'v' to 0xFF425238.toInt()  // olive glove cuff
        )

        pistolIdle = compile(
            pistolPalette,
            "..........................kkkk..........................",
            ".........................klwwlk.........................",
            "........................klgggglk........................",
            "........................kaaaaaak........................",
            ".......................kdggggggdk.......................",
            ".......................kdlllllldk.......................",
            "......................kadggggggdak......................",
            "......................kddggggggddk......................",
            ".....................kaddggggggddak.....................",
            ".....................kdddggggggdddk.....................",
            ".....................kadddddddddddak....................",
            "....................kdddddddddddddddk...................",
            "....................kdaaaaaaaaaaaaadk...................",
            "....................kaddkkkkkkkkkkddak..................",
            "...................kaddkbbbbmmbbbbkddak.................",
            "..................knsadkbmrmbbbmrbkddsak................",
            ".................khssadkbmrmbbbmrbkdssnak...............",
            "................khhhsadkbbmrmbbmrbkdssnnak..............",
            "...............kshhhssdkbmmmmmmbmbkdssnssnk.............",
            "..............knsshhssdkkkkkkkkkkkkdsshhssnk............",
            "..............knnsshhsshssssssssssshhssssnnk............",
            ".............kunnnssssshhhhhhhhhhhssssssnnunk...........",
            "............kuvunnnssssssssssssssssssssnnnuvuk..........",
            "...........kuvvvunnnssssssssssssssssssnnnuvvvuk.........",
            "..........kuvvvvvunnnnnsssssssssssssnnnnnuvvvvuk........",
            ".........kuvvvvvvvuunnnnnsssssssssnnnnnuuvvvvvvuk.......",
            "........kuvvvvvvvvvuuunnnnnnnnnnnnnnnuuuvvvvvvvvuk......"
        )

        pistolRecoil = compile(
            pistolPalette,
            "........................klgggglk........................",
            ".......................kdlllllldk.......................",
            "......................kadggggggdak......................",
            "......................kddggggggddk......................",
            ".....................kaddggggggddak.....................",
            ".....................kdddggggggdddk.....................",
            ".....................kadddddddddddak....................",
            "....................kdddddddddddddddk...................",
            "....................kdaaaaaaaaaaaaadk...................",
            "....................kaddkkkkkkkkkkddak..................",
            "...................kaddkbbbbmmbbbbkddak.................",
            "..................knsadkbmrmbbbmrbkddsak................",
            ".................khssadkbmrmbbbmrbkdssnak...............",
            "................khhhsadkbbmrmbbmrbkdssnnak..............",
            "...............kshhhssdkbmmmmmmbmbkdssnssnk.............",
            "..............knsshhssdkkkkkkkkkkkkdsshhssnk............",
            "..............knnsshhsshssssssssssshhssssnnk............",
            ".............kunnnssssshhhhhhhhhhhssssssnnunk...........",
            "............kuvunnnssssssssssssssssssssnnnuvuk..........",
            "...........kuvvvunnnssssssssssssssssssnnnuvvvuk.........",
            "..........kuvvvvvunnnnnsssssssssssssnnnnnuvvvvuk........",
            ".........kuvvvvvvvuunnnnnsssssssssnnnnnuuvvvvvvuk.......",
            "........kuvvvvvvvvvuuunnnnnnnnnnnnnnnuuuvvvvvvvvuk......"
        )

        val flashPalette = mapOf(
            '.' to 0,
            'r' to 0xFFD9320E.toInt(),
            'o' to 0xFFFF7A18.toInt(),
            'y' to 0xFFFFD446.toInt(),
            'w' to 0xFFFFF8D0.toInt()
        )

        muzzleFlash = compile(
            flashPalette,
            "...........r..........",
            "..........ror.........",
            "....r.....oyo.....r...",
            "...ror...oyyyo...ror..",
            "....oyor.oywyo.royo...",
            ".....oyyoywwwyoyyo....",
            ".rr...oyywwwwyyyo..rr.",
            "rooooyyywwwwwwyyyyooor",
            ".rr..oyywwwwwwyyo..rr.",
            "....oyyoywwwwwyoyyo...",
            "...ror..oywyyyo..ror..",
            "...r....oyyyyo....r...",
            ".......ror..ror.......",
            ".......r......r......."
        )
        val zDeadPalette = mapOf(
            '.' to 0,
            'k' to 0xFF141210.toInt(),
            'g' to 0xFF3E5830.toInt(),
            'd' to 0xFF6B1010.toInt(),
            'r' to 0xFFB81E1A.toInt(),
            'p' to 0xFF4A3828.toInt(),
            'f' to 0xFF8C9278.toInt()
        )
        zombieDead = compile(
            zDeadPalette,
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            ".........kkkkk..................",
            ".......kkggggdkk....kkk.........",
            ".....kkggdrrgggdkk.kpppk........",
            "....kffgddrrrggdddkppddpk.......",
            "...kfffdrrrrrgggppppddppk.......",
            "..kkddddrrrrrddddppppppkk.......",
            "...kkkkddddddddkkkkkkkkk........",
            "................................"
        )

        val bDeadPalette = mapOf(
            '.' to 0,
            'k' to 0xFF180808.toInt(),
            'd' to 0xFF601616.toInt(),
            'c' to 0xFF9C2828.toInt(),
            'r' to 0xFFD9362C.toInt(),
            's' to 0xFFD6C49A.toInt(),
            't' to 0xFF886646.toInt()
        )
        baronDead = compile(
            bDeadPalette,
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            "................................",
            ".........sss......sss...........",
            "........kssdk....kssdk..........",
            "......kkdccccdkkkdccccdk........",
            "....kkddccrrrccccccrrccdkk......",
            "...ktttccrrrrccccccrrrccctk.....",
            "..ktttddrrrrrddddddrrrrddttk....",
            "..kkddddddddkkkkkkkkdddddkkk....",
            "................................"
        )

        val fireballPalette = mapOf(
            '.' to 0,
            'r' to 0xFFD0280A.toInt(),
            'o' to 0xFFFF6E14.toInt(),
            'y' to 0xFFFFC838.toInt(),
            'w' to 0xFFFFF6B8.toInt()
        )
        impFireball = compile(
            fireballPalette,
            "......rrr.......",
            "....rroooor.....",
            "...rooyyyoor....",
            "..royywwwyyor...",
            ".royywwwwwyyor..",
            ".royywwwwwyyor..",
            ".rooywwwwwyoor..",
            "..royywwwyyor...",
            "...rooyyyoor....",
            "....rroooor.....",
            "......rrr......."
        )

        val plasmaPalette = mapOf(
            '.' to 0,
            'd' to 0xFF127A20.toInt(),
            'g' to 0xFF32D848.toInt(),
            'l' to 0xFF8CFF88.toInt(),
            'w' to 0xFFE8FFE4.toInt()
        )
        baronPlasma = compile(
            plasmaPalette,
            "......ddd.......",
            "....ddgggdd.....",
            "...dggllgggd....",
            "..dgllwwwllgd...",
            ".dglwwwwwwwlgd..",
            ".dglwwwwwwwlgd..",
            ".dgglwwwwwlggd..",
            "..dgllwwwllgd...",
            "...dggllgggd....",
            "....ddgggdd.....",
            "......ddd......."
        )

        val puffPalette = mapOf(
            '.' to 0,
            's' to 0xFF888C92.toInt(),
            'y' to 0xFFFFCE52.toInt(),
            'w' to 0xFFFFF8DC.toInt()
        )
        bulletPuff = compile(
            puffPalette,
            "....s.....s....",
            "..s..y.w.y..s..",
            "....ywwwwwy....",
            ".s.ywwwwwwwy.s.",
            "...ywwwwwwwy...",
            "....ywwwwwy....",
            "..s..y.w.y..s..",
            "....s.....s...."
        )

        val bloodPalette = mapOf(
            '.' to 0,
            'k' to 0xFF3A0404.toInt(),
            'd' to 0xFF840A0A.toInt(),
            'r' to 0xFFD91818.toInt()
        )
        bloodSplat = compile(
            bloodPalette,
            "...k......k...",
            ".k.dr....rd.k.",
            "..drrrrrrrrd..",
            ".drrrrrrrrrrd.",
            "..drrrrrrrrd..",
            ".k..drddrd..k.",
            "....k....k...."
        )

        val megaArmorPalette = mapOf(
            '.' to 0,
            'k' to 0xFF0A1428.toInt(),
            'd' to 0xFF1A3A7A.toInt(),
            'b' to 0xFF2E6CE0.toInt(),
            'h' to 0xFF72B8FF.toInt(),
            'w' to 0xFFD8EEFF.toInt()
        )
        megaArmor = compile(
            megaArmorPalette,
            "................",
            "..kkkk....kkkk..",
            ".kbbbbkkkkbbbbk.",
            ".kbhbbbbbbbbhbk.",
            ".kbbbhhhhhhbbbk.",
            "..kbbbwwwwbbbk..",
            "..kbbbbddbbbbk..",
            "..kbbbdhhdbbbk..",
            "..kbbbddddbbbk..",
            "...kbbbbbbbbk...",
            "...kddbbbbddk...",
            "....kkkkkkkk....",
            "................"
        )

        val soulPalette = mapOf(
            '.' to 0,
            'k' to 0xFF081438.toInt(),
            'd' to 0xFF16389E.toInt(),
            'b' to 0xFF2866FF.toInt(),
            'c' to 0xFF66B8FF.toInt(),
            'w' to 0xFFE4F6FF.toInt()
        )
        soulSphere = compile(
            soulPalette,
            ".....kkkkkk.....",
            "...kkddbbddkk...",
            "..kddbbccbbddk..",
            ".kdbbcwwwwcbbdk.",
            ".kbbcwwbbwwcbbk.",
            ".kbbcwbbbbwcbbk.",
            ".kbbcbbwwbbcbbk.",
            ".kdbbcbbbbcbddk.",
            ".kdbbbccccbbbdk.",
            "..kddbbbbbbddk..",
            "...kkddddddkk...",
            ".....kkkkkk....."
        )

        val berserkPalette = mapOf(
            '.' to 0,
            'k' to 0xFF141010.toInt(),
            'd' to 0xFF2C2626.toInt(),
            'g' to 0xFF564E4E.toInt(),
            'r' to 0xFFE62020.toInt(),
            'h' to 0xFFFF7850.toInt()
        )
        berserkPack = compile(
            berserkPalette,
            "................",
            ".....kkkkkk.....",
            "....kggggggk....",
            "..kkkkkkkkkkkk..",
            ".kddddddddddddk.",
            ".kdddddrrdddddk.",
            ".kddddrhhdddddk.",
            ".kdddrrrrrrdddk.",
            ".kdddrrhrrrdddk.",
            ".kdddddrrdddddk.",
            ".kddddddddddddk.",
            ".kggggggggggggk.",
            "..kkkkkkkkkkkk..",
            "................"
        )

        val weaponPickupPalette = mapOf(
            '.' to 0,
            'k' to 0xFF121214.toInt(),
            'd' to 0xFF34383E.toInt(),
            'g' to 0xFF666D78.toInt(),
            'l' to 0xFFA0A8B6.toInt(),
            'b' to 0xFF5A341C.toInt(),
            'w' to 0xFF8C542C.toInt(),
            'y' to 0xFFE2B438.toInt(),
            'c' to 0xFF38C8FF.toInt(),
            'e' to 0xFFB8F4FF.toInt()
        )
        shotgunPickup = compile(
            weaponPickupPalette,
            "........................",
            "........................",
            "........kkkkkkkkkkkkkk..",
            "..kkkkkkdgggggllllllgk..",
            ".kbwwwbbkddddddddddddk..",
            ".kbbwwbbbkkkkbbwwbbbbk..",
            "..kkkkbbb....kkkkkkkk...",
            "......kkk...............",
            "........................"
        )
        chaingunPickup = compile(
            weaponPickupPalette,
            "........................",
            ".......kkkkkkkkkkkkk....",
            "......kdglllllglllldk...",
            "...kkkdggddddggdddddkk..",
            "..kddggggyyyyggggggllk..",
            "..kddddggyyyyggggddllk..",
            "...kkkkddddddddddkkkk...",
            ".......kkkkkkkkkk.......",
            "........................"
        )
        plasmaPickup = compile(
            weaponPickupPalette,
            "........................",
            "......kkkkkkkkkkkkkk....",
            ".....kddgccceeccggddk...",
            "..kkkdgggcceeeccggllkk..",
            ".kdddgggggcccccggggllk..",
            "..kkkddddgggggggdddkk...",
            ".....kkkkdddddgkkkk.....",
            ".........kkkkkk.........",
            "........................"
        )

        val playerPlasmaPalette = mapOf(
            '.' to 0,
            'd' to 0xFF1058B8.toInt(),
            'b' to 0xFF28A4FF.toInt(),
            'c' to 0xFF8CE4FF.toInt(),
            'w' to 0xFFFFFFFF.toInt()
        )
        playerPlasma = compile(
            playerPlasmaPalette,
            "......ddd.......",
            "....ddbbbdd.....",
            "...dbbcccbbd....",
            "..dbccwwwccbd...",
            ".dbcwwwwwwwcbd..",
            ".dbcwwwwwwwcbd..",
            ".dbbcwwwwwcbbd..",
            "..dbccwwwccbd...",
            "...dbbcccbbd....",
            "....ddbbbdd.....",
            "......ddd......."
        )

        // First-person DOOM Shotgun (SHTG)
        shotgunIdle = compile(
            pistolPalette,
            ".........................kkkkkk.........................",
            "........................klwwwwlk........................",
            ".......................klgggggglk.......................",
            ".......................kdaaaaaadk.......................",
            "......................kdggggggggdk......................",
            "......................kdlllllllldk......................",
            ".....................kadggggggggdak.....................",
            ".....................kddggggggggddk.....................",
            "....................kadggggggggggdak....................",
            "....................kddggllllllggddk....................",
            "...................kaddggggggggggddak...................",
            "...................kdddggggggggggdddk...................",
            "..................kaddbbbbmmmmbbbbddak..................",
            "..................kddbbmmrrrrrrmmbbddk..................",
            ".................kaddbmmrrrrrrrrrmbddak.................",
            ".................kddbbmrrrmmmmrrrmbbddk.................",
            "................kaddbbmmmmbbbbmmmmbbddak................",
            "...............knssdkbbbbmmmmmmbbbbkdssnk...............",
            "..............knhhssdkkkkkkkkkkkkkkdsshhnk..............",
            ".............knnsshhsshssssssssssshhssssnnk.............",
            "............kunnnssssshhhhhhhhhhhssssssnnunk............",
            "...........kuvunnnssssssssssssssssssssnnnuvuk...........",
            "..........kuvvvunnnssssssssssssssssssnnnuvvvuk..........",
            ".........kuvvvvvunnnnnsssssssssssssnnnnnuvvvvuk.........",
            "........kuvvvvvvvuunnnnnsssssssssnnnnnuuvvvvvvuk........"
        )
        shotgunFire = compile(
            pistolPalette,
            ".......................klgggggglk.......................",
            "......................kdlllllllldk......................",
            ".....................kadggggggggdak.....................",
            "....................kadggggggggggdak....................",
            "...................kaddggggggggggddak...................",
            "..................kaddbbbbmmmmbbbbddak..................",
            ".................kaddbmmrrrrrrrrrmbddak.................",
            "................kaddbbmmmmbbbbmmmmbbddak................",
            "...............knssdkbbbbmmmmmmbbbbkdssnk...............",
            "..............knhhssdkkkkkkkkkkkkkkdsshhnk..............",
            ".............knnsshhsshssssssssssshhssssnnk.............",
            "............kunnnssssshhhhhhhhhhhssssssnnunk............",
            "...........kuvunnnssssssssssssssssssssnnnuvuk...........",
            "..........kuvvvunnnssssssssssssssssssnnnuvvvuk..........",
            ".........kuvvvvvunnnnnsssssssssssssnnnnnuvvvvuk.........",
            "........kuvvvvvvvuunnnnnsssssssssnnnnnuuvvvvvvuk........"
        )
        shotgunPump = compile(
            pistolPalette,
            "....................kkkkkk..............................",
            "...................klwwwwlk.............................",
            "..................klgggggglk............................",
            "..................kdggggggdk............................",
            ".................kadggggggdak...........................",
            ".................kddgllllggdk...........................",
            "................kaddggggggddak..........................",
            "...............kaddbbmmmmbbddak.........................",
            "...............kddbmrrrrrrmbddk.........................",
            "..............knsadbmrrrrrmbdsnk........................",
            ".............knhhsdbmmmmmmbdshhnk.......................",
            "............knsshhskkkkkkkkshhssnk......................",
            "...........kunnnssshhhhhhhhsssnnunk.....................",
            "..........kuvunnnssssssssssssnnnuvuk....................",
            ".........kuvvvunnnssssssssssnnnuvvvuk...................",
            "........kuvvvvvunnnnnsssssnnnnnuvvvvuk.................."
        )

        // First-person DOOM Chaingun (CHGG)
        val cgPalette = pistolPalette + mapOf(
            'y' to 0xFFDCA828.toInt(),
            'z' to 0xFFFFDF6A.toInt()
        )
        chaingunIdle = compile(
            cgPalette,
            "...............kkkkkk....kkkkkk....kkkkkk...............",
            "..............klgggglk..klgggglk..klgggglk..............",
            "..............kdggggdk..kdggggdk..kdggggdk..............",
            ".............kadggggdak.kdggggdk.kadggggdak.............",
            ".............kddggggddk.kdggggdk.kddggggddk.............",
            "............kkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkk............",
            "............kllllggggllllggggllllggggllllllk............",
            "............kddddddddddddddddddddddddddddddk............",
            "...........kadggddddggddddggddddggddddggddak............",
            "...........kddggddddggddddggddddggddddggdddk............",
            "..........kaddggggggggggggggggggggggggggddak............",
            "..........kddgyzyzyzyzyzyzyzyzyzyzyzyzyzgddk............",
            ".........kaddgyzyzyzyzyzyzyzyzyzyzyzyzyzgddak...........",
            ".........kdddggggggggggggggggggggggggggggdddk...........",
            "........kaddddddddddggggggggggggggddddddddddak..........",
            "........kddaaaaaaaaaddddddddddddddaaaaaaaaaddk..........",
            ".......knssdkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkdssnk.........",
            "......knhhsshssssssssssssssssssssssssssssshshhnk........",
            ".....kuvunnnssssssssssssssssssssssssssssssnnnuvuk.......",
            "....kuvvvvunnnnssssssssssssssssssssssssnnnnnuvvvuk......"
        )
        chaingunFire = compile(
            cgPalette,
            "..............klwwwwlk..klwwwwlk..klwwwwlk..............",
            "..............klgggglk..klgggglk..klgggglk..............",
            ".............kadggggdak.kdggggdk.kadggggdak.............",
            "............kkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkk............",
            "............kggggllllggggllllggggllllggggllk............",
            "............kddddddddddddddddddddddddddddddk............",
            "...........kddggddddggddddggddddggddddggdddk............",
            "..........kaddggggggggggggggggggggggggggddak............",
            "..........kddgzyzyzyzyzyzyzyzyzyzyzyzyzygddk............",
            ".........kaddgzyzyzyzyzyzyzyzyzyzyzyzyzygddak...........",
            ".........kdddggggggggggggggggggggggggggggdddk...........",
            "........kaddddddddddggggggggggggggddddddddddak..........",
            "........kddaaaaaaaaaddddddddddddddaaaaaaaaaddk..........",
            ".......knssdkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkdssnk.........",
            "......knhhsshssssssssssssssssssssssssssssshshhnk........",
            ".....kuvunnnssssssssssssssssssssssssssssssnnnuvuk.......",
            "....kuvvvvunnnnssssssssssssssssssssssssnnnnnuvvvuk......"
        )

        // First-person DOOM Plasma Rifle (PLSG)
        val plPalette = pistolPalette + mapOf(
            'c' to 0xFF289EFF.toInt(),
            'e' to 0xFF7CE2FF.toInt(),
            'p' to 0xFFE8FAFF.toInt()
        )
        plasmaIdle = compile(
            plPalette,
            "......................kkkkkkkkkk........................",
            ".....................klgggggggglk.......................",
            "....................kddgccccecgddk......................",
            "...................kaddgcepppecddak.....................",
            "...................kdddgccceeccdddk.....................",
            "..................kaddggccccccccggdak...................",
            "..................kddgggceeeeeecgggdk...................",
            ".................kaddgggceppppeccggdak..................",
            ".................kdddgggceeeeeecgggddk..................",
            "................kaddddddccccccccddddoak.................".replace('o', 'd'),
            "...............kaddggggggggggggggggggdak................",
            "...............kdddgglllgggggggglllggddk................",
            "..............kadddddggggggggggggggddddak...............",
            "..............kddaaaaddddddddddddddaaaadk...............",
            ".............knssdkkkkkkkkkkkkkkkkkkkkdssnk.............",
            "............knhhsshssssssssssssssssssshshhnk............",
            "...........kuvunnnssssssssssssssssssssnnnuvuk...........",
            "..........kuvvvvunnnnssssssssssssssnnnnnuvvvuk.........."
        )
        plasmaFire = compile(
            plPalette,
            ".....................kceppppppeck.......................",
            "....................kceppppppppeck......................",
            "...................kaddgcepppecddak.....................",
            "..................kaddggceeeeeecggdak...................",
            "..................kddgggceppppeccggdk...................",
            ".................kaddgggcepppppecggdak..................",
            ".................kdddgggceeeeeecgggddk..................",
            "................kaddddddccccccccddddoak.................".replace('o', 'd'),
            "...............kaddggggggggggggggggggdak................",
            "...............kdddgglllgggggggglllggddk................",
            "..............kadddddggggggggggggggddddak...............",
            "..............kddaaaaddddddddddddddaaaadk...............",
            ".............knssdkkkkkkkkkkkkkkkkkkkkdssnk.............",
            "............knhhsshssssssssssssssssssshshhnk............",
            "...........kuvunnnssssssssssssssssssssnnnuvuk...........",
            "..........kuvvvvunnnnssssssssssssssnnnnnuvvvuk.........."
        )

        builtInImpIdle = impIdle
        builtInImpAttack = impAttack
        builtInImpDead = impDead
        builtInZombieIdle = zombieIdle
        builtInZombieAttack = zombieAttack
        builtInZombieDead = zombieDead
        builtInBaronIdle = baronIdle
        builtInBaronAttack = baronAttack
        builtInBaronDead = baronDead
        builtInBarrel = barrel
        builtInImpFireball = impFireball
        builtInBaronPlasma = baronPlasma
        builtInBulletPuff = bulletPuff
        builtInBloodSplat = bloodSplat
        builtInMedikit = medikit
        builtInAmmoClip = ammoClip
        builtInGreenArmor = greenArmor
        builtInMegaArmor = megaArmor
        builtInSoulSphere = soulSphere
        builtInBerserkPack = berserkPack
        builtInShotgunPickup = shotgunPickup
        builtInChaingunPickup = chaingunPickup
        builtInPlasmaPickup = plasmaPickup
        builtInPlayerPlasma = playerPlasma
        builtInPistolIdle = pistolIdle
        builtInPistolRecoil = pistolRecoil
        builtInShotgunIdle = shotgunIdle
        builtInShotgunFire = shotgunFire
        builtInShotgunPump = shotgunPump
        builtInChaingunIdle = chaingunIdle
        builtInChaingunFire = chaingunFire
        builtInPlasmaIdle = plasmaIdle
        builtInPlasmaFire = plasmaFire
        builtInMuzzleFlash = muzzleFlash
    }

    fun resetBuiltIn() {
        impIdle = builtInImpIdle
        impAttack = builtInImpAttack
        impDead = builtInImpDead
        zombieIdle = builtInZombieIdle
        zombieAttack = builtInZombieAttack
        zombieDead = builtInZombieDead
        demonIdle = null
        demonAttack = null
        demonDead = null
        baronIdle = builtInBaronIdle
        baronAttack = builtInBaronAttack
        baronDead = builtInBaronDead
        barrel = builtInBarrel
        barrelExplosion = emptyList()
        impFireball = builtInImpFireball
        baronPlasma = builtInBaronPlasma
        bulletPuff = builtInBulletPuff
        bloodSplat = builtInBloodSplat
        medikit = builtInMedikit
        ammoClip = builtInAmmoClip
        greenArmor = builtInGreenArmor
        megaArmor = builtInMegaArmor
        soulSphere = builtInSoulSphere
        berserkPack = builtInBerserkPack
        shotgunPickup = builtInShotgunPickup
        chaingunPickup = builtInChaingunPickup
        plasmaPickup = builtInPlasmaPickup
        playerPlasma = builtInPlayerPlasma
        keyBlue = null
        keyYellow = null
        keyRed = null
        pistolIdle = builtInPistolIdle
        pistolRecoil = builtInPistolRecoil
        shotgunIdle = builtInShotgunIdle
        shotgunFire = builtInShotgunFire
        shotgunPump = builtInShotgunPump
        chaingunIdle = builtInChaingunIdle
        chaingunFire = builtInChaingunFire
        plasmaIdle = builtInPlasmaIdle
        plasmaFire = builtInPlasmaFire
        muzzleFlash = builtInMuzzleFlash
    }

    private fun compile(palette: Map<Char, Int>, vararg rows: String): SpriteBitmap {
        val h = rows.size
        val w = rows.maxOf { it.length }
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = rows[y]
            for (x in 0 until row.length) {
                pixels[y * w + x] = palette[row[x]] ?: 0
            }
        }
        return SpriteBitmap(w, h, pixels)
    }

    fun sampleSprite(bmp: SpriteBitmap, u: Float, v: Float): Int {
        if (u < 0f || u >= 1f || v < 0f || v >= 1f) return 0
        val sx = (u * bmp.w).toInt().coerceIn(0, bmp.w - 1)
        val sy = (v * bmp.h).toInt().coerceIn(0, bmp.h - 1)
        return bmp.pixels[sy * bmp.w + sx]
    }

    /**
     * GZDoom-style alpha-tested bilinear sprite sampling: interpolates neighboring opaque texels
     * while preserving crisp silhouette edges (never bleeds transparent black fringes).
     */
    fun sampleSpriteSmooth(bmp: SpriteBitmap, u: Float, v: Float): Int {
        if (u < 0f || u >= 1f || v < 0f || v >= 1f) return 0
        val fx = u * bmp.w - 0.5f
        val fy = v * bmp.h - 0.5f
        val x0 = kotlin.math.floor(fx).toInt()
        val y0 = kotlin.math.floor(fy).toInt()
        val tx = fx - x0
        val ty = fy - y0

        val cx0 = x0.coerceIn(0, bmp.w - 1)
        val cy0 = y0.coerceIn(0, bmp.h - 1)
        val cx1 = (x0 + 1).coerceIn(0, bmp.w - 1)
        val cy1 = (y0 + 1).coerceIn(0, bmp.h - 1)

        val c00 = bmp.pixels[cy0 * bmp.w + cx0]
        val c10 = bmp.pixels[cy0 * bmp.w + cx1]
        val c01 = bmp.pixels[cy1 * bmp.w + cx0]
        val c11 = bmp.pixels[cy1 * bmp.w + cx1]

        // Nearest center pixel controls alpha mask so silhouettes stay sharp like GZDoom alpha-test
        val center = bmp.pixels[(u * bmp.w).toInt().coerceIn(0, bmp.w - 1) +
            (v * bmp.h).toInt().coerceIn(0, bmp.h - 1) * bmp.w]
        if (center == 0) return 0

        var rSum = 0f
        var gSum = 0f
        var bSum = 0f
        var wSum = 0f

        val itx = 1f - tx
        val ity = 1f - ty
        if (c00 != 0) {
            val w = itx * ity
            rSum += ((c00 ushr 16) and 0xFF) * w
            gSum += ((c00 ushr 8) and 0xFF) * w
            bSum += (c00 and 0xFF) * w
            wSum += w
        }
        if (c10 != 0) {
            val w = tx * ity
            rSum += ((c10 ushr 16) and 0xFF) * w
            gSum += ((c10 ushr 8) and 0xFF) * w
            bSum += (c10 and 0xFF) * w
            wSum += w
        }
        if (c01 != 0) {
            val w = itx * ty
            rSum += ((c01 ushr 16) and 0xFF) * w
            gSum += ((c01 ushr 8) and 0xFF) * w
            bSum += (c01 and 0xFF) * w
            wSum += w
        }
        if (c11 != 0) {
            val w = tx * ty
            rSum += ((c11 ushr 16) and 0xFF) * w
            gSum += ((c11 ushr 8) and 0xFF) * w
            bSum += (c11 and 0xFF) * w
            wSum += w
        }

        if (wSum <= 0.001f) return center
        val inv = 1f / wSum
        val r = (rSum * inv).toInt().coerceIn(0, 255)
        val g = (gSum * inv).toInt().coerceIn(0, 255)
        val b = (bSum * inv).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun isEmissiveTexel(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return (r >= 225 && g < 90 && b < 80) || // glowing demon red eyes
            (g >= 225 && g > r + 50) ||          // glowing Baron plasma / nukage
            (b >= 225 && g >= 140) ||            // glowing Plasma coils & Soul Spheres
            (r >= 235 && g >= 165)               // fireballs / sparks / muzzle glow
    }
}
