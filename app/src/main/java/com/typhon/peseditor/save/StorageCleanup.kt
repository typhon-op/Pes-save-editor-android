package com.typhon.peseditor.save

/** One stored original snapshot, as the cleanup planner sees it. */
data class StoredSnapshot(
    val id: String,
    val bytes: Long,
    val modified: Long
)

/**
 * What a cleanup would keep and remove.
 *
 * [freedBytes] counts only the files in [remove], so the caller can report the space it saved.
 */
data class CleanupPlan(
    val keep: List<String>,
    val remove: List<String>,
    val freedBytes: Long
) {
    val removedCount: Int get() = remove.size
}

/**
 * Decides which immutable originals may be removed.
 *
 * Rules:
 * - The active snapshot is always kept, even when it is damaged.
 * - The newest [keepNewest] snapshots are kept, so one good original always remains.
 * - A file whose name is not a SHA-256 id is never touched.
 * - Older duplicates of the same id are ignored once that id is kept.
 */
object StorageCleanup {

    fun plan(
        snapshots: List<StoredSnapshot>,
        activeId: String?,
        keepNewest: Int = 1
    ): CleanupPlan {
        require(keepNewest >= 0) { "keepNewest must not be negative" }

        val valid = LinkedHashMap<String, StoredSnapshot>()
        for (snapshot in snapshots) {
            if (!isId(snapshot.id)) continue
            val known = valid[snapshot.id]
            // Keep the newest record when the same id is listed twice.
            if (known == null || snapshot.modified > known.modified) {
                valid[snapshot.id] = snapshot
            }
        }

        val ordered = valid.values.sortedWith(
            compareByDescending<StoredSnapshot> { it.modified }.thenByDescending { it.id }
        )

        val keep = LinkedHashSet<String>()
        if (activeId != null && isId(activeId)) keep.add(activeId)
        ordered.take(keepNewest).forEach { keep.add(it.id) }

        val remove = ordered.filter { it.id !in keep }
        return CleanupPlan(
            keep = keep.toList(),
            remove = remove.map { it.id },
            freedBytes = remove.sumOf { it.bytes }
        )
    }

    private fun isId(value: String): Boolean =
        value.length == 64 && value.all { it in "0123456789abcdef" }
}
