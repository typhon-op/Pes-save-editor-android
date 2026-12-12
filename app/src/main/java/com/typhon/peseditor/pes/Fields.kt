package com.typhon.peseditor.pes

/**
 * Every numeric field the editor exposes. Keys are stable identifiers used by the UI,
 * the change journal and the writer.
 */
object F {
    private val slotMap = HashMap<String, Int>(128)

    /** Stable slot index for a numeric field (compact per-player storage). */
    fun slot(key: String): Int = slotMap.getOrPut(key) { slotMap.size }

    val numericKeys: List<String> get() = slotMap.keys.toList()

    const val ID = "id"
    const val NATION = "nation"
    const val HEIGHT = "height"
    const val WEIGHT = "weight"
    const val AGE = "age"
    const val REG_POS = "regPos"
    const val PLAY_STYLE = "playStyle"
    const val FORM = "form"
    const val STRONG_FOOT = "strongFoot"
    const val WEAK_ACC = "weakFootAccuracy"
    const val WEAK_USE = "weakFootUsage"
    const val INJURY = "injuryResistance"

    // Outfield
    const val ATK = "atk"
    const val DEF = "def"
    const val GK = "gk"
    const val DRIBBLING = "dribbling"
    const val BALL_CONTROL = "ballControl"
    const val BALL_WINNING = "ballWinning"
    const val LOW_PASS = "lowPass"
    const val LOFTED_PASS = "loftedPass"
    const val FINISHING = "finishing"
    const val HEADING = "heading"
    const val PLACE_KICKING = "placeKicking"
    const val SWERVE = "swerve"
    const val SPEED = "speed"
    const val EXPLOSIVE_POWER = "explosivePower"
    const val JUMP = "jump"
    const val PHYSICAL_CONTACT = "physicalContact"
    const val BODY_CONTROL = "bodyControl"
    const val STAMINA = "stamina"
    const val KICKING_POWER = "kickingPower"

    // Goalkeeper
    const val CATCHING = "catching"
    const val CLEARING = "clearing"
    const val REFLEXES = "reflexes"
    const val COVERAGE = "coverage"

    // Appearance / identity
    const val BOOT = "boot"
    const val GLOVE = "glove"
    const val SKIN = "skin"
    const val IRIS = "iris"
    const val SLEEVE = "sleeve"
    const val SOCKS = "socks"
    const val INNERS = "inners"
    const val UNDERSHORTS = "undershorts"
    const val ANKLE_TAPE = "ankleTape"
    const val WRIST_TAPE = "wristTape"

    val abilityKeys = listOf(
        ATK, DEF, GK, DRIBBLING, BALL_CONTROL, BALL_WINNING, LOW_PASS, LOFTED_PASS, FINISHING,
        HEADING, PLACE_KICKING, SWERVE, SPEED, EXPLOSIVE_POWER, JUMP, PHYSICAL_CONTACT,
        BODY_CONTROL, STAMINA, KICKING_POWER, CATCHING, CLEARING, REFLEXES, COVERAGE
    )

    val shortLabels = mapOf(
        ATK to "ATK", DEF to "DEF", GK to "GK", DRIBBLING to "DRI", BALL_CONTROL to "BAL",
        BALL_WINNING to "WIN", LOW_PASS to "LPS", LOFTED_PASS to "LFT", FINISHING to "FIN",
        HEADING to "HDR", PLACE_KICKING to "PLC", SWERVE to "SWR", SPEED to "SPD",
        EXPLOSIVE_POWER to "EXP", JUMP to "JMP", PHYSICAL_CONTACT to "PHY",
        BODY_CONTROL to "BODY", STAMINA to "STA", KICKING_POWER to "KPW",
        CATCHING to "CAT", CLEARING to "CLR", REFLEXES to "REF", COVERAGE to "COV"
    )

