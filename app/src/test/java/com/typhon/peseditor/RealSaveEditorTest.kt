package com.typhon.peseditor

import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSave
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.WorkspaceSession
import com.typhon.peseditor.save.WorkspaceTableSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * Real-save tests for the editing tables.
 *
 * These run against the two Android native-port backups that were supplied for this work:
 *
 *   fixtures/raw/pes2018.zip   PES 2018 · SYSTEM + Master League + Become a Legend
 *
 * They are private user data and are not committed, so the tests skip when the archives are
 * absent. When present they assert real decoded records, real edits, and a byte-exact
 * export → re-import round trip with every unrelated byte preserved.
 */
class RealSaveEditorTest {

    // ------------------------------------------------------------- fixtures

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
        val found = backup.packages.firstOrNull { it.saveType == type }
        assertNotNull("no $type package in the backup", found)
        return found!!
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }

    // -------------------------------------------------------- real decoding

    private fun NativeSave.namedPlayers() = players.filter { it.name.isNotBlank() }

    @Test
    fun `pes 2018 decodes real teams and players`() {
        val backup = import("pes2018.zip")
        val ml = pkg(backup, NativeSaveType.MASTER_LEAGUE)
        val save = ml.save

        assertEquals(GameProfile.PES2018, save.game)
        assertEquals("PES 2018 must decode 503 team records", 503, save.teams.size)
        assertEquals("ARSENAL FC", save.teams.first().name)
        assertEquals("staff table base", 0xC0890, save.playerTableOffset)
        assertEquals("PES 2018 club staff records", 601, save.players.size)
        assertTrue("named staff", save.players.count { it.name.isNotBlank() } > 450)
        assertTrue(save.players.any { it.name == "C. LAJARTE" })
    }

    @Test
    fun `system data is recognised and carries no player table`() {
        val backup = import("pes2018.zip")
        val system = pkg(backup, NativeSaveType.SYSTEM)
        assertEquals(NativeSaveType.SYSTEM, system.saveType)
        assertTrue(system.save.teams.isEmpty())
        assertTrue(system.save.players.isEmpty())
    }

    @Test
    fun `master league manager record is decoded`() {
        for (name in listOf("pes2018.zip")) {
            val backup = import(name)
            val ml = WorkspaceSession(backup, pkg(backup, NativeSaveType.MASTER_LEAGUE))
            assertEquals("$name: the ML manager pair", 2, ml.managerRecords.size)
            assertTrue("$name: manager name is text", ml.managerName.isNotBlank())
            assertEquals(
                "$name: both records hold one name",
                ml.managerRecords[0].name,
                ml.managerRecords[1].name
            )
            assertEquals(
                "$name: records are consecutive",
                ml.managerRecords[0].index + 1,
                ml.managerRecords[1].index
            )
            // The same slots are unnamed in the Become a Legend package of the same game.
            val bal = WorkspaceSession(backup, pkg(backup, NativeSaveType.BECOME_A_LEGEND))
            assertTrue("$name: no manager pair in BAL", bal.managerRecords.isEmpty())
        }
    }

    // ------------------------------------------------------------- editing

    private fun roundTrip(name: String, type: NativeSaveType, mutate: (WorkspaceSession) -> String?) {
        val before = sha256(require(name))
        val backup = import(name)
        val target = pkg(backup, type)
        val session = WorkspaceSession(backup, target)
        val original = target.bytes.copyOf()

        val error = mutate(session)
        assertNull("the edit must be accepted: $error", error)
        assertTrue("the edit must be tracked", session.changedCount > 0)

        val exported = session.buildExport()
        val check = session.verify(exported)
        assertTrue("export verification: ${check.issues.joinToString()}", check.ok)
        assertTrue("bytes must have been rewritten", check.changedBytes > 0)

        // Re-import the produced archive and confirm the value survived.
        val reopened = SaveImporter.import(exported, "export.zip") as ImportOutcome.Native
        val again = reopened.backup.packageFor(target.dataPath)
        assertNotNull("the exported archive still holds ${target.dataPath}", again)

        // No byte outside the edited fields may change.
        val modified = again!!.bytes
        assertEquals("payload size", original.size, modified.size)
        val allowed = session.save.editedRanges()
        var outside = 0
        for (i in original.indices) {
            if (original[i] != modified[i] && allowed.none { i in it }) outside++
        }
        assertEquals("bytes changed outside the edited fields", 0, outside)

        // The untouched fixture stays byte-for-byte identical on disk.
        assertEquals("the original archive must not be modified", before, sha256(require(name)))
        return
    }

    @Test
    fun `pes 2018 player name edit survives export and re-import`() = roundTrip(
        "pes2018.zip", NativeSaveType.MASTER_LEAGUE
    ) { session ->
        val player = session.namedPlayers.first()
        session.setPlayerName(player.index, "TYPHON CHECK")
    }

    @Test
    fun `pes 2018 team name edit survives export and re-import`() = roundTrip(
        "pes2018.zip", NativeSaveType.MASTER_LEAGUE
    ) { session ->
        val team = session.teams.first()
        session.setTeamName(team.index, "TYPHON FC")
    }

    @Test
    fun `master league manager name edit survives export and re-import`() = roundTrip(
        "pes2018.zip", NativeSaveType.MASTER_LEAGUE
    ) { session ->
        session.setManagerName("TYPHON MGR")
    }

    @Test
    fun `undo restores the original value exactly`() {
        val backup = import("pes2018.zip")
        val target = pkg(backup, NativeSaveType.MASTER_LEAGUE)
        val session = WorkspaceSession(backup, target)
        val player = session.namedPlayers.first()
        val original = player.name

        assertNull(session.setPlayerName(player.index, "UNDO ME"))
        assertEquals("UNDO ME", player.name)
        assertTrue(session.canUndo)
        assertEquals("Player name", session.undoLast())
        assertEquals(original, player.name)
        assertEquals(0, session.changedCount)
        assertFalse(session.canUndo)
    }

    @Test
    fun `no-op export is byte identical and reports no changes`() {
        val backup = import("pes2018.zip")
        val target = pkg(backup, NativeSaveType.MASTER_LEAGUE)
        val session = WorkspaceSession(backup, target)
        val payload = session.buildPayload()
        assertTrue("an untouched payload must be identical", payload.contentEquals(target.bytes))
        assertTrue(session.diff().isEmpty())
    }

    @Test
    fun `diff reports the edited field and its real offset`() {
        val backup = import("pes2018.zip")
        val target = pkg(backup, NativeSaveType.MASTER_LEAGUE)
        val session = WorkspaceSession(backup, target)
        val team = session.teams.first()
        assertNull(session.setTeamName(team.index, "TYPHON FC"))
        val hunks = session.diff()
        assertTrue("a diff must be reported", hunks.isNotEmpty())
        val first = hunks.first()
        assertEquals(team.offset + 0x04, first.offset)
        assertTrue(first.original.startsWith("ARSENAL"))
        assertTrue(first.modified.startsWith("TYPHON"))
    }

    // ------------------------------------------------- table specification

    @Test
    fun `pes 2018 keeps transfer and salary budgets separate`() {
        val rows = WorkspaceTableSpec.financeRowsFor(GameProfile.PES2018)
        assertTrue(rows.contains("ml.transfer"))
        assertTrue(rows.contains("ml.salary"))
        assertTrue(rows.size >= 2)
        assertEquals(rows.size, rows.distinct().size)
    }

    @Test
    fun `every required editing section and row exists`() {
        assertTrue(WorkspaceTableSpec.sections.size >= 12)
        val all = WorkspaceTableSpec.masterLeagueRowsPes2018 +
            WorkspaceTableSpec.followersRows +
            WorkspaceTableSpec.attributeRows
        listOf(
            "ml.manager", "ml.followers", "ml.transfer", "ml.salary",
            "attr.shooting", "attr.stamina"
        ).forEach { id -> assertTrue("missing row $id", all.contains(id)) }
    }

    @Test
    fun `unverified rows are never editable`() {
        val backup = import("pes2018.zip")
        val target = pkg(backup, NativeSaveType.MASTER_LEAGUE)
        val session = WorkspaceSession(backup, target)
        // Finance, Followers and attribute fields have no verified byte range.
        listOf("ml.transfer", "ml.salary", "ml.followers", "attr.shooting", "ml.balance").forEach { id ->
            assertEquals("$id", com.typhon.peseditor.save.FieldStatus.NOT_VERIFIED, session.statusFor(id))
        }
        assertEquals(
            com.typhon.peseditor.save.FieldStatus.VERIFIED,
            session.statusFor("ml.manager")
        )
    }
}
