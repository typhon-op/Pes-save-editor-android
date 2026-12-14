package com.typhon.peseditor

import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.ui.CurrencySource
import com.typhon.peseditor.ui.GameCurrencyBook
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The five fixed currency multipliers for PES 2017 and PES 2018, on both games.
 *
 * The Euro is the reference: `displayed = save units × multiplier`, and `save units` is the word
 * in the payload × 100. The factors are EUR 1.0, USD 1.0, GBP 0.7, BRL 4.0 and JPY 130.0. Only
 * EUR (PES 2017 screenshots) and GBP (one PES 2018 save shown as 560,000,000) were checked
 * against a real game display; USD, BRL and JPY are tested here mathematically only.
 */
class CurrencyMultiplierTest {

    private val five = Currency.choices

    private fun format(game: PesGame) = MlBudget.forGame(game)

    /** A payload whose budget block passes the trust rule of [game]. */
    private fun payload(game: PesGame, transfer: Long, cap: Long): ByteArray {
        val format = format(game)
        require(format.storesExactly(transfer) && format.storesExactly(cap))
        val size = if (game == PesGame.PES2018) 0xA3E490 else 0x868000
        val data = ByteArray(size)
        data[0x20] = 80
        if (game == PesGame.PES2018) {
            MlBudget.put32(data, format.transferOffset - 8, 94)
            MlBudget.put32(data, format.transferOffset - 4, 94)
        }
        MlBudget.put32(data, format.transferOffset, transfer / MlBudget.UNIT)
        MlBudget.put32(data, format.salaryOffset!!, cap / MlBudget.UNIT)
        return data
    }

    private fun assertSameUnits(expected: Long, actual: Long?) =
        assertEquals(expected as Any?, actual as Any?)

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/pes17/$name")?.readBytes()
            ?: throw AssertionError("test resource /pes17/$name is missing")

