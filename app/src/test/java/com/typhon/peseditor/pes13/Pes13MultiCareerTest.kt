package com.typhon.peseditor.pes13

import com.typhon.peseditor.save.CareerCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PES 2013 multi-career selection: every career file of the folder has its own identity, edits,
 * undo and revert, and unselected files stay byte-identical in the export.
 */
class Pes13MultiCareerTest {

    private val ml01 = "Pro Evolution Soccer 2013/save/ML01.bin"
    private val ml02 = "Pro Evolution Soccer 2013/save/ML02.bin"
    private val bl01 = "Pro Evolution Soccer 2013/save/BL01.bin"
    private val bl02 = "Pro Evolution Soccer 2013/save/BL02.bin"

    private fun folder(): List<Pes13TreeFile> = listOf(
        Pes13TreeFile(ml01, Pes13Fixtures.masterLeague(club = "NORTH LONDON", clubValue = 20_000_000_000L)),
        Pes13TreeFile(ml02, Pes13Fixtures.masterLeague(club = "NORTH LONDON", clubValue = 25_000_000_000L)),
        Pes13TreeFile(bl01, Pes13Fixtures.becomeALegend()),
        Pes13TreeFile(bl02, Pes13Fixtures.becomeALegend()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/EDIT.bin", Pes13Fixtures.editData()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/OPTION.bin", Pes13Fixtures.option()),
        Pes13TreeFile("Pro Evolution Soccer 2013/settings.dat", byteArrayOf(0x01, 0x02, 0x03, 0x04))
    )

    private fun layout(): Pes13Layout = Pes13Detect.detect(folder(), "KONAMI")

    @Test
    fun `every career file gets its own stable slot identity`() {
        val refs = CareerCatalog.forPes13(layout())
        assertEquals(4, refs.size)
        val ids = refs.map { it.stableId }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue("PES2013:MASTER_LEAGUE:ML01.bin" in ids)
        assertTrue("PES2013:MASTER_LEAGUE:ML02.bin" in ids)
        assertTrue("PES2013:BECOME_A_LEGEND:BL01.bin" in ids)
        assertTrue("PES2013:BECOME_A_LEGEND:BL02.bin" in ids)
        assertEquals(2, refs.count { it.isMasterLeague })
        assertEquals(2, refs.count { !it.isMasterLeague })
        // Two ML saves share the same club name, so only the slot ID may identify them.
        val ml = refs.filter { it.isMasterLeague }
        assertEquals(ml[0].displayName, ml[1].displayName)
        assertEquals(ml[0].club, ml[1].club)
    }

    @Test
    fun `editing one career leaves every other career byte-identical in the export`() {
        val layout = layout()
        val session = Pes13Session(layout)
        val ml01Save = layout.saves.getValue(ml01)
        val bl01Save = layout.saves.getValue(bl01)

        assertTrue(session.setClubValue(ml01, ml01Save.clubValue!! + 100_000_000L) == null)
        val newAbility = if (bl01Save.abilityValue(0) == 90) 80 else 90
        assertTrue(session.setAbility(bl01, 0, newAbility) == null)

        val working = session.workingFiles()
        assertEquals(layout.originals.keys, working.keys)
        assertFalse("edited ML01 must change", working.getValue(ml01).contentEquals(layout.originals.getValue(ml01)))
        assertFalse("edited BL01 must change", working.getValue(bl01).contentEquals(layout.originals.getValue(bl01)))
        assertTrue("ML02 must stay byte-identical", working.getValue(ml02).contentEquals(layout.originals.getValue(ml02)))
        assertTrue("BL02 must stay byte-identical", working.getValue(bl02).contentEquals(layout.originals.getValue(bl02)))
        assertTrue(
            "EDIT.bin must stay byte-identical",
            working.getValue("Pro Evolution Soccer 2013/save/EDIT.bin")
                .contentEquals(layout.originals.getValue("Pro Evolution Soccer 2013/save/EDIT.bin"))
        )

        // The folder verification covers structure, re-read values and CRC checks for each edit.
        val export = session.verifyExport(working)
        assertTrue(export.issues.joinToString("; "), export.ok)
        assertEquals(2, export.changedFiles)

        // Re-import the exported folder: every edited value reads back, unedited files match.
        val again = Pes13Detect.detect(working.map { (path, bytes) -> Pes13TreeFile(path, bytes) }, "KONAMI")
        assertTrue(session.verifyReimport(again).joinToString("; "), session.verifyReimport(again).isEmpty())
        assertEquals(
            ml01Save.clubValue!! + 100_000_000L,
            again.saves.getValue(ml01).clubValue
        )
        assertEquals(newAbility, again.saves.getValue(bl01).abilityValue(0))
        assertEquals(
            layout.saves.getValue(bl02).abilityValue(0),
            again.saves.getValue(bl02).abilityValue(0)
        )
    }

    @Test
    fun `per-career undo and revert keep the other careers`() {
        val layout = layout()
        val session = Pes13Session(layout)
        val bl01Save = layout.saves.getValue(bl01)
        val bl02Save = layout.saves.getValue(bl02)
        val ml01Save = layout.saves.getValue(ml01)

        val first = if (bl01Save.abilityValue(0) == 90) 80 else 90
        val second = if (bl02Save.abilityValue(0) == 90) 70 else 90
        assertTrue(session.setAbility(bl01, 0, first) == null)
        assertTrue(session.setAbility(bl02, 0, second) == null)
        assertTrue(session.setClubValue(ml01, ml01Save.clubValue!! + 1_000_000L) == null)

        // Undo the last change of BL01 only.
        assertEquals(true, session.undoLastFor(bl01) != null)
        assertTrue(session.editsFor(bl01).isEmpty)
        assertFalse(session.editsFor(bl02).isEmpty)
        assertFalse(session.editsFor(ml01).isEmpty)
        assertEquals(bl01Save.abilityValue(0), session.editsFor(bl01).abilities[0] ?: bl01Save.abilityValue(0))

        // Revert ML01 only.
        session.revert(ml01)
        assertTrue(session.editsFor(ml01).isEmpty)
        assertFalse(session.editsFor(bl02).isEmpty)
        assertEquals(1, session.changedValueCount)

        // Revert all.
        session.revertAll()
        assertFalse(session.hasChanges)
        assertTrue(session.editsFor(bl02).isEmpty)
        assertTrue(session.workingFiles().getValue(bl02).contentEquals(layout.originals.getValue(bl02)))
    }
}
