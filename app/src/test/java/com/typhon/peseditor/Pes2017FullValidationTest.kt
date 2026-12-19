package com.typhon.peseditor

import com.typhon.peseditor.export.ExportArchiveBuilder
import com.typhon.peseditor.save.ExportCheck
import com.typhon.peseditor.save.ExportExpectation
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Host-side validation of PES 2017 Master League budgets on the real supplied saves.
 *
 * Payload fixtures:
 *  - `pes17problem` gz fixtures: the original problem archive (`saves/ML00000000`, `ML00000001`, `ML00000002`).
 *  - `pes17two` gz fixtures: the PES 2017 archive inside `Two saves .zip` (`ML00000000`, `ML00000001`).
 *
 * The archive tests also read the complete supplied archives when they are present on the host
 * (set `-Dpes17problem.archive=...` / `-Dpes17two.archive=...` or use the default /tmp paths).
 * They exercise the production importer, budget writer, archive rebuild, archive verifier,
 * export check and re-import path. They do not run the Android UI.
 */
class Pes2017FullValidationTest {

    private val transferRange = MlBudget.TRANSFER_OFFSET_2017 until MlBudget.TRANSFER_OFFSET_2017 + 4
    private val salaryRange = MlBudget.SALARY_OFFSET_2017 until MlBudget.SALARY_OFFSET_2017 + 4
    private val budgetRanges = listOf(transferRange, salaryRange)

    private fun payload(path: String): ByteArray {
        val stream = javaClass.getResourceAsStream(path)
            ?: throw AssertionError("test resource $path is missing")
        return GZIPInputStream(stream).use { it.readBytes() }
    }

    private fun changedOffsets(a: ByteArray, b: ByteArray): List<Int> {
        assertEquals(a.size, b.size)
        return a.indices.filter { a[it] != b[it] }
    }

    private fun hex(offsets: List<Int>): String =
        offsets.joinToString(", ") { "0x${it.toString(16)}" }

