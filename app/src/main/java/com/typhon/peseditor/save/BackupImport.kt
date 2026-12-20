package com.typhon.peseditor.save

import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.stfs.StfsPackage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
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

/**
 * One file lifted out of a ZIP (or a lone file chosen by the user).
 *
 * The bytes of a large entry are read from the source archive on demand, never all kept in
 * memory together: a backup can hold up to 20 Master League and 20 Become a Legend saves.
 */
class ArchiveEntry(
    val name: String,
    private val storedBytes: ByteArray?,
    val directory: Boolean,
    val time: Long,
    private val sourceZip: ByteArray? = null,
    private val zipIndex: Int = -1
) {
    val bytes: ByteArray
        get() = storedBytes ?: sourceZip?.let { extractZipEntry(it, zipIndex) } ?: ByteArray(0)
}

private fun extractZipEntry(zip: ByteArray, index: Int): ByteArray {
    if (index < 0) return ByteArray(0)
    try {
        ZipInputStream(ByteArrayInputStream(zip)).use { stream ->
            var i = 0
            while (true) {
                val entry = stream.nextEntry ?: break
                if (i == index) {
                    if (entry.isDirectory) return ByteArray(0)
                    return stream.readBytes()
                }
                stream.closeEntry()
                i++
            }
        }
    } catch (_: Exception) {
    }
    return ByteArray(0)
}

