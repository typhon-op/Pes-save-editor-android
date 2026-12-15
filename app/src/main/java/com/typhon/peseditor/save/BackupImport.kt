package com.typhon.peseditor.save

import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.stfs.StfsPackage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class DiagnosticStatus { ACCEPTED, REJECTED, SKIPPED, DETAIL }

data class ImportDiagnostic(
    val path: String,
    val size: Long,
    val status: DiagnosticStatus,
    val detail: String
)

/** One file lifted out of a ZIP (or a lone file chosen by the user). */
data class ArchiveEntry(
    val name: String,
    val bytes: ByteArray,
    val directory: Boolean,
    val time: Long
)

/** A save package found inside a native-port backup. */
class NativePackage(
    val dataPath: String,
    val folder: String,
    val bytes: ByteArray,
    val save: NativeSave,
    val title: String,
    val description: String,
    val displayName: String,
    val backupCopy: Boolean,
    val nested: Boolean,
    val infBytes: ByteArray? = null,
    /** Stable slot of this package: its folder name, or its file name for a bare save. */
    val slot: String = ""
) {
    val saveType: NativeSaveType get() = save.saveType
    val game: GameProfile? get() = save.game
    fun label(): String = buildString {
        append(save.header.gameLabel)
        append(" · ")
        append(save.header.type.label)
        if (backupCopy) append(" (rotated copy)")
    }
}

