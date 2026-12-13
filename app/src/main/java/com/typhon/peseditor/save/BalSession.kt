package com.typhon.peseditor.save

/**
 * The Become a Legend part of a stored session, as restored after a process death.
 *
 * [SessionStore] checks the size and the hash of the stored working copy. This object adds the
 * check that the record and the copy agree on the focus-points value. A copy that does not read
 * back the value the record names is dropped, so the screen never shows an applied value that
 * the file does not hold. The imported value and the immutable original stay in charge.
 */
object BalSession {

    data class Restored(
        /** Focus points read from the imported save. */
        val original: Int?,
        /** Focus points applied to [working], or null when nothing was applied. */
        val applied: Int?,
        /** Verified working copy, or null when there is none. */
        val working: ByteArray?,
        /** Why an applied value was dropped, or null when nothing was dropped. */
        val warning: String?
    )

    /**
     * Decides what to restore.
     *
     * [storedWorking] is the copy that the store returned for [workingSha256], or null when the
     * copy is missing or damaged. A record without an applied value restores the imported value
     * only, because a revert or a fresh import leaves no applied value behind.
     */
    fun restore(
        original: Int?,
        applied: Int?,
        workingSha256: String?,
        storedWorking: ByteArray?
    ): Restored {
        if (applied == null) return Restored(original, null, null, null)
        if (workingSha256 == null) {
            return Restored(original, null, null, DROPPED)
        }
        if (storedWorking == null) {
            return Restored(original, null, null, DROPPED)
        }
        val read = BalFocus.read(storedWorking)?.focusPoints
        if (read != applied) {
            return Restored(original, null, null, DROPPED)
        }
        return Restored(original, applied, storedWorking, null)
    }

    private const val DROPPED = "The stored focus points copy did not verify."
}
