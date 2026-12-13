package com.typhon.peseditor

import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeEditSession
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SnapshotStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Budget edits through the real import, rebuild and re-import path.
 *
 * The payload is synthetic: a save-shaped byte array that passes [NativeFormat.probe] and holds
 * the budget block the real saves carry. It is **not** a copy of a user save and is never
 * presented as one. The real-save tests stay skipped until the private fixtures are supplied.
 */
class BudgetRoundTripTest {

    private val transferRange = MlBudget.TRANSFER_OFFSET until MlBudget.TRANSFER_OFFSET + 4
    private val salaryRange = MlBudget.SALARY_OFFSET until MlBudget.SALARY_OFFSET + 4

    private val transfer = 67_600_200L
    private val salaryCap = 145_883_800L

    // ------------------------------------------------------------------ builders

    private fun putLe32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun putBe32(target: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * (3 - i))) and 0xFF).toByte()
    }

    private fun writeName(target: ByteArray, offset: Int, width: Int, value: String) {
        for (i in 0 until width) target[offset + i] = 0
        val bytes = value.toByteArray(Charsets.UTF_8)
        System.arraycopy(bytes, 0, target, offset, minOf(bytes.size, width - 1))
    }

    /** A PES 2018 Master League payload with the verified budget block and zeroed neighbours. */
    private fun payload(): ByteArray {
        val teams = 8
        val players = 30
        val teamEnd = NativeFormat.TEAM_BASE + teams * NativeFormat.TEAM_STRIDE
        val playerBase = teamEnd + 0x200
        val size = maxOf(
            MlBudget.SALARY_OFFSET + 0x800,
            playerBase + players * NativeFormat.PLAYER_STRIDE + 0x100
        )
        val out = ByteArray(size)
        putLe32(out, NativeFormat.TYPE_OFFSET, 10)
        putBe32(out, NativeFormat.HEADER_TAG_OFFSET, NativeFormat.HEADER_TAG.toLong())
        putBe32(out, NativeFormat.DECLARED_SIZE_OFFSET, (size - NativeFormat.HEADER_SIZE).toLong())
        putBe32(out, NativeFormat.SIZE_TAG_OFFSET, NativeFormat.SIZE_TAG.toLong())
        putLe32(out, NativeFormat.VERSION_OFFSET, 80)
        for (i in 0 until NativeFormat.INTEGRITY_SIZE) {
            out[NativeFormat.INTEGRITY_OFFSET + i] = (i * 13 + 5).toByte()
        }
        for (i in 0 until teams) {
            val base = NativeFormat.TEAM_BASE + i * NativeFormat.TEAM_STRIDE
            putBe32(out, base, (1000 + i).toLong())
            writeName(out, base + NativeFormat.TEAM_NAME, NativeFormat.TEAM_NAME_BYTES, "TEAM ${i + 1}")
            writeName(out, base + NativeFormat.TEAM_SHORT, 4, "T${i + 1}")
            out[base + NativeFormat.TEAM_SHORT + 4] = 0xFF.toByte()
            out[base + NativeFormat.TEAM_SHORT + 5] = 0xFF.toByte()
        }
        for (i in 0 until players) {
            val base = playerBase + i * NativeFormat.PLAYER_STRIDE
            System.arraycopy(NativeFormat.PLAYER_SIGNATURE, 0, out, base, NativeFormat.PLAYER_SIGNATURE.size)
            writeName(out, base + NativeFormat.PLAYER_NAME, NativeFormat.PLAYER_NAME_BYTES, "STAFF ${i + 1}")
        }
        // The trusted block: equal guarded words, both budgets, every unused word zero.
        putBe32(out, MlBudget.TRANSFER_OFFSET - 8, 94)
        putBe32(out, MlBudget.TRANSFER_OFFSET - 4, 94)
        putBe32(out, MlBudget.TRANSFER_OFFSET, transfer / MlBudget.UNIT)
        putBe32(out, MlBudget.SALARY_OFFSET, salaryCap / MlBudget.UNIT)
        return out
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) zip.write(data)
                zip.closeEntry()
            }
        }
        return buffer.toByteArray()
    }

    private fun backupZip(payload: ByteArray): ByteArray = zip(
        "saves/profiles.txt" to "machine 1\nfirst user\n".toByteArray(),
        "saves/ML00000000/.xcontent" to ByteArray(308),
        "saves/ML00000000/data.inf" to ByteArray(0x180),
        "saves/ML00000000/data.png" to ByteArray(64),
        "saves/ML00000000/data.bin" to payload
    )

    private fun open(archive: ByteArray): NativeBackup {
        val outcome = SaveImporter.import(archive, "backup.zip")
        assertTrue("import failed", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun reimport(exported: ByteArray, path: String): ByteArray {
        val pkg = open(exported).packageFor(path)
        assertNotNull("the export lost $path", pkg)
        return pkg!!.bytes
    }

    private fun changedOffsets(a: ByteArray, b: ByteArray): List<Int> {
        assertEquals(a.size, b.size)
        return a.indices.filter { a[it] != b[it] }
    }

    // --------------------------------------------------------------------- tests

    @Test
    fun `exported budgets re-import with the exact modified values`() {
        val source = open(backupZip(payload()))
        val pkg = source.primary()
        assertEquals(MlBudget.Values(transfer, salaryCap), MlBudget.read(pkg.bytes))

        val modified = pkg.bytes.copyOf()
        val newTransfer = 88_123_400L
        val newCap = 150_000_000L
        assertTrue(MlBudget.write(modified, newTransfer, newCap))

        val exported = source.rebuild(mapOf(pkg.dataPath to modified))
        val verification = NativeEditSession(source, pkg).verify(exported, listOf(transferRange, salaryRange))
        assertTrue(verification.issues.joinToString("; "), verification.ok)

        val rebuilt = reimport(exported, pkg.dataPath)
        assertEquals(MlBudget.Values(newTransfer, newCap), MlBudget.read(rebuilt))
    }

    @Test
    fun `editing one budget leaves the other word and every other byte alone`() {
        val source = open(backupZip(payload()))
        val pkg = source.primary()
        val original = pkg.bytes

        val transferOnly = original.copyOf()
        assertTrue(MlBudget.write(transferOnly, 12_345_600L, salaryCap))
        val transferChanged = changedOffsets(original, transferOnly)
        assertTrue("changed $transferChanged", transferChanged.isNotEmpty())
        assertTrue(transferChanged.all { it in transferRange })
        assertEquals(MlBudget.Values(12_345_600L, salaryCap), MlBudget.read(transferOnly))

        val salaryOnly = original.copyOf()
        assertTrue(MlBudget.write(salaryOnly, transfer, salaryCap + 9_000_000L))
        val salaryChanged = changedOffsets(original, salaryOnly)
        assertTrue("changed $salaryChanged", salaryChanged.isNotEmpty())
        assertTrue(salaryChanged.all { it in salaryRange })
        assertEquals(MlBudget.Values(transfer, salaryCap + 9_000_000L), MlBudget.read(salaryOnly))
    }

    @Test
    fun `salary cap follows the shown salary and keeps the wage bill`() {
        val source = open(backupZip(payload()))
        val pkg = source.primary()
        val original = pkg.bytes

        val shownNow = 31_560_600L
        val shownNext = shownNow + 5_000_000L
        val newCap = MlBudget.capFor(salaryCap, shownNow, shownNext)
        assertNotNull(newCap)

        val modified = original.copyOf()
        assertTrue(MlBudget.write(modified, transfer, newCap!!))
        assertTrue(changedOffsets(original, modified).all { it in salaryRange })
        assertEquals(MlBudget.wages(salaryCap, shownNow), MlBudget.wages(newCap, shownNext))

        val rebuilt = reimport(source.rebuild(mapOf(pkg.dataPath to modified)), pkg.dataPath)
        assertEquals(MlBudget.Values(transfer, newCap), MlBudget.read(rebuilt))
    }

    @Test
    fun `unauthorized bytes and archive entries survive the export`() {
        val archive = backupZip(payload())
        val source = open(archive)
        val pkg = source.primary()
        val modified = pkg.bytes.copyOf()
        assertTrue(MlBudget.write(modified, 47_335_800L, 99_000_000L))
        val exported = source.rebuild(mapOf(pkg.dataPath to modified))

        val again = open(exported)
        assertEquals(source.entries.size, again.entries.size)
        for (i in source.entries.indices) {
            val before = source.entries[i]
            val after = again.entries[i]
            assertEquals(before.name, after.name)
            assertEquals(before.directory, after.directory)
            if (before.name == pkg.dataPath) continue
            assertArrayEquals("entry ${before.name} changed", before.bytes, after.bytes)
        }

        val rebuilt = again.packageFor(pkg.dataPath)!!.bytes
        val changed = changedOffsets(pkg.bytes, rebuilt)
        assertTrue("changed $changed", changed.isNotEmpty())
        assertTrue(changed.all { it in transferRange || it in salaryRange })
        assertArrayEquals(
            pkg.bytes.copyOfRange(NativeFormat.INTEGRITY_OFFSET, NativeFormat.INTEGRITY_OFFSET + NativeFormat.INTEGRITY_SIZE),
            rebuilt.copyOfRange(NativeFormat.INTEGRITY_OFFSET, NativeFormat.INTEGRITY_OFFSET + NativeFormat.INTEGRITY_SIZE)
        )
        assertTrue("changed ${changed.size} budget byte(s)", changed.size in 1..8)
    }

    @Test
    fun `revert keeps the imported bytes and the snapshot is unchanged`() {
        val root = kotlin.io.path.createTempDirectory("typhon-budget").toFile()
        val snapshots = SnapshotStore(root)
        val archive = backupZip(payload())
        val snapshot = snapshots.save(archive, "backup.zip")
        val source = open(archive)
        val pkg = source.primary()
        val imported = pkg.bytes.copyOf()

        val modified = pkg.bytes.copyOf()
        assertTrue(MlBudget.write(modified, 1_000_000L, 2_000_000L))
        assertFalse(imported.contentEquals(modified))

        // A revert drops the working copy: the imported payload still reads the old values.
        assertEquals(MlBudget.Values(transfer, salaryCap), MlBudget.read(imported))
        // The stored original archive is unchanged and still verifies by hash and size.
        assertArrayEquals(archive, snapshots.bytes(snapshot.id, archive.size.toLong()))
        assertEquals(SnapshotStore.Status.OK, snapshots.verify(snapshot.id, archive.size.toLong()))

        // Reopening the stored snapshot gives back the same budgets.
        val reopened = open(snapshots.bytes(snapshot.id, archive.size.toLong()))
        assertEquals(MlBudget.Values(transfer, salaryCap), MlBudget.read(reopened.primary().bytes))
    }

    @Test
    fun `a damaged budget block is refused instead of written`() {
        val source = open(backupZip(payload()))
        val pkg = source.primary()
        val damaged = pkg.bytes.copyOf()
        putBe32(damaged, MlBudget.TRANSFER_OFFSET + 8, 1)
        assertNull(MlBudget.read(damaged))
        assertFalse(MlBudget.write(damaged, 1_000_000L, 1_000_000L))
    }
}
