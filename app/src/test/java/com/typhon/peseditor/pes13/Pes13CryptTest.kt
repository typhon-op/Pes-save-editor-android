package com.typhon.peseditor.pes13

import com.typhon.peseditor.core.Hashing
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The crypto, against the published vector of the PES 2013 save format.
 *
 * The vector is independent of this app: a 0x400-byte buffer filled with `(i * 7 + 3) and 0xFF`,
 * magic in the first four bytes, type 3 at 0x308. It was published with the format notes and is
 * reproduced here so a wrong LCG constant, a wrong XOR order or a wrong CRC order fails the build.
 */
class Pes13CryptTest {

    private fun vector(): ByteArray {
        val b = ByteArray(0x400)
        for (i in b.indices) b[i] = ((i * 7 + 3) and 0xFF).toByte()
        b[0] = 0x00
        b[1] = 0x00
        b[2] = 0x73
        b[3] = 0xF5.toByte()
        b[0x308] = 3
        return b
    }

    @Test
    fun `the published test vector encrypts to the documented hash`() {
        val sealed = Pes13Crypt.encrypt(vector())
        assertEquals(
            "6f727a0cc5da01efe9c7230615b9e60e41f06c67574811e38e30e62154b83190",
            Hashing.sha256(sealed)
        )
        assertEquals(
            "000073f54d856582c37dfd2cfdcdd53cd8c139c5e186b5da0c4da6529d45b819",
            Hashing.hex(sealed.copyOfRange(0, 32))
        )
        assertEquals(
            "e0d6a543a3fe521198318ce96f385ce3b7dc6ad62962e2cf08f03853316c8659",
            Hashing.hex(sealed.copyOfRange(0x300, 0x320))
        )
    }

    @Test
    fun `decrypting the sealed vector yields the documented CRC words`() {
        val plain = Pes13Crypt.decrypt(Pes13Crypt.encrypt(vector()))
        assertEquals(0xC9, plain[0x304].toInt() and 0xFF)
        assertEquals(0x5A, plain[0x305].toInt() and 0xFF)
        assertEquals(0x52, plain[0x306].toInt() and 0xFF)
        assertEquals(0x11, plain[0x307].toInt() and 0xFF)
        assertEquals("f00ec342f86cf79fdf1e2f5ee374343259c7cbfd60eb73979a19991192a6bc59", Hashing.sha256(plain))
    }

    @Test
    fun `a sealed save decrypts to the same body and re-seals identically`() {
        val plain = vector()
        val sealed = Pes13Crypt.encrypt(plain)
        val again = Pes13Crypt.decrypt(sealed)
        // Only the two CRC words are written into the header.
        for (i in plain.indices) {
            if (i in 0x304..0x307) continue
            assertEquals("byte $i", plain[i], again[i])
        }
        assertEquals(Hashing.sha256(sealed), Hashing.sha256(Pes13Crypt.encrypt(again)))
        assertTrue(Pes13Crypt.crcsValid(again))
    }

    @Test
    fun `a file without the magic is refused`() {
        val bad = vector()
        bad[2] = 0x00
        assertFalse(Pes13Crypt.hasMagic(bad))
        val error = runCatching { Pes13Crypt.decrypt(bad) }.exceptionOrNull()
        assertTrue(error is Pes13Exception)
        assertTrue(error!!.message!!.contains("00 00 73 F5"))
    }

    @Test
    fun `a file shorter than the header is refused`() {
        val error = runCatching { Pes13Crypt.decrypt(byteArrayOf(0, 0, 0x73, 0xF5.toByte())) }.exceptionOrNull()
        assertTrue(error is Pes13Exception)
    }

    @Test
    fun `a corrupted body fails the CRC check`() {
        val plain = vector()
        val sealed = Pes13Crypt.encrypt(plain)
        sealed[0x350] = (sealed[0x350].toInt() xor 0x01).toByte()
        val broken = Pes13Crypt.decrypt(sealed)
        assertFalse(Pes13Crypt.crcsValid(broken))
    }

    @Test
    fun `the internal body CRC32 is IEEE CRC32 over the body with its own bytes zeroed`() {
        val plain = vector()
        // Any old value in the checksum field must not affect the result.
        plain[0x310] = 0x11
        plain[0x311] = 0x22
        plain[0x312] = 0x33
        plain[0x313] = 0x44
        assertFalse(Pes13Crypt.bodyCrc32Valid(plain))
        assertEquals(0xE043D632L, Pes13Crypt.bodyCrc32(plain))
        Pes13Crypt.updateBodyCrc32(plain)
        // Little-endian at 0x310.
        assertEquals("32d643e0", Hashing.hex(plain.copyOfRange(0x310, 0x314)))
        assertTrue(Pes13Crypt.bodyCrc32Valid(plain))
        // One changed body byte invalidates it again.
        plain[0x350] = (plain[0x350].toInt() xor 0x01).toByte()
        assertFalse(Pes13Crypt.bodyCrc32Valid(plain))
    }

    @Test
    fun `encrypt does not touch the internal CRC32 field`() {
        val plain = vector()
        val before = Pes13Format.readU32(plain, Pes13Format.CHECKSUM_OFFSET)
        val sealed = Pes13Crypt.encrypt(plain)
        assertEquals(before, Pes13Format.readU32(Pes13Crypt.decrypt(sealed), Pes13Format.CHECKSUM_OFFSET))
    }

    @Test
    fun `decrypt preserves the file size`() {
        val plain = vector()
        val sealed = Pes13Crypt.encrypt(plain)
        assertArrayEquals(ByteArray(0) { 0 }, ByteArray(0))
        assertEquals(plain.size, sealed.size)
        assertEquals(plain.size, Pes13Crypt.decrypt(sealed).size)
    }

}
