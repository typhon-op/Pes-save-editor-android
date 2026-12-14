package com.typhon.peseditor.save

/**
 * The currency a save's budget is shown in, with the game's own display factor.
 *
 * The save stores a word counted in hundreds. The editor's canonical value, a "save unit", is
 * `word * 100`, and that value is the Euro reference. What the game shows is
 * `save units * numerator / denominator`:
 *
 * | Currency | Symbol | Multiplier | Evidence |
 * | --- | --- | --- | --- |
 * | EUR | € | 1.0x | PES 2017 saves show exactly the word × 100 (58,694,800 and 62,485,300). |
 * | USD | $ | 1.0x | The specified 1.0x factor; no screenshot has shown a dollar display yet. |
 * | GBP | £ | 0.7x | The supplied PES 2018 save holds 8,000,000 at `0xA3E46C` (800,000,000 units) and the game showed 560,000,000, which is 800,000,000 × 0.7 exactly. |
 * | BRL | R$ | 4.0x | The specified 4.0x factor; not yet seen in a game screenshot. |
 * | JPY | ¥ | 130.0x | The specified 130.0x factor; not yet seen in a game screenshot. |
 * | UNKNOWN | | 1 | Shown as "Unknown currency"; the value is neither converted nor claimed. |
 *
 * A fixed ratio is used, never a live exchange rate, because the factor is the game's own
 * display rule. A ratio is a pair of integers, so 0.7 is exact and no floating point is used.
 * The raw stored value is always kept separately from the displayed value.
 */
enum class Currency(
    val code: String,
    val label: String,
    val symbol: String,
    val numerator: Long,
    val denominator: Long,
    /** The factor as shown to the user, e.g. "0.7x". */
    val multiplierLabel: String,
    /** True only when a real save and its in-game display proved this factor. */
    val verified: Boolean
) {
    EUR("EUR", "Euro", "€", 1, 1, "1.0x", true),
    USD("USD", "US Dollar", "$", 1, 1, "1.0x", false),
    GBP("GBP", "British Pound", "£", 7, 10, "0.7x", true),
    BRL("BRL", "Brazilian Real", "R$", 4, 1, "4.0x", false),
    JPY("JPY", "Japanese Yen", "¥", 130, 1, "130.0x", false),
    UNKNOWN("UNKNOWN", "Unknown currency", "", 1, 1, "—", false);

    /** True for the five currencies the workspace offers. UNKNOWN is a display-only state. */
    val selectable: Boolean get() = this != UNKNOWN

    /**
     * What the game shows for [units], or null when this currency cannot show that value
     * exactly (for GBP the value must be a multiple of 7). Overflow is refused, not wrapped.
     */
    fun displayOrNull(units: Long): Long? {
        if (units < 0L) return null
        val scaled = try {
            Math.multiplyExact(units, numerator)
        } catch (e: ArithmeticException) {
            return null
        }
        if (denominator != 1L && scaled % denominator != 0L) return null
        return scaled / denominator
    }

    /** [displayOrNull], but a value this currency cannot show exactly is an error, never a rounding. */
    fun display(units: Long): Long =
        displayOrNull(units) ?: throw ArithmeticException("$code cannot show $units save units exactly")

    /**
     * The save units for a value the user enters as the game shows it, or null when the game
     * cannot show that value exactly (for GBP every displayed value must be a multiple of 7).
     */
    fun units(displayed: Long): Long? {
        if (displayed < 0L) return null
        val scaled = try {
            Math.multiplyExact(displayed, denominator)
        } catch (e: ArithmeticException) {
            return null
        }
        if (numerator != 1L && scaled % numerator != 0L) return null
        return scaled / numerator
    }

    /** True when [units] is a value this currency can show exactly. */
    fun showsExactly(units: Long): Boolean = displayOrNull(units) != null

    /** The smallest step, in save units, that the game can display. */
    val step: Long get() = denominator / gcd(numerator, denominator)

    private fun gcd(a: Long, b: Long): Long = if (b == 0L) a else gcd(b, a % b)

    companion object {
        /** The five currencies a user can pick, in the order the screen shows them. */
        val choices: List<Currency> = entries.filter { it.selectable }

        /** The currency for a stored code, or null when the code names nothing offered. */
        fun parse(code: String?): Currency? =
            entries.firstOrNull { it.selectable && it.code.equals(code, ignoreCase = true) }

        fun of(code: String?): Currency = parse(code) ?: EUR
    }
}
