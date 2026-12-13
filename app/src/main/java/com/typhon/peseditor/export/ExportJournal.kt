package com.typhon.peseditor.export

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
            val f = flatJson(text) ?: return null
            if (f["schema"] != "1") return null
            val opId = f["opId"] ?: return null
            val name = f["requestedName"] ?: return null
            val hash = f["expectedSha256"] ?: return null
            val size = f["expectedSize"]?.toLongOrNull() ?: return null
            val state = runCatching { ExportState.valueOf(f["state"] ?: "") }.getOrNull() ?: return null
            return ExportRecord(opId, name, f["uri"], hash, size, state, f["createdAt"]?.toLongOrNull() ?: 0L)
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
}

enum class ExportState { PENDING_INSERT, WRITING, VERIFIED, PUBLISHED, FAILED }

/** Atomic journal for the one export that may be in flight. */
class ExportJournal(file: File) {

    var file: File = file
        private set

    fun load(): ExportRecord? {
        if (!file.isFile) return null
        return runCatching { ExportRecord.parse(file.readText()) }.getOrNull()
    }

    fun save(record: ExportRecord) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(record.toJson())
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw IllegalStateException("Could not write the export journal.")
        }
    }

    fun clear() {
        file.delete()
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
