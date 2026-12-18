package com.typhon.peseditor

import com.typhon.peseditor.export.ExportArchiveBuilder
import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.CareerState
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.ThemeStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Independent Transfer Budget and Salary Budget editing for PES 2017 and PES 2018 Master League.
 *
 * PES 2017 cases use the real supplied Master League archive (`pes17/ml-s1.zip`). PES 2018 has
 * no supplied public Master League archive, so its archive is derived from the supplied real
 * PES 2018 package (`bal/focus-0.zip`) by changing only the save-type word and the two budget
 * words to the values measured on real PES 2018 Master League saves. Every edit still goes
 * through the real importer, BudgetState, session store and export/rebuild path.
 */
class MasterLeagueIndependentBudgetTest {

    private class MemoryThemes : ThemeStorage {
        private val values = HashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    private val roots = ArrayList<File>()

    @After
    fun cleanup() {
        roots.forEach { root -> runCatching { root.deleteRecursively() } }
    }

    // ------------------------------------------------------------------ fixtures

    private fun resource(path: String): ByteArray =
        javaClass.getResourceAsStream(path)?.readBytes()
            ?: throw AssertionError("test resource $path is missing")

    private fun entriesOf(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val data = if (entry.isDirectory) ByteArray(0) else zip.readBytes()
                out.add(entry.name to data)
                zip.closeEntry()
            }
        }
        return out
    }

    private fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun duplicate(
        entries: List<Pair<String, ByteArray>>,
        fromPrefix: String,
        toPrefix: String
    ): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        out.addAll(entries)
        val baseFrom = fromPrefix.trimEnd('/')
        val baseTo = toPrefix.trimEnd('/')
        for ((name, data) in entries) {
            when {
                name.startsWith(fromPrefix) ->
                    out.add(toPrefix + name.removePrefix(fromPrefix) to data.copyOf())
                name == "$baseFrom.title" -> out.add("$baseTo.title" to data.copyOf())
            }
        }
        return out
    }

    private fun putLe32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun titleBytes(text: String): ByteArray {
        val encoded = text.toByteArray(Charsets.UTF_16BE)
        return ByteArray(256).also { System.arraycopy(encoded, 0, it, 0, minOf(encoded.size, it.size)) }
    }

    /** The genuine supplied PES 2017 Master League archive. */
    private fun pes2017Archive(): ByteArray = resource("/pes17/ml-s1.zip")

    /** PES 2017 archive with two independent Master League slots. */
    private fun pes2017MultiArchive(): ByteArray {
        var entries = entriesOf(resource("/pes17/ml-s1.zip"))
        entries = duplicate(entries, "saves/ML00000000/", "saves/ML00000001/")
        return buildZip(entries)
    }

    /** One PES 2017 save with the measured Arsenal cap and transfer words. */
    private fun pes2017PatchedArchive(capWord: Long, transferWord: Long): ByteArray =
        buildZip(entriesOf(resource("/pes17/ml-s1.zip")).map { (name, data) ->
            if (name == "saves/ML00000000/data.bin") {
                val payload = data.copyOf()
                MlBudget.put32(payload, MlBudget.TRANSFER_OFFSET_2017, transferWord)
                MlBudget.put32(payload, MlBudget.SALARY_OFFSET_2017, capWord)
                name to payload
            } else name to data
        })

    /** Two PES 2017 Arsenal slots with the cap words from ML00000000 and ML00000001. */
    private fun pes2017ArsenalMainArchive(): ByteArray {
        var entries = entriesOf(resource("/pes17/ml-s1.zip")).map { (name, data) ->
            if (name == "saves/ML00000000/data.bin") {
                val payload = data.copyOf()
                MlBudget.put32(payload, MlBudget.TRANSFER_OFFSET_2017, 1_893_585L)
                MlBudget.put32(payload, MlBudget.SALARY_OFFSET_2017, 2_418_060L)
                name to payload
            } else name to data
        }
        entries = duplicate(entries, "saves/ML00000000/", "saves/ML00000001/")
        return buildZip(entries.map { (name, data) ->
            if (name == "saves/ML00000001/data.bin") {
                val payload = data.copyOf()
                MlBudget.put32(payload, MlBudget.TRANSFER_OFFSET_2017, 1_901_620L)
                MlBudget.put32(payload, MlBudget.SALARY_OFFSET_2017, 2_440_756L)
                name to payload
            } else name to data
        })
    }

    /**
     * Derived PES 2018 Master League archive. Header, teams, staff, ZIP layout and metadata are
     * the supplied PES 2018 package; the save type and the two verified money words are set to
     * the values measured on the private real PES 2018 Master League saves.
     */
    private fun pes2018Archive(): ByteArray {
        val dataPath = "content/00000001/BL00000000/data.bin"
        val titlePath = "content/00000001/BL00000000.title"
        return buildZip(entriesOf(resource("/bal/focus-0.zip")).map { (name, data) ->
            when (name) {
                dataPath -> {
                    val payload = data.copyOf()
                    putLe32(payload, NativeFormat.TYPE_OFFSET, NativeSaveType.MASTER_LEAGUE.code)
                    MlBudget.put32(payload, MlBudget.TRANSFER_OFFSET, 676_002L)
                    MlBudget.put32(payload, MlBudget.SALARY_OFFSET, 1_458_838L)
                    name to payload
                }
                titlePath -> name to titleBytes("Master League 01")
                else -> name to data
            }
        })
    }

    /** PES 2018 archive with two independent Master League slots. */
    private fun pes2018MultiArchive(): ByteArray {
        var entries = entriesOf(pes2018Archive())
        entries = duplicate(entries, "content/00000001/BL00000000/", "content/00000001/BL00000001/")
        return buildZip(entries)
    }

    private fun archiveFor(game: PesGame): ByteArray =
        if (game == PesGame.PES2017) pes2017Archive() else pes2018Archive()

    // ------------------------------------------------------------------ state helpers

    private fun tempRoot(): File =
        kotlin.io.path.createTempDirectory("typhon-ml-independent").toFile().also { roots.add(it) }

    private fun await(what: String, timeoutMs: Long = 15000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("timed out waiting for: $what", condition())
    }

    private fun openState(
        game: PesGame,
        archive: ByteArray,
        root: File = tempRoot(),
        sync: FakeFileSync? = null
    ): BudgetState {
        val state = BudgetState(
            store = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            themeStorage = MemoryThemes(),
            currencyStorage = MemoryCurrencyStorage(),
            snapshots = SnapshotStore(root),
            sessions = if (sync == null) SessionStore(root) else SessionStore(root, sync),
            exporter = null,
            availableBytes = { Long.MAX_VALUE }
        )
        state.switchGame(game)
        val file = File(root, "source.zip")
        file.writeBytes(archive)
        state.openFile(file)
        await("open") { state.isLoaded || state.lastError != null }
        await("open idle") { state.busy == null }
        assertNull("open failed: ${state.lastError}", state.lastError)
        assertTrue(state.isLoaded)
        return state
    }

    private fun save(state: BudgetState) {
        state.saveChanges()
        await("save idle") {
            state.busy == null &&
                (state.lastError != null || state.modified || state.banner?.contains("Changes applied") == true)
        }
    }

    private fun ml(state: BudgetState): CareerState = state.careers.first { it.isMasterLeague }

    private fun base(cs: CareerState): MlBudget.Values = cs.appliedValues ?: cs.originalValues!!

    private fun enterSalary(state: BudgetState, cs: CareerState, wages: Long, delta: Long) {
        val values = base(cs)
        val currentUnits = values.salaryCap - wages
        val wantedUnits = currentUnits + delta
        state.setActiveCareer(cs.id)
        state.salaryCurrentDraft = state.shown(currentUnits).toString()
        state.salaryNewDraft = state.shown(wantedUnits).toString()
    }

    private fun changedOffsets(a: ByteArray, b: ByteArray): List<Int> {
        assertEquals(a.size, b.size)
        return a.indices.filter { a[it] != b[it] }
    }

    private fun expectedBudgetRanges(cs: CareerState): List<IntRange> {
        val format = MlBudget.forGame(cs.game)
        return buildList {
            add(format.transferOffset until format.transferOffset + 4)
            format.salaryOffset?.let { add(it until it + 4) }
        }
    }

    private fun verifyExport(state: BudgetState, cs: CareerState) {
        val expected = cs.appliedValues!!
        state.clearError()
        state.exportToDownloads()
        await("export built") {
            state.busy == null && (state.pendingExport != null || state.lastError != null)
        }
        assertNull("export failed: ${state.lastError}", state.lastError)
        val pending = state.pendingExport
        assertNotNull("export did not produce a pending ZIP", pending)
        assertNull(
            "ZIP verification failed",
            ExportArchiveBuilder.verify(pending!!.file.bytes, pending.expected)
        )
        val outcome = SaveImporter.import(pending.file.bytes, "export.zip")
        assertTrue("export must re-import as native", outcome is ImportOutcome.Native)
        val again = (outcome as ImportOutcome.Native).backup
        val pkg = again.packageFor(cs.pkg.dataPath)
        assertNotNull("the export lost ${cs.pkg.dataPath}", pkg)
        assertEquals(cs.game, pkg!!.save.header.pesGame)
        assertEquals(NativeSaveType.MASTER_LEAGUE, pkg.saveType)
        assertEquals(
            "exported budget values",
            expected,
            MlBudget.forGame(cs.game).read(pkg.bytes)
        )
        val outside = changedOffsets(cs.pkg.bytes, pkg.bytes)
            .filter { offset -> expectedBudgetRanges(cs).none { offset in it } }
        assertTrue("bytes outside the budget fields changed: $outside", outside.isEmpty())
    }

    // The state does not expose its root; tests that need the snapshot store check it directly.
    private fun rootOf(): File =
        roots.lastOrNull() ?: throw AssertionError("no test root")

    // ------------------------------------------------------------------ per-game tests

    private fun transferOnly(game: PesGame) {
        val archive = archiveFor(game)
        val state = openState(game, archive)
        val cs = ml(state)
        val start = cs.originalValues!!
        val payload = cs.pkg.bytes.copyOf()
        val newUnits = start.transfer + 5_000_000L
        val newShown = state.shown(newUnits)
        state.setActiveCareer(cs.id)
        state.transferDraft = newShown.toString()

        assertEquals("original must not change", start, state.original)
        assertNull(state.applied)
        assertEquals(newUnits, state.draftTransfer())

        save(state)
        assertNull("$game transfer-only save failed: ${state.lastError}", state.lastError)
        assertTrue(cs.applied)
        assertEquals(MlBudget.Values(newUnits, start.salaryCap), cs.appliedValues)
        assertEquals(newShown.toString(), cs.transferDraft)
        assertEquals(state.shown(newUnits).toString(), cs.transferDraft)
        assertTrue(cs.salaryCurrentDraft.isBlank())
        assertTrue(cs.salaryNewDraft.isBlank())

        val after = MlBudget.forGame(game).read(cs.working!!)!!
        assertEquals(newUnits, after.transfer)
        assertEquals("salary cap moved with a transfer-only edit", start.salaryCap, after.salaryCap)
        val changed = changedOffsets(payload, cs.working!!)
        val format = MlBudget.forGame(game)
        assertTrue("changed $changed", changed.all { it in format.transferOffset until format.transferOffset + 4 })

        // A repeated Save Changes must not apply a second change.
        val appliedBits = cs.working!!.copyOf()
        state.clearError()
        save(state)
        assertTrue(state.lastError!!.contains("Enter a different value"))
        assertTrue("a repeated save changed the payload", appliedBits.contentEquals(cs.working!!))

        verifyExport(state, cs)
        assertTrue("the imported payload changed", payload.contentEquals(cs.pkg.bytes))
        val loaded = SessionStore(rootOf()).load() as SessionStore.Load.Ok
        val record = loaded.session.careers.first { it.slotId == cs.id }
        assertTrue(record.applied)
        assertEquals(newUnits, record.transfer)
        assertEquals(start.salaryCap, record.salaryCap)
    }

    private fun salaryOnly(game: PesGame) {
        val archive = archiveFor(game)
        val state = openState(game, archive)
        val cs = ml(state)
        val start = cs.originalValues!!
        val payload = cs.pkg.bytes.copyOf()
        val wages = 20_000_000L
        val delta = 5_000_000L
        val expectedCap = start.salaryCap + delta

        assertEquals(state.shown(start.transfer).toString(), cs.transferDraft)
        enterSalary(state, cs, wages, delta)
        assertEquals(state.shown(expectedCap), state.draftCap())
        assertEquals(state.shown(start.transfer).toString(), cs.transferDraft)

        save(state)
        assertNull("$game salary-only save failed: ${state.lastError}", state.lastError)
        assertTrue(cs.applied)
        assertEquals(MlBudget.Values(start.transfer, expectedCap), cs.appliedValues)
        assertEquals("transfer budget moved with a salary-only edit", start.transfer, cs.appliedValues!!.transfer)
        assertTrue(cs.salaryCurrentDraft.isBlank())
        assertTrue(cs.salaryNewDraft.isBlank())
        assertEquals(state.shown(start.transfer).toString(), cs.transferDraft)
        assertEquals(Currency.EUR, state.currency)

        val after = MlBudget.forGame(game).read(cs.working!!)!!
        assertEquals(start.transfer, after.transfer)
        assertEquals(expectedCap, after.salaryCap)
        assertEquals(wages, MlBudget.forGame(game).wages(after.salaryCap, start.salaryCap - wages + delta))
        val format = MlBudget.forGame(game)
        val changed = changedOffsets(payload, cs.working!!)
        assertTrue("changed $changed", changed.all { it in format.salaryOffset!! until format.salaryOffset!! + 4 })

        verifyExport(state, cs)
        assertTrue("the imported payload changed", payload.contentEquals(cs.pkg.bytes))
    }

    private fun bothBudgets(game: PesGame) {
        val archive = archiveFor(game)
        val state = openState(game, archive)
        val cs = ml(state)
        val start = cs.originalValues!!
        val payload = cs.pkg.bytes.copyOf()
        val newUnits = start.transfer + 7_000_000L
        val wages = 15_000_000L
        val delta = 4_000_000L
        val expectedCap = start.salaryCap + delta
        val format = MlBudget.forGame(game)

        state.setActiveCareer(cs.id)
        state.transferDraft = state.shown(newUnits).toString()
        enterSalary(state, cs, wages, delta)
        assertEquals(start, state.original)
        assertEquals(newUnits, state.draftTransfer())
        assertEquals(state.shown(expectedCap), state.draftCap())
        assertNull(state.applied)

        save(state)
        assertNull("$game combined save failed: ${state.lastError}", state.lastError)
        assertEquals(MlBudget.Values(newUnits, expectedCap), cs.appliedValues)
        val changed = changedOffsets(payload, cs.working!!)
        assertTrue(
            "changed $changed",
            changed.all {
                it in format.transferOffset until format.transferOffset + 4 ||
                    it in format.salaryOffset!! until format.salaryOffset!! + 4
            }
        )
        // Both changed fields actually differ from the imported payload.
        assertTrue(changed.any { it in format.transferOffset until format.transferOffset + 4 })
        assertTrue(changed.any { it in format.salaryOffset!! until format.salaryOffset!! + 4 })
        assertEquals(start, state.original)

        verifyExport(state, cs)
        assertTrue("the imported payload changed", payload.contentEquals(cs.pkg.bytes))
    }

    @Test
    fun `pes 2017 transfer budget saves independently`() = transferOnly(PesGame.PES2017)

    @Test
    fun `pes 2018 transfer budget saves independently`() = transferOnly(PesGame.PES2018)

    @Test
    fun `pes 2017 salary budget saves independently`() = salaryOnly(PesGame.PES2017)

    @Test
    fun `pes 2018 salary budget saves independently`() = salaryOnly(PesGame.PES2018)

    @Test
    fun `manual salary input is enabled for PES 2017 and PES 2018`() {
        val pes2017 = openState(PesGame.PES2017, pes2017Archive())
        val pes2018 = openState(PesGame.PES2018, pes2018Archive())
        assertTrue("PES 2017 formula is confirmed by the Arsenal saves", pes2017.salaryManualInput)
        assertTrue("PES 2018 formula is confirmed by three real saves", pes2018.salaryManualInput)
        assertTrue(pes2017.salarySupported)
        assertTrue(pes2018.salarySupported)
    }

    @Test
    fun `pes 2017 Arsenal main saves calculate and apply the salary cap delta`() {
        val state = openState(PesGame.PES2017, pes2017ArsenalMainArchive())
        assertTrue(state.salaryManualInput)
        val expected = mapOf(
            "ML00000000" to Triple(241_806_000L, 189_358_500L, 175_569_500L),
            "ML00000001" to Triple(244_075_600L, 190_162_000L, 177_839_100L)
        )
        for ((slot, values) in expected) {
            val cs = state.careers.first { it.isMasterLeague && it.slot == slot }
            val (cap, transfer, currentShown) = values
            assertEquals(cap, cs.originalValues!!.salaryCap)
            assertEquals(transfer, cs.originalValues!!.transfer)
            assertEquals(cap - 66_236_500L, currentShown)
            val delta = 5_000_000L
            state.setActiveCareer(cs.id)
            state.salaryCurrentDraft = state.shown(currentShown).toString()
            state.salaryNewDraft = state.shown(currentShown + delta).toString()
            assertEquals(state.shown(cap + delta), state.draftCap())
            val before = cs.pkg.bytes.copyOf()
            save(state)
            assertNull("$slot salary save failed: ${state.lastError}", state.lastError)
            assertEquals(MlBudget.Values(transfer, cap + delta), cs.appliedValues)
            val changed = changedOffsets(before, cs.working!!)
            assertTrue("$slot changed $changed", changed.isNotEmpty())
            assertTrue(
                "$slot changed bytes outside the salary cap: $changed",
                changed.all { it in MlBudget.SALARY_OFFSET_2017 until MlBudget.SALARY_OFFSET_2017 + 4 }
            )
            assertEquals(cap + delta, MlBudget.PES2017.read(cs.working!!)!!.salaryCap)
        }
    }

    @Test
    fun `pes 2017 Arsenal salary current budget can be corrected before apply`() {
        val state = openState(PesGame.PES2017, pes2017PatchedArchive(2_418_060L, 1_893_585L))
        val cs = ml(state)
        val cap = 241_806_000L
        val annualSalary = 66_236_500L
        val currentShown = cap - annualSalary
        val delta = 5_000_000L
        state.setActiveCareer(cs.id)

        // A wrong current value changes the implied wage bill and the planned cap.
        state.salaryCurrentDraft = state.shown(currentShown + 1_000_000L).toString()
        state.salaryNewDraft = state.shown(currentShown + delta).toString()
        assertEquals(state.shown(annualSalary - 1_000_000L), state.wageBill())
        assertEquals(state.shown(cap + delta - 1_000_000L), state.draftCap())

        // Correct it to the calculated Arsenal value, then confirm the delta.
        state.salaryCurrentDraft = state.shown(currentShown).toString()
        assertEquals(state.shown(annualSalary), state.wageBill())
        assertEquals(state.shown(cap + delta), state.draftCap())
        val before = cs.pkg.bytes.copyOf()
        save(state)
        assertNull(state.lastError)
        assertEquals(MlBudget.Values(cs.originalValues!!.transfer, cap + delta), cs.appliedValues)
        val changed = changedOffsets(before, cs.working!!)
        assertTrue(changed.all { it in MlBudget.SALARY_OFFSET_2017 until MlBudget.SALARY_OFFSET_2017 + 4 })
        verifyExport(state, cs)
    }

    @Test
    fun `pes 2017 non-Arsenal club values edit without a hardcoded club`() {
        // The packaged fixture metadata names FC BARCELONA; the salary path never reads club 101.
        val state = openState(PesGame.PES2017, pes2017PatchedArchive(70_760L, 32_692L))
        val cs = ml(state)
        val cap = 7_076_000L
        val annualSalary = 6_477_000L
        val currentShown = 599_000L
        assertEquals(cap - annualSalary, currentShown)
        state.setActiveCareer(cs.id)
        state.salaryCurrentDraft = state.shown(currentShown).toString()
        state.salaryNewDraft = state.shown(currentShown + 1_000_000L).toString()
        assertEquals(state.shown(annualSalary), state.wageBill())
        assertEquals(state.shown(cap + 1_000_000L), state.draftCap())
        save(state)
        assertNull(state.lastError)
        assertEquals(cap + 1_000_000L, cs.appliedValues!!.salaryCap)
    }

    @Test
    fun `pes 2017 negative current budget is refused without clamping`() {
        val state = openState(PesGame.PES2017, pes2017PatchedArchive(70_760L, 32_692L))
        val cs = ml(state)
        val start = cs.originalValues!!
        val payload = cs.pkg.bytes.copyOf()
        state.setActiveCareer(cs.id)
        state.salaryCurrentDraft = "-59262700"
        state.salaryNewDraft = "10000000"
        assertNull(state.wageBill())
        assertNull(state.draftCap())
        state.applySalaryBudget()
        await("negative budget refused") { state.busy == null && state.lastError != null }
        val error = state.lastError
        assertNotNull(error)
        assertTrue("must name Salary Budget: $error", error!!.contains("Salary Budget is invalid"))
        assertEquals("the negative draft must not be clamped", "-59262700", state.salaryCurrentDraft)
        assertFalse(cs.applied)
        assertNull(cs.working)
        assertEquals(start, MlBudget.PES2017.read(cs.pkg.bytes))
        assertTrue(payload.contentEquals(cs.pkg.bytes))
    }

    @Test
    fun `pes 2017 both budgets save together`() = bothBudgets(PesGame.PES2017)

    @Test
    fun `pes 2018 both budgets save together`() = bothBudgets(PesGame.PES2018)

    // ------------------------------------------------------------------ validation messages

    private fun invalidTransfer(game: PesGame) {
        val state = openState(game, archiveFor(game))
        val cs = ml(state)
        val start = cs.originalValues!!
        state.setActiveCareer(cs.id)
        state.transferDraft = (state.displayedMax + state.displayedStep).toString()
        save(state)
        val error = state.lastError
        assertNotNull(error)
        assertTrue(
            "must name Transfer Budget and the career: $error",
            error!!.contains("Transfer Budget is invalid for ${cs.displayName} (${cs.slot})")
        )
        assertTrue("must give the accepted step: $error", error.contains("multiple of ${state.displayedStep}"))
        assertTrue("must not blame Salary Budget: $error", error.contains("Salary Budget").not())
        assertFalse(cs.applied)
        assertNull(cs.working)
        assertEquals(start, cs.originalValues)
    }

    private fun invalidSalary(game: PesGame) {
        val state = openState(game, archiveFor(game))
        val cs = ml(state)
        val start = cs.originalValues!!
        val format = MlBudget.forGame(game)
        state.setActiveCareer(cs.id)
        state.salaryCurrentDraft = state.shown(start.salaryCap - 20_000_000L).toString()
        state.salaryNewDraft = (state.displayedMax + state.displayedStep).toString()
        save(state)
        val error = state.lastError
        assertNotNull(error)
        assertTrue(
            "must name Salary Budget and the career: $error",
            error!!.contains("Salary Budget is invalid for ${cs.displayName} (${cs.slot})")
        )
        assertTrue("must give the accepted step: $error", error.contains("steps of ${state.displayedStep}"))
        assertTrue("must not blame Transfer Budget: $error", error.contains("Transfer Budget").not())
        assertFalse(cs.applied)
        assertNull(cs.working)
        assertEquals(start, format.read(cs.pkg.bytes))
    }

    @Test
    fun `pes 2017 invalid transfer budget names only the transfer field`() =
        invalidTransfer(PesGame.PES2017)

    @Test
    fun `pes 2018 invalid transfer budget names only the transfer field`() =
        invalidTransfer(PesGame.PES2018)

    @Test
    fun `pes 2017 invalid salary budget names only the salary field`() =
        invalidSalary(PesGame.PES2017)

    @Test
    fun `pes 2018 invalid salary budget names only the salary field`() =
        invalidSalary(PesGame.PES2018)

    @Test
    fun `pes 2017 gbp non storable typed values are refused and storable values apply`() {
        val state = openState(PesGame.PES2017, pes2017Archive())
        val cs = ml(state)
        state.selectCurrency(Currency.GBP)
        val start = cs.originalValues!!
        state.setActiveCareer(cs.id)
        // 20,000,000 is not a multiple of the 70 step in GBP, so it must be refused, not rounded.
        state.transferDraft = "20000000"
        state.salaryCurrentDraft = state.shown(start.salaryCap - 20_000_000L).toString()
        state.salaryNewDraft = "20000000"
        save(state)
        assertNotNull(state.lastError)
        assertTrue(state.lastError!!.contains("multiple of 70"))
        assertFalse(cs.applied)

        // Storable GBP values apply and save exactly.
        val storableShown = 19_999_980L
        val roundedUnits = Currency.GBP.units(storableShown)!!
        assertEquals(0L, roundedUnits % MlBudget.UNIT)
        val currentShown = state.shown(start.salaryCap - 20_000_000L)
        state.clearError()
        state.setActiveCareer(cs.id)
        state.transferDraft = storableShown.toString()
        state.salaryCurrentDraft = currentShown.toString()
        state.salaryNewDraft = (currentShown + 3_500_000L).toString()
        save(state)
        assertNull("typed storable GBP values must be accepted: ${state.lastError}", state.lastError)
        assertEquals(roundedUnits, cs.appliedValues!!.transfer)
        val expectedCap = start.salaryCap + 5_000_000L
        assertEquals(expectedCap, cs.appliedValues!!.salaryCap)
        val after = MlBudget.PES2017.read(cs.working!!)!!
        assertEquals(roundedUnits, after.transfer)
        assertEquals(expectedCap, after.salaryCap)
        verifyExport(state, cs)
    }

    private fun typedNumberApply(game: PesGame) {
        val state = openState(game, archiveFor(game))
        val cs = ml(state)
        val start = cs.originalValues!!
        val fmt = MlBudget.forGame(game)
        state.setActiveCareer(cs.id)
        val shownStart = state.shown(start.transfer)
        val step = state.displayedStep
        // The save counts hundreds, so a typed +1 cannot be stored. It is refused with a clear
        // reason and nothing is rounded or changed.
        state.transferDraft = (shownStart + 1).toString()
        state.applyTransferBudget()
        await("typed +1 transfer refused $game") { state.busy == null && state.lastError != null }
        assertTrue(
            "$game +1 must give the store step: ${state.lastError}",
            state.lastError!!.contains("multiple of $step") &&
                state.lastError!!.contains("whole steps of $step")
        )
        assertFalse("a refused +1 must not change the save", cs.applied)
        assertNull(cs.working)
        assertEquals(start, fmt.read(cs.pkg.bytes))
        state.clearError()

        // The smallest storable change (+step) applies, saves and re-imports with the change.
        val wantedTransfer = start.transfer + MlBudget.UNIT
        state.transferDraft = (shownStart + step).toString()
        state.applyTransferBudget()
        await("typed +step transfer apply $game") {
            state.busy == null && (cs.applied || state.lastError != null)
        }
        assertNull("$game typed +step transfer must be accepted: ${state.lastError}", state.lastError)
        assertEquals(MlBudget.Values(wantedTransfer, start.salaryCap), cs.appliedValues)
        assertEquals(wantedTransfer, fmt.read(cs.working!!)!!.transfer)
        verifyExport(state, cs)
        val exported = state.pendingExport!!.file.bytes
        val reimported = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        assertEquals(wantedTransfer, fmt.read(reimported.packageFor(cs.pkg.dataPath)!!.bytes)!!.transfer)

        // Salary Budget in the same games: +1 is refused for the same reason; +step saves.
        val wages = 20_000_000L
        val currentShown = state.shown(start.salaryCap - wages)
        state.setActiveCareer(cs.id)
        state.salaryCurrentDraft = currentShown.toString()
        state.salaryNewDraft = (currentShown + 1).toString()
        state.applySalaryBudget()
        await("typed +1 salary refused $game") { state.busy == null && state.lastError != null }
        assertTrue(
            "$game salary +1 must give the store step: ${state.lastError}",
            state.lastError!!.contains("whole steps of $step")
        )
        assertEquals(MlBudget.Values(wantedTransfer, start.salaryCap), cs.appliedValues)
        state.clearError()

        val wantedCap = start.salaryCap + MlBudget.UNIT
        state.salaryCurrentDraft = currentShown.toString()
        state.salaryNewDraft = (currentShown + step).toString()
        state.applySalaryBudget()
        await("typed +step salary apply $game") {
            state.busy == null && (cs.appliedValues?.salaryCap == wantedCap || state.lastError != null)
        }
        assertNull("$game typed +step salary must be accepted: ${state.lastError}", state.lastError)
        assertEquals(MlBudget.Values(wantedTransfer, wantedCap), cs.appliedValues)
        assertEquals(wantedCap, fmt.read(cs.working!!)!!.salaryCap)
        verifyExport(state, cs)
        val exported2 = state.pendingExport!!.file.bytes
        val reimported2 = (SaveImporter.import(exported2, "export.zip") as ImportOutcome.Native).backup
        val again = fmt.read(reimported2.packageFor(cs.pkg.dataPath)!!.bytes)!!
        assertEquals(wantedTransfer, again.transfer)
        assertEquals(wantedCap, again.salaryCap)
    }

    @Test
    fun `pes 2017 +1 budget is refused and the smallest stored step round-trips`() = typedNumberApply(PesGame.PES2017)

    @Test
    fun `pes 2018 +1 budget is refused and the smallest stored step round-trips`() = typedNumberApply(PesGame.PES2018)

    @Test
    fun `pes 2017 and pes 2018 typed 132678854 transfer is refused without change`() {
        for (game in PesGame.entries) {
            val state = openState(game, archiveFor(game))
            val cs = ml(state)
            val start = cs.originalValues!!
            state.setActiveCareer(cs.id)
            state.transferDraft = "132678854"
            state.applyTransferBudget()
            await("typed 132678854 apply $game") {
                state.busy == null && state.lastError != null
            }
            assertTrue(
                "$game must explain the store step: ${state.lastError}",
                state.lastError!!.contains("whole steps of 100")
            )
            assertFalse(cs.applied)
            assertNull(cs.working)
            assertEquals(start, MlBudget.forGame(game).read(cs.pkg.bytes))
        }
    }

    @Test
    fun `pes 2017 and pes 2018 second import replaces the old save completely`() {
        for (game in PesGame.entries) {
            val root = tempRoot()
            val state = openState(game, archiveFor(game), root)
            val oldCareer = ml(state)
            val start = oldCareer.originalValues!!
            state.setActiveCareer(oldCareer.id)
            state.transferDraft = state.shown(start.transfer + 5_000_000L).toString()
            save(state)
            assertNull(state.lastError)
            assertTrue(state.hasUnsaved)

            // Import a different save that has two Master League careers and one label change.
            val second = if (game == PesGame.PES2017) pes2017MultiArchive() else pes2018MultiArchive()
            val file = File(root, "second.zip")
            file.writeBytes(second)
            state.openFile(file)
            await("second import $game") {
                state.busy == null && (state.sourceName == "second.zip" || state.lastError != null)
            }
            assertNull("$game second import failed: ${state.lastError}", state.lastError)
            assertEquals(2, state.careers.count { it.isMasterLeague })
            assertTrue("the old career object must be gone", state.careers.none { it === oldCareer })
            assertTrue("the new save must have no applied edits", state.careers.none { it.applied })
            assertTrue("the new save must have no working copies", state.careers.none { it.working != null })
            assertFalse("the new save must not be reported as modified", state.hasUnsaved)
            val session = SessionStore(root).load() as SessionStore.Load.Ok
            assertEquals(2, session.session.careers.size)
            assertTrue(session.session.careers.none { it.applied })
        }
    }

    // ------------------------------------------------------------------ independence

    private fun validSalaryIgnoresBadTransferDraft(game: PesGame) {
        val state = openState(game, archiveFor(game))
        val cs = ml(state)
        val start = cs.originalValues!!
        val expectedCap = start.salaryCap + 5_000_000L
        state.selectCurrency(Currency.GBP)
        state.setActiveCareer(cs.id)
        // A malformed Transfer draft must not block a valid Salary edit.
        state.transferDraft = "abc"
        enterSalary(state, cs, 20_000_000L, 5_000_000L)
        save(state)
        assertNull("salary-only save must ignore the bad transfer draft: ${state.lastError}", state.lastError)
        assertEquals(MlBudget.Values(start.transfer, expectedCap), cs.appliedValues)
        assertTrue(cs.working!!.let { MlBudget.forGame(game).read(it)!!.transfer } == start.transfer)
        assertTrue(state.banner!!.contains("Transfer Budget draft was invalid and was not applied"))
        // The skipped draft is reset to the still-applied transfer value.
        assertEquals(state.shown(start.transfer).toString(), cs.transferDraft)
    }

    private fun validTransferIgnoresBadSalaryDraft(game: PesGame) {
        val state = openState(game, archiveFor(game))
        val cs = ml(state)
        val start = cs.originalValues!!
        val newUnits = start.transfer + 5_000_000L
        state.setActiveCareer(cs.id)
        state.transferDraft = state.shown(newUnits).toString()
        state.salaryCurrentDraft = "abc"
        state.salaryNewDraft = ""
        save(state)
        assertNull("transfer-only save must ignore the bad salary draft: ${state.lastError}", state.lastError)
        assertEquals(MlBudget.Values(newUnits, start.salaryCap), cs.appliedValues)
        assertEquals(newUnits, MlBudget.forGame(game).read(cs.working!!)!!.transfer)
        assertTrue(state.banner!!.contains("Salary Budget draft was invalid and was not applied"))
        assertTrue(cs.salaryCurrentDraft.isBlank())
        assertTrue(cs.salaryNewDraft.isBlank())
    }

    @Test
    fun `pes 2017 valid salary saves when transfer draft is malformed`() =
        validSalaryIgnoresBadTransferDraft(PesGame.PES2017)

    @Test
    fun `pes 2018 valid salary saves when transfer draft is malformed`() =
        validSalaryIgnoresBadTransferDraft(PesGame.PES2018)

    @Test
    fun `pes 2017 valid transfer saves when salary draft is malformed`() =
        validTransferIgnoresBadSalaryDraft(PesGame.PES2017)

    @Test
    fun `pes 2018 valid transfer saves when salary draft is malformed`() =
        validTransferIgnoresBadSalaryDraft(PesGame.PES2018)

    // ------------------------------------------------------------------ malformed inputs

    @Test
    fun `pes 2017 malformed empty negative and overflowing inputs are refused`() =
        malformedInputs(PesGame.PES2017)

    @Test
    fun `pes 2018 malformed empty negative and overflowing inputs are refused`() =
        malformedInputs(PesGame.PES2018)

    private fun malformedInputs(game: PesGame) {
        val state = openState(game, archiveFor(game))
        val cs = ml(state)
        val start = cs.originalValues!!
        val canonical = state.shown(start.transfer).toString()
        val validCurrent = state.shown(start.salaryCap - 20_000_000L).toString()
        val validNew = state.shown(start.salaryCap - 15_000_000L).toString()

        for (bad in listOf("", "abc", "-5", "999999999999999999999999")) {
            state.setActiveCareer(cs.id)
            state.transferDraft = bad
            state.salaryCurrentDraft = ""
            state.salaryNewDraft = ""
            state.clearError()
            save(state)
            assertTrue(
                "transfer '$bad' must fail on Transfer Budget: ${state.lastError}",
                state.lastError!!.contains("Transfer Budget is invalid for ${cs.displayName} (${cs.slot})")
            )
            assertFalse(cs.applied)
        }

        val badSalaryCases = listOf(
            "" to validNew,
            "abc" to validNew,
            "-5" to validNew,
            validCurrent to "",
            validCurrent to "abc",
            validCurrent to "-5",
            validCurrent to "999999999999999999999999",
            validCurrent to (state.displayedMax + state.displayedStep).toString()
        )
        for ((current, wanted) in badSalaryCases) {
            state.setActiveCareer(cs.id)
            state.transferDraft = canonical
            state.salaryCurrentDraft = current
            state.salaryNewDraft = wanted
            state.clearError()
            save(state)
            assertTrue(
                "salary '$current' -> '$wanted' must fail on Salary Budget: ${state.lastError}",
                state.lastError!!.contains("Salary Budget is invalid for ${cs.displayName} (${cs.slot})")
            )
            assertFalse(cs.applied)
        }

        // Both salary boxes empty: no salary draft, no edit, nothing applied.
        state.transferDraft = canonical
        state.salaryCurrentDraft = ""
        state.salaryNewDraft = ""
        state.clearError()
        save(state)
        assertTrue(state.lastError!!.contains("Enter a different value"))
        assertFalse(cs.applied)
        assertEquals(start, MlBudget.forGame(game).read(cs.pkg.bytes))
    }

    // ------------------------------------------------------------------ currency, undo, revert

    private fun gbpRules(game: PesGame) {
        val state = openState(game, archiveFor(game))
        val cs = ml(state)
        val start = cs.originalValues!!
        state.selectCurrency(Currency.GBP)
        assertEquals(Currency.GBP, state.currency)
        val shownStart = state.shown(start.transfer)
        assertEquals(0L, shownStart % 70L)
        assertEquals(70L, state.displayedStep)

        // Exact GBP conversion writes a whole word and no rounding is allowed.
        val wantedUnits = start.transfer + 5_000_000L
        val wantedShown = state.shown(wantedUnits)
        assertEquals(0L, wantedShown % 70L)
        state.setActiveCareer(cs.id)
        state.transferDraft = wantedShown.toString()
        save(state)
        assertNull("$game GBP transfer save failed: ${state.lastError}", state.lastError)
        assertEquals(wantedUnits, cs.appliedValues!!.transfer)
        assertEquals(wantedUnits, Currency.GBP.units(wantedShown))
        assertEquals(wantedShown, Currency.GBP.display(cs.appliedValues!!.transfer))

        // GBP salary-only edit keeps the applied GBP transfer exactly.
        val expectedCap = start.salaryCap + 5_000_000L
        state.setActiveCareer(cs.id)
        state.salaryCurrentDraft = state.shown(start.salaryCap - 20_000_000L).toString()
        state.salaryNewDraft = state.shown(expectedCap - 20_000_000L).toString()
        assertEquals(state.shown(wantedUnits).toString(), cs.transferDraft)
        save(state)
        assertNull("$game GBP salary save failed: ${state.lastError}", state.lastError)
        assertEquals(MlBudget.Values(wantedUnits, expectedCap), cs.appliedValues)
        assertEquals(wantedUnits, MlBudget.forGame(game).read(cs.working!!)!!.transfer)
        assertEquals(expectedCap, MlBudget.forGame(game).read(cs.working!!)!!.salaryCap)
    }

    @Test
    fun `pes 2017 gbp conversion and salary edit preserve exact applied values`() =
        gbpRules(PesGame.PES2017)

    @Test
    fun `pes 2018 gbp conversion and salary edit preserve exact applied values`() =
        gbpRules(PesGame.PES2018)

    private fun undoAndRevert(game: PesGame) {
        val state = openState(game, archiveFor(game))
        val cs = ml(state)
        val start = cs.originalValues!!
        val newTransfer = start.transfer + 5_000_000L
        state.setActiveCareer(cs.id)
        state.transferDraft = state.shown(newTransfer).toString()
        save(state)
        assertNull(state.lastError)
        assertEquals(MlBudget.Values(newTransfer, start.salaryCap), cs.appliedValues)

        // Edit both drafts, then Undo drops the drafts back to the applied values.
        state.transferDraft = state.shown(newTransfer + 1_000_000L).toString()
        enterSalary(state, cs, 20_000_000L, 3_000_000L)
        assertTrue(state.careerHasDraft(cs))
        state.undoDrafts()
        assertFalse(state.careerHasDraft(cs))
        assertEquals(state.shown(newTransfer).toString(), cs.transferDraft)
        assertTrue(cs.salaryCurrentDraft.isBlank())
        assertTrue(cs.salaryNewDraft.isBlank())
        assertEquals(MlBudget.Values(newTransfer, start.salaryCap), cs.appliedValues)

        // A second salary edit starts from the applied cap, not the imported cap.
        enterSalary(state, cs, 20_000_000L, 5_000_000L)
        save(state)
        assertNull(state.lastError)
        assertEquals(MlBudget.Values(newTransfer, start.salaryCap + 5_000_000L), cs.appliedValues)

        // Edit again, then Revert restores both imported values exactly.
        state.transferDraft = state.shown(newTransfer + 2_000_000L).toString()
        enterSalary(state, cs, 20_000_000L, 9_000_000L)
        state.revert()
        await("revert idle") { state.busy == null && !state.modified }
        assertNull(state.lastError)
        assertFalse(cs.applied)
        assertNull(cs.appliedValues)
        assertNull(cs.working)
        assertEquals(start, cs.originalValues)
        assertEquals(state.shown(start.transfer).toString(), cs.transferDraft)
        assertTrue(cs.salaryCurrentDraft.isBlank())
        assertTrue(cs.salaryNewDraft.isBlank())
        assertFalse(state.careerHasDraft(cs))
    }

    @Test
    fun `pes 2017 undo and revert restore the correct values`() = undoAndRevert(PesGame.PES2017)

    @Test
    fun `pes 2018 undo and revert restore the correct values`() = undoAndRevert(PesGame.PES2018)

    // ------------------------------------------------------------------ multi-career + failure

    @Test
    fun `pes 2017 changing one career does not affect another career`() {
        val archive = pes2017MultiArchive()
        val state = openState(PesGame.PES2017, archive)
        assertEquals(2, state.careers.count { it.isMasterLeague })
        val first = state.careers.first { it.slot == "ML00000000" }
        val second = state.careers.first { it.slot == "ML00000001" }
        val firstPayload = first.pkg.bytes.copyOf()
        val secondPayload = second.pkg.bytes.copyOf()
        val startFirst = first.originalValues!!
        val startSecond = second.originalValues!!

        // Transfer only on the first career.
        val wantedTransfer = startFirst.transfer + 5_000_000L
        state.setActiveCareer(first.id)
        state.transferDraft = state.shown(wantedTransfer).toString()
        save(state)
        assertNull(state.lastError)
        assertEquals(MlBudget.Values(wantedTransfer, startFirst.salaryCap), first.appliedValues)
        assertFalse(second.applied)
        assertNull(second.working)
        assertEquals(state.shown(startSecond.transfer).toString(), second.transferDraft)
        assertTrue(second.salaryCurrentDraft.isBlank())
        assertFalse(state.careerHasDraft(second))
        assertTrue("second career payload changed", secondPayload.contentEquals(second.pkg.bytes))
        val firstAfterTransfer = first.working!!.copyOf()

        // Salary only on the second career; the first career keeps its applied values.
        state.setActiveCareer(second.id)
        enterSalary(state, second, 20_000_000L, 5_000_000L)
        save(state)
        assertNull(state.lastError)
        assertEquals(MlBudget.Values(wantedTransfer, startFirst.salaryCap), first.appliedValues)
        assertTrue(first.working!!.contentEquals(firstAfterTransfer))
        assertEquals(MlBudget.Values(startSecond.transfer, startSecond.salaryCap + 5_000_000L), second.appliedValues)
        assertEquals(startSecond.transfer, MlBudget.PES2017.read(second.working!!)!!.transfer)

        // Export and re-import both: the untouched fields remain exact.
        state.clearError()
        state.exportToDownloads()
        await("multi export") { state.busy == null && (state.pendingExport != null || state.lastError != null) }
        assertNull(state.lastError)
        val exported = state.pendingExport!!.file.bytes
        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        assertEquals(
            MlBudget.Values(wantedTransfer, startFirst.salaryCap),
            MlBudget.PES2017.read(again.packageFor(first.pkg.dataPath)!!.bytes)
        )
        assertEquals(
            MlBudget.Values(startSecond.transfer, startSecond.salaryCap + 5_000_000L),
            MlBudget.PES2017.read(again.packageFor(second.pkg.dataPath)!!.bytes)
        )
        // The .bak and SYSTEM entries are still byte-identical to the imported archive.
        val beforeEntries = entriesOf(archive).associate { it.first to it.second }
        val afterEntries = entriesOf(exported).associate { it.first to it.second }
        assertTrue(
            beforeEntries.getValue("saves/SYSTEM00000000/data.bin")
                .contentEquals(afterEntries.getValue("saves/SYSTEM00000000/data.bin"))
        )
        assertTrue(firstPayload.contentEquals(first.pkg.bytes))
    }

    private fun awaitApplied(name: String, state: BudgetState, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 15000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(
            "timed out waiting for $name: busy=${state.busy} error=${state.lastError} banner=${state.banner}",
            condition()
        )
    }

    @Test
    fun `apply transfer budget alone ignores an invalid salary draft and keeps salary bytes`() {
        for (game in PesGame.entries) {
            val state = openState(game, archiveFor(game))
            val cs = ml(state)
            val start = cs.originalValues!!
            val fmt = MlBudget.forGame(game)
            val newTransfer = start.transfer + 4_000_000L
            state.setActiveCareer(cs.id)
            state.transferDraft = state.shown(newTransfer).toString()
            state.salaryCurrentDraft = "not-a-number"
            val salaryWordBefore = fmt.salaryOffset?.let { MlBudget.u32(cs.pkg.bytes, it) }

            state.applyTransferBudget()
            awaitApplied("apply transfer $game", state) {
                state.busy == null && (state.lastError != null || cs.transferError != null || cs.applied)
            }
            assertNull("$game transfer apply failed: ${state.lastError}", state.lastError)
            assertNull(cs.transferError)
            assertNull(cs.salaryError)
            assertEquals("salary draft must stay untouched", "not-a-number", cs.salaryCurrentDraft)
            assertEquals(MlBudget.Values(newTransfer, start.salaryCap), cs.appliedValues)
            assertEquals(salaryWordBefore, fmt.salaryOffset?.let { MlBudget.u32(cs.working!!, it) })
            assertEquals(newTransfer, fmt.read(cs.working!!)!!.transfer)
            verifyExport(state, cs)
        }
    }

    @Test
    fun `apply salary budget alone ignores an invalid transfer draft and keeps transfer bytes`() {
        for (game in PesGame.entries) {
            val state = openState(game, archiveFor(game))
            val cs = ml(state)
            val start = cs.originalValues!!
            val fmt = MlBudget.forGame(game)
            enterSalary(state, cs, 20_000_000L, 5_000_000L)
            cs.transferDraft = "bad-transfer-draft"
            val transferWordBefore = MlBudget.u32(cs.pkg.bytes, fmt.transferOffset)

            state.applySalaryBudget()
            awaitApplied("apply salary $game", state) {
                state.busy == null && (state.lastError != null || cs.salaryError != null || cs.applied)
            }
            assertNull("$game salary apply failed: ${state.lastError}", state.lastError)
            assertNull(cs.salaryError)
            assertNull(cs.transferError)
            assertEquals("transfer draft must stay untouched", "bad-transfer-draft", cs.transferDraft)
            assertEquals(MlBudget.Values(start.transfer, start.salaryCap + 5_000_000L), cs.appliedValues)
            assertEquals(transferWordBefore, MlBudget.u32(cs.working!!, fmt.transferOffset))
            assertTrue("salary drafts reset after apply", cs.salaryNewDraft.isBlank())
            assertTrue("current salary draft resets after apply", cs.salaryCurrentDraft.isBlank())
            verifyExport(state, cs)
        }
    }

    @Test
    fun `independent apply supports undo and revert without touching the other budget`() {
        for (game in PesGame.entries) {
            val state = openState(game, archiveFor(game))
            val cs = ml(state)
            val start = cs.originalValues!!
            val fmt = MlBudget.forGame(game)
            state.setActiveCareer(cs.id)
            val first = start.transfer + 2_000_000L
            val second = start.transfer + 6_000_000L
            state.transferDraft = state.shown(first).toString()
            state.applyTransferBudget()
            awaitApplied("first apply $game", state) { state.busy == null && cs.applied }
            assertNull(state.lastError)
            state.transferDraft = state.shown(second).toString()
            state.applyTransferBudget()
            awaitApplied("second apply $game", state) { state.busy == null && cs.appliedValues?.transfer == second }
            assertNull(state.lastError)

            enterSalary(state, cs, 20_000_000L, 5_000_000L)
            state.applySalaryBudget()
            awaitApplied("salary apply $game", state) {
                state.busy == null && cs.appliedValues?.salaryCap == start.salaryCap + 5_000_000L
            }
            assertNull(state.lastError)
            val capAfterSalary = cs.appliedValues!!.salaryCap

            // Undo the Transfer Budget only; the Salary Budget stays applied.
            state.undoTransferBudget()
            awaitApplied("undo transfer $game", state) { state.busy == null && cs.appliedValues?.transfer == first }
            assertNull(state.lastError)
            assertEquals(capAfterSalary, cs.appliedValues!!.salaryCap)
            assertEquals(capAfterSalary, fmt.read(cs.working!!)!!.salaryCap)

            // Revert the Transfer Budget to its imported value; Salary Budget stays applied.
            state.revertTransferBudget()
            awaitApplied("revert transfer $game", state) { state.busy == null && cs.appliedValues?.transfer == start.transfer }
            assertNull(state.lastError)
            assertEquals(capAfterSalary, cs.appliedValues!!.salaryCap)
            assertEquals(start.transfer, fmt.read(cs.working!!)!!.transfer)
            verifyExport(state, cs)
        }
    }

    @Test
    fun `pes 2017 and pes 2018 persistence failure does not report changes applied`() {
        for (game in PesGame.entries) {
            val root = tempRoot()
            val sync = FakeFileSync()
            val state = openState(game, archiveFor(game), root, sync)
            val cs = ml(state)
            val start = cs.originalValues!!
            val beforeGeneration = (SessionStore(root).load() as SessionStore.Load.Ok).generation
            enterSalary(state, cs, 20_000_000L, 5_000_000L)
            sync.failWrite = { it.name == "career-0.bin.tmp" || it.name.startsWith("career-0") }
            save(state)
            assertNotNull(state.lastError)
            assertTrue("must say not applied: ${state.lastError}", state.lastError!!.contains("was not applied"))
            assertFalse("no career may be shown as applied", cs.applied)
            assertNull(cs.working)
            assertTrue(state.banner?.contains("Changes applied") != true)
            // Drafts stay so the user can retry.
            assertTrue(cs.salaryNewDraft.isNotBlank())
            val afterFailure = SessionStore(root).load() as SessionStore.Load.Ok
            assertEquals(beforeGeneration, afterFailure.generation)
            assertTrue(afterFailure.session.careers.none { it.applied })

            sync.failWrite = null
            state.clearError()
            save(state)
            assertNull(state.lastError)
            assertTrue(cs.applied)
            assertEquals(MlBudget.Values(start.transfer, start.salaryCap + 5_000_000L), cs.appliedValues)
            val afterRetry = SessionStore(root).load() as SessionStore.Load.Ok
            assertTrue(afterRetry.generation > beforeGeneration)
            val record = afterRetry.session.careers.first { it.slotId == cs.id }
            assertEquals(start.transfer, record.transfer)
            assertEquals(start.salaryCap + 5_000_000L, record.salaryCap)
        }
    }
}
