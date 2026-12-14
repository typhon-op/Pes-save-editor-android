package com.typhon.peseditor.save

/**
 * The currency the PES 2013 Android port shows a money value in.
 *
 * PES 2013 uses its own rules. They are **not** the PES 2017/2018 multipliers, so this enum is
 * separate from [Currency] on purpose.
 *
 * | Currency | Symbol | Multiplier | Note |
 * | --- | --- | --- | --- |
 * | EUR | € | 1.0x | The reference currency. |
 * | USD | $ | 1.0x | Shows the same number as Euro. |
 * | GBP | £ | 1.0x | Shows the same number as Euro. |
 * | JPY | ¥ | 100.0x | Shows the Euro-reference value × 100. |
 * | UNKNOWN | | — | The state before a choice is made. No conversion, no claim. |
 *
 * The save stores `stored = game value × 100`, and the game value is the Euro reference. A
 * displayed value is `reference × numerator / denominator`. A ratio of integers is used, so
 * nothing is rounded and no floating point is involved. A value that cannot be shown exactly, or
 * that would overflow a signed 64-bit integer, is refused; it is never truncated.
 *
 * No supplied PES 2013 file holds a currency field, and the Android port was not shown to take
 * the currency from a save value, so [UNKNOWN] stays the honest default until the user picks one.
 */
enum class Pes13Currency(
    val code: String,
    val label: String,
    val symbol: String,
    val numerator: Long,
    val denominator: Long,
    /** The factor as shown to the user, e.g. "100.0x". */
    val multiplierLabel: String,
    /** True for the four currencies a user can pick. UNKNOWN is a display-only state. */
    val selectable: Boolean = true
) {
    EUR("EUR", "Euro", "€", 1, 1, "1.0x"),
    USD("USD", "US Dollar", "$", 1, 1, "1.0x"),
    GBP("GBP", "British Pound", "£", 1, 1, "1.0x"),
    JPY("JPY", "Japanese Yen", "¥", 100, 1, "100.0x"),
    UNKNOWN("UNKNOWN", "Unknown currency", "", 1, 1, "—", selectable = false);

    /** "British Pound (£)", or "Unknown currency" when nothing is known. */
    val displayName: String
        get() = if (this == UNKNOWN) "Unknown currency" else "$label ($symbol)"

    /**
     * What the game shows for [reference] Euro-reference units, or null when this currency has
     * no factor or cannot show that value exactly. Overflow is refused, not wrapped.
     */
    fun displayOrNull(reference: Long): Long? {
        if (this == UNKNOWN || reference < 0L) return null
        val scaled = try {
            Math.multiplyExact(reference, numerator)
        } catch (e: ArithmeticException) {
            return null
        }
        if (denominator != 1L && scaled % denominator != 0L) return null
        return scaled / denominator
    }

    /** [displayOrNull], but an inexact value is an error, never a rounding. */
    fun display(reference: Long): Long =
        displayOrNull(reference)
            ?: throw ArithmeticException("$code cannot show $reference reference units exactly")

    /**
     * The Euro-reference value for a value the user entered as the game shows it, or null when
     * this currency cannot show that value exactly (for JPY the amount must be a multiple of 100).
     */
    fun referenceOrNull(displayed: Long): Long? {
        if (this == UNKNOWN || displayed < 0L) return null
        val scaled = try {
            Math.multiplyExact(displayed, denominator)
        } catch (e: ArithmeticException) {
            return null
        }
        if (numerator != 1L && scaled % numerator != 0L) return null
        return scaled / numerator
    }

    /** True when [reference] is a value this currency can show exactly. */
    fun showsExactly(reference: Long): Boolean = displayOrNull(reference) != null

    /** The smallest step, in reference units, that this currency can display. */
    val step: Long get() = denominator / gcd(numerator, denominator)

    private fun gcd(a: Long, b: Long): Long = if (b == 0L) a else gcd(b, a % b)

    companion object {
        /** The four currencies a user can pick, in the order the screen shows them. */
        val choices: List<Pes13Currency> = entries.filter { it.selectable }

        /** The currency for a stored code, or null when the code names nothing offered. */
        fun parse(code: String?): Pes13Currency? =
            entries.firstOrNull { it.selectable && it.code.equals(code, ignoreCase = true) }
    }
}
