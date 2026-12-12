package com.typhon.peseditor

import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeProbe
import com.typhon.peseditor.save.NativeSave
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveException
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.WorkspaceSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Regression tests for the save format itself, run against the real PES 2018 backup.
 *
 * They lock in the findings of the format audit (`docs/AUDIT.md`):
 *
 *  - the 632-byte table holds club **staff/management** entries, bound by the id stored at
 *    club record +0x1FC;
 *  - the record id is the u32 at record+0x10, *not* the record signature;
 *  - the Master League and Become a Legend contexts are detected independently;
 *  - a damaged or truncated payload is refused with a reason instead of half-decoding;
 *  - an edit rewrites only that field's bytes.
 */
class FixtureStructureTest {

    // --------------------------------------------------------------- fixtures

    private fun fixture(name: String): File {
        val candidates = listOf(
            File("fixtures/raw/$name"),
            File("../fixtures/raw/$name"),
            File("../../fixtures/raw/$name")
        )
        return candidates.firstOrNull { it.isFile } ?: candidates.first()
    }

    private fun require(name: String): File {
        val file = fixture(name)
        assumeTrue("fixture $name is not present", file.isFile && file.length() > 0)
        return file
    }

    private fun import(name: String): NativeBackup {
        val outcome = SaveImporter.import(require(name).readBytes(), name)
        assertTrue("archive must import as a native backup", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun pkg(backup: NativeBackup, type: NativeSaveType): NativePackage {
        val found = backup.packages.firstOrNull { it.saveType == type && !it.backupCopy }
        assertNotNull("no $type package in the backup", found)
        return found!!
    }

    // ------------------------------------------------- staff table semantics

    @Test
    fun `staff table is bound to the club that names it`() {
        val cases = listOf(
            "LIVERPOOL FC" to "KLOPP",
            "FC BARCELONA" to "ENRIQUE",
            "SL BENFICA" to "VIT"
        )
        val save = pkg(import("pes2018.zip"), NativeSaveType.MASTER_LEAGUE).save
        for ((club, staff) in cases) {
            val team = save.teams.firstOrNull { it.name == club }
            assertNotNull("must decode $club", team)
            assertTrue("$club must point at a staff entry", team!!.hasStaff)
            val entry = save.staffFor(team)
            assertNotNull("$club staff id 0x${team.staffId.toString(16)} is not in the table", entry)
            assertTrue(
                "$club is managed by '${entry!!.name}', expected a name containing $staff",
                entry.name.uppercase().contains(staff)
            )
            assertEquals("the club must map back from its staff", team, save.clubOf(entry))
        }
    }

    @Test
    fun `every staff reference resolves`() {
        val save = pkg(import("pes2018.zip"), NativeSaveType.MASTER_LEAGUE).save
        val bound = save.teams.count { it.hasStaff }
        assertEquals("clubs carrying a staff id", 502, bound)
        assertEquals(
            "every stored staff id must resolve to a record",
            bound,
            save.teams.count { save.staffFor(it) != null }
        )
        assertTrue("clubs without staff use a sentinel", save.teams.size > bound)
    }

    @Test
    fun `record id is the stored id, not the record signature`() {
        val save = pkg(import("pes2018.zip"), NativeSaveType.MASTER_LEAGUE).save
        val named = save.players.filter { it.name.isNotBlank() }
        assertTrue("must name most records", named.size >= 500)
        named.forEach { record ->
            assertNotEquals(
                "${record.name} still reports the 0x32 signature as its id",
                0x32323232L,
                record.id
            )
            assertEquals(
                "${record.name} id",
                NativeFormat.readBe32(save.bytes, record.offset + NativeFormat.PLAYER_ID),
                record.id
            )
        }
        val real = named.map { it.id }
            .filterNot { it == NativeFormat.ID_NO_STAFF || it == NativeFormat.ID_EMPTY }
        assertEquals("ids are unique", real.size, real.distinct().size)
    }

    @Test
    fun `staff table survives in both career contexts but the manager pair does not`() {
        val backup = import("pes2018.zip")
        val ml = WorkspaceSession(backup, pkg(backup, NativeSaveType.MASTER_LEAGUE))
        val bal = WorkspaceSession(backup, pkg(backup, NativeSaveType.BECOME_A_LEGEND))
        assertTrue("ML binds staff", ml.save.teams.any { ml.save.staffFor(it) != null })
        assertTrue("BAL binds staff", bal.save.teams.any { bal.save.staffFor(it) != null })
        assertTrue("ML has a manager pair", ml.managerRecords.isNotEmpty())
        assertTrue("BAL must not inherit the manager pair", bal.managerRecords.isEmpty())
    }

    // --------------------------------------------------- save type detection

    @Test
    fun `both career contexts are detected independently`() {
        val expected = listOf(
            NativeSaveType.MASTER_LEAGUE to 80,
            NativeSaveType.BECOME_A_LEGEND to 81
        )
        for ((type, marker) in expected) {
            val p = pkg(import("pes2018.zip"), type)
            assertEquals("$type", type, p.saveType)
            assertEquals("$type version marker", marker, p.save.header.versionMarker)
            assertEquals("$type game", GameProfile.PES2018, p.game)
        }
        val system = pkg(import("pes2018.zip"), NativeSaveType.SYSTEM)
        assertEquals(67, system.save.header.versionMarker)
        assertTrue("system data has no staff table", system.save.players.isEmpty())
    }

    @Test
    fun `system data is never treated as a career save`() {
        val system = pkg(import("pes2018.zip"), NativeSaveType.SYSTEM)
        assertNull(
            "system data must not expose a career mode",
            com.typhon.peseditor.save.CareerMode.forSaveType(system.saveType)
        )
    }

    @Test
    fun `a pes 2017 version marker is refused`() {
        val bytes = pkg(import("pes2018.zip"), NativeSaveType.MASTER_LEAGUE).bytes.copyOf()
        for (i in 0 until 4) bytes[NativeFormat.VERSION_OFFSET + i] = if (i == 0) 25 else 0
        val probe = NativeFormat.probe(bytes)
        assertTrue(probe is NativeProbe.Reject)
        assertTrue((probe as NativeProbe.Reject).reason.contains("PES 2017"))
    }

    // ------------------------------------------------ damaged / truncated files

    @Test
    fun `truncated payloads are rejected with a reason`() {
        val bytes = pkg(import("pes2018.zip"), NativeSaveType.MASTER_LEAGUE).bytes

        for (size in listOf(0, 0x20, 0x50, 0x60)) {
            val probe = NativeFormat.probe(bytes.copyOfRange(0, size))
            assertTrue("a $size-byte payload must be rejected by the probe", probe is NativeProbe.Reject)
            assertTrue((probe as NativeProbe.Reject).reason.isNotBlank())
        }

        for (size in listOf(0x570, 0x1000, 0x20000)) {
            val slice = bytes.copyOfRange(0, size)
            assertTrue("a $size-byte payload still has a readable header", NativeFormat.isNative(slice))
            val parsed = runCatching { NativeSave.parse(slice) }
            val error = parsed.exceptionOrNull()
            if (error != null) {
                assertTrue("a $size-byte payload must throw SaveException, got $error", error is SaveException)
            } else {
                assertTrue(
                    "a $size-byte payload must warn that its staff table is missing",
                    parsed.getOrThrow().notes.any { it.contains("No staff record table") }
                )
            }
        }
    }

    @Test
    fun `a short staff table is reported instead of silently accepted`() {
        val bytes = pkg(import("pes2018.zip"), NativeSaveType.MASTER_LEAGUE).bytes
        val tableBase = 0xC0890
        val slice = bytes.copyOfRange(0, tableBase + 20 * NativeFormat.PLAYER_STRIDE)
        val save = NativeSave.parse(slice)
        assertEquals("the club table must still decode", 503, save.teams.size)
        assertEquals(20, save.players.size)
        assertTrue(
            "the import notes must warn about the short table",
            save.notes.any { it.contains("Warning") && it.contains("staff record") }
        )
    }

    @Test
    fun `a broken header is rejected instead of half-decoded`() {
        val bytes = pkg(import("pes2018.zip"), NativeSaveType.MASTER_LEAGUE).bytes
        val broken = bytes.copyOf()
        broken[NativeFormat.HEADER_TAG_OFFSET] = 0x51
        val probe = NativeFormat.probe(broken)
        assertTrue(probe is NativeProbe.Reject)
        assertTrue((probe as NativeProbe.Reject).reason.contains("header"))

        val unknownVersion = bytes.copyOf()
        unknownVersion[NativeFormat.VERSION_OFFSET] = 99
        val second = NativeFormat.probe(unknownVersion)
        assertTrue(second is NativeProbe.Reject)
        assertTrue((second as NativeProbe.Reject).reason.contains("version"))
    }

    // ------------------------------------------------------------ round trips

    @Test
    fun `master league completes import edit export and re-import`() {
        val backup = import("pes2018.zip")
        val target = pkg(backup, NativeSaveType.MASTER_LEAGUE)
        val session = WorkspaceSession(backup, target)
        val original = target.bytes.copyOf()
        val staffCount = session.players.size
        val club = session.teams.first()
        val originalName = club.name
        assertTrue("must decode clubs", session.teams.size >= 503)
        assertTrue("must decode staff", staffCount >= 600)

        assertNull(session.setTeamName(club.index, "MILESTONE 150"))
        assertEquals("MILESTONE 150", club.name)

        val exported = session.buildExport()
        val check = session.verify(exported)
        assertTrue("export verification: ${check.issues.joinToString()}", check.ok)

        val reopened = SaveImporter.import(exported, "export.zip") as ImportOutcome.Native
        val again = reopened.backup.packageFor(target.dataPath)
        assertNotNull("the export no longer holds ${target.dataPath}", again)
        assertEquals("exported save type", NativeSaveType.MASTER_LEAGUE, again!!.saveType)
        assertEquals("exported game", GameProfile.PES2018, again.save.game)
        assertEquals("edited club name", "MILESTONE 150", again.save.teams.first().name)
        assertEquals("staff count", staffCount, again.save.players.size)
        assertEquals("original name preserved as the undo value", originalName, club.originalName)

        val allowed = session.save.editedRanges()
        val outside = original.indices.count { i ->
            original[i] != again.bytes[i] && allowed.none { i in it }
        }
        assertEquals("bytes changed outside the edited field", 0, outside)

        assertTrue("the imported payload was modified in memory", original.contentEquals(session.save.bytes))
        assertTrue(
            "the 0x30 integrity block must be preserved",
            original.copyOfRange(0x30, 0x50).contentEquals(again.bytes.copyOfRange(0x30, 0x50))
        )
    }

    @Test
    fun `staff edit in master league leaves every other club untouched`() {
        val backup = import("pes2018.zip")
        val target = pkg(backup, NativeSaveType.MASTER_LEAGUE)
        val session = WorkspaceSession(backup, target)
        val original = target.bytes.copyOf()

        val liverpool = session.teams.first { it.name == "LIVERPOOL FC" }
        val staff = session.save.staffFor(liverpool)!!
        assertNull(session.setPlayerName(staff.index, "NEW MANAGER"))

        val modified = session.buildPayload()
        val changed = original.indices.filter { original[it] != modified[it] }
        assertTrue("the edit must change bytes", changed.isNotEmpty())
        val from = staff.offset + NativeFormat.PLAYER_NAME
        val to = from + NativeFormat.PLAYER_NAME_BYTES
        assertTrue(
            "every changed byte must sit inside the staff name field",
            changed.all { it in from until to }
        )
        assertEquals("collateral damage", 0, changed.count { it !in from until to })
    }

    @Test
    fun `a name edit can never change the record length`() {
        val backup = import("pes2018.zip")
        val target = pkg(backup, NativeSaveType.MASTER_LEAGUE)
        val session = WorkspaceSession(backup, target)
        val before = target.bytes.size
        session.teams.take(5).forEach { session.setTeamName(it.index, "A".repeat(50)) }
        assertEquals("a too-long name must be refused, not truncated silently", before, session.buildPayload().size)
        assertTrue(session.save.teams.take(5).all { it.name.length <= 45 })
    }
}
