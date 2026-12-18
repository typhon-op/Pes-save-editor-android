package com.typhon.peseditor

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.geometry.Offset
import com.typhon.peseditor.i18n.AppLanguage
import com.typhon.peseditor.i18n.LanguageState
import com.typhon.peseditor.pes13.Pes13Crypt
import com.typhon.peseditor.pes13.Pes13Fixtures
import com.typhon.peseditor.pes13.Pes13FolderReader
import com.typhon.peseditor.pes13.Pes13Save
import com.typhon.peseditor.pes13.Pes13TreeFile
import com.typhon.peseditor.save.Pes13SessionStore
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.AppGame
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.Pes13State
import com.typhon.peseditor.ui.ThemeStorage
import com.typhon.peseditor.ui.TyphonRoot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

/**
 * Compose UI checks for the two release updates:
 * - NEW FOCUS POINTS in PES 2017 and PES 2018 is read-only; MAX sets 21 and Apply works.
 * - PES 2013 has a +100M club value button between +10M and MAX.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h2400dp-mdpi")
class FocusAndClubUiTest {

    @get:Rule
    val compose = createComposeRule()

    private class MemoryThemes : ThemeStorage {
        private val values = HashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    @Before
    fun setUp() {
        LanguageState.set(AppLanguage.ENGLISH)
    }

    private fun resource(path: String): ByteArray =
        javaClass.getResourceAsStream(path)?.readBytes()
            ?: throw AssertionError("test resource $path is missing")

    private fun ui() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun waitFor(what: String, timeoutMs: Long = 90_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("timed out waiting for: $what", condition())
        ui()
    }

    private fun setRoot(
        state: BudgetState,
        pes13: Pes13State,
        appGame: AppGame
    ) {
        var game by mutableStateOf(appGame)
        compose.setContent {
            TyphonRoot(
                state = state,
                pes13 = pes13,
                appGame = game,
                onSelectGame = { game = it },
                onImport = {},
                onExport = {},
                onImportFolder = {},
                onExportFolder = {},
                onShareExport = {},
                onOpenExport = {},
                onGithub = {},
                onOpenUrl = {}
            )
        }
        ui()
    }

    private fun assertFocusInputLocked(game: AppGame, native: PesGame, path: String) {
        val root = Files.createTempDirectory("typhon-focus-ui").toFile()
        val p13Root = File(root, "pes13")
        val state = BudgetState(
            store = null,
            scope = CoroutineScope(Dispatchers.Main),
            themeStorage = MemoryThemes(),
            currencyStorage = MemoryCurrencyStorage(),
            snapshots = SnapshotStore(File(root, "native")),
            sessions = SessionStore(File(root, "native")),
            exporter = null,
            availableBytes = { Long.MAX_VALUE }
        )
        state.switchGame(native)
        val pes13 = Pes13State(
            scope = CoroutineScope(Dispatchers.Main),
            backupRoot = File(p13Root, "backups"),
            currencyStorage = MemoryCurrencyStorage(),
            sessions = Pes13SessionStore(p13Root, File(p13Root, "backups")),
            ioDispatcher = Dispatchers.Main
        )
        val file = File(root, path.substringAfterLast('/'))
        file.writeBytes(resource(path))
        state.openFile(file)
        waitFor("${native.label} loaded") { state.isLoaded || state.lastError != null }
        assertNull("open failed: ${state.lastError}", state.lastError)
        val cs = state.careers.first { !it.isMasterLeague }
        state.setActiveCareer(cs.id)
        setRoot(state, pes13, game)
        ui()

        val originalDraft = state.balDraft
        val input = compose.onNodeWithTag("focus_points_input")
        input.performScrollTo()
        input.assertIsNotEnabled()
        // Tapping the read-only field must not change the value or open typing.
        input.performClick()
        ui()
        assertEquals("tapping the field must not change the draft", originalDraft, state.balDraft)
        assertNull("MAX was not pressed yet", state.balApplied)

        // MAX is the only control that changes the value, and it sets exactly 21.
        val max = compose.onNodeWithTag("focus_points_max")
        max.performScrollTo()
        max.assertIsEnabled()
        max.performClick()
        ui()
        assertEquals("21", state.balDraft)

        // The existing Apply Focus Points workflow still works.
        val apply = compose.onNodeWithTag("focus_points_apply")
        apply.performScrollTo()
        apply.performClick()
        waitFor("${native.label} focus applied") { state.busy == null && cs.appliedFocus == 21 }
        assertNull(state.lastError)
        assertEquals(21, state.balApplied)
    }

    @Test
    fun `PES 2018 focus input is read-only and MAX sets 21`() {
        assertFocusInputLocked(AppGame.PES2018, PesGame.PES2018, "/bal/focus-0.zip")
    }

    @Test
    fun `PES 2017 focus input is read-only and MAX sets 21`() {
        assertFocusInputLocked(AppGame.PES2017, PesGame.PES2017, "/pes17/bal-f1.zip")
    }

    private fun reader(files: List<Pes13TreeFile>) = object : Pes13FolderReader {
        override val label: String = "KONAMI"
        override fun readAll(subPath: String): List<Pes13TreeFile> = files
    }

    @Test
    fun `PES 2013 has +100M directly after +10M and before MAX and it updates only the draft`() {
        val root = Files.createTempDirectory("typhon-p13-club-ui").toFile()
        val p13Root = File(root, "pes13")
        val ml = "Pro Evolution Soccer 2013/save/ML01.bin"
        val originalClub = 24_880_000_000L
        val files = listOf(
            Pes13TreeFile(ml, Pes13Fixtures.masterLeague(clubValue = originalClub)),
            Pes13TreeFile("Pro Evolution Soccer 2013/save/BL01.bin", Pes13Fixtures.becomeALegend())
        )
        val state = BudgetState(
            store = null,
            scope = CoroutineScope(Dispatchers.Main),
            themeStorage = MemoryThemes(),
            currencyStorage = MemoryCurrencyStorage(),
            snapshots = SnapshotStore(File(root, "native")),
            sessions = SessionStore(File(root, "native")),
            exporter = null,
            availableBytes = { Long.MAX_VALUE }
        )
        state.switchGame(PesGame.PES2018)
        val pes13 = Pes13State(
            scope = CoroutineScope(Dispatchers.Main),
            backupRoot = File(p13Root, "backups"),
            currencyStorage = MemoryCurrencyStorage(),
            sessions = Pes13SessionStore(p13Root, File(p13Root, "backups")),
            ioDispatcher = Dispatchers.Main
        )
        pes13.importFolder(reader(files))
        waitFor("PES 2013 folder loaded") { pes13.busy == null && (pes13.layout != null || pes13.lastError != null) }
        assertNull("PES 2013 import failed: ${pes13.lastError}", pes13.lastError)
        pes13.setActive(ml)
        setRoot(state, pes13, AppGame.PES2013)
        ui()

        val b1k = compose.onNodeWithTag("p13_club_1k").performScrollTo()
        val b1m = compose.onNodeWithTag("p13_club_1m")
        val b10m = compose.onNodeWithTag("p13_club_10m")
        val b100m = compose.onNodeWithTag("p13_club_100m")
        val bmax = compose.onNodeWithTag("p13_club_max")
        for (b in listOf(b1k, b1m, b10m, b100m, bmax)) {
            b.assertExists()
        }
        // Composition order is +10M, +100M, MAX. Check the same order on screen.
        fun position(tag: String): Offset {
            val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            return Offset(bounds.left, bounds.top)
        }
        fun comesBefore(a: String, b: String): Boolean {
            val pa = position(a)
            val pb = position(b)
            return if (kotlin.math.abs(pa.y - pb.y) < 1f) pa.x < pb.x else pa.y < pb.y
        }
        assertTrue("+100M must come after +10M", comesBefore("p13_club_10m", "p13_club_100m"))
        assertTrue("+100M must come before MAX", comesBefore("p13_club_100m", "p13_club_max"))

        // Two presses add 200,000,000 to the draft only.
        b100m.performClick()
        ui()
        assertEquals("100000000", pes13.clubDraft)
        compose.onNodeWithTag("p13_club_100m").performClick()
        ui()
        assertEquals("200000000", pes13.clubDraft)
        assertFalse("a draft press must not change the save", pes13.session!!.isClubEdited(ml))
        assertEquals(originalClub, pes13.layout!!.saves.getValue(ml).clubValue)

        // Apply writes the new value; Undo restores the imported one.
        compose.onNodeWithTag("p13_club_value_input").assertIsNotEnabled()
        compose.onAllNodesWithText("APPLY CLUB VALUE").onFirst().performScrollTo().performClick()
        waitFor("club applied") { pes13.busy == null && (pes13.session?.isClubEdited(ml) == true || pes13.lastError != null) }
        assertNull(pes13.lastError)
        assertEquals(20_000_000_000L, pes13.session!!.editsFor(ml).clubValue)
        compose.onAllNodesWithText("UNDO CLUB").onFirst().performScrollTo().performClick()
        waitFor("club undone") { pes13.busy == null && pes13.session?.isClubEdited(ml) == false }
        assertNull(pes13.lastError)
        assertEquals(originalClub, Pes13Save.parse(Pes13Crypt.decrypt(pes13.session!!.workingFiles().getValue(ml)), "ML01.bin").clubValue)

        // Revert also restores the imported value after a +100M edit.
        pes13.setActive(ml)
        ui()
        compose.onNodeWithTag("p13_club_100m").performScrollTo().performClick()
        ui()
        compose.onAllNodesWithText("APPLY CLUB VALUE").onFirst().performScrollTo().performClick()
        waitFor("club applied again") { pes13.busy == null && (pes13.session?.isClubEdited(ml) == true || pes13.lastError != null) }
        assertNull(pes13.lastError)
        compose.onAllNodesWithText("REVERT CLUB").onFirst().performScrollTo().performClick()
        waitFor("club reverted") { pes13.busy == null && pes13.session?.isClubEdited(ml) == false }
        assertNull(pes13.lastError)
        assertEquals(originalClub, Pes13Save.parse(Pes13Crypt.decrypt(pes13.session!!.workingFiles().getValue(ml)), "ML01.bin").clubValue)
    }
}
