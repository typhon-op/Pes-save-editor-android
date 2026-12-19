package com.typhon.peseditor.save

/**
 * Master League money in a native-port `data.bin`, per game.
 *
 * ## PES 2018 (verified on three real saves of one career)
 *
 * ```
 * 0xA3E46C  u32 BE  transfer budget / 100     676002, 473358, 473358
 * 0xA3E47C  u32 BE  salary cap / 100          1458838 in all three
 * ```
 *
 * The transfer word matches the game's Transfer Budget exactly (67,600,200 and 47,335,800).
 * The Salary Budget on the finance screen is **not** stored: the game shows the salary cap
 * minus the squad's wages. Wages are not stored as one number either, so an absolute salary is
 * written as a delta to the cap: `newCap = (cap - salaryShown) + newSalaryShown`.
 *
 * ## PES 2017 (verified on five real Master League saves of two careers)
 *
 * ```
 * 0x867968  u32 BE  transfer budget / 100     586948 (58,694,800) and 624853 (62,485,300)
 * 0x867980  u32 BE  salary cap / 100          1177256 (117,725,600) in both S1 and S2
 * ```
 *
 * Both words match the screenshots of the same career exactly, and the transfer word increases by
 * 37,905 units (3,790,500) after the sale of DANI ROMERA, the fee the game reported. The five
 * words between the two money words are zero in all real saves, which is the trust rule. The
 * words before the transfer word belong to the preceding record and are not always zero: in the
 * supplied first career (`ML00000000`) the word at `0x867960` is `0x0004F7F2`, so they are not
 * part of the rule.
 *
 * The salary cap was proven by one board bonus in a third save (L3): the board added 168,600 to
 * the Salary Budget and 71,300 to the Transfer Budget, and in the whole 11.6 MB payload exactly
 * one word moved by each of those amounts, 1,686 units at `0x867980` and 713 units at `0x867968`.
 * The squad did not change in that step, so the cap rose by the whole bonus. Its wage bill stays
 * computed at load and is never stored: signing a youth player lowered the shown budget by his
 * salary and changed only his contract record.
 *
 * The two main Arsenal saves confirm the same formula: cap 241,806,000 and 244,075,600 minus
 * Arsenal player wages 66,236,500 gives positive shown budgets. The formula is club-independent:
 * the editor asks for the current in-game Salary Budget of whichever managed club the save
 * metadata names. A save whose cap is below its wages has a negative shown budget; [BudgetFormat.capFor]
 * rejects negative current values and never clamps them to zero.
 */
object MlBudget {

    /** Transfer budget, u32 BE, counted in hundreds. PES 2018. */
    const val TRANSFER_OFFSET = 0xA3E46C

    /** Salary cap, u32 BE, counted in hundreds, sixteen bytes after the transfer word. PES 2018. */
    const val SALARY_OFFSET = 0xA3E47C

    const val SALARY_GAP = 16

    /** PES 2017 transfer budget, u32 BE, counted in hundreds. */
    const val TRANSFER_OFFSET_2017 = 0x867968

    /**
     * PES 2017 salary cap, u32 BE, counted in hundreds, twenty-four bytes after the transfer
     * word. The game shows the cap minus the squad's wages.
     */
    const val SALARY_OFFSET_2017 = 0x867980

    /** The save counts hundreds in both games. */
    const val UNIT = 100L

    /** The largest value the editor accepts; also the largest the screen must show. */
    const val MAX = 999_999_900L

    private const val MAX_UNITS = MAX / UNIT
    internal const val HEADER_BYTES = 0x50

    /** Transfer budget and salary cap, in displayed units. */
    data class Values(val transfer: Long, val salaryCap: Long)

    /** Formats by game. PES 2018 has no argument, so old callers keep working. */
    val PES2018 = BudgetFormat(
        game = PesGame.PES2018,
        transferOffset = TRANSFER_OFFSET,
        salaryOffset = SALARY_OFFSET,
        unit = UNIT,
        max = MAX,
        salaryFormulaVerified = true
    )

    val PES2017 = BudgetFormat(
        game = PesGame.PES2017,
        transferOffset = TRANSFER_OFFSET_2017,
        salaryOffset = SALARY_OFFSET_2017,
        unit = UNIT,
        max = MAX,
        salaryFormulaVerified = true
    )

    fun forGame(game: PesGame): BudgetFormat = if (game == PesGame.PES2017) PES2017 else PES2018

    fun read(data: ByteArray): Values? = PES2018.read(data)

    fun write(data: ByteArray, transfer: Long, salaryCap: Long): Boolean =
        PES2018.write(data, transfer, salaryCap)

    fun capFor(cap: Long, currentShown: Long, newShown: Long): Long? =
        PES2018.capFor(cap, currentShown, newShown)

    fun wages(cap: Long, salaryShown: Long): Long? = PES2018.wages(cap, salaryShown)

    fun trusted(data: ByteArray): Boolean = PES2018.trusted(data)

    internal fun u32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xFF) shl 24) or
            ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or
            (data[offset + 3].toLong() and 0xFF)

    internal fun put32(data: ByteArray, offset: Int, value: Long) {
        data[offset] = (value ushr 24).toByte()
        data[offset + 1] = (value ushr 16).toByte()
        data[offset + 2] = (value ushr 8).toByte()
        data[offset + 3] = value.toByte()
    }
}

