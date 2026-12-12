package com.typhon.peseditor

import com.typhon.peseditor.crypto.PesCrypt
import com.typhon.peseditor.crypto.PesHeader
import com.typhon.peseditor.crypto.PesSave
import com.typhon.peseditor.pes.F
import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.save.EditSession
import com.typhon.peseditor.save.PesDatabase
import com.typhon.peseditor.save.SaveComparator
import com.typhon.peseditor.save.SaveDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * End-to-end session test: import an encrypted EDIT payload, edit records,
 * rebuild the container, verify the round trip, reopen the export and compare.
 * Mirrors the exact path the Android UI uses (EditSession imported by SaveStore).
 */
class SessionRoundTripTest {

    private fun data(profile: GameProfile, players: Int = 6000, teams: Int = 3): ByteArray {
        val size = maxOf(
            profile.playerStart + players * profile.recordStride,
            profile.teamIdsStart + teams * 480,
            profile.rosterStart + teams * 164
        ) + 64
        val out = ByteArray(size)
        out[profile.playerCountOffset] = (players and 0xFF).toByte()
        out[profile.playerCountOffset + 1] = ((players shr 8) and 0xFF).toByte()
        out[profile.teamCountOffset] = (teams and 0xFF).toByte()
        out[profile.teamCountOffset + 1] = ((teams shr 8) and 0xFF).toByte()
        for (i in 0 until players) {
            val base = profile.playerStart + i * profile.recordStride
            val id = (i + 1).toLong()
            for (b in 0 until 4) out[base + b] = ((id shr (8 * b)) and 0xFF).toByte()
            val name = "ORIGINAL ${i + 1}".toByteArray()
            System.arraycopy(name, 0, out, base + 52, minOf(name.size, 40))
        }
        for (t in 0 until teams) {
            val base = profile.teamIdsStart + t * 480
            val id = 9000L + t
            for (b in 0 until 4) out[base + b] = ((id shr (8 * b)) and 0xFF).toByte()
            val name = "SQUAD ${t + 1}".toByteArray()
            System.arraycopy(name, 0, out, base + 152, minOf(name.size, 40))
        }
        val roster = profile.rosterStart
        for (b in 0 until 4) out[roster + b] = ((9000L shr (8 * b)) and 0xFF).toByte()
        for (p in 0 until 32) {
            val id = (p + 1).toLong()
            for (b in 0 until 4) out[roster + 4 + p * 4 + b] = ((id shr (8 * b)) and 0xFF).toByte()
        }
        return out
    }

    private fun encrypt(profile: GameProfile, payload: ByteArray): ByteArray {
        val header = ByteArray(profile.headerSize)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(64, payload.size)
        bb.putInt(76, 1)
        "EDIT".toByteArray().copyInto(header, 144)
        if (profile.headerSize >= 208) "PES 2018".toByteArray().copyInto(header, 176)
        return PesCrypt.encrypt(
            PesSave(
                encryptionHeader = ByteArray(320) { (it * 11 + 5).toByte() },
                header = PesHeader.parse(header),
                description = "Session round trip".toByteArray(),
                logo = ByteArray(0),
                data = payload,
                serial = "01".toByteArray()
            ),
            profile.key
        )
    }

    @Test
    fun `export edit reopen survives both games`() {
        for (profile in GameProfile.entries) {
            val original = encrypt(profile, data(profile))
            val before = original.copyOf()

            val session = EditSession(SaveDetector.load(original, "EDIT00000000"))
            assertEquals(profile, session.profile)
            assertTrue("original buffer must not be mutated", original.contentEquals(before))

            val player = session.database.players[500]
            val neighbourSpeedBefore = session.database.players[501].get(F.SPEED)
            player.set(F.SPEED, 94)
            player.set(F.FINISHING, 87)
            player.set(F.REG_POS, 12)
            player.name = "VERIFIED EDIT"
            player.shirtName = "VERIFIED"
            assertEquals(1, session.database.changesCount())

            val exported = session.buildExport()
            val verification = session.verify(exported)
            assertTrue("$profile verification issues: ${verification.issues}", verification.ok)

            // Reopen the export exactly like a fresh import.
            val reopened = PesDatabase(
                profile,
                SaveDetector.load(exported, "EDIT00000000").decoded.container.data
            )
            val again = reopened.findPlayer(player.get(F.ID).toLong())
            assertNotNull("$profile edited player lost on reopen", again)
            assertEquals(94, again!!.get(F.SPEED))
            assertEquals(87, again.get(F.FINISHING))
            assertEquals(12, again.get(F.REG_POS))
            assertEquals("VERIFIED EDIT", again.name)
            assertEquals("VERIFIED", again.shirtName)
            assertEquals(neighbourSpeedBefore, reopened.players[501].get(F.SPEED))

            // The working data must now differ from the untouched original bytes.
            assertFalse(original.contentEquals(exported))
            val report = SaveComparator.compare(original, exported, session.database)
            assertFalse(report.identical)
            assertTrue(report.diffBytes > 0)
            assertTrue(report.regions.isNotEmpty())
            assertTrue(
                "field changes missing from comparison",
                report.fieldChanges.any { it.contains("VERIFIED EDIT") }
            )
        }
    }

    @Test
    fun `untouched session exports byte identical`() {
        val profile = GameProfile.PES2018
        val original = encrypt(profile, data(profile))
        val session = EditSession(SaveDetector.load(original, "EDIT00000000"))
        assertEquals(0, session.database.changesCount())
        val exported = session.buildExport()
        assertTrue("no-op export changed bytes", exported.contentEquals(original))
        assertTrue(session.verify(exported).ok)
    }

    @Test
    fun `reverted edits restore the original record`() {
        val profile = GameProfile.PES2018
        val original = encrypt(profile, data(profile))
        val session = EditSession(SaveDetector.load(original, "EDIT00000000"))
        val player = session.database.players[7]
        player.set(F.AGE, 41)
        player.set(F.SPEED, 12)
        player.name = "TEMP"
        assertTrue(player.isDirty())
        player.revertAll()
        assertFalse(player.isDirty())
        assertEquals(0, session.database.changesCount())
        assertEquals("ORIGINAL 8", player.name)
        val exported = session.buildExport()
        assertTrue(exported.contentEquals(original))
    }
}
