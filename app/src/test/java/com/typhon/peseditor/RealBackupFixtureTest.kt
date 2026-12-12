package com.typhon.peseditor

import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativeEditSession
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Regression tests driven by the two real backups supplied for this work:
 *
 *   fixtures/raw/pes2018.zip   (Android native port, PES 2018)
 *
 * The archives are private user data and are deliberately NOT committed; the tests skip
 * when they are absent. When present they assert real parsed values, not just "no error".
 */
class RealBackupFixtureTest {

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
        assumeTrue("fixture ${file.absolutePath} is not present", file.isFile)
        return file
    }

    @Test
    fun `pes 2018 native backup imports and exposes real data`() {
        val file = require("pes2018.zip")
        val outcome = SaveImporter.import(file.readBytes(), file.name)
        assertTrue(outcome is ImportOutcome.Native)
        val backup = (outcome as ImportOutcome.Native).backup

        assertEquals(3, backup.packages.size)
        val primary = backup.primary()
        assertEquals(NativeSaveType.MASTER_LEAGUE, primary.saveType)
        assertEquals("PES 2018", primary.game?.displayName)
        assertEquals(503, primary.save.teams.size)
        assertTrue("staff records: ${primary.save.players.size}", primary.save.players.size >= 480)
        assertEquals("ARSENAL FC", primary.save.teams[0].name)
        println(
            "PES2018 fixture: ${primary.save.teams.size} teams, ${primary.save.players.size} players, " +
                "player table at 0x%X".format(primary.save.playerTableOffset)
        )
    }

    @Test
    fun `real backup edit round trip is verified byte for byte`() {
        val file = require("pes2018.zip")
        val backup = (SaveImporter.import(file.readBytes(), file.name) as ImportOutcome.Native).backup
        val session = NativeEditSession(backup, backup.primary())
        val save = session.save

        val team = save.teams.first { it.name == "ARSENAL FC" }
        team.name = "TYPHON ATHLETIC"
        team.shortName = "TYA"
        val player = save.players.first { it.name == "C. LAJARTE" }
        player.name = "T. LHOUCINE"

        val exported = session.buildExport()
        val verification = session.verify(exported)
        assertTrue(verification.issues.joinToString("; "), verification.ok)
        assertEquals(3, verification.changedFields)
        // Only the edited name fields may differ: no table shift, no checksum rewrite.
        assertTrue("changed bytes ${verification.changedBytes}", verification.changedBytes <= 46 + 6 + 46)

        val reopened = (SaveImporter.import(exported, "rebuilt.zip") as ImportOutcome.Native).backup
        val reparsed = reopened.primary().save
        assertEquals("TYPHON ATHLETIC", reparsed.teams.first { it.offset == team.offset }.name)
        assertEquals("TYA", reparsed.teams.first { it.offset == team.offset }.shortName)
        assertEquals("T. LHOUCINE", reparsed.players.first { it.offset == player.offset }.name)
        assertEquals(503, reparsed.teams.size)
        assertEquals(save.players.size, reparsed.players.size)
        // Untouched entries keep their exact bytes.
        assertEquals("BOLOGNA FC 1909", reparsed.teams[21].name)
    }

    @Test
    fun `unmodified real backup export is byte identical`() {
        val file = require("pes2018.zip")
        val backup = (SaveImporter.import(file.readBytes(), file.name) as ImportOutcome.Native).backup
        val session = NativeEditSession(backup, backup.primary())
        val exported = session.buildExport()
        val reopened = (SaveImporter.import(exported, "copy.zip") as ImportOutcome.Native).backup
        assertTrue(reopened.primary().bytes.contentEquals(backup.primary().bytes))
        assertTrue(session.verify(exported).ok)
        assertFalse(reopened.primary().backupCopy)
    }
}