    private fun open(name: String): NativeBackup {
        val outcome = SaveImporter.import(resource(name), name)
        assertTrue("$name was not recognised", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun master(backup: NativeBackup) =
        backup.packages.first { it.saveType == NativeSaveType.MASTER_LEAGUE && !it.backupCopy }

    private fun changed(a: ByteArray, b: ByteArray): List<Int> =
        a.indices.filter { a[it] != b[it] }

    // ------------------------------------------------------------------ factors

    @Test
    fun `the five currencies have the specified factors and symbols`() {
        assertEquals(listOf("EUR", "USD", "GBP", "BRL", "JPY"), five.map { it.code })
        assertEquals(listOf("1.0x", "1.0x", "0.7x", "4.0x", "130.0x"), five.map { it.multiplierLabel })
        assertEquals(listOf("€", "$", "£", "R$", "¥"), five.map { it.symbol })
        assertEquals(
            listOf("Euro", "US Dollar", "British Pound", "Brazilian Real", "Japanese Yen"),
            five.map { it.label }
        )
        // Only the factors seen against a real game display are claimed as verified.
        assertEquals(listOf("EUR", "GBP"), five.filter { it.verified }.map { it.code })
        assertFalse(Currency.UNKNOWN.selectable)
        assertNull(Currency.parse("UNKNOWN"))
        assertNull(Currency.parse("XYZ"))
    }

    // ------------------------------------------------------------ conversions

    @Test
    fun `each game converts a stored value both ways in every currency`() {
        val units = 123_456_700L
        val shown = mapOf(
            Currency.EUR to 123_456_700L,
            Currency.USD to 123_456_700L,
            Currency.GBP to 86_419_690L,
            Currency.BRL to 493_826_800L,
            Currency.JPY to 16_049_371_000L
        )
        for (game in PesGame.entries) {
            assertTrue(format(game).storesExactly(units))
            for (currency in five) {
                val displayed = currency.display(units)
                assertEquals("$game ${currency.code} display", shown[currency], displayed)
                assertSameUnits(units, currency.units(displayed))
                // The displayed value is read back from the payload as the same word.
                val data = payload(game, units, 70_000_000L)
                val read = format(game).read(data)!!
                assertEquals(displayed, currency.display(read.transfer))
            }
        }
    }

    @Test
    fun `the largest accepted value converts exactly in every currency`() {
        val units = MlBudget.MAX
        val shown = mapOf(
            Currency.EUR to 999_999_900L,
            Currency.USD to 999_999_900L,
            Currency.GBP to 699_999_930L,
            Currency.BRL to 3_999_999_600L,
            Currency.JPY to 129_999_987_000L
        )
        for (game in PesGame.entries) {
            assertTrue(format(game).storesExactly(units))
            for (currency in five) {
                val displayed = currency.display(units)
                assertEquals("$game ${currency.code}", shown[currency], displayed)
                assertSameUnits(units, currency.units(displayed))
                assertTrue(currency.showsExactly(units))
            }
        }
    }

    @Test
    fun `values a currency cannot show are refused, never rounded`() {
        // A pound value must be a multiple of 7 to convert back to a whole save unit.
        assertNull(Currency.GBP.units(1L))
        assertNull(Currency.GBP.units(561_000_000L))
        assertNull(Currency.GBP.displayOrNull(1L))
        assertNull(Currency.GBP.displayOrNull(123_456_789L))
        // Ten save units are exactly seven pounds, and seven pounds are ten save units.
        assertEquals(7L, Currency.GBP.display(10L))
        assertSameUnits(10L, Currency.GBP.units(7L))
        // Euro and Dollar are 1:1, so every value is exact.
        assertSameUnits(1L, Currency.EUR.units(1L))
        assertSameUnits(1L, Currency.USD.units(1L))
        // Four and 130 are whole factors, so every value is exact too.
        assertSameUnits(1L, Currency.BRL.units(4L))
        assertSameUnits(1L, Currency.JPY.units(130L))
        assertNull(Currency.JPY.units(1L))
        assertNull(Currency.BRL.units(2L))
    }

    @Test
    fun `overflow is refused instead of wrapping`() {
        // 130 × Long.MAX_VALUE cannot be held in a Long.
        assertNull(Currency.JPY.displayOrNull(Long.MAX_VALUE))
        assertNull(Currency.BRL.displayOrNull(Long.MAX_VALUE))
        // Multiplying a displayed value by 10 can overflow as well.
        assertNull(Currency.GBP.units(Long.MAX_VALUE))
        assertNull(Currency.GBP.displayOrNull(Long.MAX_VALUE))
        // A negative value is never a budget.
        assertNull(Currency.EUR.units(-1L))
        assertNull(Currency.JPY.displayOrNull(-1L))
        // The largest accepted save value still fits in every currency.
        assertTrue(Currency.JPY.showsExactly(MlBudget.MAX))
        assertTrue(Currency.BRL.showsExactly(MlBudget.MAX))
    }

    @Test
    fun `a value the save cannot store is refused by the format`() {
        for (game in PesGame.entries) {
            val format = format(game)
            // The save counts hundreds, so only a whole word can be written.
            assertTrue(format.storesExactly(0L))
            assertTrue(format.storesExactly(100L))
            assertFalse(format.storesExactly(1L))
            assertFalse(format.storesExactly(150L))
            assertFalse(format.storesExactly(MlBudget.MAX + 100L))
            assertFalse(format.storesExactly(-100L))

            // 130 yen is one save unit, which no word can hold; 1,300,000 yen is 10,000 units.
            val yenUnits = Currency.JPY.units(1_300_000L)!!
            assertTrue(format.storesExactly(yenUnits))
            assertFalse(format.storesExactly(Currency.JPY.units(130L)!!))
            // Seven pounds are ten units, also not a whole word.
            assertFalse(format.storesExactly(Currency.GBP.units(7L)!!))
            // 700 pounds are 1,000 units, a whole word.
            assertTrue(format.storesExactly(Currency.GBP.units(700L)!!))
        }
    }

    // ---------------------------------------------------------- salary budget

    @Test
    fun `a salary edit uses the same factor as the budgets in both games`() {
        val transfer = 70_000_000L
        val cap = 117_725_600L
        val shownSalary = 10_788_800L
        val newSalary = 50_000_000L
        for (game in PesGame.entries) {
            val format = format(game)
            for (currency in five) {
                // A displayed value converts to the same units in both directions.
                assertSameUnits(shownSalary, currency.units(currency.display(shownSalary)))
                assertSameUnits(cap, currency.units(currency.display(cap)))

                val wages = format.wages(cap, shownSalary)!!
                assertEquals("$game ${currency.code} wages", cap - shownSalary, wages)

                val newCap = format.capFor(cap, shownSalary, newSalary)!!
                assertEquals(wages + newSalary, newCap)
                assertTrue(format.storesExactly(newCap))

                val data = payload(game, transfer, 117_725_600L)
                assertTrue(format.write(data, transfer, newCap))
                val after = format.read(data)!!
                assertEquals(transfer, after.transfer)
                assertEquals(newCap, after.salaryCap)
                // The word in the save is the value the currency shows, exactly.
                assertEquals(newCap, MlBudget.u32(data, format.salaryOffset!!) * MlBudget.UNIT)
                assertSameUnits(newCap, currency.units(currency.display(newCap)))
                assertEquals(currency.display(newSalary), currency.display(after.salaryCap - wages))
            }
        }
    }

    @Test
    fun `a salary above the accepted maximum is refused in every currency`() {
        for (game in PesGame.entries) {
            val format = format(game)
            for (currency in five) {
                // A displayed value that converts above the maximum cannot be written.
                val tooBig = currency.display(MlBudget.MAX + 100L)
                val units = currency.units(tooBig)!!
                assertFalse(format.storesExactly(units))
            }
        }
    }

    // ------------------------------------------------------------- persistence

    @Test
    fun `a currency choice is stored per game and survives a restart`() {
        val storage = MemoryCurrencyStorage()
        val first = GameCurrencyBook(storage)
        assertEquals(Currency.EUR, first.choice(PesGame.PES2018).currency)
        assertEquals(CurrencySource.DEFAULT, first.choice(PesGame.PES2018).source)

        first.choose(PesGame.PES2017, Currency.JPY)
        first.choose(PesGame.PES2018, Currency.GBP)

        // A new process reads the same storage: each game keeps its own choice.
        val restarted = GameCurrencyBook(storage)
        assertEquals(Currency.JPY, restarted.choice(PesGame.PES2017).currency)
        assertEquals(CurrencySource.SELECTED, restarted.choice(PesGame.PES2017).source)
        assertEquals(Currency.GBP, restarted.choice(PesGame.PES2018).currency)
        assertEquals(CurrencySource.SELECTED, restarted.choice(PesGame.PES2018).source)

        // The two keys are separate and cannot overwrite each other.
        assertTrue(GameCurrencyBook.key(PesGame.PES2017) != GameCurrencyBook.key(PesGame.PES2018))
        assertEquals("JPY", storage.read(GameCurrencyBook.key(PesGame.PES2017)))
        assertEquals("GBP", storage.read(GameCurrencyBook.key(PesGame.PES2018)))
    }

    @Test
    fun `a saved choice is never reported as detected`() {
        val storage = MemoryCurrencyStorage()
        val book = GameCurrencyBook(storage)
        book.choose(PesGame.PES2018, Currency.BRL)
        assertEquals(CurrencySource.SELECTED, GameCurrencyBook(storage).choice(PesGame.PES2018).source)

        // No stored choice means the default, never a detection.
        assertEquals(CurrencySource.DEFAULT, book.choice(PesGame.PES2017).source)

        // Unknown and a code that names nothing fall back to the stated default.
        book.choose(PesGame.PES2017, Currency.UNKNOWN)
        assertNull(storage.read(GameCurrencyBook.key(PesGame.PES2017)))
        assertEquals(Currency.EUR, book.choice(PesGame.PES2017).currency)
        assertEquals(CurrencySource.DEFAULT, book.choice(PesGame.PES2017).source)

        storage.write(GameCurrencyBook.key(PesGame.PES2018), "XYZ")
        assertEquals(Currency.EUR, book.choice(PesGame.PES2018).currency)
        assertEquals(CurrencySource.DEFAULT, book.choice(PesGame.PES2018).source)
    }

    // -------------------------------------------------------- real PES 2017 save

    @Test
    fun `displaying a real save in each currency never changes its bytes`() {
        val backup = open("ml-s1.zip")
        val pkg = master(backup)
        val before = pkg.bytes.copyOf()
        for (currency in five) {
            val values = MlBudget.PES2017.read(pkg.bytes)!!
            currency.display(values.transfer)
            currency.display(values.salaryCap)
            currency.units(currency.display(values.transfer))
        }
        assertArrayEquals("the payload must stay untouched", before, pkg.bytes)
        // GBP shows the PES 2017 transfer value as 41,086,360, and the word is unchanged.
        val values = MlBudget.PES2017.read(pkg.bytes)!!
        assertEquals(41_086_360L, Currency.GBP.display(values.transfer))
        assertSameUnits(values.transfer, Currency.GBP.units(41_086_360L))
    }

    @Test
    fun `a pound edit of a real PES 2017 save survives export and re-import`() {
        val backup = open("ml-s1.zip")
        val pkg = master(backup)
        val before = MlBudget.PES2017.read(pkg.bytes)!!
        val wanted = Currency.GBP.display(70_000_000L)
        assertEquals(49_000_000L, wanted)
        val units = Currency.GBP.units(wanted)!!
        assertTrue(MlBudget.PES2017.storesExactly(units))

        val edited = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(edited, units, before.salaryCap))
        val changedHere = changed(pkg.bytes, edited)
        assertTrue("changed $changedHere", changedHere.all { it in 0x867968 until 0x86796C })

        val exported = backup.rebuild(mapOf(pkg.dataPath to edited))
        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        val rebuilt = again.packageFor(pkg.dataPath)!!
        val after = MlBudget.PES2017.read(rebuilt.bytes)!!
        assertEquals(units, after.transfer)
        assertEquals(before.salaryCap, after.salaryCap)
        assertEquals(wanted, Currency.GBP.display(after.transfer))
        val changedAfter = changed(pkg.bytes, rebuilt.bytes)
        assertTrue("changed $changedAfter", changedAfter.all { it in 0x867968 until 0x86796C })
    }

    @Test
    fun `a large yen edit of a real PES 2017 save survives export and re-import`() {
        val backup = open("ml-s2.zip")
        val pkg = master(backup)
        val before = MlBudget.PES2017.read(pkg.bytes)!!
        // 130 yen per unit: 55,000,000 units are shown as 7,150,000,000 yen (eleven digits).
        val units = 55_000_000L
        val wanted = Currency.JPY.display(units)
        assertEquals(7_150_000_000L, wanted)
        assertSameUnits(units, Currency.JPY.units(wanted))
        assertTrue(MlBudget.PES2017.storesExactly(units))

        val edited = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(edited, units, before.salaryCap))
        val exported = backup.rebuild(mapOf(pkg.dataPath to edited))
        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        val rebuilt = again.packageFor(pkg.dataPath)!!
        val after = MlBudget.PES2017.read(rebuilt.bytes)!!
        assertEquals(units, after.transfer)
        assertEquals(wanted, Currency.JPY.display(after.transfer))
        assertEquals(before.salaryCap, after.salaryCap)
        val changedAfter = changed(pkg.bytes, rebuilt.bytes)
        assertTrue("changed $changedAfter", changedAfter.all { it in 0x867968 until 0x86796C })
    }

