package com.typhon.peseditor

import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.ui.EditorLayout
import com.typhon.peseditor.ui.GameThemeBook
import com.typhon.peseditor.ui.ThemeStorage
import com.typhon.peseditor.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The screen rules, checked on the model the Compose screen renders.
 *
 * There is no emulator in this environment, so the rendered pixels are not tested. These tests
 * exercise the same [EditorLayout] and [GameThemeBook] objects that `BudgetApp` and `BudgetState`
 * use to decide which cards exist, which inputs accept text and which buttons are enabled.
 */
class EditorLayoutTest {

    private class MemoryStorage : ThemeStorage {
        val values = LinkedHashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    private fun layout(
        game: PesGame,
        isLoaded: Boolean = false,
        budgetsReadable: Boolean = false,
        focusReadable: Boolean = false,
        modified: Boolean = false,
        hasUnsaved: Boolean = false,
        busy: Boolean = false,
        budgetChangesPending: Boolean = false,
        focusChangesPending: Boolean = false
    ): EditorLayout = EditorLayout.of(
        game = game,
        salarySupported = true,
        isLoaded = isLoaded,
        budgetsReadable = budgetsReadable,
        focusReadable = focusReadable,
        modified = modified,
        hasUnsaved = hasUnsaved,
        busy = busy,
        budgetChangesPending = budgetChangesPending,
        focusChangesPending = focusChangesPending
    )

    @Test
    fun `master league sections are visible before import for both games`() {
        for (game in PesGame.entries) {
            val view = layout(game)
            assertTrue("${game.label} transfer card", view.showTransfer)
            assertTrue("${game.label} salary card", view.showSalary)
            assertFalse("${game.label} salary notice", view.showSalaryNotice)
            assertTrue("${game.label} master league section", view.showMasterLeague)
            // Nothing is decoded, so nothing is presented as a value.
            assertFalse("${game.label} budget readable", view.budgetReadable)
            assertFalse("${game.label} focus readable", view.focusReadable)
            assertTrue(view.valuesHint.contains(game.label))
            assertTrue(view.valuesHint.contains("Import"))
        }
    }

    @Test
    fun `no editing or export action is enabled before a save is loaded`() {
        for (game in PesGame.entries) {
            // Even a state that claims values exist cannot enable an action without a save.
            val view = layout(
                game,
                isLoaded = false,
                budgetsReadable = true,
                focusReadable = true,
                modified = true,
                hasUnsaved = true,
                budgetChangesPending = true
            )
            assertFalse(view.budgetReadable)
            assertFalse(view.focusReadable)
            assertFalse(view.canSave)
            assertFalse(view.canExport)
            assertFalse(view.canRevert)
        }
    }

    @Test
    fun `an imported save enables the actions of the selected game`() {
        val view = layout(
            PesGame.PES2017,
            isLoaded = true,
            budgetsReadable = true,
            modified = true,
            hasUnsaved = true,
            budgetChangesPending = true
        )
        assertTrue(view.budgetReadable)
        assertTrue(view.canSave)
        assertTrue(view.canExport)
        assertTrue(view.canRevert)
        assertEquals("", view.valuesHint)
    }

    @Test
    fun `a busy action disables the controls`() {
        val view = layout(
            PesGame.PES2017,
            isLoaded = true,
            budgetsReadable = true,
            modified = true,
            hasUnsaved = true,
            budgetChangesPending = true,
            busy = true
        )
        assertFalse(view.canSave)
        assertFalse(view.canExport)
        assertFalse(view.canRevert)
        assertFalse(view.budgetReadable)
    }

    @Test
    fun `switching the game shows that game's sections and hint`() {
        val pes2017 = layout(PesGame.PES2017, isLoaded = true, budgetsReadable = true, modified = true)
        val pes2018 = layout(PesGame.PES2018)

        assertEquals(PesGame.PES2017, pes2017.game)
        assertEquals(PesGame.PES2018, pes2018.game)
        assertTrue(pes2017.budgetReadable)
        assertTrue(pes2017.canExport)

        // The other game starts empty: its cards exist, its values do not, its actions are off.
        assertTrue(pes2018.showMasterLeague)
        assertFalse(pes2018.budgetReadable)
        assertFalse(pes2018.canExport)
        assertFalse(pes2018.canSave)
        assertTrue(pes2018.valuesHint.contains("PES 2018"))
        assertNotEquals(pes2017.valuesHint, pes2018.valuesHint)
    }

    @Test
    fun `pes 2017 defaults to midnight blue and pes 2018 to royal purple`() {
        val book = GameThemeBook(MemoryStorage())
        val pes2017 = book.themeFor(PesGame.PES2017)
        val pes2018 = book.themeFor(PesGame.PES2018)

        assertEquals("midnight_blue", pes2017.id)
        assertEquals("Midnight Blue", pes2017.name)
        assertEquals("royal_purple", pes2018.id)
        assertEquals("Royal Purple", pes2018.name)
        assertEquals(Themes.midnightBlue, pes2017)
        assertEquals(Themes.royalPurple, pes2018)
    }

    @Test
    fun `a manual theme is kept for one game only`() {
        val storage = MemoryStorage()
        val book = GameThemeBook(storage)

        book.choose(PesGame.PES2017, Themes.goldEdition)
        assertEquals("gold_edition", book.themeFor(PesGame.PES2017).id)
        // The PES 2018 workspace keeps its own default.
        assertEquals("royal_purple", book.themeFor(PesGame.PES2018).id)

        book.choose(PesGame.PES2018, Themes.cyberCyan)
        assertEquals("cyber_cyan", book.themeFor(PesGame.PES2018).id)
        // Switching back restores the choice made for PES 2017.
        assertEquals("gold_edition", book.themeFor(PesGame.PES2017).id)
        assertNotEquals(GameThemeBook.key(PesGame.PES2017), GameThemeBook.key(PesGame.PES2018))
    }

    @Test
    fun `an unknown stored theme falls back to that game's default`() {
        val storage = MemoryStorage()
        storage.values[GameThemeBook.key(PesGame.PES2017)] = "theme_that_no_longer_exists"
        val book = GameThemeBook(storage)
        assertEquals("midnight_blue", book.themeFor(PesGame.PES2017).id)
        assertEquals("royal_purple", book.themeFor(PesGame.PES2018).id)
    }
}
