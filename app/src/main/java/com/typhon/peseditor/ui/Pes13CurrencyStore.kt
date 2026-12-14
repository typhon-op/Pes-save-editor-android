package com.typhon.peseditor.ui

import com.typhon.peseditor.save.Pes13Currency

/** One PES 2013 currency with the reason it is in effect. */
data class Pes13Choice(val currency: Pes13Currency, val source: CurrencySource) {

    /** True only when the save itself proved the currency. No PES 2013 file does. */
    val detected: Boolean get() = source == CurrencySource.DETECTED

    /** Plain words the screen shows next to the currency. */
    val sourceLabel: String
        get() = when (source) {
            CurrencySource.DETECTED -> "detected in the save"
            CurrencySource.SELECTED -> "selected by you · remembered for this game"
            CurrencySource.DEFAULT -> "not selected · the save holds no currency field"
        }
}

/**
 * The memory of the currency the user picked for PES 2013.
 *
 * PES 2013 has its own key, so its choice never changes the PES 2017 or PES 2018 workspace. The
 * price rules are PES 2013's own (see [Pes13Currency]) and are never taken from the other games.
 * Nothing is stored when the state came from a detection, so a detected currency could never be
 * reported later as a user selection.
 */
class Pes13CurrencyBook(private val storage: CurrencyStorage) {

    /** The stored user choice, or null when the user never chose one. */
    fun stored(): Pes13Currency? = Pes13Currency.parse(storage.read(KEY))

    /** Stores [currency]; the display-only UNKNOWN value is refused. */
    fun choose(currency: Pes13Currency) {
        if (!currency.selectable) return
        storage.write(KEY, currency.code)
    }

    /** The currency in effect, with the source that must be shown for it. */
    fun choice(): Pes13Choice {
        val stored = stored()
        return if (stored != null) {
            Pes13Choice(stored, CurrencySource.SELECTED)
        } else {
            Pes13Choice(Pes13Currency.UNKNOWN, CurrencySource.DEFAULT)
        }
    }

    companion object {
        const val KEY = "currency_code_pes2013"
    }
}
