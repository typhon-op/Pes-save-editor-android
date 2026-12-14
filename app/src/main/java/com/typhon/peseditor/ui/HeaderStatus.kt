package com.typhon.peseditor.ui

import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.Pes13Currency

/**
 * The save state the compact header badge shows.
 *
 * It follows the real save state, not whether an input was touched: AWAITING needs no loaded
 * save, EDITS PENDING needs a loaded save with unapplied or unexported changes, and SAVE LOADED
 * is a loaded save with no pending change.
 */
enum class MatchStatus(val label: String) {
    AWAITING("AWAITING CLUB SAVE"),
    LOADED("SAVE LOADED"),
    PENDING("EDITS PENDING")
}

/** The one rule that turns the save state into a header badge. */
object TyphonStatus {

    fun of(isLoaded: Boolean, hasUnsaved: Boolean): MatchStatus = when {
        !isLoaded -> MatchStatus.AWAITING
        hasUnsaved -> MatchStatus.PENDING
        else -> MatchStatus.LOADED
    }
}

/**
 * The width rule of the screen: the finance cards stack on a narrow phone and sit side by side
 * when there is room. The screen and the tests use the same number.
 */
object ResponsiveLayout {

    /** The narrowest width, in dp, at which two finance cards sit side by side. */
    const val SIDE_BY_SIDE_MIN_DP = 620f

    /** True when the cards must stack, as on a portrait phone. */
    fun stacksCards(widthDp: Float): Boolean = widthDp < SIDE_BY_SIDE_MIN_DP
}

/** The compact currency badge, e.g. "GBP £ · 0.7x". It follows the selected currency. */
fun currencyBadgeText(currency: Currency): String =
    "${currency.code} ${currency.symbol} · ${currency.multiplierLabel}"

/** The PES 2013 badge, from the PES 2013 factors only, e.g. "JPY ¥ · 100.0x". */
fun currencyBadgeText(currency: Pes13Currency): String =
    "${currency.code} ${currency.symbol} · ${currency.multiplierLabel}"
