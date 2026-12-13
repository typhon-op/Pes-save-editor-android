package com.typhon.peseditor.export

import com.typhon.peseditor.save.FileSync
import com.typhon.peseditor.save.FileSyncEngine
import java.io.File
import java.security.SecureRandom

/** One export operation, written before the MediaStore row exists. */
data class ExportRecord(
    val opId: String,
    val requestedName: String,
    val uri: String?,
    val expectedSha256: String,
    val expectedSize: Long,
    val state: ExportState,
    val createdAt: Long
) {
    fun toJson(): String = buildString {
        append("{\"schema\":1")
        append(",\"opId\":\"").append(opId).append('"')
        append(",\"requestedName\":\"").append(escape(requestedName)).append('"')
        append(",\"uri\":").append(uri?.let { "\"${escape(it)}\"" } ?: "null")
        append(",\"expectedSha256\":\"").append(expectedSha256).append('"')
        append(",\"expectedSize\":").append(expectedSize)
        append(",\"state\":\"").append(state.name).append('"')
        append(",\"createdAt\":").append(createdAt)
        append('}')
    }

    companion object {
        fun parse(text: String): ExportRecord? {
            // A half-written or appended file is not a record, even when the first object parses.
            val trimmed = text.trim()
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
            val f = flatJson(text) ?: return null
            if (f["schema"] != "1") return null
            val opId = f["opId"] ?: return null
            val name = f["requestedName"] ?: return null
            val hash = f["expectedSha256"] ?: return null
            val size = f["expectedSize"]?.toLongOrNull() ?: return null
            val state = runCatching { ExportState.valueOf(f["state"] ?: "") }.getOrNull() ?: return null
            val record = ExportRecord(opId, name, f["uri"], hash, size, state, f["createdAt"]?.toLongOrNull() ?: 0L)
            return if (record.valid()) record else null
        }

        private fun escape(value: String): String = buildString {
            for (c in value) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    else -> if (c.code >= 32) append(c)
                }
            }
        }

        private fun flatJson(text: String): Map<String, String?>? {
            if (!text.trim().startsWith("{")) return null
            val out = LinkedHashMap<String, String?>()
            var i = text.indexOf('{') + 1
            while (i < text.length) {
                while (i < text.length && (text[i].isWhitespace() || text[i] == ',')) i++
                if (i >= text.length || text[i] == '}') break
                if (text[i] != '"') return null
                i++
                val key = StringBuilder()
                while (i < text.length && text[i] != '"') { key.append(text[i]); i++ }
                i++
                while (i < text.length && text[i] != ':') i++
                i++
                while (i < text.length && text[i].isWhitespace()) i++
                if (i >= text.length) return null
                val value: String?
                if (text[i] == '"') {
                    i++
                    val v = StringBuilder()
                    while (i < text.length && text[i] != '"') {
                        if (text[i] == '\\' && i + 1 < text.length) i++
                        v.append(text[i]); i++
                    }
                    i++
                    value = v.toString()
                } else {
                    val start = i
                    while (i < text.length && text[i] != ',' && text[i] != '}') i++
                    val raw = text.substring(start, i).trim()
                    value = if (raw == "null") null else raw
                }
                out[key.toString()] = value
            }
            return out
        }
    }

    /** A record is usable only when every field needed for recovery is present. */
    fun valid(): Boolean {
        if (opId.length != 16 || opId.any { it !in "0123456789abcdef" }) return false
        if (expectedSha256.length != 64 || expectedSha256.any { it !in "0123456789abcdef" }) return false
        if (expectedSize < 0) return false
        if (requestedName.isBlank()) return false
        return true
    }
}

enum class ExportState { PENDING_INSERT, WRITING, VERIFIED, PUBLISHED, FAILED }

/**
 * Atomic journal for the one export that may be in flight.
 *
 * A new record is written to a temporary file, synced, read back and parsed before it replaces
 * the current journal. The last valid journal is also kept as `<name>.previous`, so a damaged
 * or half-written journal falls back to the last committed state instead of being trusted or
 * silently discarded.
 */
class ExportJournal(
    file: File,
    private val sync: FileSyncEngine = FileSync
) {

    var file: File = file
        private set

    private val previous = File(file.parentFile, "${file.name}.previous")

    /** The current record, or the last valid previous record when the current one is damaged. */
    fun load(): ExportRecord? {
        read(file)?.let { return it }
        return read(previous)
    }

    fun save(record: ExportRecord) {
        require(record.valid()) { "The export record is incomplete." }
        val json = record.toJson()
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        sync.writeDurable(tmp, json.toByteArray(Charsets.UTF_8))
        val back = read(tmp)
        if (back != record) {
            tmp.delete()
            throw IllegalStateException("The export journal did not read back. The old journal was kept.")
        }

        if (file.isFile && read(file) != null) {
            val previousTmp = File(file.parentFile, "${file.name}.previous.tmp")
            val old = runCatching { file.readText() }.getOrNull()
            if (old != null) {
                sync.writeDurable(previousTmp, old.toByteArray(Charsets.UTF_8))
                if (read(previousTmp) == null) {
                    previousTmp.delete()
                    throw IllegalStateException(
                        "The previous export journal did not read back. The old journal was kept."
                    )
                }
                sync.replace(previousTmp, previous)
            }
        }

        try {
            sync.replace(tmp, file)
        } catch (e: Exception) {
            tmp.delete()
            throw IllegalStateException("The export journal could not be replaced. The old journal was kept.", e)
        }
        file.parentFile?.let { parent -> runCatching { sync.syncDirectory(parent) } }
    }

    /** Removes both the current and the previous journal after a completed operation. */
    fun clear() {
        file.delete()
        previous.delete()
    }

    private fun read(candidate: File): ExportRecord? {
        if (!candidate.isFile) return null
        val text = runCatching { candidate.readText() }.getOrNull() ?: return null
        return runCatching { ExportRecord.parse(text) }.getOrNull()
    }
}

object OperationIds {
    private const val ALPHABET = "0123456789abcdef"

    fun next(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(8)
        random.nextBytes(bytes)
        val out = StringBuilder(16)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(ALPHABET[v ushr 4]).append(ALPHABET[v and 0x0F])
        }
        return out.toString()
    }
}
