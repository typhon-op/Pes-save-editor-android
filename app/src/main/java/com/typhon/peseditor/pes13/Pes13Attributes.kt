package com.typhon.peseditor.pes13

/**
 * One editable ability value of the PES 2013 player block.
 *
 * [byteOffset] is relative to the start of the 44-byte (`0x2C`) ability record. The value is
 * `raw and 0x7F` and the range is 1..99. Bit 7 is a position flag, not part of the value: it is
 * kept unchanged on every write, because clearing it changes the player's positions.
 */
data class Pes13Ability(
    val index: Int,
    val name: String,
    val byteOffset: Int
)

/**
 * The 26-byte value area of a PES 2013 player block.
 *
 * Proven by shape, on the supplied Android-port saves: the same 26 bytes appear in `EDIT.bin`
 * player records at `+0x7A` (stride `0xE4`) and in the Master League and Become a Legend saves
 * at `0x3402`, where the two flag bytes (`+0x05`, `+0x17`) and the gap byte (`+0x10`) land on
 * the same relative positions. Every value reads 1..99 after masking bit 7.
 */
object Pes13Attributes {

    /** Bytes that are not values: two position-flag bytes and one zero gap. */
    val NON_VALUE_BYTES = intArrayOf(0x05, 0x10, 0x17)

    /** Length of the value area, in bytes. */
    const val BLOCK_BYTES = 26

    /** Length of the enclosing player record, in bytes. */
    const val RECORD_BYTES = 0x2C

    const val MIN_VALUE = 1
    const val MAX_VALUE = 99

    val all: List<Pes13Ability> = listOf(
        Pes13Ability(0, "Attack", 0x00),
        Pes13Ability(1, "Defence", 0x01),
        Pes13Ability(2, "Body balance", 0x02),
        Pes13Ability(3, "Stamina", 0x03),
        Pes13Ability(4, "Top speed", 0x04),
        Pes13Ability(5, "Responsiveness", 0x06),
        Pes13Ability(6, "Explosive power", 0x07),
        Pes13Ability(7, "Dribble accuracy", 0x08),
        Pes13Ability(8, "Dribble speed", 0x09),
        Pes13Ability(9, "Short pass accuracy", 0x0A),
        Pes13Ability(10, "Short pass speed", 0x0B),
        Pes13Ability(11, "Long pass accuracy", 0x0C),
        Pes13Ability(12, "Long pass speed", 0x0D),
        Pes13Ability(13, "Shot accuracy", 0x0E),
        Pes13Ability(14, "Shot power", 0x0F),
        Pes13Ability(15, "Place kicking", 0x11),
        Pes13Ability(16, "Swerve", 0x12),
        Pes13Ability(17, "Header", 0x13),
        Pes13Ability(18, "Jump", 0x14),
        Pes13Ability(19, "Teamwork", 0x15),
        Pes13Ability(20, "Ball control", 0x16),
        Pes13Ability(21, "Tenacity", 0x18),
        Pes13Ability(22, "Goalkeeping", 0x19)
    )

    fun isValueByte(offsetInBlock: Int): Boolean = offsetInBlock !in NON_VALUE_BYTES

    /** True when all value bytes of [block] read 1..99 after masking bit 7. */
    fun blockLooksLikeAbilities(block: ByteArray): Boolean {
        if (block.size < BLOCK_BYTES) return false
        for (i in 0 until BLOCK_BYTES) {
            if (!isValueByte(i)) continue
            val value = block[i].toInt() and 0x7F
            if (value < MIN_VALUE || value > MAX_VALUE) return false
        }
        return true
    }

    /** Reads the value of [ability] from a 26-byte block. */
    fun read(block: ByteArray, ability: Pes13Ability): Int = block[ability.byteOffset].toInt() and 0x7F

    /** Writes [value] into a 26-byte block, keeping bit 7 exactly as it was. */
    fun write(block: ByteArray, ability: Pes13Ability, value: Int) {
        val at = ability.byteOffset
        val flag = block[at].toInt() and 0x80
        val clamped = value.coerceIn(MIN_VALUE, MAX_VALUE)
        block[at] = (flag or clamped).toByte()
    }
}
