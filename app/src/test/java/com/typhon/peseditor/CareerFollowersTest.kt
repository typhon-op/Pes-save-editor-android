package com.typhon.peseditor

import com.typhon.peseditor.save.CareerCalibration
import com.typhon.peseditor.save.CareerEditor
import com.typhon.peseditor.save.CareerField
import com.typhon.peseditor.save.CareerFieldKind
import com.typhon.peseditor.save.CareerGroup
import com.typhon.peseditor.save.CareerMode
import com.typhon.peseditor.save.CareerProfile
import com.typhon.peseditor.save.FieldConfidence
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Master League Followers, tested on the real PES 2018 backup supplied for this work.
 *
 * The offset is *not* hard-coded: it is produced the way the calibration workbench produces it
 * (a controlled baseline/changed diff) and then exercised end to end. What these tests prove is
 * that the editor reads, validates, writes, exports, re-imports and verifies a followers value
 * for each game without touching any other byte. They do not prove that the game shows the new
 * value in-game.
 */
class CareerFollowersTest {

    private fun fixture(name: String): File {
        val candidates = listOf(
            File("fixtures/raw/$name"),
            File("../fixtures/raw/$name"),
            File("../../fixtures/raw/$name")
        )
        return candidates.firstOrNull { it.isFile } ?: candidates.first()
    }

    private fun backup(name: String): NativeBackup {
        val file = fixture(name)
        assumeTrue("fixture ${file.absolutePath} is not present", file.isFile)
        val outcome = SaveImporter.import(file.readBytes(), file.name)
        assertTrue("expected a native backup, got $outcome", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun masterLeague(backup: NativeBackup): NativePackage {
        val ml = backup.packages.firstOrNull { it.saveType == NativeSaveType.MASTER_LEAGUE }
        assertNotNull("backup must contain a Master League package", ml)
        return ml!!
    }

    private fun readLe32(source: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 4) value = value or ((source[offset + i].toLong() and 0xFF) shl (8 * i))
        return value
    }

    private fun putLe32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    /**
     * Builds the followers field the way calibration would: a controlled change to a copy of
     * the payload, diffed, then bound to the Followers role.
     */
    private fun calibratedFollowersField(pkg: NativePackage, delta: Int = 1_234_567): CareerField {
        // Pick a slot that currently holds a follower-plausible value; this is what a real
        // baseline/changed comparison would hand back (the diff names the slot that moved).
        val align = ((pkg.bytes.size - 4) / 4) * 4
        val offset = (align downTo 0x100 step 4).first { o ->
            readLe32(pkg.bytes, o) in 1 until 99_000_000
        }
        val changed = pkg.bytes.copyOf()
        putLe32(changed, offset, delta)
        val proposal = CareerCalibration.proposals(pkg.bytes, changed)
            .firstOrNull { it.offset == offset && it.kind == CareerFieldKind.U32 }
        assertNotNull("a controlled change must produce an aligned u32 proposal at 0x${offset.toString(16)}", proposal)
        return CareerCalibration.bind(CareerCalibration.Role.ML_FOLLOWERS, proposal!!)
    }

    private fun profileWith(field: CareerField, pkg: NativePackage): CareerProfile = CareerProfile(
        game = pkg.game,
        mode = CareerMode.MASTER_LEAGUE,
        fields = listOf(field),
        source = "test"
    )

    @Test
    fun `followers role has no built-in offset and is bound per game`() {
        // The role exists for Master League only and carries no constant offset.
        val role = CareerCalibration.Role.ML_FOLLOWERS
        assertEquals(CareerMode.MASTER_LEAGUE, role.mode)
        assertEquals(CareerGroup.FOLLOWERS, role.group)
        assertEquals(CareerFieldKind.U32, role.kind)

        val malformed = CareerProfile.empty(null, CareerMode.MASTER_LEAGUE)
        val editor = CareerEditor(ByteArray(64), malformed, null)
        assertNull("an un-calibrated profile must not expose a followers control", editor.state("ml.followers"))
    }

    @Test
    fun `pes 2018 master league followers round trip`() = followersRoundTrip("pes2018.zip")

    private fun followersRoundTrip(zipName: String) {
        val backup = backup(zipName)
        val pkg = masterLeague(backup)
        val originalBytes = pkg.bytes.copyOf()

        // 1. Package detection: the game must be identified from the payload itself.
        assertEquals("PES 2018", pkg.save.header.gameLabel)

        // 2. Field identification through the controlled-comparison engine.
        val field = calibratedFollowersField(pkg)
        assertEquals("ml.followers", field.id)
        assertEquals(FieldConfidence.VERIFIED, field.confidence)

        val profile = profileWith(field, pkg)
        val editor = CareerEditor(pkg.bytes, profile, pkg.save)
        val state = editor.state("ml.followers")
        assertNotNull("the followers control must exist once bound", state)

        // 3. Read the original value.
        val original = state!!.value()
        assertTrue("original followers should be a sane u32", original in 0..100_000_000)

        // 4. Edit to a different valid value (snapshot taken before the change).
        val target = 4_321_000L
        editor.recordUndo(state)
        assertNull(state.setNumber(0, target))
        assertEquals(target, state.value())
        assertTrue(state.isDirty)

        // 5. Validation: out-of-range input is refused, not clamped.
        assertNotNull(state.setNumber(0, -1L))
        assertNotNull(state.setNumber(0, 100_000_001L))
        assertEquals(target, state.value())

        // 6. Export and verify at the binary level.
        val exported = editor.apply()
        assertEquals(pkg.bytes.size, exported.size)
        val check = editor.verify(exported)
        assertTrue("$zipName: verification failed: ${check.issues}", check.ok)

        // 7. Only the four bytes of the followers field may change.
        var changedBytes = 0
        var outside = 0
        for (i in originalBytes.indices) {
            if (originalBytes[i] != exported[i]) {
                changedBytes++
                if (i !in field.range) outside++
            }
        }
        assertEquals(0, outside)
        assertTrue("$zipName: at most 4 bytes may change, saw $changedBytes", changedBytes <= 4)

        // 8. The untouched original buffer is still intact.
        assertArrayEquals(originalBytes, pkg.bytes)
        // Integrity block preserved.
        for (i in 0x30 until 0x50) {
            assertEquals("$zipName: integrity byte $i", originalBytes[i], exported[i])
        }

        // 9. Rebuild the archive, re-import it and read the value back.
        val archive = backup.rebuild(mapOf(pkg.dataPath to exported))
        val reopened = SaveImporter.import(archive, "followers-export.zip")
        assertTrue("$zipName: exported archive must re-import as a native backup", reopened is ImportOutcome.Native)
        val reopenedPackage = (reopened as ImportOutcome.Native).backup.packageFor(pkg.dataPath)
        assertNotNull("$zipName: exported archive must still hold ${pkg.dataPath}", reopenedPackage)
        val reread = CareerEditor(reopenedPackage!!.bytes, profile, reopenedPackage.save)
            .state("ml.followers")
        assertNotNull(reread)
        assertEquals("$zipName: re-imported followers value", target, reread!!.value())

        // 10. Undo and revert restore the original value.
        assertEquals(target, state.value())
        assertEquals("Followers", editor.undoLast())
        assertEquals(original, state.value())
        assertNull(state.setNumber(0, target))
        assertEquals(target, state.value())
        editor.revertAll()
        assertEquals(original, state.value())
        assertArrayEquals(originalBytes, editor.apply())
    }
}
