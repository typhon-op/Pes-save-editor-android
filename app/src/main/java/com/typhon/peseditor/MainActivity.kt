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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.typhon.peseditor.export.ExportJournal
import com.typhon.peseditor.export.MediaExport
import com.typhon.peseditor.export.MediaStoreGateway
import com.typhon.peseditor.save.SaveStore
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.ThemeStore
import com.typhon.peseditor.ui.TyphonRoot
import com.typhon.peseditor.ui.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

        setContent {
            val scope = rememberCoroutineScope()
            val state = remember {
                BudgetState(
                    store = store,
                    scope = scope,
                    themeStorage = themeStore,
                    snapshots = snapshots,
                    sessions = sessions,
                    exporter = exporter,
                    availableBytes = { store.usableBytes() }
                )
            }
            val context = LocalContext.current

            LaunchedEffect(Unit) {
                state.restoreSession()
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

            val importLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) state.importFromUri(uri, queryDisplayName(uri))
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

            TyphonRoot(
                state = state,
                onImport = {
                    importLauncher.launch(
                        arrayOf(
                            "application/octet-stream",
                            "application/zip",
                            "application/x-zip-compressed",
                            "*/*"
                        )
                    )
                },
                onExport = { state.exportToDownloads() },
                onShareExport = shareExport,
                onOpenExport = openExport,
                onGithub = { openUrl(UpdateChecker.REPO_URL) },
                onOpenUrl = openUrl
            )
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()
}
