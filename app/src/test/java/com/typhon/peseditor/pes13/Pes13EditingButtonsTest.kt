package com.typhon.peseditor.pes13

import com.typhon.peseditor.save.Pes13Currency
import com.typhon.peseditor.save.Pes13SessionStore
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.Pes13State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * PES 2013 Club Value and Become a Legend player value actions behind the Apply, Undo and
 * Revert buttons, plus the +10 player value helper.
 */
class Pes13EditingButtonsTest {

    private val ml01 = "Pro Evolution Soccer 2013/save/ML01.bin"
    private val bl01 = "Pro Evolution Soccer 2013/save/BL01.bin"

    private fun reader(files: List<Pes13TreeFile>) = object : Pes13FolderReader {
        override val label: String = "KONAMI"
        override fun readAll(subPath: String): List<Pes13TreeFile> = files
    }

    private fun tempRoot(): File =
        kotlin.io.path.createTempDirectory("typhon-p13-buttons").toFile()

    private fun state(root: File): Pes13State = Pes13State(
        scope = CoroutineScope(Dispatchers.Unconfined),
        backupRoot = File(root, "backups"),
        currencyStorage = MemoryCurrencyStorage(),
        sessions = Pes13SessionStore(root, File(root, "backups")),
        ioDispatcher = Dispatchers.Unconfined
    )

    private fun awaitIdle(s: Pes13State) {
        val deadline = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertNull("busy was still ${s.busy}", s.busy)
    }

    private fun loaded(root: File): Pes13State {
        val files = listOf(
            Pes13TreeFile(ml01, Pes13Fixtures.masterLeague(clubValue = 24_880_000_000L)),
            Pes13TreeFile(bl01, Pes13Fixtures.becomeALegend())
        )
        val s = state(root)
        s.importFolder(reader(files))
        awaitIdle(s)
        assertNull(s.lastError)
        return s
    }

    @Test
    fun `club value apply saves the typed value and undo and revert restore it`() {
        val root = tempRoot()
        val s = loaded(root)
        s.selectCurrency(Pes13Currency.EUR)
        s.setActive(ml01)
        val original = s.layout!!.saves.getValue(ml01).clubValue!!
        val typed = 250_000_000L
        s.draftClub(typed.toString())
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertTrue(s.activeClubApplied)
        assertEquals(typed * Pes13Format.MONEY_SCALE, s.session!!.editsFor(ml01).clubValue)
        val read = Pes13Save.parse(
            Pes13Crypt.decrypt(s.session!!.workingFiles().getValue(ml01)),
            "ML01.bin"
        )
        assertEquals(typed * Pes13Format.MONEY_SCALE, read.clubValue)

        // Undo last restores the original club value and keeps the doctor's other fields.
        s.undoCareerLast(ml01)
        awaitIdle(s)
        assertNull(s.lastError)
        assertFalse(s.activeClubApplied)
        assertNull(s.session!!.editsFor(ml01).clubValue)
        assertTrue(
            s.session!!.workingFiles().getValue(ml01)
                .contentEquals(s.layout!!.originals.getValue(ml01))
        )

        // Apply again, then revert the career back to the imported value.
        s.draftClub(typed.toString())
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertTrue(s.activeClubApplied)
        s.revertCareer(ml01)
        awaitIdle(s)
        assertNull(s.lastError)
        assertFalse(s.activeClubApplied)
        assertNull(s.session!!.editsFor(ml01).clubValue)
        assertEquals(original, s.session!!.editsFor(ml01).clubValue ?: original)
    }

    @Test
    fun `club value accepts typed input before a currency is picked`() {
        val root = tempRoot()
        val s = loaded(root)
        // Unknown currency is the default: the user types the Euro value the game shows.
        assertFalse(s.currencyKnown)
        s.setActive(ml01)
        val typed = 312_500_000L
        s.draftClub(typed.toString())
        assertEquals(typed.toString(), s.clubDraft)
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertTrue(s.activeClubApplied)
        assertEquals(typed * Pes13Format.MONEY_SCALE, s.session!!.editsFor(ml01).clubValue)
        val read = Pes13Save.parse(
            Pes13Crypt.decrypt(s.session!!.workingFiles().getValue(ml01)),
            "ML01.bin"
        )
        assertEquals(typed * Pes13Format.MONEY_SCALE, read.clubValue)
    }

    @Test
    fun `player plus 10 caps at 99 and apply undo revert update the saved values`() {
        val root = tempRoot()
        val s = loaded(root)
        s.setActive(bl01)
        val start = s.layout!!.saves.getValue(bl01).abilityValue(0)!!
        s.addTenToAbility(0)
        assertEquals((start + 10).coerceAtMost(99).toString(), s.abilityDrafts[0])
        s.addTenToAbility(0)
        assertEquals(99.toString(), s.abilityDrafts[0])
        // A second press on a value already at 99 keeps the valid maximum.
        s.addTenToAbility(0)
        assertEquals("99", s.abilityDrafts[0])

        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertTrue(s.activeAbilitiesApplied)
        assertEquals(99, s.session!!.editsFor(bl01).abilities[0])
        val read = Pes13Save.parse(
            Pes13Crypt.decrypt(s.session!!.workingFiles().getValue(bl01)),
            "BL01.bin"
        )
        assertEquals(99, read.abilityValue(0))

        s.undoCareerLast(bl01)
        awaitIdle(s)
        assertNull(s.lastError)
        assertFalse(s.activeAbilitiesApplied)
        assertTrue(s.session!!.editsFor(bl01).abilities.isEmpty())
        assertTrue(
            s.session!!.workingFiles().getValue(bl01)
                .contentEquals(s.layout!!.originals.getValue(bl01))
        )

        // Draft one more time, apply, then revert the career.
        s.addTenToAbility(0)
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertNotNull(s.session!!.editsFor(bl01).abilities[0])
        s.revertCareer(bl01)
        awaitIdle(s)
        assertNull(s.lastError)
        assertFalse(s.activeAbilitiesApplied)
        assertTrue(s.session!!.editsFor(bl01).abilities.isEmpty())
    }
}
