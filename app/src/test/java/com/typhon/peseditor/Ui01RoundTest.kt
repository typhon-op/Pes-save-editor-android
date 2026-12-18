package com.typhon.peseditor

import com.typhon.peseditor.save.BalFocus
import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.Pes13Currency
import com.typhon.peseditor.save.Pes13SessionStore
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.pes13.Pes13Crypt
import com.typhon.peseditor.pes13.Pes13Fixtures
import com.typhon.peseditor.pes13.Pes13FolderReader
import com.typhon.peseditor.pes13.Pes13Save
import com.typhon.peseditor.pes13.Pes13TreeFile
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.Pes13State
import com.typhon.peseditor.ui.QuickFill
import com.typhon.peseditor.ui.ThemeStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** State-level checks for the ui01 round: focus buttons, quick budget buttons, PES 2013 buttons. */
class Ui01RoundTest {

    private class MemoryThemes : ThemeStorage {
        private val values = HashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    private fun resource(path: String): ByteArray =
        javaClass.getResourceAsStream(path)?.readBytes()
            ?: throw AssertionError("test resource $path is missing")

    private fun tempRoot(): File =
        kotlin.io.path.createTempDirectory("typhon-ui01").toFile()

    private fun await(what: String, timeoutMs: Long = 15000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("timed out waiting for: $what", condition())
    }

    private fun openNative(game: PesGame, archive: ByteArray, name: String): BudgetState {
        val root = tempRoot()
        val state = BudgetState(
            store = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            themeStorage = MemoryThemes(),
            currencyStorage = MemoryCurrencyStorage(),
            snapshots = SnapshotStore(root),
            sessions = SessionStore(root),
            exporter = null,
            availableBytes = { Long.MAX_VALUE }
        )
        state.switchGame(game)
        val file = File(root, name)
        file.writeBytes(archive)
        state.openFile(file)
        await("open $name") { state.isLoaded || state.lastError != null }
        await("idle $name") { state.busy == null }
        assertNull("open failed: ${state.lastError}", state.lastError)
        return state
    }

    // ------------------------------------------------------------------ item 1: focus points

    @Test
    fun `focus points max apply undo and revert work without saving`() {
        val state = openNative(PesGame.PES2018, resource("/bal/focus-0.zip"), "focus-0.zip")
        val cs = state.careers.first { !it.isMasterLeague }
        state.setActiveCareer(cs.id)

        assertEquals(0, state.balOriginal)
        assertEquals(21, state.focusMax)
        state.maxFocusDraft()
        assertEquals("21", state.balDraft)
        assertNull("Max must only change the draft", state.balApplied)

        state.applyFocusPoints()
        await("focus applied") { state.busy == null && cs.appliedFocus == 21 }
        assertNull(state.lastError)
        assertEquals(21, state.balApplied)
        assertTrue(state.canUndoFocus)
        assertTrue(state.focusRevertable)

        state.undoFocusPoints()
        await("focus undone") { state.busy == null && cs.appliedFocus == 0 }
        assertNull(state.lastError)
        assertEquals(0, state.balApplied)
        assertFalse("undo restores the imported value", state.focusRevertable)

        state.maxFocusDraft()
        state.applyFocusPoints()
        await("focus applied again") { state.busy == null && cs.appliedFocus == 21 }
        assertNull(state.lastError)
        state.revertFocusPoints()
        await("focus reverted") { state.busy == null && cs.appliedFocus == 0 }
        assertNull(state.lastError)
        assertEquals(0, state.balApplied)
        assertFalse(state.focusRevertable)
    }

    @Test
    fun `focus MAX is exactly 21 in PES 2017 and PES 2018 and apply still works`() {
        val cases = listOf(
            PesGame.PES2018 to "/bal/focus-0.zip",
            PesGame.PES2017 to "/pes17/bal-f1.zip"
        )
        for ((game, path) in cases) {
            val state = openNative(game, resource(path), path.substringAfterLast('/'))
            val cs = state.careers.first { !it.isMasterLeague }
            state.setActiveCareer(cs.id)
            assertEquals("${game.label} focus max", 21, state.focusMax)
            state.maxFocusDraft()
            assertEquals("MAX must set exactly 21", "21", state.balDraft)
            assertNull("MAX must only change the draft", state.balApplied)
            state.applyFocusPoints()
            await("${game.label} focus applied") { state.busy == null && cs.appliedFocus == 21 }
            assertNull(state.lastError)
            assertEquals(21, state.balApplied)
        }
    }

