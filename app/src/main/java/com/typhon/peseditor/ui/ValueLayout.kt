package com.typhon.peseditor.ui

/** How the Original / Draft / Applied values are laid out inside one card. */
enum class ValueLayout {
    /** Three cells side by side, label above the number. */
    COLUMNS,

    /** Three rows, label on the left and the whole number on the right. */
    ROWS
}

/**
 * Width arithmetic for the value panels.
 *
 * The widest value the app can show is the largest budget, `999,999,900` (11 characters). The
 * panels never truncate it: when three columns would be too narrow for that text they switch to
 * one row per value, where the number gets the full card width minus the label.
 */
object ValueMetrics {

    /** Widest text the panels show. */
    const val WIDEST_VALUE = "999,999,900"

    /** Conservative advance of one digit or separator, in dp, at [ROW_FONT_SP]. */
    const val ROW_CHAR_DP = 8.6f

    /** Conservative advance of one digit or separator, in dp, at [COLUMN_FONT_SP]. */
    const val COLUMN_CHAR_DP = 7.4f

    const val ROW_FONT_SP = 14f
    const val COLUMN_FONT_SP = 12f

    /** Label column plus the gap to the number, in the row layout. */
    const val LABEL_DP = 78f

    /** Cell padding and the two gaps between three columns. */
    const val CELL_PADDING_DP = 18f
    const val GAP_DP = 6f

    fun widestValueDp(column: Boolean): Float =
        WIDEST_VALUE.length * (if (column) COLUMN_CHAR_DP else ROW_CHAR_DP)

    /** Space one value cell gets for the number itself. */
    fun valueCellDp(availableDp: Float, layout: ValueLayout): Float = when (layout) {
        ValueLayout.ROWS -> availableDp - LABEL_DP
        ValueLayout.COLUMNS -> (availableDp - 2 * GAP_DP) / 3f - CELL_PADDING_DP
    }

    /** The layout that shows the widest value in full for the given card width. */
    fun layoutFor(availableDp: Float): ValueLayout {
        val columnCell = valueCellDp(availableDp, ValueLayout.COLUMNS)
        return if (columnCell >= widestValueDp(column = true)) ValueLayout.COLUMNS else ValueLayout.ROWS
    }
}
