package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.export.ExportArchiveBuilder
import com.typhon.peseditor.save.BalFocus
import com.typhon.peseditor.save.CareerCatalog
import com.typhon.peseditor.save.CareerSession
import com.typhon.peseditor.save.ExportCheck
import com.typhon.peseditor.save.ExportExpectation
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveException
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Multi-career discovery, selection identity, combined export and schema 4 batch sessions.
 *
 * The archives are built from the real test fixtures (PES 2017 and PES 2018 packages) by
 * duplicating or combining their entries, so every payload goes through the real parser,
 * budget/focus reader and archive rebuild path.
 */
class MultiCareerTest {

    private fun resource(path: String): ByteArray =
        javaClass.getResourceAsStream(path)?.readBytes()
            ?: throw AssertionError("test resource $path is missing")

    private fun open(bytes: ByteArray, name: String): NativeBackup {
        val outcome = SaveImporter.import(bytes, name)
        assertTrue("$name was not recognised", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    // ---------------------------------------------------------------- zip helpers

    private fun entriesOf(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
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

    /** Copies every entry under [fromPrefix] to [toPrefix], including a sibling `.title`. */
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

    private fun packageOf(backup: NativeBackup, path: String): NativePackage =
        backup.packageFor(path) ?: throw AssertionError("package $path is missing")

    private fun budgetExpectation(
        game: PesGame,
        pkg: NativePackage,
        expected: MlBudget.Values
    ): ExportExpectation {
        val format = MlBudget.forGame(game)
        val allowed = buildList {
            add(format.transferOffset until format.transferOffset + 4)
            format.salaryOffset?.let { add(it until it + 4) }
        }
        return ExportExpectation(
            game = game,
            saveType = NativeSaveType.MASTER_LEAGUE,
            dataPath = pkg.dataPath,
            original = pkg.bytes,
            allowed = allowed,
            budget = format,
            expectedBudget = expected
        )
    }

    private fun focusExpectation(
        game: PesGame,
        pkg: NativePackage,
        expected: Int
    ): ExportExpectation {
        val format = BalFocus.forGame(game)
        return ExportExpectation(
            game = game,
            saveType = NativeSaveType.BECOME_A_LEGEND,
            dataPath = pkg.dataPath,
            original = pkg.bytes,
            allowed = listOf(
                format.focusOffset until format.focusOffset + 1,
                format.totalOffset until format.totalOffset + 1
            ),
            focus = format,
            expectedFocus = expected
        )
    }

    // ------------------------------------------------------------- catalog

    @Test
    fun `pes 2018 sibling title names the career and a missing title falls back to the slot`() {
        val backup = open(resource("/bal/focus-0.zip"), "focus-0.zip")
        val refs = CareerCatalog.forNative(backup)
        assertEquals(1, refs.size)
        val ref = refs.single()
        assertEquals("PES2018:BECOME_A_LEGEND:BL00000000", ref.stableId)
        assertEquals("BL00000000", ref.slot)
        assertEquals("Become a Legend 01", ref.displayName)
        assertTrue(ref.isMasterLeague.not())

        // Remove the sibling .title: the name must fall back to the stable slot, never to a guess.
        val withoutTitle = buildZip(entriesOf(resource("/bal/focus-0.zip")).filterNot {
            it.first.endsWith(".title")
        })
        val fallback = CareerCatalog.forNative(open(withoutTitle, "no-title.zip")).single()
        assertEquals("BL00000000", fallback.displayName)
        assertEquals(ref.stableId, fallback.stableId)

        // An invalid .title is ignored as well.
        val badTitle = buildZip(entriesOf(resource("/bal/focus-0.zip")).map { (name, data) ->
            if (name.endsWith(".title")) name to ByteArray(data.size) { 0xFF.toByte() } else name to data
        })
        val broken = CareerCatalog.forNative(open(badTitle, "bad-title.zip")).single()
        assertEquals("BL00000000", broken.displayName)
    }

    @Test
    fun `all active careers get distinct stable slots and bak and system are not listed`() {
        // Two ML slots and two BAL slots for PES 2018, plus a rotated ML .bak copy.
        var entries = entriesOf(resource("/bal/focus-0.zip"))
        entries = duplicate(entries, "content/00000001/BL00000000/", "content/00000001/BL00000001/")
        // The supplied PES 2018 BAL package carries no trusted PES 2018 budget block at the
        // Master League offsets, so this duplicate is only used for discovery identity.
        for (slot in listOf("ML00000000", "ML00000001", "ML00000000.bak")) {
            val prefix = "content/00000001/$slot/"
            entries = entries + entries.filter { it.first.startsWith("content/00000001/BL00000000/") }
                .map { (name, data) ->
                    prefix + name.removePrefix("content/00000001/BL00000000/") to
                        data.copyOf().also { if (name.endsWith("data.bin")) it[0] = NativeSaveType.MASTER_LEAGUE.code.toByte() }
                }
            entries = entries + ("content/00000001/$slot.title" to
                "Master League ${slot.takeLast(2)}".toByteArray(Charsets.UTF_16BE).let { text ->
                    ByteArray(256).also { System.arraycopy(text, 0, it, 0, text.size) }
                })
        }
        val backup = open(buildZip(entries), "multi.zip")
        val refs = CareerCatalog.forNative(backup)
        val ids = refs.map { it.stableId }
        assertEquals("four active careers only", 4, refs.size)
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(2, refs.count { it.isMasterLeague })
        assertEquals(2, refs.count { !it.isMasterLeague })
        assertTrue(refs.none { it.slot.endsWith(".bak") })
        assertTrue(refs.none { it.slot.startsWith("SYSTEM") })
        // Slots identify the careers even when display names repeat.
        assertTrue(refs.any { it.stableId == "PES2018:MASTER_LEAGUE:ML00000000" })
        assertTrue(refs.any { it.stableId == "PES2018:MASTER_LEAGUE:ML00000001" })
        assertTrue(refs.any { it.stableId == "PES2018:BECOME_A_LEGEND:BL00000000" })
        assertTrue(refs.any { it.stableId == "PES2018:BECOME_A_LEGEND:BL00000001" })
        // The .bak package is still inside the backup, marked as a backup copy and preserved.
        assertTrue(backup.packages.any { it.backupCopy && it.dataPath.contains("ML00000000.bak") })
    }

    @Test
    fun `a nested archive that holds two game zips is refused`() {
        val outer = buildZip(
            listOf(
                "Pes 2017.zip" to resource("/pes17/ml-s1.zip"),
                "Pes 2018.zip" to resource("/bal/focus-0.zip")
            )
        )
        val failure = runCatching { SaveImporter.import(outer, "Two saves .zip") }.exceptionOrNull()
        assertTrue(failure is com.typhon.peseditor.save.ImportFailure)
        val message = failure!!.message!!
        assertTrue(message, message.contains("Nested archives are not supported"))
        assertTrue(message, message.contains("PES 2017.zip"))
    }

    // -------------------------------------------------- multi ML export (PES 2017)

    @Test
    fun `two master league careers export independently and the unedited career stays identical`() {
        // PES 2017 archive with ML00000000 and a second slot ML00000001 plus a .bak copy.
        var entries = entriesOf(resource("/pes17/ml-s1.zip"))
        entries = duplicate(entries, "saves/ML00000000/", "saves/ML00000001/")
        entries = duplicate(entries, "saves/ML00000000/", "saves/ML00000000.bak/")
        val archive = buildZip(entries)
        val backup = open(archive, "multi-ml.zip")

        val refs = CareerCatalog.forNative(backup)
        assertEquals(2, refs.filter { it.isMasterLeague }.size)
        assertTrue(refs.none { it.slot.contains(".bak") })

        val firstRef = refs.first { it.slot == "ML00000000" }
        val secondRef = refs.first { it.slot == "ML00000001" }
        val firstPkg = packageOf(backup, firstRef.dataPath)
        val secondPkg = packageOf(backup, secondRef.dataPath)
        assertNotEquals(firstPkg.dataPath, secondPkg.dataPath)

        val format = MlBudget.PES2017
        val startFirst = format.read(firstPkg.bytes)!!
        val startSecond = format.read(secondPkg.bytes)!!
        assertEquals(startFirst, startSecond)

        // Change only the first career.
        val editedFirst = firstPkg.bytes.copyOf()
        assertTrue(format.write(editedFirst, startFirst.transfer + 1_000_000L, startFirst.salaryCap))
        val replacements = mapOf(firstPkg.dataPath to editedFirst)
        val exported = backup.rebuild(replacements)

        // Both expectations: the edited career reads back the new value, the other career
        // still reads back its imported value and no byte outside its allowed fields changed.
        val issue = ExportCheck.verify(
            exported,
            listOf(
                budgetExpectation(PesGame.PES2017, firstPkg, format.read(editedFirst)!!),
                budgetExpectation(PesGame.PES2017, secondPkg, startSecond)
            )
        )
        assertNull("combined verification failed: $issue", issue)
        assertNull("archive entry check failed", backup.verifyArchive(exported, replacements))

        // Re-import: the edited career changed, the unedited career, SYSTEM and .bak are equal.
        val again = open(exported, "export.zip")
        val afterFirst = packageOf(again, firstPkg.dataPath)
        val afterSecond = packageOf(again, secondPkg.dataPath)
        assertEquals(startFirst.transfer + 1_000_000L, format.read(afterFirst.bytes)!!.transfer)
        assertTrue("unedited career must stay byte-identical", secondPkg.bytes.contentEquals(afterSecond.bytes))
        val beforeEntries = entriesOf(archive).associate { it.first to it.second }
        val afterEntries = entriesOf(exported).associate { it.first to it.second }
        assertTrue(
            "SYSTEM payload must stay unchanged",
            beforeEntries.getValue("saves/SYSTEM00000000/data.bin")
                .contentEquals(afterEntries.getValue("saves/SYSTEM00000000/data.bin"))
        )
        val bakPath = "saves/ML00000000.bak/data.bin"
        assertTrue(
            ".bak payload must stay unchanged",
            beforeEntries.getValue(bakPath).contentEquals(afterEntries.getValue(bakPath))
        )
        // The .bak package is still discovered as a backup copy, never as a career.
        assertTrue(again.packages.any { it.backupCopy && it.dataPath == bakPath })
        assertTrue(CareerCatalog.forNative(again).none { it.slot.endsWith(".bak") })
    }

    // ----------------------------------------- mixed ML + BAL export (PES 2017)

    @Test
    fun `a mixed master league and become a legend batch exports and re-imports together`() {
        val mlEntries = entriesOf(resource("/pes17/ml-s1.zip"))
        val balEntries = entriesOf(resource("/pes17/bal-f1.zip"))
            .filter { it.first.startsWith("saves/BL00000000/") }
        var entries: List<Pair<String, ByteArray>> = mlEntries + balEntries
        entries = duplicate(entries, "saves/ML00000000/", "saves/ML00000000.bak/")
        val archive = buildZip(entries)
        val backup = open(archive, "mixed.zip")

        val refs = CareerCatalog.forNative(backup)
        assertEquals(2, refs.size)
        val mlRef = refs.first { it.isMasterLeague }
        val balRef = refs.first { !it.isMasterLeague }
        assertEquals("PES2017:MASTER_LEAGUE:ML00000000", mlRef.stableId)
        assertEquals("PES2017:BECOME_A_LEGEND:BL00000000", balRef.stableId)

        val mlPkg = packageOf(backup, mlRef.dataPath)
        val balPkg = packageOf(backup, balRef.dataPath)
        val budget = MlBudget.PES2017
        val focus = BalFocus.PES2017
        val startBudget = budget.read(mlPkg.bytes)!!
        val startFocus = focus.read(balPkg.bytes)!!.focusPoints

        val editedMl = mlPkg.bytes.copyOf()
        assertTrue(budget.write(editedMl, startBudget.transfer + 2_000_000L, startBudget.salaryCap))
        val editedBal = balPkg.bytes.copyOf()
        val wantedFocus = if (startFocus == 21) 11 else 21
        assertTrue(focus.write(editedBal, wantedFocus))

        val replacements = linkedMapOf(
            mlPkg.dataPath to editedMl,
            balPkg.dataPath to editedBal
        )
        val exported = backup.rebuild(replacements)
        val issue = ExportCheck.verify(
            exported,
            listOf(
                budgetExpectation(PesGame.PES2017, mlPkg, budget.read(editedMl)!!),
                focusExpectation(PesGame.PES2017, balPkg, wantedFocus)
            )
        )
        assertNull("mixed verification failed: $issue", issue)
        assertNull("mixed archive check failed", backup.verifyArchive(exported, replacements))

        val again = open(exported, "export.zip")
        assertEquals(
            startBudget.transfer + 2_000_000L,
            budget.read(packageOf(again, mlPkg.dataPath).bytes)!!.transfer
        )
        assertEquals(wantedFocus, focus.read(packageOf(again, balPkg.dataPath).bytes)!!.focusPoints)
        assertEquals(startBudget.salaryCap, budget.read(packageOf(again, mlPkg.dataPath).bytes)!!.salaryCap)

        val before = entriesOf(archive).associate { it.first to it.second }
        val after = entriesOf(exported).associate { it.first to it.second }
        for (name in listOf("saves/SYSTEM00000000/data.bin", "saves/ML00000000.bak/data.bin", "saves/profiles.txt")) {
            assertTrue("$name must stay unchanged", before.getValue(name).contentEquals(after.getValue(name)))
        }
        assertEquals(before.keys, after.keys)
    }

    // ------------------------------------------------------- export naming

    @Test
    fun `combined export names separate single and combined archives`() {
        assertEquals("PES2018_ML_Export.zip", ExportArchiveBuilder.combinedFileName(PesGame.PES2018, true, false, 1))
        assertEquals("PES2018_BAL_Export.zip", ExportArchiveBuilder.combinedFileName(PesGame.PES2018, false, true, 1))
        assertEquals("PES2018_ML-BAL_Export.zip", ExportArchiveBuilder.combinedFileName(PesGame.PES2018, true, true, 2))
        assertEquals("PES2017_ML2_Export.zip", ExportArchiveBuilder.combinedFileName(PesGame.PES2017, true, false, 2))
        assertEquals("PES2017_BAL2_Export.zip", ExportArchiveBuilder.combinedFileName(PesGame.PES2017, false, true, 2))
        assertNotEquals(
            ExportArchiveBuilder.fileName(PesGame.PES2018, true),
            ExportArchiveBuilder.combinedFileName(PesGame.PES2018, true, true, 2)
        )
    }

    // ------------------------------------------------- schema 4 batch sessions

    private fun temp(): File = kotlin.io.path.createTempDirectory("typhon-batch").toFile()

    private fun realPackages(): Triple<NativePackage, NativePackage, PesGame> {
        val ml = open(resource("/pes17/ml-s1.zip"), "ml-s1.zip")
            .packages.first { it.saveType == NativeSaveType.MASTER_LEAGUE && !it.backupCopy }
        val bal = open(resource("/pes17/bal-f1.zip"), "bal-f1.zip")
            .packages.first { it.saveType == NativeSaveType.BECOME_A_LEGEND && !it.backupCopy }
        return Triple(ml, bal, PesGame.PES2017)
    }

    private fun batchSession(
        snapshotId: String,
        sourceSize: Long,
        ml: NativePackage,
        bal: NativePackage,
        mlWorking: ByteArray?,
        balWorking: ByteArray?
    ): SessionStore.Session {
        val budget = MlBudget.PES2017
        val focus = BalFocus.PES2017
        val mlStart = budget.read(ml.bytes)!!
        val balStart = focus.read(bal.bytes)!!
        val mlValues = mlWorking?.let { budget.read(it)!! } ?: mlStart
        val balApplied = balWorking?.let { focus.read(it)!!.focusPoints }
        return SessionStore.Session(
            sourceSha256 = snapshotId,
            sourceSize = sourceSize,
            sourceName = "batch.zip",
            sourceUri = null,
            archive = true,
            packagePath = "",
            payloadSize = 0L,
            transfer = 0L,
            salaryCap = 0L,
            workingSha256 = null,
            applied = false,
            updatedAt = 42L,
            careers = listOf(
                CareerSession(
                    slotId = "PES2017:MASTER_LEAGUE:ML00000000",
                    game = "PES2017",
                    mode = "MASTER_LEAGUE",
                    packagePath = ml.dataPath,
                    payloadSize = (mlWorking ?: ml.bytes).size.toLong(),
                    originalTransfer = mlStart.transfer,
                    originalSalaryCap = mlStart.salaryCap,
                    selected = true,
                    applied = mlWorking != null,
                    transfer = mlValues.transfer,
                    salaryCap = mlValues.salaryCap,
                    workingSha256 = mlWorking?.let { Hashing.sha256(it) }
                ),
                CareerSession(
                    slotId = "PES2017:BECOME_A_LEGEND:BL00000000",
                    game = "PES2017",
                    mode = "BECOME_A_LEGEND",
                    packagePath = bal.dataPath,
                    payloadSize = (balWorking ?: bal.bytes).size.toLong(),
                    originalFocus = balStart.focusPoints,
                    selected = true,
                    applied = balWorking != null,
                    focusApplied = balApplied,
                    workingSha256 = balWorking?.let { Hashing.sha256(it) }
                )
            )
        )
    }

    @Test
    fun `schema 4 commits and restores every career working copy`() {
        val root = temp()
        val store = SessionStore(root)
        val original = ByteArray(4096) { (it % 251).toByte() }
        val snapshot = store.snapshotStore.save(original, "batch.zip")
        val (ml, bal, _) = realPackages()
        val budget = MlBudget.PES2017
        val focus = BalFocus.PES2017
        val mlStart = budget.read(ml.bytes)!!
        val balStart = focus.read(bal.bytes)!!

        val mlWorking = ml.bytes.copyOf()
        assertTrue(budget.write(mlWorking, mlStart.transfer + 1_500_000L, mlStart.salaryCap))
        val balWorking = bal.bytes.copyOf()
        val wanted = if (balStart.focusPoints == 21) 7 else 21
        assertTrue(focus.write(balWorking, wanted))

        val session = batchSession(snapshot.id, original.size.toLong(), ml, bal, mlWorking, balWorking)
        val generation = store.nextGeneration()
        val outcome = store.commitBatch(
            generation,
            session,
            mapOf(
                "PES2017:MASTER_LEAGUE:ML00000000" to mlWorking,
                "PES2017:BECOME_A_LEGEND:BL00000000" to balWorking
            )
        )
        assertTrue("outcome was $outcome", outcome is SessionStore.Outcome.Committed)

        val loaded = store.load() as SessionStore.Load.Ok
        assertEquals(generation, loaded.generation)
        assertEquals(2, loaded.session.careers.size)
        val mlRecord = loaded.session.careers[0]
        val balRecord = loaded.session.careers[1]
        assertEquals(mlStart.transfer + 1_500_000L, mlRecord.transfer)
        assertEquals(wanted, balRecord.focusApplied)
        val restoredMl = store.loadCareerWorking(generation, 0, mlRecord.workingSha256!!)
        val restoredBal = store.loadCareerWorking(generation, 1, balRecord.workingSha256!!)
        assertNotNull(restoredMl)
        assertNotNull(restoredBal)
        assertTrue(mlWorking.contentEquals(restoredMl!!))
        assertTrue(balWorking.contentEquals(restoredBal!!))
        // The legacy working names are not used by a schema 4 generation.
        assertFalse(File(root, "session/generations/$generation/working.bin").exists())
        assertFalse(File(root, "session/generations/$generation/focus-working.bin").exists())
    }

    @Test
    fun `a failed batch commit keeps the previous committed session authoritative`() {
        val root = temp()
        val store = SessionStore(root)
        val original = ByteArray(4096) { (it % 251).toByte() }
        val snapshot = store.snapshotStore.save(original, "batch.zip")
        val (ml, bal, _) = realPackages()
        val budget = MlBudget.PES2017
        val focus = BalFocus.PES2017
        val mlWorking = ml.bytes.copyOf()
        assertTrue(budget.write(mlWorking, budget.read(ml.bytes)!!.transfer + 1_000_000L, budget.read(ml.bytes)!!.salaryCap))
        val balWorking = bal.bytes.copyOf()
        assertTrue(focus.write(balWorking, 9))

        val firstSession = batchSession(snapshot.id, original.size.toLong(), ml, bal, mlWorking, balWorking)
        val first = store.nextGeneration()
        store.commitBatch(
            first,
            firstSession,
            mapOf(
                "PES2017:MASTER_LEAGUE:ML00000000" to mlWorking,
                "PES2017:BECOME_A_LEGEND:BL00000000" to balWorking
            )
        )

        // A second batch whose BAL working copy is missing must not commit any career.
        val mlSecond = ml.bytes.copyOf()
        val mlStart = budget.read(ml.bytes)!!
        assertTrue(budget.write(mlSecond, mlStart.transfer + 3_000_000L, mlStart.salaryCap))
        val secondSession = batchSession(
            snapshot.id, original.size.toLong(), ml, bal, mlSecond,
            balWorking.also { /* value kept */ }
        )
        val second = store.nextGeneration()
        assertThrows(SaveException::class.java) {
            store.commitBatch(second, secondSession, mapOf("PES2017:MASTER_LEAGUE:ML00000000" to mlSecond))
        }

        // The previous commit still loads, with both careers and the first applied values.
        val loaded = store.load() as SessionStore.Load.Ok
        assertEquals(first, loaded.generation)
        assertFalse(loaded.previousGeneration)
        assertEquals(2, loaded.session.careers.size)
        assertEquals(mlWorking.size.toLong(), loaded.session.careers[0].payloadSize)
        assertEquals(
            budget.read(mlWorking)!!.transfer,
            loaded.session.careers[0].transfer
        )

        // A working copy that does not read back the recorded focus value is refused as well.
        val badBal = balWorking.copyOf()
        val focusOffset = BalFocus.PES2017.focusOffset
        badBal[focusOffset] = ((badBal[focusOffset].toInt() and 0xFF) + 1).toByte()
        val goodSession = batchSession(snapshot.id, original.size.toLong(), ml, bal, mlSecond, balWorking)
        val badSession = goodSession.copy(
            careers = listOf(
                goodSession.careers[0],
                goodSession.careers[1].copy(workingSha256 = Hashing.sha256(badBal))
            )
        )
        assertThrows(SaveException::class.java) {
            store.commitBatch(
                store.nextGeneration(),
                badSession,
                mapOf(
                    "PES2017:MASTER_LEAGUE:ML00000000" to mlSecond,
                    "PES2017:BECOME_A_LEGEND:BL00000000" to badBal
                )
            )
        }
        assertEquals(first, (store.load() as SessionStore.Load.Ok).generation)
    }

    @Test
    fun `a damaged career working copy makes CURRENT fall back to the previous generation`() {
        val root = temp()
        val store = SessionStore(root)
        val original = ByteArray(4096) { (it % 251).toByte() }
        val snapshot = store.snapshotStore.save(original, "batch.zip")
        val (ml, bal, _) = realPackages()
        val budget = MlBudget.PES2017
        val focus = BalFocus.PES2017

        val mlFirst = ml.bytes.copyOf()
        assertTrue(budget.write(mlFirst, budget.read(ml.bytes)!!.transfer + 100_000L, budget.read(ml.bytes)!!.salaryCap))
        val balFirst = bal.bytes.copyOf()
        assertTrue(focus.write(balFirst, 3))
        val first = store.nextGeneration()
        store.commitBatch(
            first,
            batchSession(snapshot.id, original.size.toLong(), ml, bal, mlFirst, balFirst),
            mapOf(
                "PES2017:MASTER_LEAGUE:ML00000000" to mlFirst,
                "PES2017:BECOME_A_LEGEND:BL00000000" to balFirst
            )
        )

        val mlSecond = ml.bytes.copyOf()
        assertTrue(budget.write(mlSecond, budget.read(ml.bytes)!!.transfer + 200_000L, budget.read(ml.bytes)!!.salaryCap))
        val second = store.nextGeneration()
        store.commitBatch(
            second,
            batchSession(snapshot.id, original.size.toLong(), ml, bal, mlSecond, balFirst),
            mapOf(
                "PES2017:MASTER_LEAGUE:ML00000000" to mlSecond,
                "PES2017:BECOME_A_LEGEND:BL00000000" to balFirst
            )
        )

        // Damage one working copy of the newest generation only.
        val damaged = File(root, "session/generations/$second/career-0.bin")
        assertTrue(damaged.isFile)
        val bytes = damaged.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x5A).toByte()
        damaged.writeBytes(bytes)

        val loaded = store.load()
        assertTrue("load was $loaded", loaded is SessionStore.Load.Ok)
        loaded as SessionStore.Load.Ok
        assertEquals(first, loaded.generation)
        assertTrue(loaded.previousGeneration)
        assertEquals(budget.read(mlFirst)!!.transfer, loaded.session.careers[0].transfer)
    }

    @Test
    fun `schema 2 and 3 sessions still load next to schema 4`() {
        val root = temp()
        val store = SessionStore(root)
        val original = ByteArray(2048) { (it % 199).toByte() }
        val snapshot = store.snapshotStore.save(original, "legacy.zip")
        val sessionDir = File(root, "session").apply { mkdirs() }

        // A schema 2 record, as an older app version wrote it.
        val working = original.copyOf().also { it[10] = 99 }
        val schema2 = "{\"schema\":2,\"generation\":1,\"sourceSha256\":\"${snapshot.id}\"," +
            "\"sourceSize\":${original.size},\"sourceName\":\"legacy.zip\",\"sourceUri\":null," +
            "\"archive\":true,\"packagePath\":\"saves/ML00000000/data.bin\",\"payloadSize\":${original.size}," +
            "\"transfer\":123,\"salaryCap\":456,\"workingSha256\":\"${Hashing.sha256(working)}\"," +
            "\"applied\":true,\"updatedAt\":7}"
        File(sessionDir, "CURRENT").writeText(schema2)
        val genDir = File(sessionDir, "generations/1").apply { mkdirs() }
        File(genDir, "working.bin").writeBytes(working)
        val loaded2 = store.load()
        assertTrue("schema 2 load was $loaded2", loaded2 is SessionStore.Load.Ok)
        loaded2 as SessionStore.Load.Ok
        assertTrue(loaded2.session.careers.isEmpty())
        assertEquals("saves/ML00000000/data.bin", loaded2.session.packagePath)
        assertEquals(123L, loaded2.session.transfer)

        // A schema 3 record with the legacy commit API writes and loads as before.
        val legacy = SessionStore.Session(
            sourceSha256 = snapshot.id,
            sourceSize = original.size.toLong(),
            sourceName = "legacy.zip",
            sourceUri = null,
            archive = true,
            packagePath = "saves/ML00000000/data.bin",
            payloadSize = working.size.toLong(),
            transfer = 123L,
            salaryCap = 456L,
            workingSha256 = Hashing.sha256(working),
            applied = true,
            updatedAt = 8L
        )
        val outcome = store.commit(store.nextGeneration(), legacy, working)
        assertTrue(outcome is SessionStore.Outcome.Committed)
        val loaded3 = store.load() as SessionStore.Load.Ok
        assertTrue(loaded3.session.careers.isEmpty())
        assertEquals("saves/ML00000000/data.bin", loaded3.session.packagePath)
        assertTrue(working.contentEquals(store.loadWorking(loaded3.generation, legacy.workingSha256!!)))

        // And a schema 4 batch record after the legacy ones.
        val (ml, bal, _) = realPackages()
        val mlWorking = ml.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(mlWorking, MlBudget.PES2017.read(ml.bytes)!!.transfer + 50_000L, MlBudget.PES2017.read(ml.bytes)!!.salaryCap))
        val batch = batchSession(snapshot.id, original.size.toLong(), ml, bal, mlWorking, null)
        store.commitBatch(
            store.nextGeneration(),
            batch,
            mapOf("PES2017:MASTER_LEAGUE:ML00000000" to mlWorking)
        )
        val loaded4 = store.load() as SessionStore.Load.Ok
        assertEquals(2, loaded4.session.careers.size)
    }
}
