package com.typhon.peseditor.export

import com.typhon.peseditor.core.Hashing
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException

/** One row in the Downloads collection, as the app sees it. */
data class MediaRow(
    val uri: String,
    val ownerPackage: String?,
    val displayName: String?,
    val pending: Boolean,
    val size: Long,
    val sha256: String?
)

/** Thin seam over MediaStore so the export and recovery rules can be tested on the JVM. */
interface MediaGateway {
    fun insertPending(displayName: String, mimeType: String, size: Long, folder: String): String?
    fun write(uri: String): OutputStream
    fun read(uri: String): InputStream
    fun row(uri: String): MediaRow?
    fun findByToken(token: String): List<MediaRow>

    /** Rows that may be an interrupted export of [displayName], when its URI is gone. */
    fun findByName(displayName: String): List<MediaRow> =
        findByToken(displayName.substringBeforeLast('.', displayName))
    fun setPending(uri: String, pending: Boolean): Boolean
    fun delete(uri: String): Boolean
}

sealed interface ExportResult {
    val message: String

    data class Published(
        val uri: String,
        val name: String,
        val recovered: Boolean
    ) : ExportResult {
        override val message: String
            get() = if (recovered) {
                "Export completed after restart. The file is visible in Downloads."
            } else {
                "Export completed successfully. The ZIP file is ready to transfer to your console."
            }
    }

    data class Refused(override val message: String) : ExportResult
    data class Failed(override val message: String) : ExportResult
    data object Nothing : ExportResult {
        override val message: String get() = "No unfinished export."
    }
}

/**
 * The only export path: create a new pending Downloads row, write, verify, publish.
 *
 * The journal is written before the row exists and before its URI is known, so every crash point
 * can be resolved by the operation token in the file name and by the recorded URI.
 */
