package com.typhon.peseditor

import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.typhon.peseditor.export.ExportArchiveBuilder
import com.typhon.peseditor.i18n.AppLanguage
import com.typhon.peseditor.i18n.LanguageState
import com.typhon.peseditor.pes13.LocalFolder
import com.typhon.peseditor.pes13.Pes13Crypt
import com.typhon.peseditor.pes13.Pes13Detect
import com.typhon.peseditor.pes13.Pes13FolderReader
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13Save
import com.typhon.peseditor.pes13.Pes13TreeFile
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.Pes13SessionStore
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.AppGame
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.Pes13State
import com.typhon.peseditor.ui.ThemeStorage
import com.typhon.peseditor.ui.TyphonRoot
import com.typhon.peseditor.ui.VariantRoot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
 * Per-variant Compose UI test. The test source is compiled once per flavor, so
 * [BuildConfig.VARIANT_ID] selects the variant under test. Each run renders that variant's real
 * root screen with Robolectric, checks its own title and navigation, imports the user's real
 * PES 2017 archive through the UI, edits and applies a budget, presses Save Changes, exports and
 * re-imports, then switches to PES 2013 and does the same for real GP editing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h2400dp-mdpi")
class VariantUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val variant: Int = BuildConfig.VARIANT_ID
    private val userRoot: File? = listOf(
        System.getProperty("user.saves"),
        System.getenv("TYPHON_USER_SAVES"),
        "/tmp/usersaves/extracted"
    ).filterNotNull().map(::File).firstOrNull { it.isDirectory }

    private class MemoryThemes : ThemeStorage {
        private val values = HashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    private lateinit var root: File
    private lateinit var savesDir: File
    private lateinit var state: BudgetState
    private lateinit var pes13: Pes13State
    private lateinit var p13Out: File
    private lateinit var originalArchive: ByteArray
    private var appGame by mutableStateOf(AppGame.PES2017)
    private var page = 0

    private fun idleMain() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitFor(what: String, timeoutMs: Long = 90_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            idleMain()
            Thread.sleep(10)
        }
        assertTrue("timed out waiting for: $what", condition())
        idleMain()
        compose.waitForIdle()
    }

    private fun ui() {
        idleMain()
        compose.waitForIdle()
    }

    private fun clickText(text: String, scroll: Boolean = false) {
        val node = compose.onAllNodesWithText(text).onFirst()
        if (scroll) node.performScrollTo()
        node.performClick()
        ui()
    }

    private fun pageCount(): Int = when (variant) {
        1 -> 1
        5 -> 5
        10 -> 4
        else -> 3
    }

    private fun goToPage(index: Int) {
        if (variant == 1) return
        if (variant == 10) {
            while (page < index) {
                compose.onNodeWithTag("variant_next").performClick()
                page++
                ui()
            }
            while (page > index) {
                compose.onNodeWithTag("variant_prev").performClick()
                page--
                ui()
            }
        } else {
            compose.onNodeWithTag("variant_tab_$index").performClick()
            page = index
            ui()
        }
    }

    private fun selectGame(game: AppGame) {
        if (variant == 1) {
            clickText(game.label)
        } else {
            compose.onNodeWithTag("variant_game_${game.name}").performClick()
            ui()
        }
        appGame = game
        ui()
    }

    private fun expectedTitle(): String = when (variant) {
        1 -> "TYPHON"
        2 -> "THE SAVE ALMANAC"
        3 -> "PES//EDIT"
        4 -> "CONTROL ROOM"
        5 -> "THE FIVE STEP CADDY"
        6 -> "TYPHON://SAVE_EDITOR"
        7 -> "MATCHDAY"
        8 -> "SPLIT CONSOLE"
        9 -> "TYPHON SCOREBOARD"
        10 -> "CARD 1/"
        else -> error("unknown variant $variant")
    }

    @Before
    fun setUp() {
        val saves = userRoot
        assumeTrue("user saves are not present at /tmp/usersaves/extracted", saves != null)
        root = Files.createTempDirectory("typhon-variant-ui").toFile()
        p13Out = Files.createTempDirectory("typhon-variant-ui-p13").toFile()
        state = BudgetState(
            store = null,
            scope = CoroutineScope(Dispatchers.Main),
            themeStorage = MemoryThemes(),
            currencyStorage = MemoryCurrencyStorage(),
            snapshots = SnapshotStore(File(root, "native")),
            sessions = SessionStore(File(root, "native")),
            exporter = null,
            availableBytes = { Long.MAX_VALUE }
        )
        state.switchGame(PesGame.PES2017)
        val p13Root = File(root, "pes13")
        pes13 = Pes13State(
            scope = CoroutineScope(Dispatchers.Main),
            backupRoot = File(p13Root, "backups"),
            currencyStorage = MemoryCurrencyStorage(),
            sessions = Pes13SessionStore(p13Root, File(p13Root, "backups")),
            ioDispatcher = Dispatchers.Main
        )
        appGame = AppGame.PES2017
        page = 0
        LanguageState.set(AppLanguage.ENGLISH)
        savesDir = saves!!
        originalArchive = File(savesDir, "Pes 2017.zip").readBytes()
        val onImport: () -> Unit = { state.openFile(File(savesDir, "Pes 2017.zip")) }
        val onExport: () -> Unit = { state.exportToDownloads() }
        val onImportFolder: () -> Unit = { pes13.importLocalFolder(File(savesDir, "KONAMI")) }
        val onExportFolder: () -> Unit = {
            val writer = LocalFolder(p13Out, "Download")
            val reader = object : Pes13FolderReader {
                override val label: String = "Download"
                override fun readAll(subPath: String): List<Pes13TreeFile> =
                    LocalFolder(p13Out, "Download").readAll(subPath)
            }
            pes13.exportFolder(writer, reader)
        }
        val onSelectGame: (AppGame) -> Unit = { pick ->
            appGame = pick
            pick.native?.let { native -> if (native != state.game) state.switchGame(native) }
        }
        compose.setContent {
            if (variant == 1) {
                TyphonRoot(
                    state = state,
                    pes13 = pes13,
                    appGame = appGame,
                    onSelectGame = onSelectGame,
                    onImport = onImport,
                    onExport = onExport,
                    onImportFolder = onImportFolder,
                    onExportFolder = onExportFolder,
                    onShareExport = {},
                    onOpenExport = {},
                    onGithub = {},
                    onOpenUrl = {}
                )
            } else {
                VariantRoot(
                    variant = variant,
                    state = state,
                    pes13 = pes13,
                    appGame = appGame,
                    onSelectGame = onSelectGame,
                    onImport = onImport,
                    onExport = onExport,
                    onImportFolder = onImportFolder,
                    onExportFolder = onExportFolder,
                    onShareExport = {},
                    onOpenExport = {},
                    onGithub = {},
                    onOpenUrl = {}
                )
            }
        }
        ui()
    }

    @Test
    fun `variant opens shows its own layout navigates and runs real save workflows`() {
        // 1. Opens without crash and shows this variant's own root and title.
        compose.onNodeWithTag("variant_root_$variant").assertExists()
        compose.onAllNodesWithText(expectedTitle(), substring = true).onFirst().assertExists()
        assertTrue(
            "the Android 11 picker notice must not be shown",
            compose.onAllNodesWithText("Android 11 and newer", substring = true)
                .fetchSemanticsNodes().isEmpty()
        )

        // 2. Navigation: every page of this variant opens without crash.
        for (i in 0 until pageCount()) {
            goToPage(i)
            compose.onNodeWithTag("variant_root_$variant").assertExists()
        }
        goToPage(0)

        // 2b. The Language button opens the selector with all five native names.
        if (variant == 1) {
            compose.onNodeWithTag("language_button").performClick()
            ui()
            for (language in AppLanguage.entries) {
                compose.onNodeWithTag("language_option_${language.code}").assertExists()
                compose.onAllNodesWithText(language.nativeName).onFirst().assertExists()
            }
            compose.onNodeWithTag("language_option_ar").performClick()
            ui()
            assertEquals(AppLanguage.ARABIC, LanguageState.language)
            compose.onAllNodesWithText("استيراد ملف حفظ").onFirst().assertExists()
            compose.onAllNodesWithText("التحقق من التحديثات").onFirst().assertExists()
            compose.onNodeWithTag("language_option_fr").performClick()
            ui()
            assertEquals(AppLanguage.FRENCH, LanguageState.language)
            compose.onAllNodesWithText("IMPORTER UNE SAUVEGARDE").onFirst().assertExists()
            compose.onNodeWithTag("language_option_pt").performClick()
            ui()
            assertEquals(AppLanguage.PORTUGUESE, LanguageState.language)
            compose.onAllNodesWithText("IMPORTAR GRAVAÇÃO").onFirst().assertExists()
            compose.onNodeWithTag("language_option_es").performClick()
            ui()
            assertEquals(AppLanguage.SPANISH, LanguageState.language)
            compose.onAllNodesWithText("IMPORTAR PARTIDA").onFirst().assertExists()
            compose.onNodeWithTag("language_option_en").performClick()
            ui()
            assertEquals(AppLanguage.ENGLISH, LanguageState.language)
            compose.onAllNodesWithText("IMPORT SAVE").onFirst().assertExists()
        }

        // 3. Import the user's real PES 2017 archive through the UI button.
        clickText("IMPORT SAVE")
        waitFor("PES 2017 loaded") { state.isLoaded || state.lastError != null }
        assertNull("PES 2017 import failed: ${state.lastError}", state.lastError)
        assertEquals(4, state.careers.size)
        val ml = state.careers.first { it.isMasterLeague }
        val start = ml.originalValues
        assertNotNull("real PES 2017 budget was not read", start)

        // 4. Correct save information is shown on the career page.
        val careerPage = when (variant) {
            1 -> 0
            5 -> 1
            8 -> 1
            else -> 0
        }
        goToPage(careerPage)
        compose.onAllNodesWithText(ml.displayName, substring = true).onFirst().assertExists()

        // 5. Edit and apply Transfer Budget through the Apply control.
        val financePage = when (variant) {
            1 -> 0
            5 -> 2
            8 -> 0
            10 -> 1
            else -> 1
        }
        goToPage(financePage)
        compose.onAllNodesWithText("TRANSFER BUDGET", substring = true).onFirst().assertExists()
        // Each of Original / Draft / Applied is on its own row and the long number shows in full.
        for (row in listOf("original", "draft", "applied")) {
            assertTrue(
                "value row $row must exist",
                compose.onAllNodesWithTag("value_row_$row").fetchSemanticsNodes().isNotEmpty()
            )
        }
        compose.onAllNodesWithText("%,d".format(state.shown(start!!.transfer))).onFirst().assertExists()
        state.setActiveCareer(ml.id)
        val newTransfer = start!!.transfer + 5_000_000L
        state.transferDraft = state.shown(newTransfer).toString()
        ui()
        clickText("APPLY TRANSFER BUDGET", scroll = variant == 1)
        waitFor("transfer applied") { state.busy == null && (ml.applied || state.lastError != null) }
        assertNull("apply failed: ${state.lastError}", state.lastError)
        assertEquals(MlBudget.Values(newTransfer, start.salaryCap), ml.appliedValues)

        // 6. Edit Salary Budget and press Save Changes through the UI button.
        val wages = 20_000_000L
        val salaryDelta = 4_000_000L
        val shownNow = start.salaryCap - wages
        state.salaryCurrentDraft = state.shown(shownNow).toString()
        state.salaryNewDraft = state.shown(shownNow + salaryDelta).toString()
        ui()
        clickText("SAVE CHANGES")
        waitFor("Save Changes committed") {
            state.busy == null && (state.banner?.contains("Changes applied in memory") == true || state.lastError != null)
        }
        assertNull("Save Changes failed: ${state.lastError}", state.lastError)
        val expected = MlBudget.Values(newTransfer, start.salaryCap + salaryDelta)
        assertEquals(expected, ml.appliedValues)
        assertEquals(expected, MlBudget.PES2017.read(ml.working!!))

        // 7. Export through the UI button, verify the ZIP and re-import it.
        if (variant == 5) goToPage(0)
        clickText("EXPORT SAVE")
        waitFor("export built") { state.busy == null && (state.pendingExport != null || state.lastError != null) }
        assertNull("export failed: ${state.lastError}", state.lastError)
        val pending = state.pendingExport
        assertNotNull("export did not produce a ZIP", pending)
        assertNull("ZIP verification failed", ExportArchiveBuilder.verify(pending!!.file.bytes, pending.expected))
        val outcome = SaveImporter.import(pending.file.bytes, "export.zip")
        assertTrue("export must re-import as native", outcome is ImportOutcome.Native)
        val again = (outcome as ImportOutcome.Native).backup
        val pkg = again.packageFor(ml.pkg.dataPath)
        assertNotNull("export lost ${ml.pkg.dataPath}", pkg)
        assertEquals(expected, MlBudget.PES2017.read(pkg!!.bytes))
        // Original archive on disk is untouched.
        assertTrue(originalArchive.contentEquals(File(savesDir, "Pes 2017.zip").readBytes()))

        // 8. Switch to PES 2013 through the game control and import the real KONAMI folder.
        selectGame(AppGame.PES2013)
        if (variant == 5) goToPage(0)
        clickText("IMPORT FOLDER")
        waitFor("PES 2013 folder loaded") { pes13.isLoaded || pes13.lastError != null }
        assertNull("PES 2013 import failed: ${pes13.lastError}", pes13.lastError)
        assertTrue(
            "the Android 11 notice must not be shown in the PES 2013 folder card",
            compose.onAllNodesWithText("Android 11 and newer", substring = true)
                .fetchSemanticsNodes().isEmpty()
        )
        assertEquals(4, pes13.layout!!.saves.count { it.value.kind == com.typhon.peseditor.pes13.Pes13Kind.MASTER_LEAGUE || it.value.kind == com.typhon.peseditor.pes13.Pes13Kind.BECOME_A_LEGEND })
        if (variant == 5) goToPage(1)
        val path = "Pro Evolution Soccer 2013/save/ML01.bin"
        val before = pes13.layout!!.saves.getValue(path).gp
        assertEquals(300L, before)
        pes13.setActive(path)
        ui()
        // Typing is locked: only the quick buttons change GP and Club Value.
        compose.onNodeWithTag("p13_gp_input").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("p13_club_value_input").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("p13_gp_1m").performScrollTo().performClick()
        ui()
        assertEquals("1000000", pes13.gpDraft)
        clickText("SAVE CHANGES")
        waitFor("PES 2013 GP saved") {
            pes13.busy == null && (pes13.session?.isGpEdited(path) == true || pes13.lastError != null)
        }
        assertNull("PES 2013 Save Changes failed: ${pes13.lastError}", pes13.lastError)
        assertEquals(1_000_000L, pes13.activeGp)
        assertEquals(1_000_000L, Pes13Save.parse(Pes13Crypt.decrypt(pes13.session!!.workingFiles().getValue(path)), "ML01.bin").gp)

        // Club Value has +1K, +1M, +10M and MAX buttons plus Apply, Undo and Revert; typing is
        // locked. It works before a currency is picked (Euro value).
        pes13.setActive(path)
        ui()
        assertFalse("the PES 2013 currency must start unknown", pes13.currencyKnown)
        for (label in listOf("APPLY CLUB VALUE", "UNDO CLUB", "REVERT CLUB")) {
            assertTrue(
                "$label button must exist",
                compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            )
        }
        compose.onNodeWithTag("p13_club_1m").performScrollTo().performClick()
        ui()
        assertEquals("1000000", pes13.clubDraft)
        clickText("APPLY CLUB VALUE", scroll = true)
        waitFor("PES 2013 club value applied") {
            pes13.busy == null && (pes13.session?.isClubEdited(path) == true || pes13.lastError != null)
        }
        assertNull("PES 2013 club apply failed: ${pes13.lastError}", pes13.lastError)
        assertEquals(100_000_000L, pes13.session!!.editsFor(path).clubValue)
        assertEquals(
            100_000_000L,
            Pes13Save.parse(
                Pes13Crypt.decrypt(pes13.session!!.workingFiles().getValue(path)),
                "ML01.bin"
            ).clubValue
        )
        clickText("UNDO CLUB", scroll = true)
        waitFor("PES 2013 club value undone") {
            pes13.busy == null && pes13.session?.isClubEdited(path) == false
        }
        assertNull("PES 2013 club undo failed: ${pes13.lastError}", pes13.lastError)
        assertEquals(1_000_000L, pes13.session!!.editsFor(path).gp)
        pes13.setActive(path)
        ui()
        compose.onNodeWithTag("p13_club_max").performScrollTo().performClick()
        ui()
        assertEquals(pes13.maxClubDisplayed.toString(), pes13.clubDraft)
        clickText("APPLY CLUB VALUE", scroll = true)
        waitFor("PES 2013 club value applied again") {
            pes13.busy == null && (pes13.session?.isClubEdited(path) == true || pes13.lastError != null)
        }
        assertNull("PES 2013 second club apply failed: ${pes13.lastError}", pes13.lastError)
        assertEquals(Pes13Save.MAX_CLUB_VALUE, pes13.session!!.editsFor(path).clubValue)

        // Become a Legend player values have +10 and Apply, Undo and Revert controls.
        val blPath = "Pro Evolution Soccer 2013/save/BL01.bin"
        val blOriginal = pes13.layout!!.saves.getValue(blPath).abilityValue(0)!!
        pes13.setActive(blPath)
        ui()
        for (label in listOf("APPLY PLAYER VALUES", "UNDO PLAYER", "REVERT PLAYER")) {
            assertTrue(
                "$label button must exist",
                compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            )
        }
        compose.onNodeWithTag("p13_ability_0").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("p13_ability_max_0").assertExists()
        clickText("+10", scroll = true)
        val blBumped = (blOriginal + 10).coerceAtMost(99)
        assertEquals(blBumped.toString(), pes13.abilityDrafts[0])
        clickText("APPLY PLAYER VALUES", scroll = true)
        waitFor("PES 2013 player value applied") {
            pes13.busy == null &&
                (pes13.session?.editsFor(blPath)?.abilities?.isNotEmpty() == true || pes13.lastError != null)
        }
        assertNull("PES 2013 player apply failed: ${pes13.lastError}", pes13.lastError)
        assertEquals(blBumped, pes13.session!!.editsFor(blPath).abilities[0])
        assertEquals(
            blBumped,
            Pes13Save.parse(
                Pes13Crypt.decrypt(pes13.session!!.workingFiles().getValue(blPath)),
                "BL01.bin"
            ).abilityValue(0)
        )

        // 9. Export the folder through the UI button and re-import it.
        if (variant == 5) goToPage(0)
        clickText("EXPORT FOLDER")
        waitFor("PES 2013 folder exported") { pes13.busy == null && (pes13.exportResult != null || pes13.lastError != null) }
        assertNull("PES 2013 export failed: ${pes13.lastError}", pes13.lastError)
        assertTrue(pes13.exportResult!!.issues.joinToString("; "), pes13.exportResult!!.ok)
        assertTrue(pes13.reimportIssues.joinToString("; "), pes13.reimportIssues.isEmpty())
        val exported = LocalFolder(p13Out, "Download").readAll().map {
            Pes13TreeFile(it.path.removePrefix("KONAMI/"), it.bytes)
        }
        val reimported = Pes13Detect.detect(exported, "Download")
        assertEquals(1_000_000L, reimported.saves.getValue(path).gp)
        assertEquals(1_000_000L, Pes13Format.readU32(Pes13Crypt.decrypt(File(p13Out, "KONAMI/$path").readBytes()), Pes13Format.GP_OFFSET))
        assertEquals(Pes13Save.MAX_CLUB_VALUE, reimported.saves.getValue(path).clubValue)
        assertEquals(blBumped, reimported.saves.getValue(blPath).abilityValue(0))
        // Original user folder is untouched.
        assertEquals(300L, Pes13Detect.detect(LocalFolder(File(savesDir, "KONAMI"), "KONAMI").readAll(), "KONAMI").saves.getValue(path).gp)
    }
}
