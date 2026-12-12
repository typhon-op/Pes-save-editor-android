package com.typhon.peseditor.save

/**
 * Master League money in a PES 2018 native-port `data.bin`.
 *
 * Measured on the user's three real saves of one career (`save1`..`save3`):
 *
 * ```
 * 0xA3E46C  u32 BE  transfer budget / 100     676002, 473358, 473358
 * 0xA3E47C  u32 BE  salary cap / 100          1458838 in all three
 * ```
 *
 * The transfer word matches the game's Transfer Budget exactly (67,600,200 and 47,335,800).
 *
 * The Salary Budget on the finance screen is **not** stored: the game shows the salary cap
 * minus the squad's wages. That is why the cap word is identical in all three saves while the
 * screen shows 31,560,600, 74,613,400 and 72,613,400. Wages are not stored as one number
 * either, so an absolute salary must be written as a delta to the cap:
 *
 *     wages  = cap - salaryShown
 *     newCap = wages + newSalaryShown
 *
 * [capFor] performs that arithmetic and refuses impossible inputs.
 */
object MlBudget {

    /** Transfer budget, u32 BE, counted in hundreds. */
    const val TRANSFER_OFFSET = 0xA3E46C

    /** Salary cap, u32 BE, counted in hundreds, sixteen bytes after the transfer word. */
    const val SALARY_OFFSET = 0xA3E47C

    const val SALARY_GAP = 16

    /** The save counts hundreds. */
    const val UNIT = 100L

    /** The largest value either word may hold. */
    const val MAX = 999_999_900L

    private const val MAX_UNITS = MAX / UNIT
    private const val HEADER_BYTES = 0x50
    private val ZERO_GAPS = intArrayOf(4, 8, 12, 20, 24, 28)

    data class Values(val transfer: Long, val salaryCap: Long)

    fun read(data: ByteArray): Values? {
        if (!trusted(data)) return null
        return Values(u32(data, TRANSFER_OFFSET) * UNIT, u32(data, SALARY_OFFSET) * UNIT)
    }

    /** Writes both words in place; false when the block is not trusted or a value is out of range. */
    fun write(data: ByteArray, transfer: Long, salaryCap: Long): Boolean {
        if (transfer !in 0..MAX || salaryCap !in 0..MAX) return false
        if (!trusted(data)) return false
        put32(data, TRANSFER_OFFSET, transfer / UNIT)
        put32(data, SALARY_OFFSET, salaryCap / UNIT)
        return true
    }

    /**
     * The cap to write so the finance screen shows [newShown], given that it shows
     * [currentShown] now. Returns null when the current value is larger than the cap or the
     * result would leave the allowed range.
     */
    fun capFor(cap: Long, currentShown: Long, newShown: Long): Long? {
        if (currentShown !in 0..cap) return null
        if (newShown !in 0..MAX) return null
        val wages = cap - currentShown
        val newCap = wages + newShown
        return if (newCap in 0..MAX) newCap else null
    }

    /** Wage bill implied by the cap and the salary the game shows. */
    fun wages(cap: Long, salaryShown: Long): Long? =
        if (salaryShown in 0..cap) cap - salaryShown else null

    fun trusted(data: ByteArray): Boolean {
        if (data.size < HEADER_BYTES) return false
        if (TRANSFER_OFFSET - 8 < HEADER_BYTES || SALARY_OFFSET + 4 > data.size) return false
        val before = u32(data, TRANSFER_OFFSET - 8)
        if (before != u32(data, TRANSFER_OFFSET - 4) || before !in 1..4000) return false
        for (gap in ZERO_GAPS) {
            if (u32(data, TRANSFER_OFFSET + gap) != 0L) return false
        }
        val transfer = u32(data, TRANSFER_OFFSET)
        val salary = u32(data, SALARY_OFFSET)
        return transfer <= MAX_UNITS && salary <= MAX_UNITS && (transfer > 0 || salary > 0)
    }

    private fun u32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xFF) shl 24) or
            ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or
            (data[offset + 3].toLong() and 0xFF)

    private fun put32(data: ByteArray, offset: Int, value: Long) {
        data[offset] = (value ushr 24).toByte()
        data[offset + 1] = (value ushr 16).toByte()
        data[offset + 2] = (value ushr 8).toByte()
        data[offset + 3] = value.toByte()
    }
}