/** A save package found inside a native-port backup. */
class NativePackage(
    val dataPath: String,
    val folder: String,
    val header: NativeHeader,
    private val bytesProvider: () -> ByteArray,
    private val saveProvider: (() -> NativeSave)? = null,
    val title: String,
    val description: String,
    val displayName: String,
    val backupCopy: Boolean,
    val nested: Boolean,
    val infBytes: ByteArray? = null,
    /** Stable slot of this package: its folder name, or its file name for a bare save. */
    val slot: String = "",
    /** Size of the payload inside the archive, known without loading it. */
    val payloadSize: Int = 0
) {
    val saveType: NativeSaveType get() = header.type
    val game: GameProfile? get() = header.game

    /** Payload bytes, read from the source archive when asked and not kept afterwards. */
    val bytes: ByteArray get() = bytesProvider()

    // Parsed once and kept, so an edit made through one caller is seen by the next one
    // (`NativeEditSession`, `NativeWorkspace`) instead of re-parsing the original bytes.
    private val parsedSave: NativeSave by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        saveProvider?.invoke() ?: NativeSave.parse(bytes)
    }

    val save: NativeSave get() = parsedSave

    fun label(): String = buildString {
        append(header.gameLabel)
        append(" · ")
        append(header.type.label)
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
    val notes: List<String>,
    /** The compressed source archive, kept once so any payload can be streamed out of it. */
    val sourceZip: ByteArray? = null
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
        val zipBytes = sourceZip
        if (zipBytes != null) {
            // Stream entry by entry straight from the source archive. Unedited entries are
            // copied with a small buffer, so the payloads never all sit in the heap together.
            val out = ByteArrayOutputStream(zipBytes.size.coerceAtLeast(1024))
            ZipOutputStream(out).use { zip ->
                ZipInputStream(ByteArrayInputStream(zipBytes)).use { input ->
                    while (true) {
                        val entry = input.nextEntry ?: break
                        val name = entry.name.replace('\\', '/')
                        val target = ZipEntry(entry.name)
                        if (entry.time > 0) target.time = entry.time
                        zip.putNextEntry(target)
                        if (!entry.isDirectory) {
                            val replacement = replacements[name]
                            if (replacement != null) {
                                zip.write(replacement)
                            } else {
                                copyStream(input, zip)
                            }
                        }
                        zip.closeEntry()
                        input.closeEntry()
                    }
                }
            }
            return out.toByteArray()
        }
        // Small in-memory backups built directly by tests keep the entry-list path.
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
     *
     * Both archives are streamed one entry at a time; a large backup is never expanded as a
     * whole in memory for the check.
     */
    fun verifyArchive(exported: ByteArray, replacements: Map<String, ByteArray>): String? {
        if (!archive) return null
        val zipBytes = sourceZip
        if (zipBytes == null) {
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
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { original ->
                ZipInputStream(ByteArrayInputStream(exported)).use { actual ->
                    var index = 0
                    while (true) {
                        val want = original.nextEntry
                        val got = actual.nextEntry
                        if (want == null && got == null) break
                        if (want == null) {
                            return "The export has more archive entries than expected."
                        }
                        if (got == null) {
                            return "The export has fewer archive entries than expected."
                        }
                        val wantName = want.name.replace('\\', '/')
                        val gotName = got.name.replace('\\', '/')
                        if (wantName != gotName) return "Archive entry ${index + 1} was renamed."
                        if (want.isDirectory != got.isDirectory) {
                            return "Archive entry $wantName changed type."
                        }
                        if (!want.isDirectory) {
                            val target = replacements[wantName]
                            if (target != null) {
                                val issue = compareStreamToBytes(actual, target)
                                if (issue == "size") return "Archive entry $wantName changed size."
                                if (issue == "content") return "Archive entry $wantName changed content."
                            } else {
                                val issue = compareStreams(original, actual)
                                if (issue == "size") return "Archive entry $wantName changed size."
                                if (issue == "content") return "Archive entry $wantName changed content."
                            }
                        }
                        original.closeEntry()
                        actual.closeEntry()
                        index++
                    }
                }
            }
        } catch (e: Exception) {
            return "The exported archive is not a readable ZIP (${e.message})."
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
 *  - a ZIP holding any of the above, nested folders included. A ZIP inside a ZIP is refused
 *    with a clear reason, because the editor cannot write the inner archive back safely.
 *
 * A ZIP is never handed to the PES decryption routine as if its own header were a save
 * header; only individual payload files are.
 */
object SaveImporter {

    private const val MAX_ENTRIES = 4096
    private const val MAX_TOTAL = 512L * 1024 * 1024

    private val METADATA_SUFFIXES = listOf(
        ".xcontent", ".title", ".inf", ".png", ".jpg", ".jpeg", ".txt", ".md", ".json", ".db", ".ini", ".log"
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
                header = save.header,
                bytesProvider = { bytes },
                saveProvider = { save },
                title = save.header.type.label,
                description = "",
                displayName = fileName,
                backupCopy = false,
                nested = false,
                slot = fileName,
                payloadSize = bytes.size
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

    private class Candidate(
        val name: String,
        val index: Int,
        val time: Long,
        val header: NativeHeader,
        val payloadSize: Int
    )

    private fun importArchive(
        bytes: ByteArray,
        fileName: String,
        diagnostics: MutableList<ImportDiagnostic>
    ): ImportOutcome {
        val entries = ArrayList<ArchiveEntry>()
        val metadata = HashMap<String, ByteArray>()
        val candidates = ArrayList<Candidate>()
        var loaded: LoadedSave? = null
        var fileCount = 0
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var index = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entries.size >= MAX_ENTRIES) {
                        diagnostics.add(
                            ImportDiagnostic("<archive>", bytes.size.toLong(), DiagnosticStatus.SKIPPED, "entry limit $MAX_ENTRIES reached")
                        )
                        break
                    }
                    val name = entry.name.replace('\\', '/')
                    if (entry.isDirectory) {
                        entries.add(ArchiveEntry(name, ByteArray(0), true, entry.time, bytes, index))
                        zip.closeEntry()
                        index++
                        continue
                    }
                    // One entry at a time. A large payload is parsed and dropped; its bytes are
                    // read again from the source archive only when a caller asks for them.
                    val content = zip.readBytes()
                    total += content.size
                    if (total > MAX_TOTAL) {
                        throw ImportFailure(
                            "The archive expands to more than ${MAX_TOTAL / (1024 * 1024)} MB; import stopped for safety.",
                            diagnostics
                        )
                    }
                    fileCount++
                    val lower = name.substringAfterLast('/').lowercase()
                    // A ZIP that holds another ZIP cannot be edited safely: the inner archive
                    // would be copied back unchanged while the export looks successful.
                    if (isZip(content)) {
                        diagnostics.add(
                            ImportDiagnostic(
                                name,
                                content.size.toLong(),
                                DiagnosticStatus.REJECTED,
                                "nested ZIP archive: import the inner PES 2017 or PES 2018 ZIP directly"
                            )
                        )
                        throw ImportFailure(
                            "This archive holds another ZIP file ($name). Nested archives are " +
                                "not supported. Extract it first, then import the inner PES 2017.zip or " +
                                "PES 2018.zip directly.",
                            diagnostics
                        )
                    }
                    val isNative = NativeFormat.isNative(content)
                    val small = content.size <= MAX_INLINE_ENTRY
                    when {
                        isNative -> {
                            val parsed = runCatching { NativeSave.parse(content) }
                            parsed.onSuccess { save ->
                                candidates.add(Candidate(name, index, entry.time, save.header, content.size))
                                diagnostics.add(
                                    ImportDiagnostic(
                                        name,
                                        content.size.toLong(),
                                        DiagnosticStatus.ACCEPTED,
                                        "${save.header.gameLabel} · ${save.header.type.label} · ${save.teams.size} teams · " +
                                            "${save.players.size} players · ${save.header.gameEvidence}"
                                    )
                                )
                            }.onFailure { error ->
                                diagnostics.add(
                                    ImportDiagnostic(
                                        name,
                                        content.size.toLong(),
                                        DiagnosticStatus.REJECTED,
                                        error.message ?: "unreadable native save"
                                    )
                                )
                            }
                        }

                        lower.endsWith(".bin") -> {
                            val decoded = runCatching { SaveDetector.decrypt(content) }.getOrDefault(emptyList())
                                .firstOrNull { it.confidence >= 55 }
                            if (decoded != null && loaded == null) {
                                loaded = LoadedSave(
                                    decoded = decoded,
                                    originalBytes = content,
                                    stfs = null,
                                    stfsFile = null,
                                    source = SaveSource.ZIP_ENTRY,
                                    displayName = name
                                )
                                diagnostics.add(
                                    ImportDiagnostic(
                                        name,
                                        content.size.toLong(),
                                        DiagnosticStatus.ACCEPTED,
                                        "encrypted PES ${decoded.profile.displayName} payload (${decoded.confidence}% confidence)"
                                    )
                                )
                            } else {
                                val nativeReason = (NativeFormat.probe(content) as? NativeProbe.Reject)?.reason
                                val detail = if (nativeReason != null && content.size > 0x50 &&
                                    NativeFormat.readBe32(content, NativeFormat.HEADER_TAG_OFFSET) == NativeFormat.HEADER_TAG.toLong()
                                ) {
                                    "native-port save rejected: $nativeReason"
                                } else {
                                    "not a native-port save, and the PES header does not decrypt with either game key"
                                }
                                diagnostics.add(
                                    ImportDiagnostic(name, content.size.toLong(), DiagnosticStatus.REJECTED, detail)
                                )
                            }
                        }

                        METADATA_SUFFIXES.any { lower.endsWith(it) } -> {
                            if (small) metadata[name] = content
                            diagnostics.add(
                                ImportDiagnostic(name, content.size.toLong(), DiagnosticStatus.SKIPPED, "package metadata")
                            )
                        }

                        else -> {
                            diagnostics.add(
                                ImportDiagnostic(name, content.size.toLong(), DiagnosticStatus.SKIPPED, "not a recognised save file")
                            )
                        }
                    }
                    entries.add(
                        ArchiveEntry(
                            name = name,
                            storedBytes = if (small && !isNative) content else null,
                            directory = false,
                            time = entry.time,
                            sourceZip = bytes,
                            zipIndex = index
                        )
                    )
                    zip.closeEntry()
                    index++
                }
            }
        } catch (failure: ImportFailure) {
            throw failure
        } catch (error: Exception) {
            if (entries.isEmpty()) {
                throw ImportFailure(
                    "The archive is damaged or is not a readable ZIP file (${error.javaClass.simpleName}: ${error.message}).",
                    diagnostics
                )
            }
            diagnostics.add(
                ImportDiagnostic(
                    "<archive>",
                    bytes.size.toLong(),
                    DiagnosticStatus.REJECTED,
                    "archive ended early: ${error.message}"
                )
            )
        }
        if (entries.isEmpty()) {
            throw ImportFailure("The archive is empty: it holds no files at all.", diagnostics)
        }
        if (fileCount == 0) {
            throw ImportFailure("The archive holds only folders, with no save data inside.", diagnostics)
        }

        val packages = candidates.map { candidate -> makePackage(candidate, metadata, bytes) }
        if (packages.isNotEmpty()) {
            val notes = ArrayList<String>()
            notes.add(
                "Android native-port backup: ${packages.size} save package(s) found under " +
                    "${packages.map { it.folder }.distinct().joinToString(", ")}"
            )
            val backup = NativeBackup(fileName, true, entries, packages, diagnostics, notes, bytes)
            notes.add("Opened automatically: ${backup.primary().label()} (${backup.primary().dataPath})")
            return ImportOutcome.Native(backup)
        }

        loaded?.let { return ImportOutcome.Xbox(it, diagnostics) }

        throw ImportFailure(explainEmpty(fileCount, diagnostics), diagnostics)
    }

    private fun makePackage(
        candidate: Candidate,
        metadata: Map<String, ByteArray>,
        sourceZip: ByteArray
    ): NativePackage {
        val entryName = candidate.name
        val folder = if (entryName.contains('/')) entryName.substringBeforeLast('/') + "/" else ""
        val xcontent = metadata[folder + ".xcontent"]
        // PES 2018 stores the readable name in a sibling ".title" file next to the package
        // folder (content/00000001/ML00000000.title). Read it when it is there and valid.
        val titleFile = if (folder.isNotBlank()) {
            metadata[folder.trimEnd('/') + ".title"]
        } else null
        val inf = metadata[folder + "data.inf"]
        val title = inf?.let { readInfTitle(it) } ?: candidate.header.type.label
        val description = inf?.let { readInfDescription(it) } ?: ""
        val slot = folder.trimEnd('/').substringAfterLast('/').ifBlank {
            entryName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "save" }
        }
        val named = xcontent?.let { readXcontentName(it) }.orEmpty()
            .ifBlank { titleFile?.let { readTitleName(it) }.orEmpty() }
        val display = named.ifBlank { slot }
        return NativePackage(
            dataPath = entryName,
            folder = if (folder.isBlank()) "" else folder,
            header = candidate.header,
            bytesProvider = { extractZipEntry(sourceZip, candidate.index) },
            title = title,
            description = description,
            displayName = display,
            backupCopy = folder.contains(".bak") || entryName.contains(".bak/"),
            nested = false,
            infBytes = inf,
            slot = slot,
            payloadSize = candidate.payloadSize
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

/** Metadata entries up to this size stay inline; larger entries are read on demand. */
private const val MAX_INLINE_ENTRY = 256 * 1024

private fun copyStream(input: InputStream, output: OutputStream) {
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        if (n > 0) output.write(buffer, 0, n)
    }
}

/** Fills [buffer] as far as the stream allows. Returns the count, or -1 at end of stream. */
private fun readChunk(input: InputStream, buffer: ByteArray): Int {
    var total = 0
    while (total < buffer.size) {
        val n = input.read(buffer, total, buffer.size - total)
        if (n < 0) break
        if (n == 0) continue
        total += n
    }
    return if (total == 0) -1 else total
}

/** Compares two entry streams with a small buffer. Returns "size", "content" or null. */
private fun compareStreams(a: InputStream, b: InputStream): String? {
    val ba = ByteArray(64 * 1024)
    val bb = ByteArray(64 * 1024)
    var diff = false
    while (true) {
        val na = readChunk(a, ba)
        val nb = readChunk(b, bb)
        if (na != nb) return "size"
        if (na < 0) break
        for (i in 0 until na) {
            if (ba[i] != bb[i]) {
                diff = true
                break
            }
        }
    }
    return if (diff) "content" else null
}

/** Compares an entry stream with [want] without loading the whole entry. */
private fun compareStreamToBytes(input: InputStream, want: ByteArray): String? {
    val buffer = ByteArray(64 * 1024)
    var offset = 0
    while (true) {
        val n = readChunk(input, buffer)
        if (n < 0) break
        if (offset + n > want.size) return "size"
        for (i in 0 until n) {
            if (buffer[i] != want[offset + i]) return "content"
        }
        offset += n
    }
    return if (offset != want.size) "size" else null
}
