package com.typhon.peseditor

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.typhon.peseditor.i18n.AppLanguage
import com.typhon.peseditor.i18n.LanguageState
import com.typhon.peseditor.i18n.tr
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h1600dp-mdpi")
class LocalizationUiTest {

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

    @Test
    fun `all five languages have complete tables and only Arabic is right to left`() {
        assertEquals(5, AppLanguage.entries.size)
        assertTrue(AppLanguage.ARABIC.rtl)
        assertTrue(AppLanguage.entries.filter { it != AppLanguage.ARABIC }.none { it.rtl })
        LanguageState.set(AppLanguage.FRENCH)
        assertEquals("ENREGISTRER LES MODIFICATIONS", tr("Save changes").uppercase())
        LanguageState.set(AppLanguage.PORTUGUESE)
        assertEquals("GUARDAR ALTERAÇÕES", tr("Save changes").uppercase())
        LanguageState.set(AppLanguage.SPANISH)
        assertEquals("GUARDAR CAMBIOS", tr("Save changes").uppercase())
        LanguageState.set(AppLanguage.ARABIC)
        assertEquals("حفظ التغييرات", tr("Save changes"))
        // Dynamic messages use the translated patterns instead of staying in English.
        assertTrue(tr("Transfer Budget applied for PES 2018 · press EXPORT SAVE").contains("PES 2018"))
        assertTrue(!tr("Transfer Budget applied for PES 2018 · press EXPORT SAVE").contains("applied"))
        LanguageState.set(AppLanguage.FRENCH)
        assertTrue(tr("Transfer Budget applied for PES 2018 · press EXPORT SAVE").contains("Budget de transfert appliqué"))
    }

    @Test
    fun `the chosen language is stored and read after a restart`() {
        val app = RuntimeEnvironment.getApplication()
        for (language in AppLanguage.entries) {
            LanguageState.set(language)
            LanguageState.save(app)
            LanguageState.set(AppLanguage.ENGLISH)
            LanguageState.load(app)
            assertEquals(language, LanguageState.language)
        }
        LanguageState.set(AppLanguage.ENGLISH)
        LanguageState.save(app)
    }

    @Test
    fun `language selector shows five native names applies the choice app wide and closes`() {
        val root = Files.createTempDirectory("typhon-language-ui").toFile()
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
        state.switchGame(PesGame.PES2018)
        val pes13 = Pes13State(
            scope = CoroutineScope(Dispatchers.Main),
            backupRoot = File(p13Root, "backups"),
            currencyStorage = MemoryCurrencyStorage(),
            sessions = Pes13SessionStore(p13Root, File(p13Root, "backups")),
            ioDispatcher = Dispatchers.Main
        )
        val appGame = AppGame.PES2018
        compose.setContent {
            TyphonRoot(
                state = state,
                pes13 = pes13,
                appGame = appGame,
                onSelectGame = {},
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
        compose.waitForIdle()

        compose.onNodeWithTag("language_button").performClick()
        compose.waitForIdle()
        for (language in AppLanguage.entries) {
            compose.onNodeWithTag("language_option_${language.code}").assertExists()
            compose.onAllNodesWithText(language.nativeName).onFirst().assertExists()
        }

        compose.onNodeWithTag("language_option_fr").performClick()
        compose.waitForIdle()
        assertEquals(AppLanguage.FRENCH, LanguageState.language)
        compose.onAllNodesWithText("IMPORTER UNE SAUVEGARDE").onFirst().assertExists()
        compose.onAllNodesWithText("VÉRIFIER LES MISES À JOUR").onFirst().assertExists()

        compose.onNodeWithTag("language_option_ar").performClick()
        compose.waitForIdle()
        assertEquals(AppLanguage.ARABIC, LanguageState.language)
        compose.onAllNodesWithText("استيراد ملف حفظ").onFirst().assertExists()

        compose.onNodeWithTag("language_option_pt").performClick()
        compose.waitForIdle()
        assertEquals(AppLanguage.PORTUGUESE, LanguageState.language)
        compose.onAllNodesWithText("IMPORTAR GRAVAÇÃO").onFirst().assertExists()

        compose.onNodeWithTag("language_option_es").performClick()
        compose.waitForIdle()
        assertEquals(AppLanguage.SPANISH, LanguageState.language)
        compose.onAllNodesWithText("IMPORTAR PARTIDA").onFirst().assertExists()

        compose.onNodeWithTag("language_option_en").performClick()
        compose.waitForIdle()
        assertEquals(AppLanguage.ENGLISH, LanguageState.language)
        compose.onAllNodesWithText("IMPORT SAVE").onFirst().assertExists()
    }
}