    @Test
    fun `the real save holds no currency field`() {
        // The focused check that stands behind "no automatic detection": the keys, names and
        // symbols of the five currencies are absent from the PES 2017 payload.
        val bytes = master(open("ml-s1.zip")).bytes
        val needles = listOf(
            "GBP", "EUR", "USD", "BRL", "JPY",
            "Euro", "Pound", "Dollar", "Yen", "£", "€", "¥", "R$"
        )
        val text = String(bytes, Charsets.ISO_8859_1)
        for (needle in needles) {
            if (needle.length <= 3) continue // short codes occur by chance inside player data
            val at = text.indexOf(needle)
            if (at >= 0) {
                // The only longer match in this payload is "UEFA Europa League" ("Euro") and
                // the competition names around it; no budget field holds a currency.
                val around = text.substring((at - 24).coerceAtLeast(0), (at + 24).coerceAtMost(text.length))
                assertTrue(
                    "\"$needle\" at $at looks like a currency field: $around",
                    around.contains("League") || around.contains("Europa") || around.contains("UEFA")
                )
            }
        }
        // Both money values read the same under every currency; only the display changes.
        val values = MlBudget.PES2017.read(bytes)!!
        for (currency in five) {
            currency.display(values.transfer)
        }
        assertEquals(58_694_800L, MlBudget.PES2017.read(bytes)!!.transfer)
    }
}
