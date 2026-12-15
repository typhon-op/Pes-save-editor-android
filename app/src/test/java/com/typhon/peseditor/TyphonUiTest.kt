package com.typhon.peseditor

import androidx.compose.ui.graphics.Color
import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.Pes13Currency
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.ui.GameThemeBook
import com.typhon.peseditor.ui.MatchStatus
import com.typhon.peseditor.ui.QuickFill
import com.typhon.peseditor.ui.ResponsiveLayout
import com.typhon.peseditor.ui.ThemeStorage
import com.typhon.peseditor.ui.Themes
import com.typhon.peseditor.ui.TyphonStatus
import com.typhon.peseditor.ui.currencyBadgeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules behind the redesigned screen: the three themes, their readability, theme persistence,
 * the header status badge and the quick-fill chips.
 *
 * There is no emulator here, so this checks the same models the Compose screen reads. It does not
 * check rendered pixels.
 */
class TyphonUiTest {

    private class MemoryThemes : ThemeStorage {
        val values = LinkedHashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    // ---------------------------------------------------------------- themes

    @Test
    fun `there are six football themes`() {
        assertEquals(6, Themes.all.size)
        assertEquals(
            listOf(
                "pitch_emerald",
                "champions_night",
                "derby_crimson",
                "world_cup_night",
                "stadium_lights",
                "legendary_gold"
            ),
            Themes.all.map { it.id }
        )
        assertEquals("Pitch Emerald", Themes.default.name)
        assertSame(Themes.pitchEmerald, Themes.default)
        assertEquals(Themes.all.size, Themes.all.map { it.id }.distinct().size)
        for (theme in Themes.all) assertEquals(theme, Themes.byId(theme.id))
    }

    @Test
    fun `each game has its own accent colour`() {
        val blue = com.typhon.peseditor.ui.AppGame.PES2017.accent
        val red = com.typhon.peseditor.ui.AppGame.PES2018.accent
        val green = com.typhon.peseditor.ui.AppGame.PES2013.accent
        // Blue is the strongest channel for PES 2017, red for PES 2018, green for PES 2013.
        assertTrue(blue.blue > blue.red && blue.blue > blue.green)
        assertTrue(red.red > red.green && red.red > red.blue)
        assertTrue(green.green > green.red && green.green > green.blue)
        assertEquals(3, listOf(blue, red, green).distinct().size)
    }

    @Test
    fun `an unknown theme id falls back to pitch emerald`() {
        assertSame(Themes.pitchEmerald, Themes.byId("no_such_theme"))
        assertSame(Themes.pitchEmerald, Themes.byId(null))
    }

    @Test
    fun `every theme keeps its text readable`() {
        for (theme in Themes.all) {
            val body = contrast(theme.text, theme.panel)
            val muted = contrast(theme.textMuted, theme.panel)
            val accent = contrast(theme.accent, theme.panel)
            assertTrue("${theme.name} body text contrast $body", body >= 7.0)
            assertTrue("${theme.name} muted text contrast $muted", muted >= 4.5)
            assertTrue("${theme.name} accent contrast $accent", accent >= 3.0)
        }
    }

    @Test
    fun `the chosen theme is remembered after a restart and per game`() {
        val storage = MemoryThemes()
        GameThemeBook(storage).choose(PesGame.PES2017, Themes.derbyCrimson)

        val restarted = GameThemeBook(storage)
        assertEquals(Themes.derbyCrimson, restarted.themeFor(PesGame.PES2017))
        // The other game keeps the default, and its own choice stays separate.
        assertEquals(Themes.pitchEmerald, restarted.themeFor(PesGame.PES2018))
        assertNotEquals(GameThemeBook.key(PesGame.PES2017), GameThemeBook.key(PesGame.PES2018))
    }

    // ----------------------------------------------------------- header status

    @Test
    fun `the header status follows the real save state`() {
        assertEquals(MatchStatus.AWAITING, TyphonStatus.of(isLoaded = false, hasUnsaved = false))
        assertEquals(MatchStatus.LOADED, TyphonStatus.of(isLoaded = true, hasUnsaved = false))
        assertEquals(MatchStatus.PENDING, TyphonStatus.of(isLoaded = true, hasUnsaved = true))
        // A draft on an empty workspace still waits for the save, not for the edit.
        assertEquals(MatchStatus.AWAITING, TyphonStatus.of(isLoaded = false, hasUnsaved = true))
    }

    // ------------------------------------------------------------- responsive

    @Test
    fun `finance cards stack in portrait and sit side by side in landscape`() {
        // A portrait phone is far narrower than the switch point.
        assertTrue(ResponsiveLayout.stacksCards(360f))
        assertTrue(ResponsiveLayout.stacksCards(411f))
        assertTrue(ResponsiveLayout.stacksCards(ResponsiveLayout.SIDE_BY_SIDE_MIN_DP - 1f))
        // A landscape phone, tablet or window is wide enough for two cards.
        assertFalse(ResponsiveLayout.stacksCards(ResponsiveLayout.SIDE_BY_SIDE_MIN_DP))
        assertFalse(ResponsiveLayout.stacksCards(800f))
    }

