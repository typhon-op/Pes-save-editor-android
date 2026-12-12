package com.typhon.peseditor

import com.typhon.peseditor.save.CareerLists
import com.typhon.peseditor.save.CareerSlotId
import com.typhon.peseditor.save.CareerWorkspaces
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.PlayerSort
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Proves the data rules the single PES 2018 Master League workspace relies on.
 *
 * Only a Master League package fills the one slot; a Become a Legend package in the same backup
 * is never registered; a search only narrows the rows it returns and never rewrites the
 * database; and exporting the slot leaves the Become a Legend package byte for byte identical.
 */
class CareerSeparationTest {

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

    private fun backup(name: String): NativeBackup {
        val outcome = SaveImporter.import(require(name).readBytes(), name)
        assertTrue("archive must import as a native backup", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    @Test
    fun `a backup fills only the Master League slot`() {
        val registry = CareerWorkspaces()
        val loaded = registry.load(backup("pes2018.zip"))

        assertEquals("one career package only", 1, loaded.size)
        assertEquals(CareerSlotId.PES2018_MASTER_LEAGUE, loaded[0].id)
        assertNotNull(registry.slot(CareerSlotId.PES2018_MASTER_LEAGUE))
        assertTrue("Master League carries the manager pair", loaded[0].workspace.managerRecords.isNotEmpty())
    }

    @Test
    fun `search narrows rows and never rewrites the database`() {
        val registry = CareerWorkspaces()
        registry.load(backup("pes2018.zip"))
        val ml = registry.slot(CareerSlotId.PES2018_MASTER_LEAGUE)!!
        val total = ml.workspace.namedCount

        val miss = CareerLists.players(ml, "ZZZZZZ", PlayerSort.RECORD)
        assertTrue("no match returns no rows", miss.isEmpty())
        assertEquals("the database total is untouched", total, ml.workspace.namedCount)
        assertEquals("0 of $total", CareerLists.resultLine(total, miss.size))

        val sorted = CareerLists.players(ml, "", PlayerSort.NAME)
        assertEquals("sorting keeps every record", total, sorted.size)
        assertEquals(sorted.map { it.name.lowercase() }, sorted.map { it.name.lowercase() }.sorted())
    }

    @Test
    fun `exporting the Master League slot leaves the Become a Legend package untouched`() {
        val registry = CareerWorkspaces()
        registry.load(backup("pes2018.zip"))
        val ml = registry.slot(CareerSlotId.PES2018_MASTER_LEAGUE)!!
        val bal = ml.backup.packages.first { it.saveType.code == 11 }
        val balBytes = bal.bytes.copyOf()

        assertEquals(null, ml.workspace.setManagerName("SEPARATION MGR"))
        val exported = ml.edits.buildExport()
        val check = ml.edits.verify(exported)
        assertTrue("export verification: ${check.issues.joinToString()}", check.ok)

        val reopened = SaveImporter.import(exported, "export.zip") as ImportOutcome.Native
        val balAgain = reopened.backup.packageFor(bal.dataPath)
        assertNotNull("the BAL package must still be in the archive", balAgain)
        assertTrue("the BAL payload must be byte identical", balBytes.contentEquals(balAgain!!.bytes))
    }
}
