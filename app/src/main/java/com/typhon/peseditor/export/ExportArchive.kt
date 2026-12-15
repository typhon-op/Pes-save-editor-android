package com.typhon.peseditor.export

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.save.PesGame
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One entry read back from a ZIP archive. */
class ArchiveEntry(val name: String, val directory: Boolean, val bytes: ByteArray)

/**
 * The exact file the user receives: the name, the folder and the bytes that were written.
 * The size and the SHA-256 come from those bytes, never from the provider's metadata.
 */
class ExportFile(
    val fileName: String,
    val folder: String,
    val bytes: ByteArray
) {
    val size: Long get() = bytes.size.toLong()
    val sha256: String get() = Hashing.sha256(bytes)
}

/** The published export, as the screen reports it. */
data class ExportSummary(
    val fileName: String,
    val folder: String,
    val size: Long,
    val sha256: String,
    val uri: String
)

/**
 * Builds and checks the ZIP the user transfers to the console.
 *
 * A save that was imported as a ZIP is already the archive the console expects, so it is
 * delivered unchanged. A save that was imported as a bare package is wrapped in one ZIP entry
 * named after the package, with its bytes untouched. Both cases are read back entry by entry
 * before anything is written to Downloads.
 */
object ExportArchiveBuilder {

    private fun gameTag(game: PesGame): String = game.label.replace(" ", "")

    /** `PES2017_ML_Export.zip`, `PES2018_BAL_Export.zip`, and so on. */
    fun fileName(game: PesGame, masterLeague: Boolean): String =
        "${gameTag(game)}_${if (masterLeague) "ML" else "BAL"}_Export.zip"

    /**
     * Name of an export that holds several applied careers.
     *
     * One career keeps the existing ML/BAL name. A mixed batch is `PES2018_ML-BAL_Export.zip`;
     * two or more careers of one mode add the count (`PES2017_ML2_Export.zip`). The combined
     * name is never the same as a single-career export name, so a combined file cannot silently
     * overwrite a single-career export.
     */
    fun combinedFileName(
        game: PesGame,
        hasMasterLeague: Boolean,
        hasBecomeALegend: Boolean,
        count: Int
    ): String {
        if (count <= 1) return fileName(game, hasMasterLeague)
        val suffix = when {
            hasMasterLeague && hasBecomeALegend -> "ML-BAL"
            hasMasterLeague -> "ML$count"
            else -> "BAL$count"
        }
        return "${gameTag(game)}_${suffix}_Export.zip"
    }

    /** `Download/PES2017` or `Download/PES2018`, the folder the ZIP is written to. */
    fun folder(game: PesGame): String = "Download/${gameTag(game)}"

    /** True when the bytes start like a ZIP archive. */
    fun isZip(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        if (bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return false
        return (bytes[2] == 3.toByte() && bytes[3] == 4.toByte()) ||
            (bytes[2] == 5.toByte() && bytes[3] == 6.toByte())
    }

    /** A safe ZIP entry name: no leading slash and no backslashes. */
    fun safeEntryName(name: String): String {
        val cleaned = name.replace('\\', '/').trim('/')
        return cleaned.ifBlank { "save.bin" }
    }

    /**
     * Returns the bytes to deliver. A rebuilt archive is returned unchanged; a bare package gets
     * a one-entry ZIP around exactly the same bytes.
     */
    fun wrap(rebuilt: ByteArray, entryName: String): ByteArray {
        if (isZip(rebuilt)) return rebuilt
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(safeEntryName(entryName)))
            zip.write(rebuilt)
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    /** Reads every entry back. Throws when the archive cannot be opened. */
    fun read(zip: ByteArray): List<ArchiveEntry> {
        val out = ArrayList<ArchiveEntry>()
        ZipInputStream(ByteArrayInputStream(zip)).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                val content = if (entry.isDirectory) ByteArray(0) else stream.readBytes()
                // Directory entries keep their trailing slash; only the leading one goes.
                val name = entry.name.replace('\\', '/').trimStart('/')
                out.add(ArchiveEntry(name, entry.isDirectory, content))
                stream.closeEntry()
            }
        }
        return out
    }

    /**
     * Checks that the archive can be opened and extracted and holds every expected file with the
     * expected bytes. Returns null when it does, or a readable reason.
     *
     * [expected] is the edited package content by path for an archive save, and the wrapped
     * package under its entry name for a bare save.
     */
    fun verify(zip: ByteArray, expected: Map<String, ByteArray>): String? {
        if (zip.isEmpty()) return "The ZIP archive is empty."
        if (!isZip(zip)) return "The file is not a ZIP archive."
        val entries = try {
            read(zip)
        } catch (e: Exception) {
            return "The ZIP archive cannot be opened (${e.message ?: e.javaClass.simpleName})."
        }
        val files = entries.filter { !it.directory }
        if (files.isEmpty()) return "The ZIP archive holds no file."
        if (files.all { it.bytes.isEmpty() }) return "Every file in the ZIP archive is empty."
        for ((name, want) in expected) {
            val wanted = safeEntryName(name)
            val got = entries.firstOrNull { it.name == wanted }
                ?: return "The ZIP archive does not hold $wanted."
            if (got.bytes.size != want.size || !got.bytes.contentEquals(want)) {
                return "The ZIP entry $wanted holds ${got.bytes.size} byte(s), " +
                    "but ${want.size} byte(s) were rebuilt."
            }
        }
        return null
    }
}
