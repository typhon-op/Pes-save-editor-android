package com.typhon.peseditor

import com.typhon.peseditor.save.CareerCalibration
import com.typhon.peseditor.save.CareerEditor
import com.typhon.peseditor.save.CareerMetadata
import com.typhon.peseditor.save.CareerProfile
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Career-layer tests against the two real backups supplied for this work.
 *
 * They skip when `fixtures/raw/pes2018.zip` is absent (it is private user data and never
 * committed). When present they exercise the real 11-12 MB payloads: the
 * package description, a controlled calibration on the real bytes, and a full
 * edit -> rebuild -> verify cycle that must leave every neighbour untouched.
 */
class CareerFixtureTest {

    private fun fixture(name: String): File {
        val candidates = listOf(
            File("fixtures/raw/$name"),
            File("../fixtures/raw/$name"),
            File("../../fixtures/raw/$name")
        )
        return candidates.firstOrNull { it.isFile } ?: candidates.first()
    }

    private fun backup(name: String): List<NativePackage> {
        val file = fixture(name)
        assumeTrue("fixture ${file.absolutePath} is not present", file.isFile)
        val outcome = SaveImporter.import(file.readBytes(), file.name)
        assertTrue("expected a native backup, got $outcome", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup.packages
    }

    private fun putLe32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    @Test
    fun `master league package description matches the real career`() {
        for (name in listOf("pes2018.zip")) {
            val packages = backup(name)
            val ml = packages.firstOrNull { it.saveType == NativeSaveType.MASTER_LEAGUE }
            assertNotNull("$name must contain a Master League package", ml)
            val meta = CareerMetadata.parse(ml!!.infBytes)
            assertNotNull("$name: data.inf must be readable", meta)
            assertEquals("Master League", meta!!.title)
            // The two backups are different careers: PES 2017 runs at ARSENAL FC, PES 2018 at
            // LONDON FC. Both must name a club, a league and a season date.
            assertNotNull("$name: the career club should be named", meta.club)
            assertEquals("English League", meta.league)
            assertNotNull("$name: the season date should be readable", meta.seasonDate)
            assertNull("Master League has no career player", meta.playerName)
        }
    }

    @Test
    fun `calibration and career export work on a real payload`() {
        for (name in listOf("pes2018.zip")) {
            val packages = backup(name)
            val ml = packages.first { it.saveType == NativeSaveType.MASTER_LEAGUE }
            val baseline = ml.bytes
            // A controlled change on the real bytes: one aligned four-byte word near the tail.
            val offset = (baseline.size - 0x400) and 0x3.inv()
            val changed = baseline.copyOf()
            putLe32(changed, offset, 1_234_567)

            val proposals = CareerCalibration.proposals(baseline, changed)
            val proposal = proposals.firstOrNull { it.offset == offset }
            assertNotNull("$name: the changed word should be proposed at 0x${offset.toString(16)}", proposal)
            assertEquals(CareerCalibration.Role.ML_TRANSFER_FUNDS.kind, proposal!!.kind)

            val profile = CareerCalibration.withField(
                CareerProfile.empty(ml.game, com.typhon.peseditor.save.CareerMode.MASTER_LEAGUE),
                CareerCalibration.bind(CareerCalibration.Role.ML_TRANSFER_FUNDS, proposal)
            )
            val editor = CareerEditor(baseline, profile, ml.save)
            assertNull(editor.state("ml.transferFunds")!!.setNumber(0, 88_000_000))
            val exported = editor.apply()
            assertEquals(baseline.size, exported.size)

            val check = editor.verify(exported)
            assertTrue("$name: verification failed: ${check.issues}", check.ok)
            assertEquals(1, check.changedFields)

            // Only the four bytes of the field moved.
            var changedBytes = 0
            for (i in baseline.indices) if (baseline[i] != exported[i]) changedBytes++
            assertTrue("$name: expected at most 4 changed bytes, saw $changedBytes", changedBytes <= 4)

            // The opaque integrity block is untouched.
            for (i in 0x30 until 0x50) {
                assertEquals("$name: integrity block byte $i", baseline[i], exported[i])
            }
        }
    }
}