    @Test
    fun `saves with more than 21 allocated focus points load in both games and export unchanged`() {
        val cases = listOf(
            Triple(PesGame.PES2018, "/bal/focus-0.zip", BalFocus.PES2018),
            Triple(PesGame.PES2017, "/pes17/bal-f1.zip", BalFocus.PES2017)
        )
        for ((game, path, format) in cases) {
            val archive = resource(path)
            val backup = (SaveImporter.import(archive, path.substringAfterLast('/')) as ImportOutcome.Native).backup
            val pkg = backup.packages.first { it.saveType == NativeSaveType.BECOME_A_LEGEND }
            val payload = pkg.bytes.copyOf()
            // Six points in each of the seven areas: 42 allocated, above the 21 write limit.
            for (i in 0 until BalFocus.ALLOCATION_COUNT) {
                payload[format.allocationOffset + i] = 6
            }
            payload[format.focusOffset] = 0
            payload[format.totalOffset] = 42
            val rebuilt = backup.rebuild(mapOf(pkg.dataPath to payload))

            val root = tempRoot()
            val file = File(root, "allocated-42.zip")
            file.writeBytes(rebuilt)
            val state = BudgetState(
                store = null,
                scope = CoroutineScope(Dispatchers.Unconfined),
                themeStorage = MemoryThemes(),
                currencyStorage = MemoryCurrencyStorage(),
                snapshots = SnapshotStore(File(root, "native")),
                sessions = SessionStore(File(root, "native")),
                exporter = null,
                availableBytes = { Long.MAX_VALUE }
            )
            state.switchGame(game)
            state.openFile(file)
            await("${game.label} allocated 42 loaded") { state.isLoaded || state.lastError != null }
            assertNull(state.lastError)
            val cs = state.careers.first { !it.isMasterLeague }
            state.setActiveCareer(cs.id)
            assertTrue(state.focusReadable)
            assertEquals(0, state.balOriginal)
            assertEquals(42, state.balAllocated)

            // Import and export keep the allocated areas and every other byte unchanged.
            val again = (SaveImporter.import(rebuilt, "export.zip") as ImportOutcome.Native).backup
            val exported = again.packageFor(pkg.dataPath)!!.bytes
            assertEquals(42, BalFocus.forGame(game).read(exported)!!.allocated)
            assertArrayEquals(payload, exported)
        }
    }

    // ------------------------------------------------------------------ item 3: budget chips

    @Test
    fun `transfer and salary quick buttons add 1K and 1M to the draft only`() {
        val state = openNative(PesGame.PES2017, resource("/pes17/ml-s1.zip"), "ml-s1.zip")
        val cs = state.careers.first { it.isMasterLeague }
        val start = cs.originalValues!!
        state.setActiveCareer(cs.id)
        state.resetTransferDraft()
        val startShown = state.shown(start.transfer)
        assertEquals(startShown.toString(), state.transferDraft)

        state.quickFillTransfer(QuickFill.THOUSAND)
        assertEquals(
            QuickFill.apply(startShown, 1_000L, state.displayedMax, state.displayedStep).toString(),
            state.transferDraft
        )
        val after1k = state.transferDraft.toLong()
        assertTrue(after1k > startShown)
        assertNull("a chip must not apply the change", cs.appliedValues)

        state.quickFillTransfer(QuickFill.MILLION)
        val expected1m = QuickFill.apply(after1k, 1_000_000L, state.displayedMax, state.displayedStep).toString()
        assertEquals(expected1m, state.transferDraft)
        assertNull(cs.appliedValues)

        // Salary chip works on the new salary draft, leaving the transfer draft alone.
        state.salaryCurrentDraft = state.shown(start.salaryCap - 20_000_000L).toString()
        state.quickFillSalary(QuickFill.THOUSAND)
        val current = state.salaryCurrentDraft.toLong()
        assertEquals(
            QuickFill.apply(current, 1_000L, state.displayedMax, state.displayedStep).toString(),
            state.salaryNewDraft
        )
        assertEquals(expected1m, state.transferDraft)
        assertNull(cs.appliedValues)
    }

