package com.typhon.peseditor

import com.typhon.peseditor.crypto.PesCrypt
import com.typhon.peseditor.crypto.PesKeys
import com.typhon.peseditor.crypto.PesSave
import com.typhon.peseditor.pes.F
import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.save.PesDatabase
import com.typhon.peseditor.save.SaveDetector
import com.typhon.peseditor.stfs.StfsPackage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class SavePipelineTest {

    private fun header(size: Int, headerSize: Int): ByteArray {
        val h = ByteArray(headerSize)
        val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(64, size)      // dataSize
        bb.putInt(68, 0)         // logoSize
        bb.putInt(72, 0)         // descSize
        bb.putInt(76, 1)         // serialLength in UTF-16 chars
        val type = "EDIT".toByteArray()
        System.arraycopy(type, 0, h, 144, type.size)
        if (headerSize >= 208) {
            val version = "PES 2018".toByteArray()
            System.arraycopy(version, 0, h, 176, version.size)
        }
        return h
    }

    private fun syntheticSave(profile: GameProfile, data: ByteArray): ByteArray {
        val headerBytes = header(data.size, profile.headerSize)
        val save = PesSave(
            encryptionHeader = ByteArray(320) { (it * 7 + 3).toByte() },
            header = com.typhon.peseditor.crypto.PesHeader.parse(headerBytes),
            description = "Typhon test save".toByteArray(),
            logo = ByteArray(0),
            data = data,
            serial = "01".toByteArray()
        )
        return PesCrypt.encrypt(save, profile.key)
    }

    private fun syntheticData(profile: GameProfile, players: Int = 21000, teams: Int = 4): ByteArray {
        val size = maxOf(
            profile.teamIdsStart + teams * 480,
            profile.rosterStart + teams * 164
        ) + 64
        val data = ByteArray(size)
        // player count
        data[profile.playerCountOffset] = (players and 0xFF).toByte()
        data[profile.playerCountOffset + 1] = ((players shr 8) and 0xFF).toByte()
        data[profile.teamCountOffset] = (teams and 0xFF).toByte()
        data[profile.teamCountOffset + 1] = ((teams shr 8) and 0xFF).toByte()
        // give every player a plausible id and name
        for (i in 0 until players) {
            val base = profile.playerStart + i * profile.recordStride
            val id = (i + 100).toLong()
            for (b in 0 until 4) data[base + b] = ((id shr (8 * b)) and 0xFF).toByte()
            val name = "PLAYER ${i + 1}".toByteArray()
            System.arraycopy(name, 0, data, base + 52, minOf(name.size, 40))
        }
        // team ids / names
        for (t in 0 until teams) {
            val base = profile.teamIdsStart + t * 480
            val id = 1000L + t
            for (b in 0 until 4) data[base + b] = ((id shr (8 * b)) and 0xFF).toByte()
            val name = "CLUB ${t + 1}".toByteArray()
            System.arraycopy(name, 0, data, base + 152, minOf(name.size, 40))
        }
        // rosters: first team owns players 0..31
        val rosterBase = profile.rosterStart
        for (b in 0 until 4) data[rosterBase + b] = ((1000L shr (8 * b)) and 0xFF).toByte()
        for (p in 0 until 32) {
            val id = 100L + p
            for (b in 0 until 4) data[rosterBase + 4 + p * 4 + b] = ((id shr (8 * b)) and 0xFF).toByte()
            data[rosterBase + 132 + p] = (p + 1).toByte()
        }
        return data
    }

    @Test
    fun `encryption round trip is byte exact`() {
        for (profile in GameProfile.entries) {
            val data = syntheticData(profile, players = 21000, teams = 2)
            val encrypted = syntheticSave(profile, data)
            val decrypted = PesCrypt.decrypt(encrypted, profile.key, profile.headerSize)
            assertTrue("$profile payload", decrypted.data.contentEquals(data))
            assertEquals("EDIT", decrypted.header.fileType)
            assertEquals(data.size, decrypted.header.dataSize)
            assertEquals(0, decrypted.header.logoSize)
            assertEquals(1, decrypted.header.serialLength)
            // Re-encrypting must reproduce the exact original bytes.
            val again = PesCrypt.encrypt(decrypted, profile.key)
            assertTrue("$profile re-encryption", again.contentEquals(encrypted))
        }
    }

    @Test
    fun `wrong key does not decrypt into a valid database`() {
        val data = syntheticData(GameProfile.PES2018, 21000, 2)
        val encrypted = syntheticSave(GameProfile.PES2018, data)
        val result = runCatching {
            PesCrypt.decrypt(encrypted, PesKeys.PES17, GameProfile.PES2018.headerSize)
        }
        if (result.isSuccess) {
            val candidates = SaveDetector.decrypt(encrypted)
            assertTrue("wrong key produced a confident match", candidates.isEmpty() || candidates.first().confidence < 55)
        }
    }

    @Test
    fun `detection identifies the correct game profile`() {
        for (profile in GameProfile.entries) {
            val data = syntheticData(profile, 21000, 3)
            val encrypted = syntheticSave(profile, data)
            val candidates = SaveDetector.decrypt(encrypted)
            assertTrue("$profile not detected", candidates.isNotEmpty())
            assertEquals(profile, candidates.first().profile)
            assertTrue("$profile confidence ${candidates.first().confidence}", candidates.first().confidence >= 80)
        }
    }

    @Test
    fun `database parses all players and applies edits`() {
        val profile = GameProfile.PES2018
        val data = syntheticData(profile, 21000, 4)
        val db = PesDatabase(profile, data)
        assertEquals(21000, db.players.size)
        assertEquals(4, db.teams.size)
        assertEquals("PLAYER 1", db.players[0].name)
        assertEquals("CLUB 1", db.players[0].club?.name)

        val player = db.players[123]
        player.set(F.SPEED, 99)
        player.set(F.FINISHING, 88)
        player.name = "TYPHON STRIKER"
        assertEquals(1, db.applyChanges())

        val reopened = PesDatabase(profile, data)
        assertEquals(99, reopened.players[123].get(F.SPEED))
        assertEquals(88, reopened.players[123].get(F.FINISHING))
        assertEquals("TYPHON STRIKER", reopened.players[123].name)
        // Neighbouring records must not be touched.
        assertEquals(db.players[122].get(F.SPEED), reopened.players[122].get(F.SPEED))
        assertEquals(db.players[124].get(F.SPEED), reopened.players[124].get(F.SPEED))
    }

    @Test
    fun `field bounds are clamped`() {
        val profile = GameProfile.PES2018
        val db = PesDatabase(profile, syntheticData(profile, 21000, 1))
        val p = db.players[0]
        p.set(F.SPEED, 500)
        assertEquals(127, p.get(F.SPEED))
        p.set(F.AGE, -5)
        assertEquals(0, p.get(F.AGE))
        p.set(F.REG_POS, 99)
        assertEquals(12, p.get(F.REG_POS))
    }

    // ---------------------------------------------------------------- STFS

    /** Builds a minimal but structurally valid CON package around one file. */
    private fun syntheticPackage(payload: ByteArray): ByteArray {
        val blockSize = 0x1000
        val blocks = 400
        val total = 0xC000 + blocks * blockSize
        val pkg = ByteArray(total)
        "CON ".toByteArray().copyInto(pkg, 0)

        fun putBe32(off: Int, v: Int) {
            pkg[off] = (v ushr 24).toByte()
            pkg[off + 1] = (v ushr 16).toByte()
            pkg[off + 2] = (v ushr 8).toByte()
            pkg[off + 3] = v.toByte()
        }

        putBe32(0x340, 0xB000)            // header size -> data base 0xC000
        putBe32(0x344, 0xD0000)           // content type: saved game
        putBe32(0x360, 0x4A3007E7)        // title id (PES 2018 EU placeholder)
        putBe32(0x368, 0x00000001)        // save game id
        pkg[0x364] = 2                    // platform: Xbox 360
        pkg[0x37A] = 1                    // block separation
        pkg[0x37C] = 0
        pkg[0x37D] = 1                    // file table block count (BE16)
        pkg[0x37E] = 0
        pkg[0x37F] = 0
        pkg[0x380] = 3                    // file table block number (BE24)

        // File entry at dataBase + 3 * blockSize
        val entry = 0xC000 + 3 * blockSize
        val name = "EDIT00000000".toByteArray()
        name.copyInto(pkg, entry)
        pkg[entry + 0x28] = (0x40 or name.size).toByte()   // consecutive + name length
        val allocated = (payload.size + blockSize - 1) / blockSize
        pkg[entry + 0x29] = (allocated and 0xFF).toByte()
        pkg[entry + 0x2A] = ((allocated shr 8) and 0xFF).toByte()
        pkg[entry + 0x2B] = ((allocated shr 16) and 0xFF).toByte()
        pkg[entry + 0x2F] = 0x00                          // start block 0
        pkg[entry + 0x32] = 0xFF.toByte()                 // path indicator: root
        pkg[entry + 0x33] = 0xFF.toByte()
        putBe32(entry + 0x34, payload.size)

        payload.copyInto(pkg, 0xC000)
        val stfs = StfsPackage.parse(pkg)
        stfs.rehash()
        return pkg
    }

    @Test
    fun `stfs package lists and extracts files`() {
        val payload = ByteArray(5000) { (it % 251).toByte() }
        val pkg = syntheticPackage(payload)
        val stfs = StfsPackage.parse(pkg)
        assertEquals("CON ", stfs.magic)
        assertEquals(0x4A3007E7L, stfs.titleId)
        val file = stfs.findFile { it.name.startsWith("EDIT") }
        assertNotNull(file)
        assertEquals("EDIT00000000", file!!.name)
        assertEquals(payload.size, file.size)
        assertTrue(stfs.readFile(file).contentEquals(payload))
    }

    @Test
    fun `stfs write keeps size and refreshes the hash chain`() {
        val payload = ByteArray(5000) { (it % 97).toByte() }
        val pkg = syntheticPackage(payload)
        val stfs = StfsPackage.parse(pkg)
        val file = stfs.findFile { it.name.startsWith("EDIT") }!!
        val edited = payload.copyOf()
        for (i in 0 until 64) edited[i] = (i * 3).toByte()
        stfs.writeFile(file, edited)

        val reparsed = StfsPackage.parse(pkg)
        val verify = reparsed.verifyHashes()
        assertTrue("hash blocks bad: ${verify.blocksBad}", verify.isValid)
        assertTrue(reparsed.readFile(reparsed.findFile { it.name.startsWith("EDIT") }!!).contentEquals(edited))
    }

    @Test
    fun `stfs rejects a size changing write`() {
        val payload = ByteArray(5000)
        val pkg = syntheticPackage(payload)
        val stfs = StfsPackage.parse(pkg)
        val file = stfs.findFile { it.name.startsWith("EDIT") }!!
        val failed = runCatching { stfs.writeFile(file, ByteArray(6000)) }.isFailure
        assertTrue("size change must be rejected", failed)
    }

    @Test
    fun `header hash is refreshed`() {
        val payload = ByteArray(4096)
        val pkg = syntheticPackage(payload)
        val base = StfsPackage.parse(pkg).dataBase
        val expected = MessageDigest.getInstance("SHA-1").digest(pkg.copyOfRange(0x344, base))
        assertTrue(pkg.copyOfRange(0x32C, 0x340).contentEquals(expected))
        assertFalse(pkg[0x32C].toInt() == 0 && pkg[0x32D].toInt() == 0)
    }
}
