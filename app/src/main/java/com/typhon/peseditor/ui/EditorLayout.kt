package com.typhon.peseditor.ui

import com.typhon.peseditor.save.PesGame

/**
 * What the one editor screen shows, computed without Compose or Android types.
 *
 * The Master League cards are part of the screen for both games before a save is loaded, like the
 * Become a Legend card always was. Nothing is shown as a value until a real save was read, and
 * every editing and export action stays disabled until then. The Compose screen and the JVM
 * tests use this one model, so the tests check the rules the screen renders.
 */
data class EditorLayout(
    val game: PesGame,
    /** The Transfer Budget card is always part of the Master League section. */
    val showTransfer: Boolean = true,
    /** The Salary Budget card, or the notice card for a game without a verified cap. */
    val showSalary: Boolean = true,
    val showSalaryNotice: Boolean = false,
    /** True only when a real Master League save supplied the two money words. */
    val budgetReadable: Boolean,
    /** True only when a real Become a Legend save supplied the focus points. */
    val focusReadable: Boolean,
    val canSave: Boolean,
    val canExport: Boolean,
    val canRevert: Boolean,
    /** Shown in the Master League cards before a save is loaded. Empty once it is. */
    val valuesHint: String
) {
    /** The Master League cards are on screen for both games, loaded or not. */
    val showMasterLeague: Boolean get() = showTransfer || showSalary || showSalaryNotice

    companion object {
        fun of(
            game: PesGame,
            salarySupported: Boolean,
            isLoaded: Boolean,
            budgetsReadable: Boolean,
            focusReadable: Boolean,
            modified: Boolean,
            hasUnsaved: Boolean,
            busy: Boolean,
            budgetChangesPending: Boolean,
            focusChangesPending: Boolean
        ): EditorLayout {
            val ready = isLoaded && !busy
            // A value is readable only when the game that is selected produced it. The caller
            // clears the values on a game switch, so a readable budget always belongs to `game`.
            val budget = ready && budgetsReadable
            val focus = ready && focusReadable
            return EditorLayout(
                game = game,
                showTransfer = true,
                showSalary = salarySupported,
                showSalaryNotice = !salarySupported,
                budgetReadable = budget,
                focusReadable = focus,
                canSave = ready && (budgetChangesPending || focusChangesPending),
                canExport = ready && modified,
                canRevert = ready && hasUnsaved,
                valuesHint = if (budgetsReadable) "" else
                    "Import a ${game.label} save to read and edit these values."
            )
        }
    }
}
