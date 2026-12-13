package com.typhon.peseditor.save

import com.typhon.peseditor.core.Hashing
import java.io.File

/**
 * The active session, stored as a small flat JSON document so a process death can be recovered.
 *
 * Loading validates the schema, the snapshot hash and size, and the working-copy hash. A bad
 * session is rejected, never repaired in place, and the snapshot is left alone.
 */
class SessionStore(root: File) {

    data class Session(
        val sourceSha256: String,
        val sourceSize: Long,
        val sourceName: String,
        val sourceUri: String?,
        val archive: Boolean,
        val packagePath: String,
        val payloadSize: Long,
        val transfer: Long,
        val salaryCap: Long,
        val workingSha256: String?,
        val applied: Boolean,
        val updatedAt: Long
    )

    sealed interface Load {
        data class Ok(val session: Session) : Load
        data object Empty : Load
        data class Rejected(val reason: String) : Load
    }

    private val dir = File(root, "session").apply { mkdirs() }
    private val file = File(dir, "session.json")
    private val working = File(dir, "working.bin")

    val snapshotStore = SnapshotStore(root)
    val workingFile: File get() = working

    fun save(session: Session) {
        val tmp = File(dir, "session.json.tmp")
        tmp.writeText(encode(session))
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw SaveException("The session could not be stored.")
        }
    }

    fun load(): Load {
        if (!file.isFile) return Load.Empty
        val text = runCatching { file.readText() }.getOrElse {
            return Load.Rejected("The session file is unreadable.")
        }
        val session = parse(text) ?: return Load.Rejected("The session file is damaged.")
        if (session.sourceSha256.length != 64) return Load.Rejected("The session has no valid source hash.")
        if (session.sourceSize <= 0) return Load.Rejected("The session has no valid source size.")
        when (snapshotStore.verify(session.sourceSha256, session.sourceSize)) {
            SnapshotStore.Status.MISSING ->
                return Load.Rejected("The stored original is missing. Import the save again.")
            SnapshotStore.Status.DAMAGED ->
                return Load.Rejected("The stored original is damaged. Import the save again.")
            SnapshotStore.Status.OK -> Unit
        }
        if (session.applied) {
            val expected = session.workingSha256
                ?: return Load.Rejected("The session has no working-copy hash.")
            val bytes = runCatching { working.readBytes() }.getOrNull()
                ?: return Load.Rejected("The working copy is missing. Revert to the original.")
            if (bytes.size.toLong() != session.payloadSize) {
                return Load.Rejected("The working copy has a different size. Revert to the original.")
            }
            if (Hashing.sha256(bytes) != expected) {
                return Load.Rejected("The working copy is damaged. Revert to the original.")
            }
        }
        return Load.Ok(session)
    }

    fun saveWorking(bytes: ByteArray): String {
        val hash = Hashing.sha256(bytes)
        val tmp = File(dir, "working.bin.tmp")
        tmp.outputStream().use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(working)) {
            working.delete()
            if (!tmp.renameTo(working)) throw SaveException("The working copy could not be stored.")
        }
        return hash
    }

    fun loadWorking(hash: String): ByteArray? {
        if (!working.isFile) return null
        val bytes = runCatching { working.readBytes() }.getOrNull() ?: return null
        return if (Hashing.sha256(bytes) == hash) bytes else null
    }

    fun clear() {
        file.delete()
        working.delete()
    }

    private fun encode(s: Session): String = buildString {
        append("{\"schema\":1")
        append(",\"sourceSha256\":\"").append(esc(s.sourceSha256)).append('"')
        append(",\"sourceSize\":").append(s.sourceSize)
        append(",\"sourceName\":\"").append(esc(s.sourceName)).append('"')
        append(",\"sourceUri\":").append(s.sourceUri?.let { "\"${esc(it)}\"" } ?: "null")
        append(",\"archive\":").append(s.archive)
        append(",\"packagePath\":\"").append(esc(s.packagePath)).append('"')
        append(",\"payloadSize\":").append(s.payloadSize)
        append(",\"transfer\":").append(s.transfer)
        append(",\"salaryCap\":").append(s.salaryCap)
        append(",\"workingSha256\":").append(s.workingSha256?.let { "\"${esc(it)}\"" } ?: "null")
        append(",\"applied\":").append(s.applied)
        append(",\"updatedAt\":").append(s.updatedAt)
        append('}')
    }

    private fun parse(text: String): Session? {
        if (!text.trim().startsWith("{")) return null
        val map = parseFlat(text) ?: return null
        if (map["schema"] != "1") return null
        return runCatching {
            Session(
                sourceSha256 = map["sourceSha256"] ?: return null,
                sourceSize = map["sourceSize"]!!.toLong(),
                sourceName = map["sourceName"] ?: "",
                sourceUri = map["sourceUri"],
                archive = map["archive"].toBoolean(),
                packagePath = map["packagePath"] ?: "",
                payloadSize = map["payloadSize"]!!.toLong(),
                transfer = map["transfer"]!!.toLong(),
                salaryCap = map["salaryCap"]!!.toLong(),
                workingSha256 = map["workingSha256"],
                applied = map["applied"].toBoolean(),
                updatedAt = map["updatedAt"]?.toLongOrNull() ?: 0L
            )
        }.getOrNull()
    }

    private fun esc(value: String): String = buildString {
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

    /** Flat JSON only: string, number, boolean or null values. */
    private fun parseFlat(text: String): Map<String, String?>? {
        val out = LinkedHashMap<String, String?>()
        var i = text.indexOf('{') + 1
        while (i < text.length) {
            while (i < text.length && (text[i].isWhitespace() || text[i] == ',')) i++
            if (i >= text.length || text[i] == '}') break
            if (text[i] != '"') return null
            i++
            val key = StringBuilder()
            while (i < text.length && text[i] != '"') {
                if (text[i] == '\\' && i + 1 < text.length) i++
                key.append(text[i]); i++
            }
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
                    if (text[i] == '\\' && i + 1 < text.length) {
                        i++
                        when (text[i]) {
                            'n' -> v.append('\n')
                            'r' -> v.append('\r')
                            't' -> v.append('\t')
                            else -> v.append(text[i])
                        }
                    } else {
                        v.append(text[i])
                    }
                    i++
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
