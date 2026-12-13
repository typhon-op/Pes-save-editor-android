package com.typhon.peseditor.save

import android.content.Context
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SaveEntry(
    val file: File,
    val name: String,
    val bytes: Long,
    val profile: String?,
    val modified: Long
)

data class BackupEntry(
    val file: File,
    val originalName: String,
    val createdAt: Long,
    val size: Long
)

/**
 * File-system side of the editor: imports, atomic exports, backups and the change journal.
 * Everything stays inside the app's private storage except files the user explicitly exports.
 */
class SaveStore(private val context: Context) {

    val savesDir = File(context.filesDir, "saves").apply { mkdirs() }
    val backupsDir = File(context.filesDir, "backups").apply { mkdirs() }
    val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
    val profilesDir = File(context.filesDir, "profiles").apply { mkdirs() }
    val careerProfiles = CareerProfileStore(profilesDir)
    private val historyFile = File(context.filesDir, "edit-history.txt")

    fun listSaves(): List<SaveEntry> = savesDir.listFiles()
        ?.filter { it.isFile }
        ?.sortedByDescending { it.lastModified() }
        ?.map { file ->
            SaveEntry(
                file = file,
                name = displayNameOf(file),
                bytes = file.length(),
                profile = runCatching { describe(file) }.getOrNull(),
                modified = file.lastModified()
            )
        } ?: emptyList()

    fun displayNameOf(file: File): String =
        runCatching {
            val outcome = SaveImporter.import(file.readBytes(), file.name)
            when (outcome) {
                is ImportOutcome.Native -> {
                    val pkg = outcome.backup.primary()
                    "${pkg.save.header.gameLabel} - ${pkg.saveType.label} (${file.name})"
                }
                is ImportOutcome.Xbox ->
                    "${outcome.loaded.decoded.profile.displayName} - ${outcome.loaded.displayName.substringAfterLast('/')}"
            }
        }.getOrDefault(file.name)

    /** Short profile label used by the library list. */
    private fun describe(file: File): String? = when (val outcome = SaveImporter.import(file.readBytes(), file.name)) {
        is ImportOutcome.Native -> outcome.backup.primary().save.header.gameLabel + " native backup"
        is ImportOutcome.Xbox -> outcome.loaded.decoded.profile.displayName
    }

    fun importFromUri(uri: Uri, suggestedName: String?): File {
        val name = sanitise(suggestedName ?: "save-${timestamp()}.pes")
        val target = File(savesDir, uniqueName(name))
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "The selected document could not be opened." }
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target
    }

    /** Reads a document chosen through the storage access framework. */
    /** Free bytes in private storage. Used for the pre-write checks. */
    fun usableBytes(): Long = context.filesDir.usableSpace

    fun readUri(uri: Uri): ByteArray = context.contentResolver.openInputStream(uri).use { input ->
        requireNotNull(input) { "The selected document could not be opened." }
        input.readBytes()
    }

    fun importBytes(bytes: ByteArray, name: String): File {
        val target = File(savesDir, uniqueName(sanitise(name)))
        target.writeBytes(bytes)
        return target
    }

    fun load(file: File): LoadedSave = SaveDetector.load(file.readBytes(), file.name)

    /** Backs up the untouched original bytes of a save. */
    fun backup(originalFile: File, sourceBytes: ByteArray): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val target = File(backupsDir, "${originalFile.nameWithoutExtension}-$stamp.orig")
        target.writeBytes(sourceBytes)
        return target
    }

    /** Atomic write: temp file in the same directory, then rename. */
    fun saveWorkingCopy(originalFile: File, bytes: ByteArray) {
        val tmp = File(originalFile.parentFile, "${originalFile.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(originalFile)) {
            originalFile.delete()
            if (!tmp.renameTo(originalFile)) {
                tmp.copyTo(originalFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun exportToUri(uri: Uri, bytes: ByteArray) {
        context.contentResolver.openOutputStream(uri, "wt").use { output ->
            requireNotNull(output) { "The destination document could not be opened for writing." }
            output.write(bytes)
            output.flush()
        }
    }

    fun listBackups(): List<BackupEntry> = backupsDir.listFiles()
        ?.filter { it.isFile }
        ?.sortedByDescending { it.lastModified() }
        ?.map {
            BackupEntry(
                file = it,
                originalName = it.name.substringBeforeLast('-'),
                createdAt = it.lastModified(),
                size = it.length()
            )
        } ?: emptyList()

    fun restoreBackup(backup: File, name: String): File {
        val target = File(savesDir, uniqueName(name))
        backup.copyTo(target, overwrite = true)
        log("Restored backup ${backup.name} as ${target.name}")
        return target
    }

    fun log(line: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        historyFile.appendText("$stamp  $line\n")
    }

    fun history(): List<String> =
        historyFile.takeIf { it.exists() }?.readLines()?.reversed()?.take(200) ?: emptyList()

    fun clearHistory() {
        historyFile.delete()
    }

    fun deleteSave(entry: SaveEntry) {
        entry.file.delete()
    }

    private fun uniqueName(name: String): String {
        var candidate = name
        var index = 1
        while (File(savesDir, candidate).exists()) {
            val dot = name.lastIndexOf('.')
            candidate = if (dot > 0) {
                "${name.substring(0, dot)}-${index}${name.substring(dot)}"
            } else {
                "$name-$index"
            }
            index++
        }
        return candidate
    }

    private fun sanitise(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(96).ifBlank { "save.pes" }

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}
