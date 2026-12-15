package com.typhon.peseditor.pes13

import java.util.zip.CRC32

/** A PES 2013 file or folder that cannot be used, with the reason written for the user. */
class Pes13Exception(message: String) : Exception(message)

/**
 * The encryption of a PES 2013 save file (PC layout, which the Android port uses unchanged).
 *
 * Two passes:
 *  - header: bytes `0x004..0x305`, seeded with the u16 at `0x306` (stored in clear),
 *  - body:   bytes `0x308..EOF`, seeded with `u16(0x306) xor u16(0x304)`.
 *
 * The keystream is a 32-bit LCG (`x * 0x41C64E6D + 0x3039`) whose low 16 bits seed it; each
 * byte is XORed before the state advances. Integrity is CRC-16/CCITT (poly `0x1021`, init 0,
 * no reflection, final XOR `0xFFFF`): the body CRC goes to `0x304`, then the header CRC covers
 * the header including that body CRC and goes to `0x306`.
 *
 * The decrypted body also carries its own checksum: a standard CRC-32 (IEEE/zlib) at `0x310`,
 * stored little-endian, over the body `0x308..EOF` with the four bytes `0x310..0x313` read as
 * zero. [bodyCrc32] computes it and [updateBodyCrc32] writes it; [encrypt] never changes it, so
 * validation cannot be bypassed by re-encrypting a stale body.
 *
 * Measured on the four saves of the supplied KONAMI folder: `encrypt(decrypt(x))` returns the
 * exact input bytes for ML01.bin, BL01.bin, EDIT.bin and OPTION.bin.
 */
object Pes13Crypt {

    /** First four bytes of every PES 2013 save. Never encrypted. */
    val MAGIC = byteArrayOf(0x00, 0x00, 0x73, 0xF5.toByte())

    const val HEADER_START = 0x004
    const val HEADER_END = 0x306
    const val BODY_START = 0x308
    const val BODY_CRC = 0x304
    const val HEADER_CRC = 0x306

    /** Internal body CRC-32 (u32 LE) inside the decrypted body. */
    const val BODY_CRC32 = 0x310
    const val BODY_CRC32_END = 0x314

    /** Smallest file that can carry the header and one body byte. */
    const val MIN_SIZE = 0x308

    fun hasMagic(source: ByteArray): Boolean =
        source.size >= 4 &&
            source[0] == MAGIC[0] && source[1] == MAGIC[1] &&
            source[2] == MAGIC[2] && source[3] == MAGIC[3]

    fun u16(buffer: ByteArray, offset: Int): Int =
        (buffer[offset].toInt() and 0xFF) or ((buffer[offset + 1].toInt() and 0xFF) shl 8)

    fun putU16(buffer: ByteArray, offset: Int, value: Int) {
        buffer[offset] = (value and 0xFF).toByte()
        buffer[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    fun crc16(buffer: ByteArray, start: Int, end: Int): Int {
        var crc = 0
        for (i in start until end) {
            crc = crc xor ((buffer[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF
                else (crc shl 1) and 0xFFFF
            }
        }
        return crc xor 0xFFFF
    }

    private fun stream(buffer: ByteArray, start: Int, end: Int, seed: Int) {
        var x = seed and 0xFFFF
        for (i in start until end) {
            val shift = (x ushr 16) and 15
            buffer[i] = (buffer[i].toInt() xor ((x ushr shift) and 0xFF)).toByte()
            x = (((x.toLong() and 0xFFFFFFFFL) * 0x41C64E6DL + 0x3039L) and 0xFFFFFFFFL).toInt()
        }
    }

    /** Returns the plaintext of [source]; throws [Pes13Exception] when the file cannot be one. */
    fun decrypt(source: ByteArray): ByteArray {
        if (source.size < MIN_SIZE) {
            throw Pes13Exception("The file has only ${source.size} bytes, less than the 0x308-byte save header.")
        }
        if (!hasMagic(source)) {
            throw Pes13Exception("The file does not start with the PES 2013 magic 00 00 73 F5.")
        }
        val out = source.copyOf()
        val headerSeed = u16(out, HEADER_CRC)
        stream(out, HEADER_START, HEADER_END, headerSeed)
        stream(out, BODY_START, out.size, headerSeed xor u16(out, BODY_CRC))
        return out
    }

    /**
     * Seals a plaintext save: body CRC, header CRC, then both cipher passes.
     * The result has exactly the size of [plain], so no byte moves.
     */
    fun encrypt(plain: ByteArray): ByteArray {
        if (plain.size < MIN_SIZE) throw Pes13Exception("A save must be at least 0x308 bytes long.")
        if (!hasMagic(plain)) throw Pes13Exception("The save does not start with the PES 2013 magic.")
        val out = plain.copyOf()
        val bodyCrc = crc16(out, BODY_START, out.size)
        putU16(out, BODY_CRC, bodyCrc)
        val headerCrc = crc16(out, 0, HEADER_END)
        putU16(out, HEADER_CRC, headerCrc)
        stream(out, BODY_START, out.size, headerCrc xor bodyCrc)
        stream(out, HEADER_START, HEADER_END, headerCrc)
        return out
    }

    /** True when the stored CRCs of a decrypted buffer match the bytes they cover. */
    fun crcsValid(plain: ByteArray): Boolean =
        plain.size > MIN_SIZE &&
            crc16(plain, 0, HEADER_END) == u16(plain, HEADER_CRC) &&
            crc16(plain, BODY_START, plain.size) == u16(plain, BODY_CRC)

    /**
     * Standard CRC-32 (IEEE 802.3, the zlib value) of the decrypted body `0x308..EOF`, with the
     * checksum field `0x310..0x313` read as zero. Returned as an unsigned 32-bit value.
     */
    fun bodyCrc32(plain: ByteArray): Long {
        if (plain.size < BODY_CRC32_END) {
            throw Pes13Exception("The file has only ${plain.size} bytes, less than the 0x314 bytes the body CRC-32 needs.")
        }
        val crc = CRC32()
        crc.update(plain, BODY_START, BODY_CRC32 - BODY_START)
        crc.update(ByteArray(4), 0, 4)
        crc.update(plain, BODY_CRC32_END, plain.size - BODY_CRC32_END)
        return crc.value
    }

    private fun u32(buffer: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 4) value = value or ((buffer[offset + i].toLong() and 0xFF) shl (8 * i))
        return value
    }

    /** True when the stored internal CRC-32 at `0x310` matches the decrypted body. */
    fun bodyCrc32Valid(plain: ByteArray): Boolean =
        plain.size >= BODY_CRC32_END && bodyCrc32(plain) == u32(plain, BODY_CRC32)

    /** Writes the internal CRC-32 at `0x310` as u32 LE. Call after every body change. */
    fun updateBodyCrc32(plain: ByteArray) {
        val value = bodyCrc32(plain)
        for (i in 0 until 4) plain[BODY_CRC32 + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }
}
