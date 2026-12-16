package com.typhon.peseditor.pes13

/** The kind of content a PES 2013 file holds, from the byte at `0x308` of the plaintext. */
enum class Pes13Kind(val code: Int, val label: String, val editable: Boolean) {
    SYSTEM(0, "System data / settings", false),
    EDIT(1, "Edit data", false),
    MASTER_LEAGUE(3, "Master League", true),
    BECOME_A_LEGEND(4, "Become a Legend", true),
    UNKNOWN(-1, "Unknown save type", false);

    companion object {
        fun of(code: Int): Pes13Kind = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/**
 * The readable part of a PES 2013 header.
 *
 * The strings after `0x10C` are C strings separated by NUL and padding, so they are read in
 * order and never by a fixed offset. A Master League save reads club, league, date, manager and
 * mode; a Become a Legend save reads club, league, date, player and mode.
 */
data class Pes13Header(
    val saveName: String,
    val club: String,
    val league: String,
    val date: String,
    val person: String,
    val modeName: String,
    val kind: Pes13Kind,
    val bodySize: Long,
    val fileName: String
) {
    val kindLabel: String get() = kind.label

    /** "Master League · FC BARCELONA · LIGA BBVA · 01/08/2012 · Lhoucine". */
    fun summary(): String {
        val parts = ArrayList<String>()
        parts.add(kindLabel)
        if (club.isNotBlank()) parts.add(club)
        if (league.isNotBlank()) parts.add(league)
        if (date.isNotBlank()) parts.add(date)
        if (person.isNotBlank()) parts.add(person)
        return parts.joinToString(" · ")
    }
}

/** The result of reading one file: the plaintext, or the reason it is not a PES 2013 save. */
sealed class Pes13Check {
    class Ok(val plain: ByteArray, val header: Pes13Header) : Pes13Check()
    class Fail(val reason: String) : Pes13Check()
}

/**
 * The PES 2013 save layout, measured on the four files of the supplied Android-port KONAMI
 * folder. No value here comes from PES 2017 or PES 2018.
 */
object Pes13Format {

    const val TYPE_OFFSET = 0x308
    const val DECLARED_SIZE_OFFSET = 0x30C
    /** Internal body CRC-32 (u32 LE), computed over the body with its own four bytes zeroed. */
    const val CHECKSUM_OFFSET = Pes13Crypt.BODY_CRC32
    const val SECTION_A = 0x334
    const val SECTION_B = 0x338
    const val MODE_BASE = 0x33C

    /** Declared body size = file size - this constant, on all four supplied files. */
    const val SIZE_BIAS = 0x328

    /** Where the first player ability record starts, and the pitch between the two copies. */
    const val ABILITY_BASE = 0x3402
    const val ABILITY_PITCH = 0x2C

    /** Master League player money table: 1500 records of 72 bytes, u64 LE at `+0`. */
    const val MONEY_BASE = 0x7207C4
    const val MONEY_STRIDE = 72
    const val MONEY_RECORDS = 1500
    const val MONEY_SCALE = 100L

    /** Master League club value: one signed 64-bit word, read and written by the PC editor. */
    const val CLUB_VALUE_ML = 0x1B7904
    const val CLUB_VALUE_BL = 0x1B85CC

    /**
     * Candidate GP Points word, provided by the user: unsigned 32-bit LE at 0x1B85C4, no
     * scaling, range 0 to 999,999,999. It is read and written independently in ML and BAL saves.
     * Real private saves are not in the repository, so real-save confirmation is still pending.
     */
    const val GP_OFFSET = 0x1B85C4
    const val MAX_GP = 999_999_999L

    val SAVE_PATTERN = Regex("^(ML|BL)\\d{2}\\.bin$", RegexOption.IGNORE_CASE)

    /** The kind a save file name promises, or null when the name is not a save name. */
    fun kindForFileName(name: String): Pes13Kind? {
        val lower = name.lowercase()
        return when {
            SAVE_PATTERN.matches(name) ->
                if (lower.startsWith("ml")) Pes13Kind.MASTER_LEAGUE else Pes13Kind.BECOME_A_LEGEND
            lower == "edit.bin" -> Pes13Kind.EDIT
            lower == "option.bin" -> Pes13Kind.SYSTEM
            else -> null
        }
    }

    /** True when the name is one the game itself writes. */
    fun isSaveFileName(name: String): Boolean = kindForFileName(name) != null

    /**
     * Reads one file. A file is accepted only when every structural marker matches: magic,
     * declared size, a known type byte, both CRCs and, for a named file, the type that name
     * promises.
     */
    fun inspect(source: ByteArray, fileName: String): Pes13Check {
        if (source.size < Pes13Crypt.MIN_SIZE + 4) {
            return Pes13Check.Fail("only ${source.size} bytes, smaller than a PES 2013 save header")
        }
        if (!Pes13Crypt.hasMagic(source)) {
            return Pes13Check.Fail("it does not start with the PES 2013 magic 00 00 73 F5")
        }
        val plain = try {
            Pes13Crypt.decrypt(source)
        } catch (e: Pes13Exception) {
            return Pes13Check.Fail(e.message ?: "the file could not be decrypted")
        }
        val declared = readU32(plain, DECLARED_SIZE_OFFSET)
        val expected = source.size.toLong() - SIZE_BIAS
        if (declared != expected) {
            return Pes13Check.Fail(
                "the header declares $declared body bytes but the file size implies $expected"
            )
        }
        val kind = Pes13Kind.of(plain[TYPE_OFFSET].toInt() and 0xFF)
        if (kind == Pes13Kind.UNKNOWN) {
            return Pes13Check.Fail(
                "save type byte 0x%02X is not 0 (system), 1 (edit), 3 (Master League) or 4 (Become a Legend)"
                    .format(plain[TYPE_OFFSET].toInt() and 0xFF)
            )
        }
        if (!Pes13Crypt.crcsValid(plain)) {
            return Pes13Check.Fail("the header or body checksum does not match the content")
        }
        if (!Pes13Crypt.bodyCrc32Valid(plain)) {
            return Pes13Check.Fail("the internal body CRC32 at 0x310 does not match the content")
        }
        val promised = kindForFileName(fileName)
        if (promised != null && promised != kind) {
            return Pes13Check.Fail(
                "the file is named $fileName but its content is ${kind.label}"
            )
        }
        val strings = readStrings(plain)
        return Pes13Check.Ok(
            plain,
            Pes13Header(
                saveName = readWideName(plain),
                club = strings.getOrElse(0) { "" },
                league = strings.getOrElse(1) { "" },
                date = strings.getOrElse(2) { "" },
                person = strings.getOrElse(3) { "" },
                modeName = strings.getOrElse(4) { "" },
                kind = kind,
                bodySize = declared,
                fileName = fileName
            )
        )
    }

    /** The UTF-16LE save name at `0x004` ("Master League 01", "Become a Legend 01", "Edit Data"). */
    fun readWideName(plain: ByteArray): String {
        var i = 0x004
        val limit = minOf(0x104, plain.size - 1)
        while (i < limit && !(plain[i] == 0.toByte() && plain[i + 1] == 0.toByte())) i += 2
        if (i <= 0x004) return ""
        return String(plain, 0x004, i - 0x004, Charsets.UTF_16LE).trim()
    }

    /**
     * The C strings between the binary block at `0x104` and the CRCs at `0x304`, in order.
     * Padding zeros are skipped; the scan never runs past the CRC words.
     */
    fun readStrings(plain: ByteArray): List<String> {
        val out = ArrayList<String>()
        var i = 0x10C
        val limit = minOf(0x304, plain.size)
        while (i < limit && out.size < 8) {
            while (i < limit && plain[i] == 0.toByte()) i++
            if (i >= limit) break
            val start = i
            while (i < limit && plain[i] != 0.toByte()) i++
            val text = String(plain, start, i - start, Charsets.ISO_8859_1)
            if (text.any { it.code in 32..126 }) out.add(text.trim())
        }
        return out
    }

    fun readU32(buffer: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 4) value = value or ((buffer[offset + i].toLong() and 0xFF) shl (8 * i))
        return value
    }

    fun readI64(buffer: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) value = value or ((buffer[offset + i].toLong() and 0xFF) shl (8 * i))
        return value
    }

    fun writeI64(buffer: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) buffer[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    fun writeU32(buffer: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 4) buffer[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }
}