    // ------------------------------------------------------------------ items 4 & 5: PES 2013

    private fun reader(files: List<Pes13TreeFile>) = object : Pes13FolderReader {
        override val label: String = "KONAMI"
        override fun readAll(subPath: String): List<Pes13TreeFile> = files
    }

    private fun loadedPes13(): Pair<Pes13State, File> {
        val root = tempRoot()
        val files = listOf(
            Pes13TreeFile("Pro Evolution Soccer 2013/save/ML01.bin", Pes13Fixtures.masterLeague(clubValue = 24_880_000_000L)),
            Pes13TreeFile("Pro Evolution Soccer 2013/save/BL01.bin", Pes13Fixtures.becomeALegend())
        )
        val s = Pes13State(
            scope = CoroutineScope(Dispatchers.Unconfined),
            backupRoot = File(root, "backups"),
            currencyStorage = MemoryCurrencyStorage(),
            sessions = Pes13SessionStore(root, File(root, "backups")),
            ioDispatcher = Dispatchers.Unconfined
        )
        s.importFolder(reader(files))
        val deadline = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertNull(s.lastError)
        return s to root
    }

    @Test
    fun `PES 2013 GP and club value buttons add and MAX and the values save`() {
        val (s, _) = loadedPes13()
        val ml = "Pro Evolution Soccer 2013/save/ML01.bin"
        val bl = "Pro Evolution Soccer 2013/save/BL01.bin"
        s.selectCurrency(Pes13Currency.EUR)
        s.setActive(ml)

        s.addToGp(1_000L)
        assertEquals("1000", s.gpDraft)
        s.addToGp(1_000_000L)
        assertEquals("1001000", s.gpDraft)
        s.addToGp(10_000_000L)
        assertEquals("11001000", s.gpDraft)
        s.addToGp(null)
        assertEquals("999999999", s.gpDraft)
        s.saveChanges()
        val deadline = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertNull(s.lastError)
        assertEquals(999_999_999L, s.activeGp)

        // Club Value: +1K, +1M, +10M and MAX in Euro.
        s.setActive(ml)
        s.addToClub(1_000L)
        assertEquals("1000", s.clubDraft)
        s.addToClub(1_000_000L)
        assertEquals("1001000", s.clubDraft)
        s.addToClub(10_000_000L)
        assertEquals("11001000", s.clubDraft)
        s.addToClub(null)
        assertEquals((Pes13Save.MAX_CLUB_VALUE / Pes13Format_MONEY_SCALE).toString(), s.clubDraft)
        s.saveChanges()
        val deadline2 = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadline2) Thread.sleep(5)
        assertNull(s.lastError)
        assertEquals(Pes13Save.MAX_CLUB_VALUE, s.session!!.editsFor(ml).clubValue)
        assertEquals(
            Pes13Save.MAX_CLUB_VALUE,
            Pes13Save.parse(Pes13Crypt.decrypt(s.session!!.workingFiles().getValue(ml)), "ML01.bin").clubValue
        )

        // Club MAX follows the chosen currency (JPY shows x100, saved value stays the cap).
        s.selectCurrency(Pes13Currency.JPY)
        s.setActive(ml)
        s.addToClub(null)
        assertEquals((Pes13Save.MAX_CLUB_VALUE / Pes13Format_MONEY_SCALE * 100L).toString(), s.clubDraft)