/** The whole imported backup: every archive entry, plus the packages discovered inside. */
class NativeBackup(
    val sourceName: String,
    val archive: Boolean,
    val entries: List<ArchiveEntry>,
    val packages: List<NativePackage>,
    val diagnostics: List<ImportDiagnostic>,
    val notes: List<String>
) {
    /** Master League first, then Become a Legend, then anything else; rotated copies last. */
    fun primary(): NativePackage = packages.sortedWith(
        compareBy<NativePackage> { it.nested }
            .thenBy { it.backupCopy }
            .thenBy {
                when (it.saveType) {
                    NativeSaveType.MASTER_LEAGUE -> 0
                    NativeSaveType.BECOME_A_LEGEND -> 1
                    NativeSaveType.SYSTEM -> 2
                    NativeSaveType.OTHER -> 3
                }
            }
            .thenBy { it.dataPath }
    ).first()

    fun packageFor(path: String): NativePackage? = packages.firstOrNull { it.dataPath == path }

    /**
     * Rebuilds the archive with the edited payload swapped in. Every other entry keeps its
     * original bytes and its position, so unrelated data is preserved exactly.
     */
    fun rebuild(replacements: Map<String, ByteArray>): ByteArray {
        if (!archive) {
            return replacements[packages.first().dataPath]
                ?: throw SaveException("Nothing to export: the save was not edited.")
        }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for (entry in entries) {
                val target = ZipEntry(entry.name)
                if (entry.time > 0) target.time = entry.time
                zip.putNextEntry(target)
                if (!entry.directory) {
                    zip.write(replacements[entry.name] ?: entry.bytes)
                }
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /**
     * Compares an exported ZIP with the imported one: entry names, order, directory status,
     * uncompressed size and content. Edited entries must equal [replacements].
     * Returns null when the archive matches, or a short reason.
     */
    fun verifyArchive(exported: ByteArray, replacements: Map<String, ByteArray>): String? {
        if (!archive) return null
        val actual = ArrayList<Triple<String, Boolean, ByteArray>>()
        try {
            ZipInputStream(ByteArrayInputStream(exported)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val content = if (entry.isDirectory) ByteArray(0) else zip.readBytes()
                    actual.add(Triple(entry.name.replace('\\', '/'), entry.isDirectory, content))
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            return "The exported archive is not a readable ZIP (${e.message})."
        }
        if (actual.size != entries.size) {
            return "The export has ${actual.size} archive entries, expected ${entries.size}."
        }
        for (i in entries.indices) {
            val want = entries[i]
            val got = actual[i]
            if (want.name != got.first) return "Archive entry ${i + 1} was renamed."
            if (want.directory != got.second) return "Archive entry ${want.name} changed type."
            if (want.directory) continue
            val expected = replacements[want.name] ?: want.bytes
            if (expected.size != got.third.size) {
                return "Archive entry ${want.name} changed size."
            }
            if (!expected.contentEquals(got.third)) {
                return "Archive entry ${want.name} changed content."
            }
        }
        return null
    }
}

/** An editing session over one package inside an imported backup. */
class NativeEditSession(val backup: NativeBackup, val pkg: NativePackage) {

    val save: NativeSave get() = pkg.save
    val game: GameProfile? get() = pkg.game
    val saveType: NativeSaveType get() = pkg.saveType
    val changedCount: Int get() = pkg.save.changedCount

    fun buildExport(): ByteArray {
        val modified = pkg.save.applyChanges()
        return backup.rebuild(mapOf(pkg.dataPath to modified))
    }

    /** Full round trip: rebuild -> re-import the produced archive -> compare every edited field. */
    fun verify(exported: ByteArray, extraRanges: List<IntRange> = emptyList()): NativeVerification {
        var payload = exported
        if (backup.archive) {
            val outcome = runCatching { SaveImporter.import(exported, "export.zip") }.getOrElse {
                return NativeVerification(
                    false,
                    listOf("The exported archive cannot be re-imported: ${it.message}"),
                    0,
                    pkg.save.changedCount,
                    "re-import failed"
                )
            }
            if (outcome !is ImportOutcome.Native) {
                return NativeVerification(
                    false,
                    listOf("The exported archive was not recognised as a native backup"),
                    0,
                    pkg.save.changedCount,
                    "re-import failed"
                )
            }
            val again = outcome.backup.packageFor(pkg.dataPath)
                ?: return NativeVerification(
                    false,
                    listOf("The exported archive no longer holds ${pkg.dataPath}"),
                    0,
                    pkg.save.changedCount,
                    "package missing"
                )
            payload = again.bytes
            if (again.save.header.type != pkg.save.header.type) {
                return NativeVerification(
                    false,
                    listOf("Exported save type changed to ${again.save.header.type.label}"),
                    0,
                    pkg.save.changedCount,
                    "type mismatch"
                )
            }
        }
        return pkg.save.verify(payload, extraRanges)
    }
}

sealed class ImportOutcome {
    data class Native(val backup: NativeBackup) : ImportOutcome()
    data class Xbox(val loaded: LoadedSave, val diagnostics: List<ImportDiagnostic>) : ImportOutcome()
}

/** Import refused with a human headline plus the full technical report. */
class ImportFailure(
    val headline: String,
    val report: List<ImportDiagnostic>
) : SaveException(headline)

/**
 * Multi-format import router.
 *
 * Distinguishes, by signature and structure only (never by filename):
 *  - native Android port backups (a ZIP of `saves/<package>/{data.bin,.xcontent,data.inf}`);
 *  - an Xbox 360 STFS package;
 *  - an extracted Xbox 360 save folder or a lone encrypted PES payload;
 *  - a ZIP holding any of the above, nested folders included, with nested ZIPs inspected too.
 *
 * A ZIP is never handed to the PES decryption routine as if its own header were a save
 * header; only individual payload files are.
 */
object SaveImporter {

    private const val MAX_ENTRIES = 4096
    private const val MAX_DEPTH = 3
    private const val MAX_TOTAL = 512L * 1024 * 1024

    private val METADATA_SUFFIXES = listOf(
        ".xcontent", ".inf", ".png", ".jpg", ".jpeg", ".txt", ".md", ".json", ".db", ".ini", ".log"
    )

    fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            (bytes[2].toInt() == 3 || bytes[2].toInt() == 5 || bytes[2].toInt() == 7)

    fun import(bytes: ByteArray, fileName: String): ImportOutcome {
        val diagnostics = ArrayList<ImportDiagnostic>()

        if (isZip(bytes)) return importArchive(bytes, fileName, diagnostics)

        val probe = NativeFormat.probe(bytes)
        if (probe is NativeProbe.Match) {
            val save = NativeSave.parse(bytes)
            val pkg = NativePackage(
                dataPath = fileName,
                folder = "",
                bytes = bytes,
                save = save,
                title = save.header.type.label,
                description = "",
                displayName = fileName,
                backupCopy = false,
                nested = false,
                slot = fileName
            )
            diagnostics.add(
                ImportDiagnostic(fileName, bytes.size.toLong(), DiagnosticStatus.ACCEPTED, pkg.label())
            )
            return ImportOutcome.Native(
                NativeBackup(
                    sourceName = fileName,
                    archive = false,
                    entries = emptyList(),
                    packages = listOf(pkg),
                    diagnostics = diagnostics,
                    notes = listOf("Single native-port save file selected directly")
                )
            )
        }

        // Xbox 360 STFS package, or a raw encrypted payload (EDIT data).
        val loaded = SaveDetector.load(bytes, fileName)
        diagnostics.add(
            ImportDiagnostic(
                fileName,
                bytes.size.toLong(),
                DiagnosticStatus.ACCEPTED,
                "${loaded.decoded.profile.displayName} · ${loaded.source.name} · ${loaded.decoded.confidence}% confidence"
            )
        )
        return ImportOutcome.Xbox(loaded, diagnostics)
    }

    private fun importArchive(
        bytes: ByteArray,
        fileName: String,
        diagnostics: MutableList<ImportDiagnostic>
    ): ImportOutcome {
        val entries = readArchive(bytes, "", 0, diagnostics)
        if (entries.isEmpty()) {
            throw ImportFailure("The archive is empty: it holds no files at all.", diagnostics)
        }
        val files = entries.filter { !it.directory }
        if (files.isEmpty()) {
            throw ImportFailure("The archive holds only folders, with no save data inside.", diagnostics)
        }

        // Option A: a ZIP that holds another ZIP (for example "Two saves.zip" with an inner
        // "Pes 2017.zip") cannot be edited safely, because the inner archive would be copied
        // back unchanged while the export looks successful. Refuse it with a clear reason.
        val nestedZip = files.firstOrNull { isZip(it.bytes) }
        if (nestedZip != null) {
            diagnostics.add(
                ImportDiagnostic(
                    nestedZip.name,
                    nestedZip.bytes.size.toLong(),
                    DiagnosticStatus.REJECTED,
                    "nested ZIP archive: import the inner PES 2017 or PES 2018 ZIP directly"
                )
            )
            throw ImportFailure(
                "This archive holds another ZIP file (${nestedZip.name}). Nested archives are " +
                    "not supported. Extract it first, then import the inner PES 2017.zip or " +
                    "PES 2018.zip directly.",
                diagnostics
            )
        }

        val collector = Collector(diagnostics)
        scanFiles(files, 0, collector, nested = false)

        if (collector.packages.isNotEmpty()) {
            val notes = ArrayList<String>()
            notes.add(
                "Android native-port backup: ${collector.packages.size} save package(s) found under " +
                    "${collector.packages.map { it.folder }.distinct().joinToString(", ")}"
            )
            val primary = NativeBackup(fileName, true, entries, collector.packages, diagnostics, notes).primary()
            notes.add("Opened automatically: ${primary.label()} (${primary.dataPath})")
            return ImportOutcome.Native(
                NativeBackup(fileName, true, entries, collector.packages, diagnostics, notes)
            )
        }

        collector.loaded?.let { return ImportOutcome.Xbox(it, diagnostics) }

        throw ImportFailure(explainEmpty(files.size, diagnostics), diagnostics)
    }

    private class Collector(val diagnostics: MutableList<ImportDiagnostic>) {
        val packages = ArrayList<NativePackage>()
        var loaded: LoadedSave? = null
    }

    private fun scanFiles(
        files: List<ArchiveEntry>,
        depth: Int,
        collector: Collector,
        nested: Boolean
    ) {
        for (entry in files) {
            val base = entry.name.substringAfterLast('/')
            val lower = base.lowercase()
            when {
                NativeFormat.isNative(entry.bytes) -> {
                    val parsed = runCatching { NativeSave.parse(entry.bytes) }
                    parsed.onSuccess { save ->
                        collector.packages.add(makePackage(files, entry, save, nested))
                        collector.diagnostics.add(
                            ImportDiagnostic(
                                entry.name,
                                entry.bytes.size.toLong(),
                                DiagnosticStatus.ACCEPTED,
                                "${save.header.gameLabel} · ${save.header.type.label} · ${save.teams.size} teams · " +
                                    "${save.players.size} players · ${save.header.gameEvidence}"
                            )
                        )
                    }.onFailure { error ->
                        collector.diagnostics.add(
                            ImportDiagnostic(
                                entry.name,
                                entry.bytes.size.toLong(),
                                DiagnosticStatus.REJECTED,
                                error.message ?: "unreadable native save"
                            )
                        )
                    }
                }

                isZip(entry.bytes) -> {
                    if (depth >= MAX_DEPTH) {
                        collector.diagnostics.add(
                            ImportDiagnostic(entry.name, entry.bytes.size.toLong(), DiagnosticStatus.SKIPPED, "nested archive depth limit reached")
                        )
                    } else {
                        collector.diagnostics.add(
                            ImportDiagnostic(entry.name, entry.bytes.size.toLong(), DiagnosticStatus.DETAIL, "nested archive: inspected")
                        )
                        val inner = readArchive(entry.bytes, entry.name + "!/", depth + 1, collector.diagnostics)
                        scanFiles(inner.filter { !it.directory }, depth + 1, collector, nested = true)
                    }
                }

                lower.endsWith(".bin") -> {
                    val decoded = runCatching { SaveDetector.decrypt(entry.bytes) }.getOrDefault(emptyList())
                        .firstOrNull { it.confidence >= 55 }
                    if (decoded != null && collector.loaded == null) {
                        collector.loaded = LoadedSave(
                            decoded = decoded,
                            originalBytes = entry.bytes,
                            stfs = null,
                            stfsFile = null,
                            source = SaveSource.ZIP_ENTRY,
                            displayName = entry.name
                        )
                        collector.diagnostics.add(
                            ImportDiagnostic(
                                entry.name,
                                entry.bytes.size.toLong(),
                                DiagnosticStatus.ACCEPTED,
                                "encrypted PES ${decoded.profile.displayName} payload (${decoded.confidence}% confidence)"
                            )
                        )
                    } else {
                        val nativeReason = (NativeFormat.probe(entry.bytes) as? NativeProbe.Reject)?.reason
                        val detail = if (nativeReason != null && entry.bytes.size > 0x50 &&
                            NativeFormat.readBe32(entry.bytes, NativeFormat.HEADER_TAG_OFFSET) == NativeFormat.HEADER_TAG.toLong()
                        ) {
                            "native-port save rejected: $nativeReason"
                        } else {
                            "not a native-port save, and the PES header does not decrypt with either game key"
                        }
                        collector.diagnostics.add(
                            ImportDiagnostic(
                                entry.name,
                                entry.bytes.size.toLong(),
                                DiagnosticStatus.REJECTED,
                                detail
                            )
                        )
                    }
                }

                METADATA_SUFFIXES.any { lower.endsWith(it) } -> {
                    collector.diagnostics.add(
                        ImportDiagnostic(entry.name, entry.bytes.size.toLong(), DiagnosticStatus.SKIPPED, "package metadata")
                    )
                }

                else -> {
                    collector.diagnostics.add(
                        ImportDiagnostic(entry.name, entry.bytes.size.toLong(), DiagnosticStatus.SKIPPED, "not a recognised save file")
                    )
                }
            }
        }
    }

    private fun makePackage(
        files: List<ArchiveEntry>,
        entry: ArchiveEntry,
        save: NativeSave,
        nested: Boolean
    ): NativePackage {
        val folder = if (entry.name.contains('/')) entry.name.substringBeforeLast('/') + "/" else ""
        val xcontent = files.firstOrNull { it.name == folder + ".xcontent" }
        // PES 2018 stores the readable name in a sibling ".title" file next to the package
        // folder (content/00000001/ML00000000.title). Read it when it is there and valid.
        val titleFile = if (folder.isNotBlank()) {
            files.firstOrNull { it.name == folder.trimEnd('/') + ".title" }
        } else null
        val inf = files.firstOrNull { it.name == folder + "data.inf" }
        val title = inf?.let { readInfTitle(it.bytes) } ?: save.header.type.label
        val description = inf?.let { readInfDescription(it.bytes) } ?: ""
        val slot = folder.trimEnd('/').substringAfterLast('/').ifBlank {
            entry.name.substringAfterLast('/').substringBeforeLast('.').ifBlank { "save" }
        }
        val named = xcontent?.let { readXcontentName(it.bytes) }.orEmpty()
            .ifBlank { titleFile?.let { readTitleName(it.bytes) }.orEmpty() }
        val display = named.ifBlank { slot }
        return NativePackage(
            dataPath = entry.name,
            folder = if (folder.isBlank()) "" else folder,
            bytes = entry.bytes,
            save = save,
            title = title,
            description = description,
            displayName = display,
            backupCopy = folder.contains(".bak") || entry.name.contains(".bak/"),
            nested = nested,
            infBytes = inf?.bytes,
            slot = slot
        )
    }

    private fun readInfTitle(bytes: ByteArray): String = cString(bytes, 0, 128)

    private fun readInfDescription(bytes: ByteArray): String {
        if (bytes.size <= 0x80) return ""
        return cString(bytes, 0x80, 256).replace("\r", "").trim()
    }

    private fun readXcontentName(bytes: ByteArray): String {
        if (bytes.size < 16) return ""
        val start = 8
        val length = minOf(84, bytes.size - start)
        val name = runCatching {
            String(bytes, start, length, Charsets.UTF_16BE).substringBefore('\u0000').trim()
        }.getOrDefault("")
        return name.takeIf { isReadableName(it) }.orEmpty()
    }

    /**
     * Reads a PES 2018 sibling ".title" file. It is UTF-16BE text padded with zero bytes.
     * Any odd size, NUL-filled or non-printable content is treated as unavailable, so the
     * caller falls back to the stable slot ID instead of showing a broken name.
     */
    private fun readTitleName(bytes: ByteArray): String {
        if (bytes.size < 2 || bytes.size % 2 != 0) return ""
        val usable = bytes.copyOf(minOf(bytes.size, 512))
        val name = runCatching {
            String(usable, Charsets.UTF_16BE).substringBefore('\u0000').trim()
        }.getOrDefault("")
        return name.takeIf { isReadableName(it) }.orEmpty()
    }

    private fun isReadableName(value: String): Boolean {
        if (value.isBlank() || value.length > 64) return false
        return value.all { it == ' ' || it == '-' || it == '.' || it == '\'' || it.isLetterOrDigit() }
    }

    private fun cString(bytes: ByteArray, offset: Int, max: Int): String {
        var end = offset
        val limit = minOf(offset + max, bytes.size)
        while (end < limit && bytes[end] != 0.toByte()) end++
        if (end <= offset) return ""
        return String(bytes, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun readArchive(
        bytes: ByteArray,
        prefix: String,
        depth: Int,
        diagnostics: MutableList<ImportDiagnostic>
    ): List<ArchiveEntry> {
        val out = ArrayList<ArchiveEntry>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (out.size >= MAX_ENTRIES) {
                        diagnostics.add(
                            ImportDiagnostic(prefix + "<archive>", bytes.size.toLong(), DiagnosticStatus.SKIPPED, "entry limit $MAX_ENTRIES reached")
                        )
                        break
                    }
                    val name = prefix + entry.name.replace('\\', '/')
                    if (entry.isDirectory) {
                        out.add(ArchiveEntry(name, ByteArray(0), true, entry.time))
                        zip.closeEntry()
                        continue
                    }
                    val content = zip.readBytes()
                    total += content.size
                    if (total > MAX_TOTAL) {
                        throw ImportFailure(
                            "The archive expands to more than ${MAX_TOTAL / (1024 * 1024)} MB; import stopped for safety.",
                            diagnostics
                        )
                    }
                    out.add(ArchiveEntry(name, content, false, entry.time))
                    zip.closeEntry()
                }
            }
        } catch (failure: ImportFailure) {
            throw failure
        } catch (error: Exception) {
            if (out.isEmpty()) {
                throw ImportFailure(
                    "The archive is damaged or is not a readable ZIP file (${error.javaClass.simpleName}: ${error.message}).",
                    diagnostics
                )
            }
            diagnostics.add(
                ImportDiagnostic(
                    prefix + "<archive>",
                    bytes.size.toLong(),
                    DiagnosticStatus.REJECTED,
                    "archive ended early: ${error.message}"
                )
            )
        }
        return out
    }

    private fun explainEmpty(fileCount: Int, diagnostics: List<ImportDiagnostic>): String {
        val rejected = diagnostics.filter { it.status == DiagnosticStatus.REJECTED }
        val header = "No PES save found inside the archive.\n\n"
        val body = buildString {
            append("$fileCount file(s) were inspected. ")
            if (rejected.isEmpty()) {
                append("None of them is PES 2017/2018 save data: ")
                append(diagnostics.take(6).joinToString(", ") { it.path.substringAfterLast('/') })
                append(".")
            } else {
                append("${rejected.size} candidate file(s) were rejected:\n")
                rejectLines(rejected).forEach { append(it).append('\n') }
            }
        }
        return header + body
    }

    private fun rejectLines(rejected: List<ImportDiagnostic>): List<String> = rejected.take(5).map {
        "· ${it.path}: ${it.detail}"
    }
}
