package com.typhon.peseditor.ui

/**
 * The quick-fill chips below a budget input.
 *
 * A chip changes the draft text only. It never writes to the save and never changes APPLIED: that
 * still needs the existing SAVE CHANGES action. Every value is in the currency the game shows,
 * and is clamped to the field's verified maximum and aligned to the field's verified step, so a
 * chip can never ask for a value the save cannot hold. An overflow becomes the maximum; it never
 * wraps.
 */
object QuickFill {

    const val THOUSAND = 1_000L
    const val MILLION = 1_000_000L
    const val TEN_MILLION = 10 * MILLION
    const val HUNDRED_MILLION = 100 * MILLION

    /** One chip: [amount] is added to the draft; null means "the verified maximum". */
    data class Chip(val label: String, val amount: Long?)

    /** The chips, in the order the screen shows them. */
    val chips: List<Chip> = listOf(
        Chip("+1K", THOUSAND),
        Chip("+1M", MILLION),
        Chip("+10M", TEN_MILLION),
        Chip("+100M", HUNDRED_MILLION),
        Chip("MAX", null)
    )

    /**
     * The value the draft must take after [amount] is added to [current].
     *
     * Null when the field's limits do not make sense, or when [current] is outside them. A null
     * [current] is an empty draft, which counts as zero. A null [amount] asks for the maximum.
     */
    fun apply(current: Long?, amount: Long?, max: Long, step: Long): Long? {
        if (max < 0L || step <= 0L) return null
        val base = current ?: 0L
        if (base < 0L || base > max) return null
        val target = when {
            amount == null -> max
            amount < 0L -> return null
            base > Long.MAX_VALUE - amount -> max
            else -> base + amount
        }
        val capped = minOf(target, max)
        val aligned = capped / step * step
        return if (aligned in 0..max) aligned else null
    }
}
