package com.typhon.peseditor.save

/**
 * The Master League transfer budget and salary cap inside a PES 2018 ML `data.bin`.
 *
 * Both are big-endian u32 counts of 100 currency units. The block shape comes from the PES 2018
 * Android port's own save editor (`MlFunds.kt`, UnknuwProjects): the transfer word at
 * [TRANSFER_OFFSET], the salary cap sixteen bytes later, two equal small words at -8 and -4, and
 * zeroes in the unused words around the pair. That shape guard is repeated here so a save whose
 * layout differs is refused instead of written at the wrong offset.
 *
 * The offset was taken from that working implementation. It has not yet been checked against a
 * save in this workspace, so [read] returning null or a wrong value must be treated as possible.
 */
object MlBudget {

    /** Transfer budget, u32 BE. */
    const val TRANSFER_OFFSET = 0xA3E46C

    /** Distance from the transfer word to the salary word. */
    const val SALARY_GAP = 16

    /** Salary cap, u32 BE, sixteen bytes after the transfer budget. */
    const val SALARY_OFFSET = TRANSFER_OFFSET + SALARY_GAP

    /** The save stores hundreds, so every value is a multiple of this. */
    const val UNIT = 100L

    /** The most either budget may be set to, in the save's currency units. */
    const val MAX = 999_999_900L

    private const val MAX_UNITS = MAX / UNIT
    private const val HEADER_BYTES = 0x50
    private val ZERO_GAPS = intArrayOf(4, 8, 12, 20, 24, 28)

    data class Values(val transfer: Long, val salaryCap: Long)

    /** The budgets in [data], or null when the block does not have the expected shape. */
    fun read(data: ByteArray): Values? {
        if (!trusted(data)) return null
        return Values(u32(data, TRANSFER_OFFSET) * UNIT, u32(data, SALARY_OFFSET) * UNIT)
    }

    /**
     * Writes both budgets into [data] in place. Values are rounded down to a whole [UNIT].
     * Returns false, changing nothing, when the block cannot be trusted or a value is out of
     * range.
     */
    fun write(data: ByteArray, transfer: Long, salaryCap: Long): Boolean {
        if (transfer !in 0..MAX || salaryCap !in 0..MAX) return false
        if (!trusted(data)) return false
        put32(data, TRANSFER_OFFSET, transfer / UNIT)
        put32(data, SALARY_OFFSET, salaryCap / UNIT)
        return true
    }

    /** True when the two words and the surrounding words have the shape every real save has. */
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
