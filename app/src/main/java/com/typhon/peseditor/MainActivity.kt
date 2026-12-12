package com.typhon.peseditor

import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.typhon.peseditor.save.SaveStore
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.TyphonRoot

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val store = SaveStore(applicationContext)

        setContent {
            val scope = rememberCoroutineScope()
            val state = remember { BudgetState(store, scope) }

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
                }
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