        // BAL GP has the same quick buttons and MAX.
        s.setActive(bl)
        s.addToGp(null)
        assertEquals("999999999", s.gpDraft)
        s.saveChanges()
        val deadline3 = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadline3) Thread.sleep(5)
        assertNull(s.lastError)
        assertEquals(999_999_999L, s.activeGp)
    }

    @Test
    fun `PES 2013 club value +100M adds exactly 100 million per press without applying`() {
        val (s, _) = loadedPes13()
        val ml = "Pro Evolution Soccer 2013/save/ML01.bin"
        val original = 24_880_000_000L // Pes13Fixtures.masterLeague(clubValue = original)
        s.selectCurrency(Pes13Currency.GBP)
        s.setActive(ml)

        // One press adds exactly 100,000,000 to the draft only.
        s.addToClub(100_000_000L)
        assertEquals("100000000", s.clubDraft)
        assertFalse("a draft click must not change the save", s.session!!.isClubEdited(ml))

        // Repeated presses accumulate.
        s.addToClub(100_000_000L)
        assertEquals("200000000", s.clubDraft)
        s.addToClub(100_000_000L)
        assertEquals("300000000", s.clubDraft)

        // The existing +1K, +1M and +10M buttons still add on top.
        s.addToClub(1_000L)
        assertEquals("300001000", s.clubDraft)
        s.addToClub(1_000_000L)
        assertEquals("301001000", s.clubDraft)
        s.addToClub(10_000_000L)
        assertEquals("311001000", s.clubDraft)

        // MAX clamps to the verified cap, and another +100M never passes it or overflows.
        s.addToClub(null)
        assertEquals(s.maxClubDisplayed.toString(), s.clubDraft)
        s.addToClub(100_000_000L)
        assertEquals(s.maxClubDisplayed.toString(), s.clubDraft)

        // A draft near the cap and a very large draft both stop at the cap.
        s.draftClub((s.maxClubDisplayed - 50_000_000L).toString())
        s.addToClub(100_000_000L)
        assertEquals(s.maxClubDisplayed.toString(), s.clubDraft)
        s.draftClub("999999999999999999")
        s.addToClub(100_000_000L)
        assertEquals(s.maxClubDisplayed.toString(), s.clubDraft)

        // The actual club value changes only after Apply.
        assertFalse(s.session!!.isClubEdited(ml))
        s.saveChanges()
        val deadline = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertNull(s.lastError)
        // The stored word is 100 stored units per displayed game value.
        assertEquals(Pes13Save.MAX_CLUB_VALUE, s.session!!.editsFor(ml).clubValue)
        assertEquals(
            Pes13Save.MAX_CLUB_VALUE,
            Pes13Save.parse(Pes13Crypt.decrypt(s.session!!.workingFiles().getValue(ml)), "ML01.bin").clubValue
        )

        // Undo restores the imported value after an applied +100M edit.
        s.revertCareer(ml)
        val deadlineRevert = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadlineRevert) Thread.sleep(5)
        assertNull(s.lastError)
        assertFalse(s.session!!.isClubEdited(ml))
        s.setActive(ml)
        s.addToClub(100_000_000L)
        s.saveChanges()
        val deadlineApply = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadlineApply) Thread.sleep(5)
        assertNull(s.lastError)
        assertEquals(10_000_000_000L, s.session!!.editsFor(ml).clubValue)
        s.undoCareerLast(ml)
        val deadlineUndo = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadlineUndo) Thread.sleep(5)
        assertNull(s.lastError)
        assertFalse("undo restores the imported club value", s.session!!.isClubEdited(ml))
        assertEquals(
            original,
            Pes13Save.parse(Pes13Crypt.decrypt(s.session!!.workingFiles().getValue(ml)), "ML01.bin").clubValue
        )
    }

    @Test
    fun `PES 2013 BAL player MAX sets 99 and saves`() {
        val (s, _) = loadedPes13()
        val bl = "Pro Evolution Soccer 2013/save/BL01.bin"
        s.setActive(bl)
        assertTrue(s.layout!!.saves.getValue(bl).abilityValue(0)!! < 99)
        s.maxAbility(0)
        assertEquals("99", s.abilityDrafts[0])
        s.saveChanges()
        val deadline = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertNull(s.lastError)
        assertEquals(99, s.session!!.editsFor(bl).abilities[0])
        assertEquals(99, Pes13Save.parse(Pes13Crypt.decrypt(s.session!!.workingFiles().getValue(bl)), "BL01.bin").abilityValue(0))
    }
}

private const val Pes13Format_MONEY_SCALE = 100L
