package com.typhon.peseditor.save

/**
 * Become a Legend focus points in a PES 2018 native-port `BL00000000/data.bin`.
 *
 * Measured on the two real saves supplied for this work. Both are the same career
 * (A. IWOBI, Arsenal FC, 8/8/2017); one holds 0 focus points and the other holds 21.
 *
 * ```
 * 0xA3E458  7 bytes  points spent per training area   3 3 3 3 3 3 3   |  0 0 0 0 0 0 0
 * 0xA3E45F  2 bytes  zero
 * 0xA3E461  u8       focus points left to spend       0               |  21
 * 0xA3E462  u8       focus points in the pool          21              |  21
 * ```
 *
 * The evidence is exact: over the whole ±0x100 window around `0xA3E461` these are the only
 * two differences between the saves, 7 × 3 = 21 points spent in the zero save, and the total
 * byte reads 21 in both. Every other byte of the 1.4 MB that follows (0xA3E45F..0xB99D00) is
 * identical, so the field is not a copy of unrelated career data.
 *
 * A single byte has no byte order. The offset is relative to the extracted payload, not to the
 * ZIP archive.
 */
object BalFocus {

    /** Focus points left to spend, unsigned 8-bit. */
    const val OFFSET = 0xA3E461

    /** Focus points in the pool, 21 in both verified saves. */
    const val TOTAL_OFFSET = 0xA3E462

    /** First of the seven per-area counters, one byte each. */
    const val ALLOCATION_OFFSET = 0xA3E458

    const val ALLOCATION_COUNT = 7

    /** Largest value one area counter held in the verified saves. */
    const val MAX_PER_AREA = 3

    /** Largest focus-points value seen in the verified saves: the whole pool. */
    const val MAX = 21

    data class Values(
        val focusPoints: Int,
        val total: Int,
        /** Sum of the seven per-area counters. */
        val allocated: Int
    ) {
        /** True when the spent points and the points left add up to the pool. */
        val consistent: Boolean get() = focusPoints + allocated == total
    }

    /** The focus block, or null when this payload does not carry the verified layout. */
    fun read(data: ByteArray): Values? {
        if (!trusted(data)) return null
        var allocated = 0
        for (i in 0 until ALLOCATION_COUNT) allocated += data[ALLOCATION_OFFSET + i].toInt() and 0xFF
        return Values(
            focusPoints = data[OFFSET].toInt() and 0xFF,
            total = data[TOTAL_OFFSET].toInt() and 0xFF,
            allocated = allocated
        )
    }

    /** Writes the focus-points byte only; false when the block is not trusted or the value is out of range. */
    fun write(data: ByteArray, focusPoints: Int): Boolean {
        if (focusPoints !in 0..MAX) return false
        if (!trusted(data)) return false
        data[OFFSET] = focusPoints.toByte()
        return true
    }

    /**
     * Structural check that does not depend on the byte this editor changes:
     * the pool byte, the seven area counters and the focus byte itself.
     */
    fun trusted(data: ByteArray): Boolean {
        if (data.size <= TOTAL_OFFSET) return false
        for (i in 0 until ALLOCATION_COUNT) {
            val value = data[ALLOCATION_OFFSET + i].toInt() and 0xFF
            if (value > MAX_PER_AREA) return false
        }
        if ((data[TOTAL_OFFSET].toInt() and 0xFF) != MAX) return false
        return (data[OFFSET].toInt() and 0xFF) in 0..MAX
    }
}
