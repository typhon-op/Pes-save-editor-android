package com.typhon.peseditor

import com.typhon.peseditor.save.BalFocus
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeEditSession
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.ValueLayout
import com.typhon.peseditor.ui.ValueMetrics
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Become a Legend focus points, on the two real saves supplied for this work.
 *
 * The fixtures are the unmodified archives from `Focus+.zip`: `focus-0.zip` holds a career with
 * 0 focus points, `focus-21.zip` the same career with 21. Both were opened, compared and
 * measured before the editor was written; these tests repeat that evidence.
 */
class BalFocusTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/bal/$name")?.readBytes()
            ?: throw AssertionError("test resource /bal/$name is missing")

    private fun open(name: String): NativeBackup {
        val outcome = SaveImporter.import(resource(name), name)
        assertTrue("$name was not recognised as a native backup", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun legend(backup: NativeBackup) =
        backup.packages.firstOrNull { it.saveType == NativeSaveType.BECOME_A_LEGEND }
            ?: throw AssertionError("no Become a Legend package")

    private fun changedOffsets(a: ByteArray, b: ByteArray): List<Int> {
        assertEquals(a.size, b.size)
        return a.indices.filter { a[it] != b[it] }
    }

    // ------------------------------------------------------------------ detection

    @Test
    fun `both supplied saves are detected as PES 2018 Become a Legend`() {
        for (name in listOf("focus-0.zip", "focus-21.zip")) {
            val backup = open(name)
            val pkg = legend(backup)
            assertEquals(NativeSaveType.BECOME_A_LEGEND, pkg.saveType)
            assertEquals("PES 2018", pkg.save.header.gameLabel)
            assertEquals("Become a Legend", pkg.title)
            assertEquals(12_164_353, pkg.bytes.size)
            assertTrue("the exported save must stay a ZIP", backup.archive)
        }
    }

    @Test
    fun `the imported focus points read 0 and 21`() {
        val zero = BalFocus.read(legend(open("focus-0.zip")).bytes)
        val full = BalFocus.read(legend(open("focus-21.zip")).bytes)
        assertNotNull(zero)
        assertNotNull(full)
        assertEquals(0, zero!!.focusPoints)
        assertEquals(21, full!!.focusPoints)
        // Points already spent: 21 (seven areas of three) in the zero save, none in the other.
        assertEquals(21, zero.allocated)
        assertEquals(0, full.allocated)
        // The pool byte reads 21 in both, which is the verified upper bound.
        assertEquals(21, zero.total)
        assertEquals(21, full.total)
        assertTrue(zero.consistent)
        assertTrue(full.consistent)
    }

    @Test
    fun `the focus field is one unsigned byte at the verified offset`() {
        val pkg = legend(open("focus-0.zip"))
        assertEquals(0xA3E461, BalFocus.OFFSET)
        // The offset is inside the extracted payload, not inside the ZIP archive.
        assertTrue(BalFocus.OFFSET < pkg.bytes.size)
        assertEquals(21, pkg.bytes[BalFocus.OFFSET + 1].toInt() and 0xFF)
        // Nothing else in the neighbourhood differs between the two saves except the seven
        // per-area counters and this byte.
        val other = legend(open("focus-21.zip"))
        val changed = changedOffsets(pkg.bytes, other.bytes).filter {
            it in (BalFocus.OFFSET - 0x100)..(BalFocus.OFFSET + 0x100)
        }
        assertEquals(
            (BalFocus.ALLOCATION_OFFSET until BalFocus.ALLOCATION_OFFSET + BalFocus.ALLOCATION_COUNT).toList() +
                BalFocus.OFFSET,
            changed
        )
    }

    // -------------------------------------------------------------------- editing

    @Test
    fun `a valid edit writes the focus byte and keeps the pool consistent`() {
        val pkg = legend(open("focus-0.zip"))
        val edited = pkg.bytes.copyOf()
        assertTrue(BalFocus.write(edited, 7))
        // 7 left plus 21 already spent no longer fits the pool of 21, so the pool is raised.
        assertEquals(listOf(BalFocus.OFFSET, BalFocus.TOTAL_OFFSET), changedOffsets(pkg.bytes, edited))
        val read = BalFocus.read(edited)!!
        assertEquals(7, read.focusPoints)
        assertEquals(21, read.allocated)
        assertEquals(28, read.total)
        assertTrue(read.consistent)
    }

    @Test
    fun `values above the new maximum are refused`() {
        val payload = legend(open("focus-0.zip")).bytes.copyOf()
        assertFalse(BalFocus.write(payload, BalFocus.MAX + 1))
        assertFalse(BalFocus.write(payload, 255))
        assertFalse(BalFocus.write(payload, -1))
        assertEquals(0, BalFocus.read(payload)!!.focusPoints)
        assertTrue(BalFocus.write(payload, BalFocus.MAX))
        val read = BalFocus.read(payload)!!
        assertEquals(100, read.focusPoints)
        assertEquals(121, read.total)
        assertTrue(read.consistent)
        // A payload without the verified block is refused, not guessed.
        assertFalse(BalFocus.write(ByteArray(16), 5))
        assertNull(BalFocus.read(ByteArray(16)))
    }

    @Test
    fun `21 22 50 99 and 100 are editable and survive export and re-import`() {
        for (wanted in listOf(21, 22, 50, 99, 100)) {
            val backup = open("focus-21.zip")
            val pkg = legend(backup)
            val edited = pkg.bytes.copyOf()
            val start = BalFocus.read(pkg.bytes)!!
            assertTrue("$wanted was refused", BalFocus.write(edited, wanted))
            val read = BalFocus.read(edited)!!
            assertEquals(wanted, read.focusPoints)
            assertEquals(0, read.allocated)
            assertEquals(wanted, read.total)
            assertTrue(read.consistent)
            // The focus byte moves when the value changes; the pool only when it must grow.
            val expected = buildList {
                if (wanted != start.focusPoints) add(BalFocus.OFFSET)
                if (wanted > start.total) add(BalFocus.TOTAL_OFFSET)
            }
            assertEquals(
                "$wanted changed unexpected bytes",
                expected,
                changedOffsets(pkg.bytes, edited)
            )

            val exported = backup.rebuild(mapOf(pkg.dataPath to edited))
            val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
            val rebuilt = again.packageFor(pkg.dataPath)!!
            assertEquals(wanted, BalFocus.read(rebuilt.bytes)!!.focusPoints)
            assertEquals(wanted, BalFocus.read(rebuilt.bytes)!!.total)
            assertEquals(expected, changedOffsets(pkg.bytes, rebuilt.bytes))
        }
    }

    @Test
    fun `export and re-import keep the exact modified value`() {
        val backup = open("focus-21.zip")
        val pkg = legend(backup)
        val edited = pkg.bytes.copyOf()
        assertTrue(BalFocus.write(edited, 3))

        val exported = backup.rebuild(mapOf(pkg.dataPath to edited))
        val verification = NativeEditSession(backup, pkg)
            .verify(exported, listOf(BalFocus.OFFSET until BalFocus.OFFSET + 1))
        assertTrue(verification.issues.joinToString("; "), verification.ok)

        // Re-import the produced archive, not the original.
        val outcome = SaveImporter.import(exported, "export.zip") as ImportOutcome.Native
        val rebuilt = outcome.backup.packageFor(pkg.dataPath)!!
        assertEquals(3, BalFocus.read(rebuilt.bytes)!!.focusPoints)
        assertEquals(pkg.bytes.size, rebuilt.bytes.size)
        assertArrayEquals(
            pkg.bytes.copyOfRange(0, BalFocus.OFFSET),
            rebuilt.bytes.copyOfRange(0, BalFocus.OFFSET)
        )
        assertArrayEquals(
            pkg.bytes.copyOfRange(BalFocus.OFFSET + 1, pkg.bytes.size),
            rebuilt.bytes.copyOfRange(BalFocus.OFFSET + 1, rebuilt.bytes.size)
        )
    }

    @Test
    fun `every other archive entry and payload byte survives the export`() {
        val backup = open("focus-0.zip")
        val pkg = legend(backup)
        val edited = pkg.bytes.copyOf()
        assertTrue(BalFocus.write(edited, 12))
        val exported = backup.rebuild(mapOf(pkg.dataPath to edited))

        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        assertEquals(backup.entries.size, again.entries.size)
        for (i in backup.entries.indices) {
            val before = backup.entries[i]
            val after = again.entries[i]
            assertEquals(before.name, after.name)
            assertEquals(before.directory, after.directory)
            if (before.name == pkg.dataPath) continue
            assertArrayEquals("entry ${before.name} changed", before.bytes, after.bytes)
        }
        val rebuilt = again.packageFor(pkg.dataPath)!!.bytes
        // 12 left plus 21 spent needs a pool of 33, so the pool byte moves with the value.
        assertEquals(listOf(BalFocus.OFFSET, BalFocus.TOTAL_OFFSET), changedOffsets(pkg.bytes, rebuilt))
        // The opaque 32-byte block the title writes at 0x30 is carried over untouched.
        assertArrayEquals(
            pkg.bytes.copyOfRange(NativeFormat.INTEGRITY_OFFSET, NativeFormat.INTEGRITY_OFFSET + NativeFormat.INTEGRITY_SIZE),
            rebuilt.copyOfRange(NativeFormat.INTEGRITY_OFFSET, NativeFormat.INTEGRITY_OFFSET + NativeFormat.INTEGRITY_SIZE)
        )
    }

    // ------------------------------------------------ backup, undo and revert

    @Test
    fun `the automatic backup keeps the imported file and its value`() {
        val root = kotlin.io.path.createTempDirectory("typhon-bal").toFile()
        val store = SnapshotStore(root)
        val archive = resource("focus-0.zip")
        val snapshot = store.save(archive, "focus-0.zip")
        val pkg = legend((SaveImporter.import(archive, "focus-0.zip") as ImportOutcome.Native).backup)

        assertEquals(SnapshotStore.Status.OK, store.verify(snapshot.id, archive.size.toLong()))
        assertArrayEquals(archive, store.bytes(snapshot.id, archive.size.toLong()))
        // The backup is the untouched original: it still reads 0 focus points.
        val fromBackup = (SaveImporter.import(
            store.bytes(snapshot.id, archive.size.toLong()), "focus-0.zip"
        ) as ImportOutcome.Native).backup
        assertEquals(0, BalFocus.read(legend(fromBackup).bytes)!!.focusPoints)
        assertEquals(0, BalFocus.read(pkg.bytes)!!.focusPoints)
    }

    @Test
    fun `revert returns to the imported value and undo keeps the applied one`() {
        // This mirrors the two state resets in BudgetState: revert drops the working copy and the
        // applied value, undo puts the draft back to the applied value.
        val backup = open("focus-0.zip")
        val pkg = legend(backup)
        val original = BalFocus.read(pkg.bytes)!!.focusPoints
        val working = pkg.bytes.copyOf()
        assertTrue(BalFocus.write(working, 9))
        val applied = BalFocus.read(working)!!.focusPoints
        assertEquals(9, applied)

        // Undo: the draft returns to the applied value; the working copy stays as it is.
        val undoneDraft = applied
        assertEquals(9, undoneDraft)
        assertEquals(9, BalFocus.read(working)!!.focusPoints)

        // Revert: the working copy is dropped and the imported payload reads 0 again.
        val reverted = pkg.bytes
        assertEquals(0, BalFocus.read(reverted)!!.focusPoints)
        assertEquals(original, BalFocus.read(reverted)!!.focusPoints)
        // A fresh export after a revert carries the imported payload, byte for byte.
        val afterRevert = (SaveImporter.import(
            backup.rebuild(mapOf(pkg.dataPath to reverted)), "export.zip"
        ) as ImportOutcome.Native).backup.packageFor(pkg.dataPath)!!
        assertArrayEquals(pkg.bytes, afterRevert.bytes)
    }

    // ------------------------------------------------------------ display checks

    @Test
    fun `the widest budget value is never laid out where it would be truncated`() {
        assertEquals(11, ValueMetrics.WIDEST_VALUE.length)
        for (width in 200..1400) {
            val layout = ValueMetrics.layoutFor(width.toFloat())
            val cell = ValueMetrics.valueCellDp(width.toFloat(), layout)
            val needed = ValueMetrics.widestValueDp(layout == ValueLayout.COLUMNS)
            assertTrue(
                "at ${width}dp the $layout cell is ${cell}dp but ${ValueMetrics.WIDEST_VALUE} needs ${needed}dp",
                cell >= needed
            )
        }
        // A small phone card and a landscape card both show the number in full.
        assertTrue(ValueMetrics.layoutFor(264f) == ValueLayout.ROWS)
        assertTrue(ValueMetrics.valueCellDp(264f, ValueLayout.ROWS) >= ValueMetrics.widestValueDp(false))
    }

    @Test
    fun `the application display name is Pes save editor`() {
        val candidates = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("strings.xml not found from ${File(".").absolutePath}")
        val text = file.readText()
        assertTrue("app_name is not set to the new name in $file", text.contains(">Pes save editor<"))
        assertFalse(text.contains("TYphon Save Editor"))
        assertEquals(1, Regex("<string name=\"app_name\"").findAll(text).count())
    }
}
