package com.typhon.peseditor.pes13

/**
 * The edits a user made to one PES 2013 save.
 *
 * Ability indices refer to [Pes13Attributes.all]; money indices are records of the Master
 * League table; [clubValue] is the stored 64-bit word.
 */
data class Pes13Edits(
    val abilities: Map<Int, Int> = emptyMap(),
    val money: Map<Int, Long> = emptyMap(),
    val clubValue: Long? = null,
    val gp: Long? = null
) {
    val isEmpty: Boolean
        get() = abilities.isEmpty() && money.isEmpty() && clubValue == null && gp == null

    fun withAbility(index: Int, value: Int): Pes13Edits =
        copy(abilities = abilities + (index to value))

    fun withMoney(record: Int, stored: Long): Pes13Edits =
        copy(money = money + (record to stored))

    fun withClubValue(value: Long): Pes13Edits = copy(clubValue = value)

    fun withGp(value: Long): Pes13Edits = copy(gp = value)
}

/** The player ability block of a Become a Legend save, with every copy of it. */
class Pes13AbilityBlock(
    /** Absolute plaintext offsets of each 26-byte copy. */
    val copies: List<Int>,
    val values: List<Int>
) {
    val count: Int get() = copies.size
}

/** The Master League player money table. `stored = game value * 100`. */
class Pes13MoneyTable(val base: Int, val stored: List<Long>) {
    val count: Int get() = stored.size

    fun gameValue(record: Int): Long = stored[record] / Pes13Format.MONEY_SCALE

    /** True for a value the game can hold: 0 to 999,999,900 in game units. */
    fun isAcceptable(gameValue: Long): Boolean = gameValue in 0..MAX_GAME_VALUE

    companion object {
        /** The largest value the editor accepts, in game units (stored * 100 fits a signed 64-bit). */
        const val MAX_GAME_VALUE = 999_999_900L
    }
}

/** What the editor changed and what it proved about the rebuilt file. */
class Pes13Verification(
    val ok: Boolean,
    val issues: List<String>,
    val changedBytes: Int,
    val detail: String
)

/**
 * One parsed PES 2013 save file.
 *
 * Only the fields below are exposed, and each one is backed by a measured structure of the
 * supplied Android-port files. Everything else in the file is copied byte for byte.
 */