class MediaExport(
    private val gateway: MediaGateway,
    private val journal: ExportJournal,
    private val appPackage: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { OperationIds.next() }
) {

    /**
     * Writes [bytes] to Downloads under exactly [fileName] in exactly [folder].
     *
     * [verifyStored] receives the bytes read back from the provider, once before publishing and
     * once after. A non-null answer is a failure: the file stays unverified and is never reported
     * as an export.
     */
    fun export(
        bytes: ByteArray,
        fileName: String,
        folder: String = FOLDER,
        verifyStored: ((ByteArray) -> String?)? = null
    ): ExportResult {
        val opId = newId()
        val name = fileName
        val hash = Hashing.sha256(bytes)
        var record = ExportRecord(
            opId = opId,
            requestedName = name,
            uri = null,
            expectedSha256 = hash,
            expectedSize = bytes.size.toLong(),
            state = ExportState.PENDING_INSERT,
            createdAt = clock()
        )
        journal.save(record)

        val uri = try {
            gateway.insertPending(name, MIME, bytes.size.toLong(), folder)
        } catch (e: Exception) {
            null
        }
        if (uri == null) {
            journal.save(record.copy(state = ExportState.FAILED))
            return ExportResult.Failed("The new file could not be created in Downloads. Nothing was written.")
        }
        record = record.copy(uri = uri, state = ExportState.WRITING)
        journal.save(record)

        try {
            gateway.write(uri).use { out -> out.write(bytes); out.flush() }
        } catch (c: CancellationException) {
            abandon(record, "The export was cancelled.")
            throw c
        } catch (e: Exception) {
            return abandon(record, "The export could not be written. Nothing was published.")
        }

        // Read the file back and compare the bytes written with the bytes stored. The
        // provider's SIZE column is not used as the only evidence: Android leaves it at 0 while
        // a row is still pending, and comparing that to the written size failed every export.
        val back = readBack(uri)
        val why = describeMismatch(record, back)
        if (why != null) {
            return abandon(record, "Export stage 'read back' failed: $why Nothing was published.")
        }
        val contentWhy = back?.bytes?.let { stored -> verifyStored?.invoke(stored) }
        if (contentWhy != null) {
            return abandon(
                record,
                "Export stage 'checking the ZIP contents' failed: $contentWhy Nothing was published."
            )
        }
        record = record.copy(state = ExportState.VERIFIED)
        journal.save(record)

        if (!gateway.setPending(uri, false)) {
            return abandon(record, "Export stage 'publish' failed: the file stays hidden. Nothing is visible in Downloads.")
        }

                val visible = readBack(uri)
        val visibleWhy = describeMismatch(record, visible)
        val visibleContentWhy = visible?.bytes?.let { stored -> verifyStored?.invoke(stored) }
        if (visible == null || visible.row.pending || visibleWhy != null || visibleContentWhy != null) {
            // Published but unverified: never claim success, never delete a visible file.
            journal.save(record.copy(state = ExportState.FAILED))
            return ExportResult.Failed(
                "Export stage 'verify after publishing' failed: " +
                    "${visibleWhy ?: visibleContentWhy} " +
                    "The file is in Downloads; check it before you use it."
            )
        }
        journal.save(record.copy(state = ExportState.PUBLISHED))
        journal.clear()
        return ExportResult.Published(uri, visible.row.displayName ?: name, recovered = false)
    }

    /** Resolves an unfinished export after a process death. */
    fun recover(): ExportResult = try {
        recoverInner()
    } catch (c: CancellationException) {
        throw c
    } catch (e: Exception) {
        // A provider exception must not delete the journal: the next start can try again.
        ExportResult.Failed(
            "The unfinished export could not be checked. The record was kept for the next start."
        )
    }

    private fun recoverInner(): ExportResult {
        val record = journal.load() ?: return ExportResult.Nothing
        if (record.state == ExportState.PUBLISHED) {
            journal.clear()
            return ExportResult.Nothing
        }

        var row: MediaRow? = record.uri?.let { gateway.row(it) }
        var candidates = 0
        if (row == null) {
            val found = gateway.findByName(record.requestedName)
            candidates = found.size
            if (candidates > 1) {
                return ExportResult.Refused(
                    "More than one unfinished export was found. Nothing was deleted. Check Downloads."
                )
            }
            row = found.firstOrNull()
        }
        if (row == null) {
            journal.save(record.copy(state = ExportState.FAILED))
            journal.clear()
            return ExportResult.Failed("The interrupted export was not completed. Start the export again.")
        }
        if (!owned(record, row)) {
            return ExportResult.Refused(
                "The unfinished file does not belong to this export. Nothing was deleted."
            )
        }

        val why = describeMismatch(record, readBack(row.uri))
        val good = why == null
        if (row.pending) {
            if (!good) {
                return if (gateway.delete(row.uri)) {
                    journal.clear()
                    ExportResult.Failed("The interrupted export was incomplete and was removed. Export again.")
                } else {
                    ExportResult.Refused(
                        "An incomplete hidden export could not be removed. Nothing else was changed."
                    )
                }
            }
            if (!gateway.setPending(row.uri, false)) {
                return ExportResult.Failed(
                    "An unfinished export could not be published. It stays hidden. Try again."
                )
            }
            val visible = readBack(row.uri)
            val again = describeMismatch(record, visible)
            if (visible == null || visible.row.pending || again != null) {
                journal.save(record.copy(state = ExportState.VERIFIED))
                return ExportResult.Failed(
                    "Export stage 'verify after publishing' failed: $again Check Downloads."
                )
            }
            journal.save(record.copy(state = ExportState.PUBLISHED))
            journal.clear()
            return ExportResult.Published(
                row.uri,
                visible.row.displayName ?: record.requestedName,
                recovered = true
            )
        }

        // Already visible: never delete, only report.
        if (!good) {
            journal.save(record.copy(state = ExportState.FAILED))
            return ExportResult.Failed(
                "A finished export has a different hash now ($why). It was left in Downloads and not changed."
            )
        }
        journal.save(record.copy(state = ExportState.PUBLISHED))
        journal.clear()
        return ExportResult.Published(row.uri, row.displayName ?: record.requestedName, recovered = true)
    }

    /** What the provider returns for one URI, read as bytes rather than trusted as metadata. */
    private class ReadBack(val row: MediaRow, val bytes: ByteArray?) {
        val length: Long get() = bytes?.size?.toLong() ?: -1L
        val sha256: String? get() = bytes?.let { Hashing.sha256(it) }
    }

    private fun readBack(uri: String): ReadBack? {
        val base = gateway.row(uri) ?: return null
        val bytes = runCatching { gateway.read(uri).use { it.readBytes() } }.getOrNull()
        return ReadBack(base, bytes)
    }

    /**
     * Why the read-back file is not the file that was written, or null when it is.
     *
     * The length and the SHA-256 of the bytes actually stored decide. A provider-reported size
     * of 0 is ignored: Android reports 0 for a pending row until it is published, which is not
     * evidence that the write failed.
     */
    private fun describeMismatch(record: ExportRecord, back: ReadBack?): String? {
        if (back == null) return "the Downloads row could not be queried."
        if (back.sha256 == null || back.length < 0) {
            return "the file could not be read back."
        }
        if (back.length != record.expectedSize) {
            return "the file holds ${back.length} byte(s), but ${record.expectedSize} were written."
        }
        if (back.sha256 != record.expectedSha256) {
            return "the file returns SHA-256 ${back.sha256}, but ${record.expectedSha256} was written."
        }
        if (back.row.size > 0 && back.row.size != record.expectedSize) {
            return "the provider reports ${back.row.size} byte(s), but ${record.expectedSize} were written."
        }
        return null
    }

    /**
     * Ownership needs the provider's owner column. A missing or null owner is untrustworthy,
     * so nothing is deleted on that evidence alone. The record must also carry either the exact
     * journalled URI or the exact operation token as the file-name suffix.
     */
    private fun owned(record: ExportRecord, row: MediaRow): Boolean {
        val owner = row.ownerPackage ?: return false
        if (owner != appPackage) return false
        if (record.uri != null && row.uri == record.uri) return true
        if (row.displayName == record.requestedName) return true
        return tokenInName(row.displayName, record.opId)
    }

    private fun tokenInName(displayName: String?, opId: String): Boolean {
        if (displayName == null || opId.length != 16) return false
        val base = displayName.substringBeforeLast('.', displayName)
        return base.endsWith("-$opId")
    }

    /**
     * Removes the partial row only when it is still pending, owned and carries this token.
     * When that is not proven, the journal stays for the next start and nothing is deleted.
     */
    private fun abandon(record: ExportRecord, message: String): ExportResult {
        val row = record.uri?.let { uri -> runCatching { gateway.row(uri) }.getOrNull() }
        if (row == null) {
            journal.save(record.copy(state = ExportState.FAILED))
            journal.clear()
            return ExportResult.Failed(message)
        }
        if (row.pending && owned(record, row) &&
            runCatching { gateway.delete(row.uri) }.getOrDefault(false)
        ) {
            journal.save(record.copy(state = ExportState.FAILED))
            journal.clear()
            return ExportResult.Failed(message)
        }
        journal.save(record.copy(state = ExportState.FAILED))
        if (row.pending) {
            return ExportResult.Refused(
                "An unfinished export could not be removed safely. Nothing else was changed. " +
                    "Check Downloads."
            )
        }
        return ExportResult.Failed(message)
    }

    companion object {
        const val MIME = "application/octet-stream"
        const val FOLDER = "Download/PES2018"
    }
}
