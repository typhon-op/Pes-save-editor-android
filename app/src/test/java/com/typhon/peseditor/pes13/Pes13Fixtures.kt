package com.typhon.peseditor.pes13

/**
 * Builds save files with the PES 2013 layout, so the tests do not need the user's saves.
 *
 * The bytes follow the structure measured on the supplied KONAMI folder: header strings, type
 * byte, declared size, the 26-byte ability block at `0x3402` and `0x342E`, the 1500-record money
 * table and the club value word. Encryption is the real [Pes13Crypt], so a file built here is a
 * valid PES 2013 save for every structural check.
 */
object Pes13Fixtures {

    const val SIZE = 0x820000

    fun masterLeague(
        club: String = "FC BARCELONA",
        league: String = "LIGA BBVA",
        date: String = "01/08/2012",
        manager: String = "Lhoucine",
        clubValue: Long = 24_880_000_000L,
        gp: Long = 2_126_300L
    ): ByteArray {
        val plain = blank(SIZE, "Master League 01", listOf(club, league, date, manager, "Master League"), 3)
        writeMoney(plain)
        Pes13Format.writeI64(plain, Pes13Format.CLUB_VALUE_ML, clubValue)
        Pes13Format.writeU32(plain, Pes13Format.GP_OFFSET, gp)
        return seal(plain)
    }

    fun becomeALegend(
        club: String = "LONDON FC",
        league: String = "English League",
        date: String = "01/08/2012",
        player: String = "JUAN MATA",
        gp: Long = 1_500_000L
    ): ByteArray {
        val plain = blank(SIZE, "Become a Legend 01", listOf(club, league, date, player, "Become a Legend"), 4)
        writeAbilities(plain, intArrayOf(85, 46, 76, 82, 81, 77, 86, 86, 83, 77, 81, 78, 81, 79, 78, 68, 70, 84, 86, 74, 50))
        Pes13Format.writeU32(plain, Pes13Format.GP_OFFSET, gp)
        return seal(plain)
    }

    /** A small save that holds the GP word, for fast GP-only checks. */
    fun smallMasterLeague(gp: Long = 2_126_300L): ByteArray = seal(
        blank(0x1C0000, "Master League 01", listOf("FC BARCELONA", "LIGA BBVA", "01/08/2012", "Lhoucine", "Master League"), 3).also {
            Pes13Format.writeU32(it, Pes13Format.GP_OFFSET, gp)
        }
    )

    /** A small Become a Legend save that holds the GP word, for fast GP-only checks. */
    fun smallLegend(gp: Long = 1_500_000L): ByteArray = seal(
        blank(0x1C0000, "Become a Legend 01", listOf("LONDON FC", "English League", "01/08/2012", "JUAN MATA", "Become a Legend"), 4).also {
            Pes13Format.writeU32(it, Pes13Format.GP_OFFSET, gp)
        }
    )

    fun editData(): ByteArray = seal(
        blank(0x20000, "Edit Data", emptyList(), 1)
    )

    fun option(): ByteArray = seal(
        blank(0x4000, "System Data", emptyList(), 0)
    )

    /** Writes the internal body CRC-32, then seals the save like the game does. */
    private fun seal(plain: ByteArray): ByteArray {
        Pes13Crypt.updateBodyCrc32(plain)
        return Pes13Crypt.encrypt(plain)
    }

    /** A complete KONAMI folder, as the game writes it on Android. */
    fun folder(): List<Pes13TreeFile> = listOf(
        Pes13TreeFile("Pro Evolution Soccer 2013/save/ML01.bin", masterLeague()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/BL01.bin", becomeALegend()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/EDIT.bin", editData()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/OPTION.bin", option()),
        Pes13TreeFile("Pro Evolution Soccer 2013/settings.dat", byteArrayOf(0x01, 0x02, 0x03, 0x04))
    )

    fun smallFolder(): List<Pes13TreeFile> = listOf(
        Pes13TreeFile("Pro Evolution Soccer 2013/save/ML01.bin", smallMasterLeague()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/BL01.bin", smallLegend()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/EDIT.bin", editData()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/OPTION.bin", option())
    )

    private fun blank(size: Int, name: String, strings: List<String>, type: Int): ByteArray {
        val plain = ByteArray(size)
        plain[0] = 0x00
        plain[1] = 0x00
        plain[2] = 0x73
        plain[3] = 0xF5.toByte()
        val nameBytes = name.toByteArray(Charsets.UTF_16LE)
        System.arraycopy(nameBytes, 0, plain, 0x004, minOf(nameBytes.size, 0xFC))
        var at = 0x10C
        for (text in strings) {
            val bytes = text.toByteArray(Charsets.ISO_8859_1)
            System.arraycopy(bytes, 0, plain, at, minOf(bytes.size, 0x304 - at))
            at += bytes.size + 1
        }
        // The 8 bytes at 0x104 differ per save in a real file; anything is valid there.
        plain[0x104] = 0x03
        plain[0x105] = 0x7E
        plain[0x308] = type.toByte()
        Pes13Format.writeI64(plain, 0x30C, (size - Pes13Format.SIZE_BIAS).toLong())
        return plain
    }

    /** The 23 values in [values] plus the two flag bytes and the gap byte. */
    private fun writeAbilities(plain: ByteArray, values: IntArray) {
        val base = Pes13Format.ABILITY_BASE
        val record = ByteArray(Pes13Attributes.RECORD_BYTES)
        record[0x05] = 0x01
        record[0x10] = 0x00
        record[0x17] = 0x02
        Pes13Attributes.all.forEachIndexed { i, ability ->
            record[ability.byteOffset] = ((values.getOrElse(i) { 70 }) and 0x7F).toByte()
        }
        System.arraycopy(record, 0, plain, base, record.size)
        System.arraycopy(record, 0, plain, base + Pes13Format.ABILITY_PITCH, record.size)
    }

    private fun writeMoney(plain: ByteArray) {
        for (record in 0 until Pes13Format.MONEY_RECORDS) {
            val value = if (record == 0) 0L else (3_000_000L + record * 1000L) * Pes13Format.MONEY_SCALE
            Pes13Format.writeI64(plain, Pes13Format.MONEY_BASE + record * Pes13Format.MONEY_STRIDE, value)
        }
    }
}
