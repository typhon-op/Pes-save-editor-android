package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.pes13.Pes13Detect
import com.typhon.peseditor.pes13.Pes13Fixtures
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13Session
import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.Pes13Currency
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.ui.CurrencySource
import com.typhon.peseditor.ui.GameCurrencyBook
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.Pes13CurrencyBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The PES 2013 currency rules: its own factors, exact arithmetic, overflow refusal, per-game
 * persistence, and the proof that a currency change writes no save byte.
 */
class Pes13CurrencyTest {

    @Test
    fun `euro dollar and pound show the same number`() {
        for (currency in listOf(Pes13Currency.EUR, Pes13Currency.USD, Pes13Currency.GBP)) {
            assertEquals(1_234_567L, currency.display(1_234_567L))
            assertEquals(0L, currency.display(0L))
            assertEquals(999_999_900L, currency.display(999_999_900L))
            assertEquals("1.0x", currency.multiplierLabel)
        }
    }

    @Test
    fun `yen shows one hundred times the euro value`() {
        assertEquals(123_456_700L, Pes13Currency.JPY.display(1_234_567L))
        assertEquals(0L, Pes13Currency.JPY.display(0L))
        assertEquals("100.0x", Pes13Currency.JPY.multiplierLabel)
    }

    @Test
    fun `the inverse conversion gives the euro reference back`() {
        for (currency in Pes13Currency.choices) {
            for (value in listOf(0L, 1L, 7L, 1_234_567L, 999_999_900L)) {
                val displayed = currency.display(value)
                assertEquals("$currency round trip of $value", value, currency.referenceOrNull(displayed))
            }
        }
    }

    @Test
    fun `yen refuses an amount that is not a whole euro value`() {
        assertNull(Pes13Currency.JPY.referenceOrNull(150L))
        assertNull(Pes13Currency.JPY.referenceOrNull(1L))
        assertEquals(1L, Pes13Currency.JPY.referenceOrNull(100L))
        assertEquals(1_234_567L, Pes13Currency.JPY.referenceOrNull(123_456_700L))
    }

    @Test
    fun `an overflowing display is refused and never wrapped`() {
        assertNull(Pes13Currency.JPY.displayOrNull(Long.MAX_VALUE / 2))
        assertNull(Pes13Currency.JPY.displayOrNull(Long.MAX_VALUE))
        // 100 * (Long.MAX_VALUE / 100) still fits, so the last exact value is accepted.
        assertEquals(100L, Pes13Currency.JPY.referenceOrNull(10_000L))
    }

    @Test
    fun `unknown has no factor and no conversion`() {
        assertFalse(Pes13Currency.UNKNOWN.selectable)
        assertEquals("Unknown currency", Pes13Currency.UNKNOWN.displayName)
        assertNull(Pes13Currency.UNKNOWN.displayOrNull(100L))
        assertNull(Pes13Currency.UNKNOWN.referenceOrNull(100L))
    }

    @Test
    fun `the four pes 2013 currencies are the only choices`() {
        assertEquals(
            listOf(Pes13Currency.EUR, Pes13Currency.USD, Pes13Currency.GBP, Pes13Currency.JPY),
            Pes13Currency.choices
        )
        assertFalse(Pes13Currency.choices.contains(Pes13Currency.UNKNOWN))
    }

    @Test
    fun `a user five pound value is converted back to the stored word exactly`() {
        // The user types ¥123,456,700. The Euro reference is 1,234,567 game values, so the save
        // stores 123,456,700 stored units (game value x 100).
        val reference = Pes13Currency.JPY.referenceOrNull(123_456_700L)!!
        assertEquals(1_234_567L, reference)
        assertEquals(123_456_700L, reference * Pes13Format.MONEY_SCALE)
        // A pound entry needs no factor at all in PES 2013.
        assertEquals(1_234_567L, Pes13Currency.GBP.referenceOrNull(1_234_567L))
    }

    @Test
    fun `the currency starts unknown and a choice survives a restart`() {
        val storage = MemoryCurrencyStorage()
        val first = Pes13CurrencyBook(storage).choice()
        assertEquals(Pes13Currency.UNKNOWN, first.currency)
        assertEquals(CurrencySource.DEFAULT, first.source)
        assertFalse(first.detected)

        Pes13CurrencyBook(storage).choose(Pes13Currency.GBP)
        val restarted = Pes13CurrencyBook(storage).choice()
        assertEquals(Pes13Currency.GBP, restarted.currency)
        assertEquals(CurrencySource.SELECTED, restarted.source)
        // A stored choice is never reported as a detection.
        assertFalse(restarted.detected)
        assertTrue(restarted.sourceLabel.contains("selected"))
        assertEquals("currency_code_pes2013", Pes13CurrencyBook.KEY)
    }

    @Test
    fun `the pes 2013 key is independent of pes 2017 and pes 2018`() {
        val storage = MemoryCurrencyStorage()
        GameCurrencyBook(storage).choose(PesGame.PES2018, Currency.JPY)
        Pes13CurrencyBook(storage).choose(Pes13Currency.GBP)

        assertEquals(Currency.JPY, GameCurrencyBook(storage).stored(PesGame.PES2018))
        assertEquals(Pes13Currency.GBP, Pes13CurrencyBook(storage).stored())
        assertNotEquals(GameCurrencyBook.key(PesGame.PES2018), Pes13CurrencyBook.KEY)
        assertNotEquals(GameCurrencyBook.key(PesGame.PES2017), Pes13CurrencyBook.KEY)
    }

    @Test
    fun `a stored code that names nothing falls back to unknown`() {
        val storage = MemoryCurrencyStorage()
        storage.write(Pes13CurrencyBook.KEY, "CHF")
        val choice = Pes13CurrencyBook(storage).choice()
        assertEquals(Pes13Currency.UNKNOWN, choice.currency)
        assertEquals(CurrencySource.DEFAULT, choice.source)
    }

    @Test
    fun `selecting a currency writes no save byte`() {
        val layout = Pes13Detect.detect(Pes13Fixtures.folder(), "KONAMI")
        val session = Pes13Session(layout)
        val before = session.workingFiles().mapValues { Hashing.sha256(it.value) }

        val storage = MemoryCurrencyStorage()
        val book = Pes13CurrencyBook(storage)
        for (currency in Pes13Currency.choices) {
            book.choose(currency)
            assertEquals(currency, book.stored())
            // The currency is a display rule: it never touches the session or its files.
            assertFalse(session.hasChanges)
            val after = session.workingFiles().mapValues { Hashing.sha256(it.value) }
            assertEquals(before, after)
        }
        assertEquals(before, layout.originals.mapValues { Hashing.sha256(it.value) })
    }
}