    val labels = mapOf(
        ATK to "Attacking Prowess", DEF to "Defensive Prowess", GK to "Goalkeeping",
        DRIBBLING to "Dribbling", BALL_CONTROL to "Ball Control", BALL_WINNING to "Ball Winning",
        LOW_PASS to "Low Pass", LOFTED_PASS to "Lofted Pass", FINISHING to "Finishing",
        HEADING to "Header", PLACE_KICKING to "Place Kicking", SWERVE to "Swerve",
        SPEED to "Speed", EXPLOSIVE_POWER to "Explosive Power", JUMP to "Jump",
        PHYSICAL_CONTACT to "Physical Contact", BODY_CONTROL to "Body Control",
        STAMINA to "Stamina", KICKING_POWER to "Kicking Power", CATCHING to "Catching",
        CLEARING to "Clearing", REFLEXES to "Reflexes", COVERAGE to "Coverage"
    )

    /** Numeric bounds actually encoded in the save format. */
    fun range(key: String): IntRange = when (key) {
        HEIGHT -> 140..220
        WEIGHT -> 50..120
        AGE -> 0..63
        REG_POS -> 0..12
        PLAY_STYLE -> 0..17
        INJURY -> 0..3
        WEAK_ACC, WEAK_USE -> 0..3
        FORM -> 0..7
        STRONG_FOOT -> 0..1
        SKIN -> 0..7
        IRIS -> 0..15
        BOOT -> 0..16383
        GLOVE -> 0..16383
        SLEEVE, SOCKS, INNERS, UNDERSHORTS -> 0..3
        ANKLE_TAPE, WRIST_TAPE -> 0..3
        NATION -> 0..65535
        else -> 0..127
    }
}

object Positions {
    val registered = listOf(
        "GK", "CB", "LB", "RB", "DMF", "CMF", "LMF", "RMF", "AMF", "LWF", "RWF", "SS", "CF"
    )

    /** play_pos index -> label (the packed bits are stored in a non-obvious order). */
    val playable = listOf(
        "CF", "SS", "LWF", "RWF", "AMF", "DMF", "CMF", "LMF", "RMF", "CB", "LB", "RB", "GK"
    )

    fun registeredLabel(index: Int): String = registered.getOrElse(index) { "?" }
    fun playableLabel(index: Int): String = playable.getOrElse(index) { "?" }
}

object PlayingStyles {
    val pes2018 = listOf(
        "Goal Poacher", "Dummy Runner", "Fox in the Box", "Target Man", "Creative Playmaker",
        "Prolific Winger", "Roaming Flank", "Cross Specialist", "Classic No. 10",
        "Orchestrator", "Box-to-Box", "The Destroyer", "Anchorman", "Defensive Full-back",
        "Offensive Full-back", "Build-up", "Defensive Goalkeeper", "Offensive Goalkeeper"
    )

    fun label(index: Int): String = pes2018.getOrElse(index) { "Style $index" }
}

object Skills {
    val names = listOf(
        "Scissors Feint", "Flip Flap", "Marseille Turn", "Sombrero", "Cut Behind & Turn",
        "Scotch Move", "Heading", "Long Range Drive", "Knuckle Shot", "Acrobatic Finishing",
        "Heel Trick", "First-time Shot", "One-touch Pass", "Weighted Pass", "Pinpoint Crossing",
        "Outside Curler", "Rabona", "Low Lofted Pass", "Low Punt Trajectory", "Long Throw",
        "GK Long Throw", "Malicia", "Man Marking", "Track Back", "Acrobatic Clear",
        "Captaincy", "Super-sub", "Fighting Spirit", "Double Touch", "Crossover Turn",
        "Step On Skill control", "Chip Shot", "Dipping Shots", "Rising Shots", "No Look Pass",
        "GK High Punt Trajectory", "Penalty Specialist", "GK Penalty Specialist", "Interception",
        "Long Range Shooting", "Through Passing"
    )

    val comStyles = listOf(
        "Trickster", "Mazing Run", "Speeding Bullet", "Incisive Run", "Long Ball Expert",
        "Early Cross", "Long Ranger"
    )

    fun name(i: Int) = names.getOrElse(i) { "Skill ${i + 1}" }
    fun comName(i: Int) = comStyles.getOrElse(i) { "COM ${i + 1}" }
}