class Pes13Save private constructor(
    val fileName: String,
    /** The original decrypted bytes. Never modified. */
    val plain: ByteArray,
    val header: Pes13Header,
    val abilityBlock: Pes13AbilityBlock?,
    val moneyTable: Pes13MoneyTable?,
    /** The stored club value word, for a Master League save only. */
    val clubValue: Long?,
    /** The GP Points word at 0x1B85C4 for a Master League or Become a Legend save. */
    val gp: Long?,
    val notes: List<String>
) {
    val kind: Pes13Kind get() = header.kind
    val size: Int get() = plain.size

    /** The 23 verified ability values, in display order. */
    fun abilities(): List<Pair<Pes13Ability, Int>> =
        abilityBlock?.let { block ->
            Pes13Attributes.all.map { ability -> ability to block.values[ability.index] }
        } ?: emptyList()

    fun abilityValue(index: Int): Int? = abilityBlock?.values?.getOrNull(index)

    /** True when the money table was recognised and offers at least one record. */
    val hasMoney: Boolean get() = (moneyTable?.count ?: 0) > 0

    /** True when this save offers nothing to edit but is still importable/exportable. */
    val editable: Boolean get() = abilityBlock != null || hasMoney || clubValue != null || gp != null

    /**
     * Seals the edited save. Only the intended bytes of the authorized fields change; the
     * internal body CRC-32 at `0x310` and both outer CRC-16 words are recomputed, and then
     * the cipher is applied by [Pes13Crypt.encrypt].
     */
    fun buildPayload(edits: Pes13Edits): ByteArray {
        val work = plain.copyOf()
        val block = abilityBlock
        if (block != null) {
            for ((index, value) in edits.abilities) {
                val ability = Pes13Attributes.all.getOrNull(index) ?: continue
                val checked = value.coerceIn(Pes13Attributes.MIN_VALUE, Pes13Attributes.MAX_VALUE)
                for (copy in block.copies) {
                    val at = copy + ability.byteOffset
                    if (at < work.size) {
                        val flag = work[at].toInt() and 0x80
                        work[at] = (flag or checked).toByte()
                    }
                }
            }
        }
        val table = moneyTable
        if (table != null) {
            for ((record, stored) in edits.money) {
                if (record !in 0 until table.count) continue
                val at = table.base + record * Pes13Format.MONEY_STRIDE
                if (at + 8 <= work.size) Pes13Format.writeI64(work, at, stored)
            }
        }
        val club = edits.clubValue
        if (club != null && clubValue != null) {
            val at = if (kind == Pes13Kind.MASTER_LEAGUE) Pes13Format.CLUB_VALUE_ML else Pes13Format.CLUB_VALUE_BL
            if (at + 8 <= work.size) Pes13Format.writeI64(work, at, club)
        }
        val gp = edits.gp
        if (gp != null && this.gp != null &&
            (kind == Pes13Kind.MASTER_LEAGUE || kind == Pes13Kind.BECOME_A_LEGEND) &&
            Pes13Format.GP_OFFSET + 4 <= work.size
        ) {
            Pes13Format.writeU32(work, Pes13Format.GP_OFFSET, gp)
        }
        // The body changed (or may have changed): refresh its internal CRC-32 before sealing.
        Pes13Crypt.updateBodyCrc32(work)
        return Pes13Crypt.encrypt(work)
    }

    /** The plaintext the edited file must decrypt to. */
    fun expectedPlain(edits: Pes13Edits): ByteArray {
        val sealed = buildPayload(edits)
        return Pes13Crypt.decrypt(sealed)
    }

    /**
     * Byte ranges an edit may change. The integrity fields change whenever the body changes:
     * the internal CRC-32 covers the body, the body CRC-16 covers the body, and the header
     * CRC-16 covers the header including that body CRC-16.
     */
    fun allowedRanges(edits: Pes13Edits): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        ranges.add((Pes13Crypt.BODY_CRC) until (Pes13Crypt.BODY_CRC + 4))
        ranges.add((Pes13Crypt.HEADER_CRC) until (Pes13Crypt.HEADER_CRC + 2))
        ranges.add(Pes13Crypt.BODY_CRC32 until Pes13Crypt.BODY_CRC32_END)
        val block = abilityBlock
        if (block != null) {
            for (index in edits.abilities.keys) {
                val ability = Pes13Attributes.all.getOrNull(index) ?: continue
                for (copy in block.copies) {
                    val at = copy + ability.byteOffset
                    if (at < plain.size) ranges.add(at until (at + 1))
                }
            }
        }
        val table = moneyTable
        if (table != null) {
            for (record in edits.money.keys) {
                if (record !in 0 until table.count) continue
                val at = table.base + record * Pes13Format.MONEY_STRIDE
                if (at + 8 <= plain.size) ranges.add(at until (at + 8))
            }
        }
        if (edits.clubValue != null && clubValue != null) {
            val at = if (kind == Pes13Kind.MASTER_LEAGUE) Pes13Format.CLUB_VALUE_ML else Pes13Format.CLUB_VALUE_BL
            if (at + 8 <= plain.size) ranges.add(at until (at + 8))
        }
        if (edits.gp != null && gp != null) {
            ranges.add(Pes13Format.GP_OFFSET until (Pes13Format.GP_OFFSET + 4))
        }
        return ranges
    }

    /**
     * Full check of a rebuilt file: it must decrypt, pass the internal CRC-32 and both outer
     * CRC-16s, keep its type and size, read back every edited value, and differ from the
     * original only inside the edited fields (plus the required integrity fields).
     */
    fun verifyExport(exported: ByteArray, edits: Pes13Edits): Pes13Verification {
        val issues = ArrayList<String>()
        if (exported.size != plain.size) {
            issues.add("File size changed from ${plain.size} to ${exported.size} bytes.")
            return Pes13Verification(false, issues, 0, "size changed")
        }
        val check = Pes13Format.inspect(exported, fileName)
        if (check is Pes13Check.Fail) {
            issues.add("The rebuilt file is no longer a valid PES 2013 save: ${check.reason}.")
            return Pes13Verification(false, issues, 0, "structure rejected")
        }
        val again = (check as Pes13Check.Ok)
        if (again.header.kind != kind) {
            issues.add("Save type changed from ${kind.label} to ${again.header.kind.label}.")
        }

        // Read the values back from the rebuilt file.
        val reread = parse(again.plain, fileName)
        if (edits.abilities.isNotEmpty()) {
            val block = reread.abilityBlock
            if (block == null) {
                issues.add("The ability block was not found again in the rebuilt file.")
            } else {
                for ((index, value) in edits.abilities) {
                    val name = Pes13Attributes.all.getOrNull(index)?.name ?: "ability $index"
                    val got = reread.abilityValue(index)
                    if (got != value) issues.add("$name reads back as $got, expected $value.")
                    for (copy in block.copies) {
                        val at = copy + (Pes13Attributes.all.getOrNull(index)?.byteOffset ?: 0)
                        val raw = again.plain[at].toInt() and 0x7F
                        if (raw != value) issues.add("$name at 0x%X reads back as %d.".format(at, raw))
                    }
                }
            }
        }
        if (edits.money.isNotEmpty()) {
            val table = reread.moneyTable
            if (table == null) {
                issues.add("The Master League money table was not found again in the rebuilt file.")
            } else {
                for ((record, stored) in edits.money) {
                    val got = table.stored.getOrNull(record)
                    if (got != stored) issues.add("Money record $record reads back as $got, expected $stored.")
                }
            }
        }
        val club = edits.clubValue
        if (club != null) {
            if (reread.clubValue != club) {
                issues.add("The club value reads back as ${reread.clubValue}, expected $club.")
            }
        }
        val gp = edits.gp
        if (gp != null) {
            if (reread.gp != gp) {
                issues.add("The GP value reads back as ${reread.gp}, expected $gp.")
            }
        }

        // Compare the plaintext byte by byte against the expected result.
        val expected = expectedPlain(edits)
        var changed = 0
        var outside = 0
        val allowed = allowedRanges(edits)
        for (i in 0 until minOf(expected.size, again.plain.size)) {
            if (expected[i] != again.plain[i]) {
                changed++
                if (allowed.none { i in it }) outside++
            }
        }
        if (outside > 0) issues.add("$outside byte(s) differ outside the edited fields.")

        // And against the original: every change must be authorized.
        var diffFromOriginal = 0
        var stray = 0
        for (i in 0 until minOf(plain.size, again.plain.size)) {
            if (plain[i] != again.plain[i]) {
                diffFromOriginal++
                if (allowed.none { i in it }) stray++
            }
        }
        if (stray > 0) issues.add("$stray byte(s) changed outside the edited fields.")

        val fields = edits.abilities.size + edits.money.size + (if (club != null) 1 else 0) + (if (gp != null) 1 else 0)
        return Pes13Verification(
            ok = issues.isEmpty(),
            issues = issues,
            changedBytes = diffFromOriginal,
            detail = "${kind.label} · $fields edited value(s), $diffFromOriginal byte(s) rewritten"
        )
    }

    companion object {

        /** Parses a decrypted file, or throws [Pes13Exception] with the reason. */
        fun parse(plain: ByteArray, fileName: String): Pes13Save {
            val check = Pes13Format.inspect(Pes13Crypt.encrypt(plain), fileName)
            if (check is Pes13Check.Fail) {
                throw Pes13Exception("$fileName is not a PES 2013 save: ${check.reason}.")
            }
            val header = (check as Pes13Check.Ok).header
            val notes = ArrayList<String>()
            notes.add(header.summary())

            val ability = if (header.kind == Pes13Kind.BECOME_A_LEGEND) findAbilityBlock(plain) else null
            when {
                header.kind != Pes13Kind.BECOME_A_LEGEND -> notes.add("Player abilities are read from Become a Legend saves only")
                ability == null -> notes.add(
                    "The player ability block at 0x%X does not have the verified shape, so no ability is offered".format(Pes13Format.ABILITY_BASE)
                )
                else -> notes.add(
                    "Player abilities: 23 values at 0x%X, kept in sync across %d copies".format(
                        Pes13Format.ABILITY_BASE, ability.count
                    )
                )
            }

            val money = if (header.kind == Pes13Kind.MASTER_LEAGUE) findMoneyTable(plain) else null
            if (header.kind == Pes13Kind.MASTER_LEAGUE) {
                notes.add(
                    if (money == null) "The Master League money table at 0x%X was not recognised".format(Pes13Format.MONEY_BASE)
                    else "Master League money table: ${money.count} records of ${Pes13Format.MONEY_STRIDE} bytes at 0x%X, stored value = game value x %d".format(
                        Pes13Format.MONEY_BASE, Pes13Format.MONEY_SCALE
                    )
                )
            }

            val club = if (header.kind == Pes13Kind.MASTER_LEAGUE) {
                val a = Pes13Format.readI64(plain, Pes13Format.CLUB_VALUE_ML)
                val b = Pes13Format.readI64(plain, Pes13Format.CLUB_VALUE_BL)
                val value = when {
                    a > 0 && b == 0L && a <= MAX_CLUB_VALUE -> a
                    else -> null
                }
                notes.add(
                    if (value == null) "The club value word is zero or ambiguous, so it is not offered"
                    else "Club value: signed 64-bit word at 0x%X = %d (stored units)".format(Pes13Format.CLUB_VALUE_ML, value)
                )
                value
            } else null

            val gp = if (header.kind == Pes13Kind.MASTER_LEAGUE || header.kind == Pes13Kind.BECOME_A_LEGEND) {
                if (Pes13Format.GP_OFFSET + 4 <= plain.size) {
                    val raw = Pes13Format.readU32(plain, Pes13Format.GP_OFFSET)
                    val value = raw.takeIf { it in 0..Pes13Format.MAX_GP }
                    notes.add(
                        if (value == null) {
                            "The GP word at 0x%X is out of range, so it is not offered".format(Pes13Format.GP_OFFSET)
                        } else {
                            "GP Points: unsigned 32-bit LE at 0x%X = %d".format(Pes13Format.GP_OFFSET, value)
                        }
                    )
                    value
                } else null
            } else null

            return Pes13Save(fileName, plain, header, ability, money, club, gp, notes)
        }

        /** Any positive 64-bit value above this is refused as implausible for a club value. */
        const val MAX_CLUB_VALUE = 1_000_000_000_000_000L

        /**
         * Finds the ability block and every exact copy of it.
         *
         * The block is accepted only when the record at `0x3402` has the verified shape and the
         * record one pitch later (`0x342E`) holds the same 26 bytes. The other copies (the
         * supplied Become a Legend save holds three more) are found by exact byte match, so they
         * can be kept in step; a copy is never guessed.
         */
        fun findAbilityBlock(plain: ByteArray): Pes13AbilityBlock? {
            val base = Pes13Format.ABILITY_BASE
            val pitch = Pes13Format.ABILITY_PITCH
            val len = Pes13Attributes.BLOCK_BYTES
            if (base + pitch + len > plain.size) return null
            val first = plain.copyOfRange(base, base + len)
            val second = plain.copyOfRange(base + pitch, base + pitch + len)
            if (!Pes13Attributes.blockLooksLikeAbilities(first)) return null
            if (!first.contentEquals(second)) return null
            val copies = ArrayList<Int>()
            var i = 0
            val last = plain.size - len
            while (i <= last) {
                var match = true
                for (k in 0 until len) {
                    if (plain[i + k] != first[k]) {
                        match = false
                        break
                    }
                }
                if (match) {
                    copies.add(i)
                    i += len
                } else {
                    i++
                }
            }
            if (copies.isEmpty()) return null
            val values = Pes13Attributes.all.map { Pes13Attributes.read(first, it) }
            return Pes13AbilityBlock(copies, values)
        }

        /**
         * Recognises the Master League money table.
         *
         * Rule: 1500 records of 72 bytes, and every non-zero stored value is a whole multiple of
         * 100 (the PC editor reads the word, divides by 100, and multiplies by 100 on write).
         * On the supplied Master League save 1499 values are non-zero and all 1499 divide by 100;
         * the same offset in the Become a Legend save holds values that do not divide by 100, so
         * the test is not vacuous.
         */
        fun findMoneyTable(plain: ByteArray): Pes13MoneyTable? {
            val base = Pes13Format.MONEY_BASE
            val stride = Pes13Format.MONEY_STRIDE
            val count = Pes13Format.MONEY_RECORDS
            if (base + count * stride > plain.size) return null
            val values = ArrayList<Long>(count)
            var nonZero = 0
            var notScaled = 0
            for (record in 0 until count) {
                val value = Pes13Format.readI64(plain, base + record * stride)
                values.add(value)
                if (value != 0L) {
                    nonZero++
                    if (value % Pes13Format.MONEY_SCALE != 0L) notScaled++
                    if (value < 0) return null
                }
            }
            if (nonZero < 100) return null
            if (notScaled > 0) return null
            return Pes13MoneyTable(base, values)
        }
    }
}
