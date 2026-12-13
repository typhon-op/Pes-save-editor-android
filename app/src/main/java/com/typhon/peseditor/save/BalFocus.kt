package com.typhon.peseditor.save

/**
 * Become a Legend focus points, per game. The layout is the same in both games, the offsets
 * are not.
 *
 * ## PES 2018 (verified on `Focus+.zip`)
 *
 * ```
 * 0xA3E458  7 bytes  points spent per training area   3 3 3 3 3 3 3   |  0 0 0 0 0 0 0
 * 0xA3E45F  2 bytes  zero
 * 0xA3E461  u8       focus points left to spend       0               |  21
 * 0xA3E462  u8       focus points in the pool          21              |  21
 * ```
 *
 * ## PES 2017 (verified on the two supplied Neymar saves, F1 and F2)
 *
 * ```
 * 0x9BCBDC  7 bytes  points spent per training area   3 3 3 3 3 3 3   |  0 0 0 0 0 0 0
 * 0x9BCBE3  2 bytes  zero
 * 0x9BCBE5  u8       focus points left to spend       0               |  21
 * 0x9BCBE6  u8       focus points in the pool          21              |  21
 * ```
 *
 * Within ±0x100 of `0x9BCBE5` these eight bytes are the only differences between F1 and F2, and
 * 7 × 3 = 21 points are spent in F1 while F2 holds the whole pool. The pool byte reads 21 in
 * both, exactly as in the PES 2018 evidence.
 */
object BalFocus {

    /** Focus points left to spend, unsigned 8-bit. PES 2018. */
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

    /** PES 2017: first of the seven per-area counters. */
    const val ALLOCATION_OFFSET_2017 = 0x9BCBDC

    /** PES 2017: focus points left to spend. */
    const val OFFSET_2017 = 0x9BCBE5

    /** PES 2017: focus points in the pool. */
    const val TOTAL_OFFSET_2017 = 0x9BCBE6

    data class Values(
        val focusPoints: Int,
        val total: Int,
        /** Sum of the seven per-area counters. */
        val allocated: Int
    ) {
        /** True when the spent points and the points left add up to the pool. */
        val consistent: Boolean get() = focusPoints + allocated == total
    }

    val PES2018 = FocusFormat(
        game = PesGame.PES2018,
        allocationOffset = ALLOCATION_OFFSET,
        focusOffset = OFFSET,
        totalOffset = TOTAL_OFFSET,
        max = MAX
    )

    val PES2017 = FocusFormat(
        game = PesGame.PES2017,
        allocationOffset = ALLOCATION_OFFSET_2017,
        focusOffset = OFFSET_2017,
        totalOffset = TOTAL_OFFSET_2017,
        max = MAX
    )

    fun forGame(game: PesGame): FocusFormat = if (game == PesGame.PES2017) PES2017 else PES2018

    fun read(data: ByteArray): Values? = PES2018.read(data)

    fun write(data: ByteArray, focusPoints: Int): Boolean = PES2018.write(data, focusPoints)

    fun trusted(data: ByteArray): Boolean = PES2018.trusted(data)
}

/** One game's focus-points block, with that game's offsets. */
class FocusFormat(
    val game: PesGame,
    val allocationOffset: Int,
    /** The one byte this editor writes. */
    val focusOffset: Int,
    val totalOffset: Int,
    /** Largest value offered; the pool seen in that game's saves. */
    val max: Int
) {
    fun read(data: ByteArray): BalFocus.Values? {
        if (!trusted(data)) return null
        var allocated = 0
        for (i in 0 until BalFocus.ALLOCATION_COUNT) {
            allocated += data[allocationOffset + i].toInt() and 0xFF
        }
        return BalFocus.Values(
            focusPoints = data[focusOffset].toInt() and 0xFF,
            total = data[totalOffset].toInt() and 0xFF,
            allocated = allocated
        )
    }

    /** Writes the focus-points byte only; false when the block is not trusted or out of range. */
    fun write(data: ByteArray, focusPoints: Int): Boolean {
        if (focusPoints !in 0..max) return false
        if (!trusted(data)) return false
        data[focusOffset] = focusPoints.toByte()
        return true
    }

    /**
     * Structural check that does not depend on the byte this editor changes: the seven area
     * counters, the two zero bytes, the pool byte and the focus byte itself.
     */
    fun trusted(data: ByteArray): Boolean {
        if (focusOffset < 1 || data.size <= totalOffset) return false
        for (i in 0 until BalFocus.ALLOCATION_COUNT) {
            val value = data[allocationOffset + i].toInt() and 0xFF
            if (value > BalFocus.MAX_PER_AREA) return false
        }
        if (data[focusOffset - 1].toInt() != 0 || data[focusOffset - 2].toInt() != 0) return false
        if ((data[totalOffset].toInt() and 0xFF) != max) return false
        return (data[focusOffset].toInt() and 0xFF) in 0..max
    }
}