    @Test
    fun `the screen pads for the keyboard and keeps the system bars`() {
        val app = source(
            "src/main/java/com/typhon/peseditor/ui/BudgetApp.kt",
            "../app/src/main/java/com/typhon/peseditor/ui/BudgetApp.kt",
            "../../app/src/main/java/com/typhon/peseditor/ui/BudgetApp.kt"
        ) ?: throw AssertionError("BudgetApp.kt was not found from the test working directory")
        // The dock pads itself above the keyboard instead of being covered by it.
        assertTrue(app.contains("imePadding()"))
        assertFalse(app.contains("windowFullscreen"))
        // The activity keeps the decor between the system bars (also checked by StatusBarTest).
        val activity = source(
            "src/main/java/com/typhon/peseditor/MainActivity.kt",
            "../app/src/main/java/com/typhon/peseditor/MainActivity.kt",
            "../../app/src/main/java/com/typhon/peseditor/MainActivity.kt"
        ) ?: throw AssertionError("MainActivity.kt was not found from the test working directory")
        assertTrue(activity.contains("setDecorFitsSystemWindows(window, true)"))
    }

    private fun source(vararg candidates: String): String? =
        candidates.map { java.io.File(it) }.firstOrNull { it.isFile }?.readText()

    // ---------------------------------------------------------- currency badge

    @Test
    fun `the currency badge follows the selection`() {
        assertEquals("EUR € · 1.0x", currencyBadgeText(Currency.EUR))
        assertEquals("GBP £ · 0.7x", currencyBadgeText(Currency.GBP))
        assertNotEquals(currencyBadgeText(Currency.EUR), currencyBadgeText(Currency.GBP))

        assertEquals("JPY ¥ · 130.0x", currencyBadgeText(Currency.JPY))
        assertEquals("BRL R$ · 4.0x", currencyBadgeText(Currency.BRL))
    }

    @Test
    fun `each game shows its own currency rules`() {
        // PES 2017/2018: the pound is 0.7x.
        assertEquals("GBP £ · 0.7x", currencyBadgeText(Currency.GBP))
        // PES 2013: USD, EUR and GBP are all 1.0x, and the yen is 100x.
        assertEquals("GBP £ · 1.0x", currencyBadgeText(Pes13Currency.GBP))
        assertEquals("USD $ · 1.0x", currencyBadgeText(Pes13Currency.USD))
        assertEquals("JPY ¥ · 100.0x", currencyBadgeText(Pes13Currency.JPY))
        assertNotEquals("GBP £ · 0.7x", currencyBadgeText(Pes13Currency.GBP))
        assertNotEquals("JPY ¥ · 130.0x", currencyBadgeText(Pes13Currency.JPY))
    }

    // ------------------------------------------------------------- quick fill

    @Test
    fun `quick fill adds to the draft within the verified limit`() {
        val max = 999_999_900L
        assertEquals(10_000_000L, QuickFill.apply(0L, QuickFill.TEN_MILLION, max, 1_000L))
        assertEquals(110_000_000L, QuickFill.apply(10_000_000L, QuickFill.HUNDRED_MILLION, max, 1_000L))
        // An empty draft counts as zero.
        assertEquals(10_000_000L, QuickFill.apply(null, QuickFill.TEN_MILLION, max, 1_000L))
    }

    @Test
    fun `max uses the verified maximum of the field`() {
        val max = 999_999_900L
        assertEquals(999_999_000L, QuickFill.apply(null, null, max, 1_000L))
        // A smaller field never gets a larger value.
        assertEquals(99_999_000L, QuickFill.apply(null, null, 99_999_900L, 1_000L))
        // Adding past the maximum clamps to it, so it never wraps.
        assertEquals(999_999_000L, QuickFill.apply(max, QuickFill.TEN_MILLION, max, 1_000L))
        // A draft that is already outside the verified range is refused, not clamped.
        assertNull(QuickFill.apply(Long.MAX_VALUE / 2, QuickFill.HUNDRED_MILLION, max, 1_000L))
    }

    @Test
    fun `quick fill respects the step the currency can show`() {
        val max = 999_999_900L
        // PES 2017/2018 pound: one word of 100 save units is 70 displayed units.
        assertEquals(9_999_990L, QuickFill.apply(0L, QuickFill.TEN_MILLION, max, 70L))
        // PES 2017/2018 yen: one word of 100 save units is 13,000 displayed units.
        assertEquals(9_997_000L, QuickFill.apply(0L, QuickFill.TEN_MILLION, max, 13_000L))
        // PES 2013 yen: the displayed step is 100 game values, and 10M is a whole multiple.
        assertEquals(10_000_000L, QuickFill.apply(0L, QuickFill.TEN_MILLION, max, 100L))
    }

    @Test
    fun `quick fill refuses a field with no usable limit`() {
        assertNull(QuickFill.apply(0L, QuickFill.TEN_MILLION, 1_000L, 0L))
        assertNull(QuickFill.apply(0L, QuickFill.TEN_MILLION, -1L, 1L))
        // A draft outside the verified range is refused, not moved.
        assertNull(QuickFill.apply(2_000L, QuickFill.TEN_MILLION, 1_000L, 1L))
    }

    /** WCAG relative-contrast ratio of two colours, so readability is checked, not assumed. */
    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun luminance(c: Color): Double {
        fun channel(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else Math.pow((d + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}
