package com.typhon.peseditor.saf

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns

/** A persisted Storage Access Framework location, when Android allows one. */
interface SafLocations {
    fun uri(key: String): String?
    fun label(key: String): String?
    fun remember(key: String, uri: String?, label: String?)
}

object SafKeys {
    const val IMPORT_FILE = "import_file"
    const val EXPORT_FILE = "export_file"
    const val PES13_IMPORT_FOLDER = "pes13_import_folder"
    const val PES13_EXPORT_FOLDER = "pes13_export_folder"
}

/** SharedPreferences store for the last document and folder choices. */
class PrefSafLocations(context: Context) : SafLocations {
    private val prefs = context.getSharedPreferences("typhon_saf", Context.MODE_PRIVATE)

    override fun uri(key: String): String? = prefs.getString("$key.uri", null)

    override fun label(key: String): String? = prefs.getString("$key.label", null)

    override fun remember(key: String, uri: String?, label: String?) {
        prefs.edit()
            .putString("$key.uri", uri)
            .putString("$key.label", label)
            .apply()
    }
}

/** In-memory store for tests. */
class MemorySafLocations : SafLocations {
    private val values = HashMap<String, String?>()
    override fun uri(key: String): String? = values["$key.uri"]
    override fun label(key: String): String? = values["$key.label"]
    override fun remember(key: String, uri: String?, label: String?) {
        values["$key.uri"] = uri
        values["$key.label"] = label
    }
}

/** The result of asking Android to keep access to a picked document or tree. */
enum class PersistResult { PERSISTED, NOT_SUPPORTED, DENIED }

/**
 * SAF rules that are the same for file import, file export and folder import/export.
 *
 * Android 11 (API 30) and newer hide `Android/data` and `Android/obb` from the system picker
 * and from tree access. The app never tries to go around that rule and never opens those paths
 * through a direct file path. The user must copy the folder to an accessible place or use the
 * ZIP fallback where the game provides one.
 */
object SafSupport {

    /** Shown in the UI so no screen claims that Android/data can be opened with the picker. */
    const val ANDROID_DATA_NOTICE =
        "Android 11 and newer block the system picker from opening Android/data and Android/obb. " +
            "If the save is inside Android/data, copy the KONAMI folder to Documents or Download " +
            "with a file manager, then pick that accessible copy. This app does not bypass the " +
            "restriction and needs no root or special tools."

    private val RESTRICTED = Regex("""(^|[:/])android/(data|obb)(/|$)""")
    private val ANDROID_ROOT = Regex("""(^|[:/])android$""")

    /**
     * Returns the explanation when [uri] points at a folder that Android 11+ blocks, or null
     * when the tree may be used. A content URI whose document id is not readable is not blocked
     * here; the provider error is reported when the folder is opened.
     */
    fun restrictedTreeReason(uri: Uri, sdkInt: Int = Build.VERSION.SDK_INT): String? {
        if (sdkInt < 30) return null
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val decoded = Uri.decode(id).replace('\\', '/').trim('/').lowercase()
        if (RESTRICTED.containsMatchIn(decoded)) {
            return "Android 11 and newer block the system picker from opening Android/data and " +
                "Android/obb. The folder \"$id\" cannot be selected through Storage Access " +
                "Framework. Copy the KONAMI folder to Documents or Download with a file manager, " +
                "then pick that copy. The app does not bypass this restriction and needs no root " +
                "or special tools."
        }
        if (ANDROID_ROOT.containsMatchIn(decoded)) {
            return "Android 11 and newer hide the data and obb folders inside Android from the " +
                "system picker. Pick the copied KONAMI folder in Documents or Download instead. " +
                "The app does not bypass this restriction and needs no root or special tools."
        }
        return null
    }

    /** Asks Android to keep read (and, when asked, write) access to a picked URI. */
    fun takePersistable(
        resolver: ContentResolver,
        uri: Uri,
        write: Boolean
    ): PersistResult {
        val flags = ContentResolver.SCHEME_CONTENT.let { _ ->
            if (write) {
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            } else {
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
        }
        return try {
            resolver.takePersistableUriPermission(uri, flags)
            PersistResult.PERSISTED
        } catch (e: SecurityException) {
            PersistResult.DENIED
        } catch (e: Exception) {
            PersistResult.NOT_SUPPORTED
        }
    }

    /** True when Android currently holds a persisted read grant for [uri]. */
    fun hasPersistedRead(resolver: ContentResolver, uri: Uri): Boolean =
        runCatching {
            resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        }.getOrDefault(false)

    /** True when Android currently holds a persisted write grant for [uri]. */
    fun hasPersistedWrite(resolver: ContentResolver, uri: Uri): Boolean =
        runCatching {
            resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        }.getOrDefault(false)

    /** The display name of a document URI, or null when the provider cannot answer. */
    fun displayName(resolver: ContentResolver, uri: Uri): String? {
        val fromOpenable = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        if (!fromOpenable.isNullOrBlank()) return fromOpenable
        return runCatching {
            resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** A short word for the folder that holds a document URI. */
    fun locationLabel(uri: Uri, fallback: String = "the location you picked"): String {
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return fallback
        val path = Uri.decode(id).substringAfter(':', id).trim('/')
        val parent = path.substringBeforeLast('/', "")
        return parent.substringAfterLast('/').ifBlank {
            if (path.isEmpty()) fallback else path.substringAfterLast('/')
        }
    }

    /** The user-facing message for a read or write failure on a document URI. */
    fun failureMessage(action: String, error: Throwable): String = when (error) {
        is SecurityException ->
            "Access to the selected location was denied or revoked. Pick it again. ($action)"
        is java.io.FileNotFoundException ->
            "The selected file or folder is no longer available. ($action)"
        else ->
            "$action failed: ${error.message ?: error.javaClass.simpleName}"
    }
}
