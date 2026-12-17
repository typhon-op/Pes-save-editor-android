package com.typhon.peseditor

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.typhon.peseditor.export.ExportJournal
import com.typhon.peseditor.export.MediaExport
import com.typhon.peseditor.export.MediaStoreGateway
import com.typhon.peseditor.export.SafExport
import com.typhon.peseditor.pes13.SafFolder
import com.typhon.peseditor.saf.PersistResult
import com.typhon.peseditor.saf.PrefSafLocations
import com.typhon.peseditor.saf.SafKeys
import com.typhon.peseditor.saf.SafSupport
import com.typhon.peseditor.save.Pes13SessionStore
import com.typhon.peseditor.save.SaveStore
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.AppGame
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.CurrencyStore
import com.typhon.peseditor.ui.Pes13State
import com.typhon.peseditor.ui.ThemeStore
import com.typhon.peseditor.ui.TyphonRoot
import com.typhon.peseditor.ui.VariantRoot
import com.typhon.peseditor.ui.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.typhon.peseditor.i18n.LanguageState.load(applicationContext)
        // The status bar stays visible: the window is laid out between the system bars, so no
        // content is drawn under the clock, the battery indicator or the charging icon. This
        // call also keeps that true on Android versions that default to edge-to-edge.
        WindowCompat.setDecorFitsSystemWindows(window, true)

        val store = SaveStore(applicationContext)
        val themeStore = ThemeStore(applicationContext)
        val snapshots = SnapshotStore(applicationContext.filesDir)
        val sessions = SessionStore(applicationContext.filesDir)
        val journal = ExportJournal(File(applicationContext.filesDir, "session/export-journal.json"))
        val exporter = MediaExport(
            gateway = MediaStoreGateway(applicationContext),
            journal = journal,
            appPackage = applicationContext.packageName
        )
        val safLocations = PrefSafLocations(applicationContext)

        setContent {
            val scope = rememberCoroutineScope()
            val state = remember {
                BudgetState(
                    store = store,
                    scope = scope,
                    themeStorage = themeStore,
                    currencyStorage = CurrencyStore(applicationContext),
                    snapshots = snapshots,
                    sessions = sessions,
                    exporter = exporter,
                    availableBytes = { store.usableBytes() },
                    safLocations = safLocations
                )
            }
            val pes13 = remember {
                val pes13Root = File(applicationContext.filesDir, "pes13")
                Pes13State(
                    scope = scope,
                    backupRoot = File(pes13Root, "backups"),
                    // PES 2013 keeps its own currency key, apart from the other two games.
                    currencyStorage = CurrencyStore(applicationContext),
                    sessions = Pes13SessionStore(pes13Root, File(pes13Root, "backups")),
                    safLocations = safLocations
                )
            }
            // The selected game survives a rotation. PES 2017/2018 share the native workspace;
            // PES 2013 keeps its own folder workspace, so neither can read the other's offsets.
            var selectedGame by rememberSaveable { mutableStateOf(AppGame.PES2018.name) }
            val appGame = runCatching { AppGame.valueOf(selectedGame) }.getOrDefault(AppGame.PES2018)
            val context = LocalContext.current
            val safExport = remember { SafExport(context) }

            fun keepFolderAccess(uri: Uri): Boolean {
                val result = SafSupport.takePersistable(contentResolver, uri, write = true)
                if (result == PersistResult.DENIED) {
                    state.lastError = "Access to that folder was denied. Pick a folder the app may use."
                    pes13.lastError = "Access to that folder was denied. Pick a folder the app may use."
                    return false
                }
                // The current pick is still usable when a provider cannot persist the grant.
                return true
            }

            fun folderLabel(uri: Uri): String =
                safExport.label(uri).ifBlank { "KONAMI" }

            LaunchedEffect(Unit) {
                state.restoreSession()
                pes13.restoreSession()
                state.refreshStorage()
                val recovery = withContext(Dispatchers.IO) { exporter.recover() }
                state.reportRecovery(recovery)
            }

            val openUrl: (String) -> Unit = { url ->
                runCatching {
                    ContextCompat.startActivity(
                        context,
                        Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                        null
                    )
                }
            }

            // Import uses ACTION_OPEN_DOCUMENT. A persisted read grant lets a later session read
            // the last choice without asking for broad storage permission.
            val importLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri == null) {
                    state.cancelImport()
                } else {
                    SafSupport.takePersistable(contentResolver, uri, write = false)
                    state.importFromUri(
                        uri, SafSupport.displayName(contentResolver, uri),
                        SafSupport.locationLabel(uri)
                    )
                }
            }

            fun folderImporter(uri: Uri): SafFolder = SafFolder(context, uri, folderLabel(uri))

            // PES 2013 import uses ACTION_OPEN_DOCUMENT_TREE. Android 11+ blocks Android/data and
            // Android/obb in the picker; a blocked tree is detected and never opened directly.
            val folderImport = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocumentTree()
            ) { uri: Uri? ->
                if (uri == null) {
                    pes13.cancelFolderPick()
                } else {
                    val blocked = SafSupport.restrictedTreeReason(uri)
                    if (blocked != null) {
                        pes13.rejectFolderSelection(blocked)
                    } else if (keepFolderAccess(uri)) {
                        val label = folderLabel(uri)
                        pes13.rememberImportLocation(uri.toString(), label)
                        pes13.importFolder(folderImporter(uri))
                    }
                }
            }

            // PES 2013 export writes a folder tree with ACTION_OPEN_DOCUMENT_TREE, because the
            // game needs several files and folders. Each file is read back and checked.
            val folderExport = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocumentTree()
            ) { uri: Uri? ->
                if (uri == null) {
                    pes13.cancelExport()
                } else {
                    val blocked = SafSupport.restrictedTreeReason(uri)
                    if (blocked != null) {
                        pes13.rejectFolderSelection(blocked)
                    } else if (keepFolderAccess(uri)) {
                        val label = folderLabel(uri)
                        pes13.rememberExportLocation(uri.toString(), label)
                        val folder = SafFolder(context, uri, label)
                        pes13.exportFolder(folder, folder)
                    }
                }
            }

            // PES 2017/2018 export uses ACTION_CREATE_DOCUMENT so the user names one ZIP file.
            // The ZIP is already built and verified when this dialog opens.
            val destinationPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip")
            ) { uri: Uri? ->
                if (uri == null) {
                    state.cancelDelivery()
                } else {
                    SafSupport.takePersistable(contentResolver, uri, write = true)
                    state.deliverToDocument(uri, safExport)
                }
            }
            LaunchedEffect(state.exportPickerRequest) {
                if (state.exportPickerRequest > 0) {
                    destinationPicker.launch(state.exportSuggestedName)
                }
            }

            // Share and Open act on the exact Downloads row that was verified, so they cannot
            // point at a different file or at a path that is not there.
            val shareExport: () -> Unit = {
                state.lastExport?.let { summary ->
                    runCatching {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, Uri.parse(summary.uri))
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(
                            Intent.createChooser(send, "Share ${summary.fileName}")
                        )
                    }
                }
            }

            val openExport: () -> Unit = {
                state.lastExport?.let { summary ->
                    runCatching {
                        val view = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(Uri.parse(summary.uri), "application/zip")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(view)
                    }
                }
            }

            val onSelectGame: (AppGame) -> Unit = { pick ->
                selectedGame = pick.name
                val native = pick.native
                // Switching to PES 2013 leaves the 2017/2018 workspace loaded and untouched.
                if (native != null && native != state.game) state.switchGame(native)
            }
            val onImport: () -> Unit = {
                importLauncher.launch(
                    arrayOf(
                        "application/octet-stream",
                        "application/zip",
                        "application/x-zip-compressed",
                        "*/*"
                    )
                )
            }
            val onExport: () -> Unit = { state.exportToDownloads() }
            val onImportFolder: () -> Unit = { folderImport.launch(pes13.importFolderStartUri()) }
            val onExportFolder: () -> Unit = { folderExport.launch(pes13.exportFolderStartUri()) }
            val onGithub: () -> Unit = { openUrl(UpdateChecker.REPO_URL) }
            if (BuildConfig.VARIANT_ID == 1) {
                TyphonRoot(
                    state = state,
                    pes13 = pes13,
                    appGame = appGame,
                    onSelectGame = onSelectGame,
                    onImport = onImport,
                    onExport = onExport,
                    onImportFolder = onImportFolder,
                    onExportFolder = onExportFolder,
                    onShareExport = shareExport,
                    onOpenExport = openExport,
                    onGithub = onGithub,
                    onOpenUrl = openUrl
                )
            } else {
                VariantRoot(
                    variant = BuildConfig.VARIANT_ID,
                    state = state,
                    pes13 = pes13,
                    appGame = appGame,
                    onSelectGame = onSelectGame,
                    onImport = onImport,
                    onExport = onExport,
                    onImportFolder = onImportFolder,
                    onExportFolder = onExportFolder,
                    onShareExport = shareExport,
                    onOpenExport = openExport,
                    onGithub = onGithub,
                    onOpenUrl = openUrl
                )
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()
}
