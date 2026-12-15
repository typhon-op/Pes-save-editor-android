package com.typhon.peseditor

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.CareerManagerCard
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.ThemeStorage
import com.typhon.peseditor.ui.Themes
import com.typhon.peseditor.ui.TyphonTheme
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Compose UI tests for the Career Manager card. They run on the JVM with Robolectric, so they
 * exercise the real Compose semantics tree without an emulator or device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h2400dp-mdpi")
class CareerManagerUiTest {

    @get:Rule
    val compose = createComposeRule()

    private class MemoryThemes : ThemeStorage {
        private val values = HashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    private lateinit var state: BudgetState

    private fun resource(path: String): ByteArray =
        javaClass.getResourceAsStream(path)?.readBytes()
            ?: throw AssertionError("test resource $path is missing")

    private fun entriesOf(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val data = if (entry.isDirectory) ByteArray(0) else zip.readBytes()
                out.add(entry.name to data)
                zip.closeEntry()
            }
        }
        return out
    }

    private fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun mixedArchive(): ByteArray {
        val ml = entriesOf(resource("/pes17/ml-s1.zip"))
        val bal = entriesOf(resource("/pes17/bal-f1.zip"))
            .filter { it.first.startsWith("saves/BL00000000/") }
        return buildZip(ml + bal)
    }

    private fun idleMain() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitState(what: String, timeoutMs: Long = 15000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            idleMain()
            Thread.sleep(10)
        }
        assertTrue("timed out waiting for: $what", condition())
        idleMain()
    }

    private fun ui() {
        compose.waitForIdle()
    }

    private fun selectLabel(cs: com.typhon.peseditor.ui.CareerState): String = buildString {
        append("Select ")
        append(cs.displayName)
        append(", ")
        append(cs.modeLabel)
        append(", slot ")
        append(cs.slot)
        if (cs.club.isNotBlank()) {
            append(", club ")
            append(cs.club)
        }
    }

    @Before
    fun setUp() {
        val root = kotlin.io.path.createTempDirectory("typhon-ui").toFile()
        state = BudgetState(
            store = null,
            scope = CoroutineScope(Dispatchers.Main),
            themeStorage = MemoryThemes(),
            currencyStorage = MemoryCurrencyStorage(),
            snapshots = SnapshotStore(root),
            sessions = SessionStore(root),
            exporter = null,
            availableBytes = { Long.MAX_VALUE }
        )
        state.switchGame(PesGame.PES2017)
        val file = File(root, "mixed.zip")
        file.writeBytes(mixedArchive())
        state.openFile(file)
        waitState("state loaded") { state.isLoaded || state.lastError != null }
        assertNull("open failed: ${state.lastError}", state.lastError)
        assertEquals(2, state.careers.size)
        compose.setContent {
            TyphonTheme(Themes.default) {
                CareerManagerCard(state)
            }
        }
        ui()
    }

    private fun ml() = state.careers.first { it.isMasterLeague }
    private fun bal() = state.careers.first { !it.isMasterLeague }

    @Test
    fun `career manager renders every career with accessible labels and checked state`() {
        compose.onNodeWithText("Career manager", substring = true, ignoreCase = true).assertExists()
        compose.onNodeWithText("2 active career(s) · 2 selected", substring = true).assertExists()

        for (cs in state.careers) {
            val node = compose.onNodeWithContentDescription(selectLabel(cs))
            node.assertExists()
            node.assertIsOn()
            node.assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Selected")
            )
            compose.onNodeWithText(cs.displayName).assertExists()
        }
        // The bulk controls expose meaningful labels.
        compose.onNodeWithContentDescription("Select all Master League careers").assertExists()
        compose.onNodeWithContentDescription("Select all Become a Legend careers").assertExists()
        compose.onNodeWithContentDescription("Select all careers").assertExists()
        compose.onNodeWithContentDescription("Clear career selection").assertExists()
        assertEquals(2, state.selectedCount)
    }

    @Test
    fun `selecting and deselecting one career updates the checkbox state`() {
        val ml = ml()
        val label = selectLabel(ml)
        compose.onNodeWithContentDescription(label).performClick()
        ui()
        assertEquals(1, state.selectedCount)
        assertFalse(ml.selected)
        compose.onNodeWithContentDescription(label).assertIsOff()
        compose.onNodeWithContentDescription(label).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not selected")
        )

        compose.onNodeWithContentDescription(label).performClick()
        ui()
        assertEquals(2, state.selectedCount)
        assertTrue(ml.selected)
        compose.onNodeWithContentDescription(label).assertIsOn()
        compose.onNodeWithContentDescription(label).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Selected")
        )
    }

    @Test
    fun `all ML, all BAL, all and clear selection control the batch selection`() {
        compose.onNodeWithContentDescription("Clear career selection").performClick()
        ui()
        assertEquals(0, state.selectedCount)
        for (cs in state.careers) compose.onNodeWithContentDescription(selectLabel(cs)).assertIsOff()
        compose.onNodeWithText("No career is selected. Tick at least one career", substring = true).assertExists()
        assertFalse("Save Changes must be unavailable with no selection and no draft", state.canSave)

        compose.onNodeWithContentDescription("Select all Master League careers").performClick()
        ui()
        assertTrue(ml().selected)
        assertFalse(bal().selected)
        assertEquals(1, state.selectedCount)

        compose.onNodeWithContentDescription("Clear career selection").performClick()
        ui()
        compose.onNodeWithContentDescription("Select all Become a Legend careers").performClick()
        ui()
        assertFalse(ml().selected)
        assertTrue(bal().selected)
        assertEquals(1, state.selectedCount)

        compose.onNodeWithContentDescription("Clear career selection").performClick()
        ui()
        compose.onNodeWithContentDescription("Select all careers").performClick()
        ui()
        assertTrue(ml().selected)
        assertTrue(bal().selected)
        assertEquals(2, state.selectedCount)
        for (cs in state.careers) compose.onNodeWithContentDescription(selectLabel(cs)).assertIsOn()
    }

    @Test
    fun `active career switches with the edit button`() {
        val ml = ml()
        val bal = bal()
        assertEquals(ml.id, state.activeCareer?.id)
        compose.onAllNodesWithText("EDITING").assertCountEquals(1)
        compose.onAllNodesWithText("EDIT").assertCountEquals(1)

        // The active ML row shows EDITING; the only EDIT button belongs to the BAL row.
        compose.onNodeWithText("EDIT").performClick()
        ui()
        assertEquals(bal.id, state.activeCareer?.id)
        assertEquals(1, compose.onAllNodesWithText("EDITING").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("EDIT").fetchSemanticsNodes().size)
        compose.onNodeWithText("EDITING").assertExists()

        // The clickable career name also switches the active career back to ML.
        compose.onNodeWithText(ml.displayName).performClick()
        ui()
        assertEquals(ml.id, state.activeCareer?.id)
    }

    @Test
    fun `pending change review shows valid and invalid drafts and Save Changes availability`() {
        val ml = ml()
        val start = ml.originalValues!!
        val shown = state.shownOrNull(start.transfer)!!
        val step = state.displayedStep

        compose.onNodeWithText("No pending changes. Edit a value", substring = true).assertExists()
        assertFalse(state.canSave)

        // A valid draft makes Save Changes available and appears in the review.
        state.setActiveCareer(ml.id)
        state.transferDraft = (shown + step).toString()
        ui()
        compose.onNodeWithText("Transfer budget:", substring = true).assertExists()
        assertTrue("Save Changes must be available with a valid selected draft", state.canSave)
        assertTrue("Save Changes must be enabled after the draft", state.canSave)
        assertTrue(state.canExport.not())

        // Clearing the selection hides the review entry and disables Save Changes.
        compose.onNodeWithContentDescription("Clear career selection").performClick()
        ui()
        compose.onNodeWithText("No career is selected. Tick at least one career", substring = true).assertExists()
        assertFalse(state.canSave)

        // Select the career again and enter an invalid draft.
        compose.onNodeWithContentDescription("Select all careers").performClick()
        ui()
        state.transferDraft = "abc"
        ui()
        compose.onNodeWithText("Transfer budget: draft is not valid", substring = true).assertExists()

        // Saving with the invalid draft shows the per-career error and leaves the save untouched.
        state.saveChanges()
        waitState("invalid save error") { state.lastError != null }
        ui()
        assertTrue(state.lastError!!.contains("Enter a transfer budget"))
        // The error appears on the career row and in the pending review.
        assertTrue(
            compose.onAllNodesWithText("Enter a transfer budget the game can show", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        assertFalse(state.modified)
        assertFalse(ml.applied)
    }

    @Test
    fun `undo draft and revert career controls act only on their career`() {
        val ml = ml()
        val bal = bal()
        val start = ml.originalValues!!
        val shown = state.shownOrNull(start.transfer)!!
        val validDraft = (shown + state.displayedStep).toString()

        // No draft and no applied change: the per-career controls are disabled.
        compose.onAllNodesWithText("UNDO DRAFT")[0].assertIsNotEnabled()
        compose.onAllNodesWithText("REVERT CAREER")[0].assertIsNotEnabled()
        compose.onAllNodesWithText("UNDO DRAFT")[1].assertIsNotEnabled()

        // Draft only on ML.
        state.setActiveCareer(ml.id)
        state.transferDraft = validDraft
        ui()
        compose.onAllNodesWithText("UNDO DRAFT")[0].assertIsEnabled()
        compose.onAllNodesWithText("UNDO DRAFT")[1].assertIsNotEnabled()
        compose.onNodeWithText("Transfer budget:", substring = true).assertExists()

        compose.onAllNodesWithText("UNDO DRAFT")[0].performClick()
        ui()
        assertFalse(state.careerHasDraft(ml))
        assertTrue(state.careerHasDraft(bal).not())
        compose.onNodeWithText("No pending changes. Edit a value", substring = true).assertExists()
        compose.onAllNodesWithText("UNDO DRAFT")[0].assertIsNotEnabled()

        // Apply a draft through the state, then revert that career through the button.
        state.transferDraft = validDraft
        ui()
        state.saveChanges()
        waitState("draft applied") { state.busy == null && (state.modified || state.lastError != null) }
        assertNull(state.lastError)
        ui()
        assertTrue(ml.applied)
        assertFalse(bal.applied)
        compose.onNodeWithText("Applied", substring = true).assertExists()
        compose.onNodeWithContentDescription("Career status: Applied", substring = true).assertExists()
        compose.onAllNodesWithText("REVERT CAREER")[0].assertIsEnabled()

        compose.onAllNodesWithText("REVERT CAREER")[0].performClick()
        waitState("career reverted") { state.busy == null && !ml.applied }
        ui()
        assertFalse(ml.applied)
        assertFalse(bal.applied)
        compose.onAllNodesWithText("REVERT CAREER")[0].assertIsNotEnabled()
        compose.onNodeWithText("No pending changes. Edit a value", substring = true).assertExists()
    }
}
