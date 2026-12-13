package com.typhon.peseditor.save

/**
 * Space needed before each substantial write.
 *
 * The numbers come from the measured saves: outer ZIP 1,514,306-1,517,484 bytes and the ML
 * payload 12,209,742-12,209,772 bytes. The working copy is written through a temp file, so a
 * rewrite holds the snapshot, the old working copy and the new temp at the same time.
 */
object StoragePlan {

    /** Approved private-storage requirement before a session starts. */
    const val MIN_PRIVATE_BYTES = 35L * 1024 * 1024

    const val MB = 1024L * 1024L

    enum class Stage(val label: String) {
        SNAPSHOT("store the original"),
        WORKING_FIRST("store the working copy"),
        WORKING_REWRITE("replace the working copy"),
        ARCHIVE("build the export"),
        VERIFY("verify the export")
    }

    data class Budget(
        val required: Long,
        val available: Long
    ) {
        val ok: Boolean get() = available >= required
        val message: String
            get() = if (ok) {
                "$required bytes needed, $available available"
            } else {
                "Not enough space to ${' '}write. Need $required bytes, $available available. " +
                    "Nothing was changed. Free space and try again."
            }
    }

    /**
     * Peak bytes for one stage. [snapshots] is the number of stored originals, including the
     * active one; each adds its own size.
     */
    fun required(
        stage: Stage,
        snapshotBytes: Long,
        workingBytes: Long,
        archiveBytes: Long,
        snapshots: Int = 1
    ): Long {
        val stored = snapshotBytes.coerceAtLeast(0) * snapshots.coerceAtLeast(1)
        val base = when (stage) {
            Stage.SNAPSHOT -> stored + snapshotBytes + 8 * MB
            Stage.WORKING_FIRST -> stored + workingBytes + 8 * MB
            Stage.WORKING_REWRITE -> stored + 2 * workingBytes + 8 * MB
            Stage.ARCHIVE -> stored + workingBytes + 8 * MB
            Stage.VERIFY -> stored + workingBytes + archiveBytes + 8 * MB
        }
        return maxOf(base, MIN_PRIVATE_BYTES)
    }

    fun check(
        stage: Stage,
        snapshotBytes: Long,
        workingBytes: Long,
        archiveBytes: Long,
        snapshots: Int,
        available: Long
    ): Budget = Budget(required(stage, snapshotBytes, workingBytes, archiveBytes, snapshots), available)
}
