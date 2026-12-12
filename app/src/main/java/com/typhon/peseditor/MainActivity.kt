package com.typhon.peseditor

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.typhon.peseditor.save.SaveStore
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.ThemeStore
import com.typhon.peseditor.ui.TyphonRoot
import com.typhon.peseditor.ui.UpdateChecker

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SaveStore(applicationContext)
        val themeStore = ThemeStore(applicationContext)

        setContent {
            val scope = rememberCoroutineScope()
            val state = remember { BudgetState(store, scope, themeStore) }
            val context = LocalContext.current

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

            val exportLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/octet-stream")
            ) { uri: Uri? ->
                if (uri != null) state.exportToUri(uri)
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
                onExport = {
                    val base = state.sourceName?.substringBeforeLast('.') ?: "PES2018-ML"
                    val extension = if (state.backup?.archive == true) "zip" else "bin"
                    exportLauncher.launch("${base.ifBlank { "PES2018-ML" }}-TYPHON.$extension")
                },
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