    private fun open(bytes: ByteArray): NativeBackup {
        val outcome = SaveImporter.import(bytes, "pes17.zip")
        assertTrue("archive was not recognised as native", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun entryNames(zip: ByteArray): List<String> {
        val names = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(zip)).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                names.add(entry.name)
                stream.closeEntry()
            }
        }
        return names
    }

    private fun validateCareer(
        label: String,
        dir: String,
        name: String,
        originalValues: MlBudget.Values,
        newTransfer: Long,
        newSalaryCap: Long
    ) {
        val original = payload("/$dir/$name.bin.gz")
        val guardBefore = MlBudget.u32(original, MlBudget.TRANSFER_OFFSET_2017 - 8)
        val guardBefore2 = MlBudget.u32(original, MlBudget.TRANSFER_OFFSET_2017 - 4)

        // 1. Read both values from the untouched real payload.
        val start = MlBudget.PES2017.read(original)
        assertNotNull("$label $name budget block was not recognised", start)
        assertEquals("$label $name original values", originalValues, start)

        // 2. Apply only a new Transfer Budget.
        val afterTransfer = original.copyOf()
        assertTrue("$label $name transfer write rejected", MlBudget.PES2017.writeTransfer(afterTransfer, newTransfer))
        val transferChanged = changedOffsets(original, afterTransfer)
        assertTrue("$label $name transfer changed nothing", transferChanged.isNotEmpty())
        assertTrue(
            "$label $name transfer changed bytes outside the transfer word: ${hex(transferChanged)}",
            transferChanged.all { it in transferRange }
        )
        assertArrayEquals(
            "$label $name salary word moved during transfer-only edit",
            original.copyOfRange(salaryRange.first, salaryRange.last + 1),
            afterTransfer.copyOfRange(salaryRange.first, salaryRange.last + 1)
        )
        val readAfterTransfer = MlBudget.PES2017.read(afterTransfer.copyOf())
        assertEquals(
            "$label $name read-back after transfer edit",
            MlBudget.Values(newTransfer, originalValues.salaryCap),
            readAfterTransfer
        )

        // 3. Apply only a new Salary Budget on top of the edited payload.
        val afterSalary = afterTransfer.copyOf()
        assertTrue("$label $name salary write rejected", MlBudget.PES2017.writeSalary(afterSalary, newSalaryCap))
        val salaryChanged = changedOffsets(afterTransfer, afterSalary)
        assertTrue("$label $name salary changed nothing", salaryChanged.isNotEmpty())
        assertTrue(
            "$label $name salary changed bytes outside the salary word: ${hex(salaryChanged)}",
            salaryChanged.all { it in salaryRange }
        )
        val totalChanged = changedOffsets(original, afterSalary)
        assertTrue(
            "$label $name changed bytes outside both budget words: ${hex(totalChanged)}",
            totalChanged.all { it in transferRange || it in salaryRange }
        )

        // 4. Reopen the edited payload from a fresh array and verify both values.
        val reopened = MlBudget.PES2017.read(afterSalary.copyOf())
        assertEquals(
            "$label $name reopened values",
            MlBudget.Values(newTransfer, newSalaryCap),
            reopened
        )
        assertEquals(guardBefore, MlBudget.u32(afterSalary, MlBudget.TRANSFER_OFFSET_2017 - 8))
        assertEquals(guardBefore2, MlBudget.u32(afterSalary, MlBudget.TRANSFER_OFFSET_2017 - 4))
        for (gap in intArrayOf(4, 8, 12, 16, 20)) {
            assertEquals(
                "$label $name gap word +$gap moved",
                0L,
                MlBudget.u32(afterSalary, MlBudget.TRANSFER_OFFSET_2017 + gap)
            )
        }

        // 5. Writing both values in one call produces the same payload.
        val both = original.copyOf()
        assertTrue("$label $name combined write rejected", MlBudget.PES2017.write(both, newTransfer, newSalaryCap))
        assertArrayEquals("$label $name combined write differs from sequential writes", afterSalary, both)
        assertEquals(
            "$label $name combined write read-back",
            MlBudget.Values(newTransfer, newSalaryCap),
            MlBudget.PES2017.read(both)
        )

        println(
            "$label $name original=${originalValues.transfer}/${originalValues.salaryCap} " +
                "new=$newTransfer/$newSalaryCap " +
                "transferOffsets=[${hex(transferChanged)}] salaryOffsets=[${hex(salaryChanged)}] " +
                "allOffsets=[${hex(totalChanged)}]"
        )
    }

    private fun locateArchive(property: String, env: String, candidates: List<String>): File? {
        val named = System.getProperty(property) ?: System.getenv(env)
        if (!named.isNullOrBlank()) {
            val file = File(named)
            return if (file.isFile) file else null
        }
        return candidates.map(::File).firstOrNull { it.isFile }
    }

    private fun validateArchive(
        label: String,
        archive: ByteArray,
        expected: Map<String, MlBudget.Values>,
        edits: Map<String, MlBudget.Values>
    ) {
        val snapshot = archive.copyOf()
        val backup = open(archive)
        val namesBefore = entryNames(archive)
        println("$label archive entries=${namesBefore.size}")

        for ((name, wanted) in expected) {
            val path = "saves/$name/data.bin"
            val pkg = backup.packageFor(path)
            assertNotNull("$label missing package $path", pkg)
            assertEquals("$label package type $path", NativeSaveType.MASTER_LEAGUE, pkg!!.saveType)
            assertEquals("$label $name import read", wanted, MlBudget.PES2017.read(pkg.bytes))
        }

        for ((name, newValues) in edits) {
            val path = "saves/$name/data.bin"
            val originalPayload = backup.packageFor(path)!!.bytes
            val edited = originalPayload.copyOf()
            assertTrue(
                "$label $name combined write rejected",
                MlBudget.PES2017.write(edited, newValues.transfer, newValues.salaryCap)
            )
            val changed = changedOffsets(originalPayload, edited)
            assertTrue(
                "$label $name export changed bytes outside budget words: ${hex(changed)}",
                changed.all { it in transferRange || it in salaryRange }
            )

            val replacements = mapOf(path to edited)
            val exported = backup.rebuild(replacements)

            assertTrue("$label input archive bytes were mutated", archive.contentEquals(snapshot))
            assertNull(
                "$label $name production archive verification failed",
                backup.verifyArchive(exported, replacements)
            )
            assertNull(
                "$label $name production ZIP verification failed",
                ExportArchiveBuilder.verify(exported, replacements)
            )
            val expectation = ExportExpectation(
                game = PesGame.PES2017,
                saveType = NativeSaveType.MASTER_LEAGUE,
                dataPath = path,
                original = originalPayload,
                allowed = budgetRanges,
                budget = MlBudget.PES2017,
                expectedBudget = newValues
            )
            assertNull(
                "$label $name production export/re-import check failed",
                ExportCheck.verify(exported, listOf(expectation))
            )

            val namesAfter = entryNames(exported)
            assertEquals("$label $name entry count changed", namesBefore, namesAfter)

            val reimported = open(exported)
            for ((otherName, originalValues) in expected) {
                val otherPath = "saves/$otherName/data.bin"
                val reimportedPkg = reimported.packageFor(otherPath)
                assertNotNull("$label exported archive lost $otherPath", reimportedPkg)
                val expectedValues = if (otherName == name) newValues else originalValues
                assertEquals(
                    "$label $name export $otherName read-back",
                    expectedValues,
                    MlBudget.PES2017.read(reimportedPkg!!.bytes)
                )
                val originalOther = backup.packageFor(otherPath)!!.bytes
                if (otherName == name) {
                    val exportedChanged = changedOffsets(originalOther, reimportedPkg.bytes)
                    assertTrue(
                        "$label $name exported payload changed extra bytes: ${hex(exportedChanged)}",
                        exportedChanged.all { it in transferRange || it in salaryRange }
                    )
                    assertEquals("$label $name exported changed offsets", changed, exportedChanged)
                } else {
                    assertTrue(
                        "$label editing $name changed another career $otherName",
                        originalOther.contentEquals(reimportedPkg.bytes)
                    )
                }
            }

            // verifyArchive checked every non-edited entry, including BL, SYSTEM, .bak,
            // metadata, images and profiles, against the imported original archive.
            assertTrue("$label input archive bytes changed after export", archive.contentEquals(snapshot))
            println(
                "$label edit $name reimported with changed=[${hex(changed)}] " +
                    "entries=${namesAfter.size} otherEntriesIdentical=true"
            )
        }
    }

    @Test
    fun `ML00000000 from the original problem archive read write and reopen`() {
        validateCareer(
            "pes2017problem", "pes17problem", "ML00000000",
            MlBudget.Values(7_615_200L, 187_988_400L),
            12_345_600L, 55_555_500L
        )
    }

    @Test
    fun `ML00000001 from the original problem archive read write and reopen`() {
        validateCareer(
            "pes2017problem", "pes17problem", "ML00000001",
            MlBudget.Values(34_732_800L, 123_441_100L),
            35_732_800L, 127_441_100L
        )
    }

    @Test
    fun `ML00000002 from the original problem archive read write and reopen`() {
        validateCareer(
            "pes2017problem", "pes17problem", "ML00000002",
            MlBudget.Values(8_141_800L, 140_990_900L),
            9_141_800L, 144_990_900L
        )
    }

    @Test
    fun `ML00000000 from the two-saves PES 2017 archive read write and reopen`() {
        validateCareer(
            "pes17two", "pes17two", "ML00000000",
            MlBudget.Values(189_358_500L, 241_806_000L),
            190_358_500L, 245_806_000L
        )
    }

    @Test
    fun `ML00000001 from the two-saves PES 2017 archive read write and reopen`() {
        validateCareer(
            "pes17two", "pes17two", "ML00000001",
            MlBudget.Values(190_162_000L, 244_075_600L),
            191_162_000L, 248_075_600L
        )
    }

    @Test
    fun `original problem archive full export and re-import preserves every other entry`() {
        val file = locateArchive(
            "pes17problem.archive", "PES17PROBLEM_ARCHIVE",
            listOf("/tmp/pes2017/pes2017problem.zip")
        )
        assumeTrue("original PES 2017 problem archive is not present", file != null)
        validateArchive(
            "pes2017problem",
            file!!.readBytes(),
            linkedMapOf(
                "ML00000000" to MlBudget.Values(7_615_200L, 187_988_400L),
                "ML00000001" to MlBudget.Values(34_732_800L, 123_441_100L),
                "ML00000002" to MlBudget.Values(8_141_800L, 140_990_900L)
            ),
            linkedMapOf(
                "ML00000000" to MlBudget.Values(12_345_600L, 55_555_500L),
                "ML00000001" to MlBudget.Values(35_732_800L, 127_441_100L),
                "ML00000002" to MlBudget.Values(9_141_800L, 144_990_900L)
            )
        )
    }

    @Test
    fun `two-saves PES 2017 archive full export and re-import preserves every other entry`() {
        val file = locateArchive(
            "pes17two.archive", "PES17TWO_ARCHIVE",
            listOf("/tmp/dl/two/Pes 2017.zip")
        )
        assumeTrue("two-saves PES 2017 archive is not present", file != null)
        validateArchive(
            "pes17two",
            file!!.readBytes(),
            linkedMapOf(
                "ML00000000" to MlBudget.Values(189_358_500L, 241_806_000L),
                "ML00000001" to MlBudget.Values(190_162_000L, 244_075_600L)
            ),
            linkedMapOf(
                "ML00000000" to MlBudget.Values(190_358_500L, 245_806_000L),
                "ML00000001" to MlBudget.Values(191_162_000L, 248_075_600L)
            )
        )
    }
}