/** One game's Master League money words, with that game's offsets and trust rule. */
class BudgetFormat(
    val game: PesGame,
    /** Transfer budget, u32 BE, counted in [unit]. */
    val transferOffset: Int,
    /** Salary cap, u32 BE, counted in [unit]; null when this game's cap is not verified. */
    val salaryOffset: Int?,
    val unit: Long,
    val max: Long,
    /**
     * True only when the formula `shown salary = cap - wages` was confirmed on real saves of
     * this game. The manual salary inputs stay locked when it is false.
     */
    val salaryFormulaVerified: Boolean = false
) {
    /** True when the salary cap word of this game was measured on real saves. */
    val salarySupported: Boolean get() = salaryOffset != null

    private val maxUnits: Long get() = max / unit

    fun read(data: ByteArray): MlBudget.Values? {
        if (!trusted(data)) return null
        val transfer = MlBudget.u32(data, transferOffset) * unit
        val cap = salaryOffset?.let { MlBudget.u32(data, it) * unit } ?: 0L
        return MlBudget.Values(transfer, cap)
    }

    /**
     * True when [units] can be stored exactly: a whole word inside the accepted range. A value
     * between two words would be silently truncated, so it must be refused before writing.
     */
    fun storesExactly(units: Long): Boolean =
        units >= 0L && units <= max && units % unit == 0L

    /** Writes the words this game supports; false when the block is not trusted or out of range. */
    fun write(data: ByteArray, transfer: Long, salaryCap: Long): Boolean {
        if (!trusted(data)) return false
        if (transfer !in 0..max) return false
        if (salaryOffset == null) {
            if (salaryCap != 0L) return false
            MlBudget.put32(data, transferOffset, transfer / unit)
            return true
        }
        if (salaryCap !in 0..max) return false
        MlBudget.put32(data, transferOffset, transfer / unit)
        MlBudget.put32(data, salaryOffset, salaryCap / unit)
        return true
    }

    /** Writes only the transfer word, leaving the salary cap word byte-identical. */
    fun writeTransfer(data: ByteArray, transfer: Long): Boolean {
        if (!trusted(data)) return false
        if (transfer !in 0..max || transfer % unit != 0L) return false
        MlBudget.put32(data, transferOffset, transfer / unit)
        return true
    }

    /** Writes only the salary cap word, leaving the transfer word byte-identical. */
    fun writeSalary(data: ByteArray, salaryCap: Long): Boolean {
        if (!trusted(data)) return false
        val salary = salaryOffset ?: return salaryCap == 0L
        if (salaryCap !in 0..max || salaryCap % unit != 0L) return false
        MlBudget.put32(data, salary, salaryCap / unit)
        return true
    }

    /**
     * The cap to write so the finance screen shows [newShown], given that it shows
     * [currentShown] now. Null when this game has no verified cap word, or the inputs are
     * impossible.
     */
    fun capFor(cap: Long, currentShown: Long, newShown: Long): Long? {
        if (!salarySupported) return null
        if (currentShown !in 0..cap) return null
        if (newShown !in 0..max) return null
        val wages = cap - currentShown
        val newCap = wages + newShown
        return if (newCap in 0..max) newCap else null
    }

    /** Wage bill implied by the cap and the salary the game shows. */
    fun wages(cap: Long, salaryShown: Long): Long? =
        if (!salarySupported) null else if (salaryShown in 0..cap) cap - salaryShown else null

    fun trusted(data: ByteArray): Boolean {
        if (data.size < MlBudget.HEADER_BYTES) return false
        return when (game) {
            PesGame.PES2018 -> trusted2018(data)
            PesGame.PES2017 -> trusted2017(data)
        }
    }

    private fun trusted2018(data: ByteArray): Boolean {
        val salary = salaryOffset ?: return false
        if (transferOffset - 8 < MlBudget.HEADER_BYTES || salary + 4 > data.size) return false
        val before = MlBudget.u32(data, transferOffset - 8)
        if (before != MlBudget.u32(data, transferOffset - 4) || before !in 1..4000) return false
        for (gap in intArrayOf(4, 8, 12, 20, 24, 28)) {
            if (MlBudget.u32(data, transferOffset + gap) != 0L) return false
        }
        val transfer = MlBudget.u32(data, transferOffset)
        val cap = MlBudget.u32(data, salary)
        return transfer <= maxUnits && cap <= maxUnits && (transfer > 0 || cap > 0)
    }

    /**
     * The PES 2017 block: the transfer word and the salary cap are separated by five zero words.
     * Measured on all real saves, including the supplied first career (`ML00000000`) whose
     * preceding record fills `0x867960` with `0x0004F7F2`, so words before the transfer word
     * are not checked.
     */
    private fun trusted2017(data: ByteArray): Boolean {
        val salary = salaryOffset ?: return false
        if (transferOffset - 8 < MlBudget.HEADER_BYTES || salary + 4 > data.size) return false
        for (gap in intArrayOf(4, 8, 12, 16, 20)) {
            if (MlBudget.u32(data, transferOffset + gap) != 0L) return false
        }
        val transfer = MlBudget.u32(data, transferOffset)
        val cap = MlBudget.u32(data, salary)
        return transfer in 1..maxUnits && cap <= maxUnits && (transfer > 0 || cap > 0)
    }
}
