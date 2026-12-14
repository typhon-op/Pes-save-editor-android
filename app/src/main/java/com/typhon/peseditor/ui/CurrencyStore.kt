package com.typhon.peseditor.ui

import android.content.Context
import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.PesGame

/** Remembers one currency code per key. Pure string storage, so the rules can be tested on the JVM. */
interface CurrencyStorage {
    fun read(key: String): String?
    fun write(key: String, value: String)
}

/** SharedPreferences implementation of [CurrencyStorage]. */
class CurrencyStore(context: Context) : CurrencyStorage {

    private val prefs = context.getSharedPreferences("typhon_ui", Context.MODE_PRIVATE)

    override fun read(key: String): String? = prefs.getString(key, null)

    override fun write(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
}

/** Storage that lasts for this process only, used when no Android context is available. */
class MemoryCurrencyStorage : CurrencyStorage {

    private val values = HashMap<String, String>()

    override fun read(key: String): String? = values[key]

    override fun write(key: String, value: String) {
        values[key] = value
    }
}

/** Where the currency on screen came from. A detection is never reported as a user choice. */
enum class CurrencySource {
    /** No evidence anywhere; Euro is shown as the default and is labelled as such. */
    DEFAULT,

    /** Proven by the loaded save. */
    DETECTED,

    /** Chosen by the user and stored for this game. */
    SELECTED
}

/** One currency with the reason it is in effect. */
data class CurrencyChoice(val currency: Currency, val source: CurrencySource) {

    /** Plain words the screen shows next to the currency. */
    val sourceLabel: String
        get() = when (source) {
            CurrencySource.DETECTED -> "detected in the save"
            CurrencySource.SELECTED -> "selected by you · remembered for this game"
            CurrencySource.DEFAULT -> "default · the save gives no currency evidence"
        }
}

/**
 * The per-game memory of the currency the user picked.
 *
 * Each game has its own key, so a pound choice for PES 2018 never changes the PES 2017
 * workspace. Nothing is stored when the value came from a detection, so a detected currency can
 * never be reported later as a user selection. A stored code that no longer names a currency
 * falls back to the Euro default, never to a guessed factor.
 */
class GameCurrencyBook(private val storage: CurrencyStorage) {

    /** The stored user choice for [game], or null when the user never chose one. */
    fun stored(game: PesGame): Currency? = Currency.parse(storage.read(key(game)))

    /** Stores [currency] for [game] only. A non-selectable value is refused. */
    fun choose(game: PesGame, currency: Currency) {
        if (!currency.selectable) return
        storage.write(key(game), currency.code)
    }

    /** The currency in effect for [game], with the source that must be shown for it. */
    fun choice(game: PesGame): CurrencyChoice {
        val stored = stored(game)
        return if (stored != null) {
            CurrencyChoice(stored, CurrencySource.SELECTED)
        } else {
            CurrencyChoice(Currency.EUR, CurrencySource.DEFAULT)
        }
    }

    companion object {
        fun key(game: PesGame): String = when (game) {
            PesGame.PES2017 -> "currency_code_pes2017"
            PesGame.PES2018 -> "currency_code_pes2018"
        }
    }
}
