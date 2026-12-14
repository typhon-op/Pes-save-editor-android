package com.typhon.peseditor.pes13

import com.typhon.peseditor.save.BalFocus
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.ui.AppGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The three-game selector and the separation between the workspaces.
 *
 * PES 2017 and PES 2018 keep the exact [PesGame] list and the exact offsets they had before this
 * change; PES 2013 adds its own workspace and its own offsets, and no value is shared.
 */
class Pes13WorkspaceTest {

    @Test
    fun `the selector offers the three games in order`() {
        assertEquals(
            listOf("PES 2017", "PES 2018", "PES 2013"),
            AppGame.entries.map { it.label }
        )
    }

    @Test
    fun `only pes 2013 is a folder workspace`() {
        assertTrue(AppGame.PES2013.isFolderWorkspace)
        assertFalse(AppGame.PES2017.isFolderWorkspace)
        assertFalse(AppGame.PES2018.isFolderWorkspace)
        assertNull(AppGame.PES2013.native)
        assertEquals(PesGame.PES2017, AppGame.PES2017.native)
        assertEquals(PesGame.PES2018, AppGame.PES2018.native)
    }

    @Test
    fun `the existing two games still map to their own editor context`() {
        assertEquals(AppGame.PES2017, AppGame.of(PesGame.PES2017))
        assertEquals(AppGame.PES2018, AppGame.of(PesGame.PES2018))
        assertEquals(2, PesGame.entries.size)
        assertEquals(setOf(25), PesGame.PES2017.markers)
        assertEquals(setOf(67, 80, 81), PesGame.PES2018.markers)
    }

    @Test
    fun `no pes 2013 offset equals a pes 2017 or pes 2018 offset`() {
        val native = setOf(
            MlBudget.TRANSFER_OFFSET, MlBudget.SALARY_OFFSET,
            MlBudget.TRANSFER_OFFSET_2017, MlBudget.SALARY_OFFSET_2017,
            BalFocus.OFFSET, BalFocus.OFFSET_2017, BalFocus.TOTAL_OFFSET,
            BalFocus.TOTAL_OFFSET_2017, BalFocus.ALLOCATION_OFFSET,
            BalFocus.ALLOCATION_OFFSET_2017
        )
        val pes13 = setOf(
            Pes13Format.ABILITY_BASE, Pes13Format.MONEY_BASE,
            Pes13Format.CLUB_VALUE_ML, Pes13Format.CLUB_VALUE_BL,
            Pes13Format.TYPE_OFFSET, Pes13Format.DECLARED_SIZE_OFFSET
        )
        assertEquals(emptySet<Int>(), native intersect pes13)
        assertNotEquals(MlBudget.TRANSFER_OFFSET, Pes13Format.MONEY_BASE)
    }

    @Test
    fun `two folders keep their own edits and never share a session`() {
        val mlOnly = listOf(
            Pes13TreeFile("Pro Evolution Soccer 2013/save/ML01.bin", Pes13Fixtures.masterLeague()),
            Pes13TreeFile("Pro Evolution Soccer 2013/save/OPTION.bin", Pes13Fixtures.option())
        )
        val balOnly = listOf(
            Pes13TreeFile("Pro Evolution Soccer 2013/save/BL01.bin", Pes13Fixtures.becomeALegend()),
            Pes13TreeFile("Pro Evolution Soccer 2013/save/OPTION.bin", Pes13Fixtures.option())
        )
        val first = Pes13Session(Pes13Detect.detect(mlOnly, "KONAMI"))
        val second = Pes13Session(Pes13Detect.detect(balOnly, "KONAMI"))

        assertNull(first.setMoney("Pro Evolution Soccer 2013/save/ML01.bin", 1, 5_000_000L))
        assertNull(second.setAbility("Pro Evolution Soccer 2013/save/BL01.bin", 0, 95))

        assertTrue(first.hasChanges)
        assertTrue(second.hasChanges)
        // Neither session sees the other's file, and the folder hashes differ.
        assertNull(first.save("Pro Evolution Soccer 2013/save/BL01.bin"))
        assertNull(second.save("Pro Evolution Soccer 2013/save/ML01.bin"))
        assertNotEquals(
            Pes13Session.folderHash(first.workingFiles()),
            Pes13Session.folderHash(second.workingFiles())
        )
        assertEquals(1, first.changedValueCount)
        assertEquals(1, second.changedValueCount)
    }

    @Test
    fun `the pes 2013 sources do not use the pes 2017 and 2018 save engine`() {
        val dirs = listOf(
            File("src/main/java/com/typhon/peseditor/pes13"),
            File("../app/src/main/java/com/typhon/peseditor/pes13")
        )
        val dir = dirs.firstOrNull { it.isDirectory } ?: return
        val forbidden = listOf("com.typhon.peseditor.save.", "com.typhon.peseditor.stfs.")
        for (file in dir.listFiles { f -> f.extension == "kt" } ?: emptyArray()) {
            val text = file.readText()
            for (token in forbidden) {
                assertFalse("${file.name} uses $token", text.contains(token))
            }
        }
    }
}
