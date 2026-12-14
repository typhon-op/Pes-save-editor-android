package com.typhon.peseditor

import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.PesGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The currency conversions, checked on the supplied PES 2018 save.
 *
 * The save holds the transfer word 8,000,000 at `0xA3E46C`. The editor used to show
 * 8,000,000 × 100 = 800,000,000, and the game showed 560,000,000. 560,000,000 / 800,000,000 is
 * exactly 0.7, so the game applies the pound display factor to the stored value. The stored word
 * is never changed by that factor; only the value shown and the value the user types use it.
 */
class CurrencyTest {

    /** A payload with the measured budget block of the supplied PES 2018 save. */
    private fun referenceSave(): ByteArray {
        val data = ByteArray(0xA3E490)
        data[0x20] = 80
        MlBudget.put32(data, 0xA3E464, 94)
        MlBudget.put32(data, 0xA3E468, 94)
        MlBudget.put32(data, 0xA3E46C, 8_000_000)
        MlBudget.put32(data, 0xA3E47C, 80_000)
        return data
    }

    @Test
    fun `the supplied save holds 800 million save units`() {
        val values = MlBudget.forGame(PesGame.PES2018).read(referenceSave())
        assertEquals(800_000_000L, values!!.transfer)
        assertEquals(8_000_000L, values.salaryCap)
    }

    @Test
    fun `the game display of the supplied save is 560 million in pounds`() {
        val values = MlBudget.forGame(PesGame.PES2018).read(referenceSave())!!
        assertEquals(560_000_000L, Currency.GBP.display(values.transfer))
        // And the salary cap follows the same factor: 8,000,000 units become 5,600,000.
        assertEquals(5_600_000L, Currency.GBP.display(values.salaryCap))
    }

    @Test
    fun `euro display is the stored value`() {
        assertEquals(800_000_000L, Currency.EUR.display(800_000_000L))
        assertEquals(800_000_000L, Currency.EUR.units(800_000_000L))
        assertTrue(Currency.EUR.verified)
    }

    @Test
    fun `a pound value converts back to the exact stored word`() {
        assertEquals(800_000_000L, Currency.GBP.units(560_000_000L))
        assertEquals(8_000_000L, Currency.GBP.units(560_000_000L)!! / MlBudget.UNIT)
        // The word for 560,000,000 is exactly the 8,000,000 the save holds today.
        assertEquals(MlBudget.u32(referenceSave(), 0xA3E46C), Currency.GBP.units(560_000_000L)!! / MlBudget.UNIT)
    }

    @Test
    fun `a pound value the game cannot show is refused, never rounded`() {
        assertNull(Currency.GBP.units(561_000_000L))
        assertNull(Currency.GBP.units(1L))
        assertEquals(70L, 100L * Currency.GBP.numerator / Currency.GBP.denominator)
    }

    @Test
    fun `unknown currency is labelled and not claimed as verified`() {
        assertEquals("Unknown currency", Currency.UNKNOWN.label)
        assertFalse(Currency.UNKNOWN.verified)
        assertEquals(123L, Currency.UNKNOWN.display(123L))
    }

    @Test
    fun `a pound edit writes only the two money words`() {
        val data = referenceSave()
        val format = MlBudget.forGame(PesGame.PES2018)
        // Ask for 560,000,000 displayed in pounds.
        val wantedUnits = Currency.GBP.units(560_000_000L)!!
        assertTrue(format.write(data, wantedUnits, 8_000_000L))
        assertEquals(8_000_000L, MlBudget.u32(data, 0xA3E46C))
        assertEquals(80_000L, MlBudget.u32(data, 0xA3E47C))
        assertEquals(560_000_000L, Currency.GBP.display(format.read(data)!!.transfer))
    }

    @Test
    fun `a salary edit keeps the transfer budget`() {
        val data = referenceSave()
        val format = MlBudget.forGame(PesGame.PES2018)
        // The game shows 5,600,000 in pounds; the squad wages are the cap minus that, 0.
        val cap = format.capFor(8_000_000L, Currency.GBP.units(5_600_000L)!!, Currency.GBP.units(7_000_000L)!!)
        assertEquals(10_000_000L, cap)
        assertTrue(format.write(data, 800_000_000L, cap!!))
        assertEquals(8_000_000L, MlBudget.u32(data, 0xA3E46C))
        assertEquals(100_000L, MlBudget.u32(data, 0xA3E47C))
        assertEquals(7_000_000L, Currency.GBP.display(format.read(data)!!.salaryCap))
    }
}
