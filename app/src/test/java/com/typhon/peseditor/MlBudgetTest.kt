package com.typhon.peseditor

import com.typhon.peseditor.save.MlBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Master League budget block, on a synthetic save shaped like the real ones. */
class MlBudgetTest {

    private fun save(): ByteArray {
        val data = ByteArray(MlBudget.SALARY_OFFSET + 64)
        put(data, MlBudget.TRANSFER_OFFSET - 8, 94)
        put(data, MlBudget.TRANSFER_OFFSET - 4, 94)
        put(data, MlBudget.TRANSFER_OFFSET, 33_272)      // 3,327,200
        put(data, MlBudget.SALARY_OFFSET, 70_775)         // 7,077,500
        return data
    }

    private fun blank(): ByteArray = save()

    private fun put(data: ByteArray, offset: Int, value: Long) {
        data[offset] = (value ushr 24).toByte()
        data[offset + 1] = (value ushr 16).toByte()
        data[offset + 2] = (value ushr 8).toByte()
        data[offset + 3] = value.toByte()
    }

    @Test
    fun `reads both budgets at the known offset`() {
        assertEquals(MlBudget.Values(3_327_200, 7_077_500), MlBudget.read(save()))
    }

    @Test
    fun `writes only the two budget words`() {
        val data = save()
        val before = data.copyOf()
        assertTrue(MlBudget.write(data, 999_999_900, 500_000_050))
        assertEquals(MlBudget.Values(999_999_900, 500_000_000), MlBudget.read(data))
        val changed = data.indices.filter { data[it] != before[it] }
        assertTrue(
            changed.all {
                it in MlBudget.TRANSFER_OFFSET until MlBudget.TRANSFER_OFFSET + 4 ||
                    it in MlBudget.SALARY_OFFSET until MlBudget.SALARY_OFFSET + 4
            }
        )
    }

    @Test
    fun `salary cap is derived from the value the game shows`() {
        // The three real saves: cap 145,883,800 and salary 31,560,600 / 74,613,400 / 72,613,400.
        val cap = 145_883_800L
        assertEquals(114_323_200L, MlBudget.wages(cap, 31_560_600L))
        assertEquals(71_270_400L, MlBudget.wages(cap, 74_613_400L))
        assertEquals(73_270_400L, MlBudget.wages(cap, 72_613_400L))

        // The youth signing lowered the shown salary by 2,000,000 with the same cap.
        assertEquals(2_000_000L, MlBudget.wages(cap, 72_613_400L)!! - MlBudget.wages(cap, 74_613_400L)!!)

        // Setting the shown salary keeps the wage bill and moves the cap by the same amount.
        assertEquals(cap + 5_000_000L, MlBudget.capFor(cap, 74_613_400L, 79_613_400L))
        assertEquals(cap - 10_000_000L, MlBudget.capFor(cap, 74_613_400L, 64_613_400L))
        assertNull(MlBudget.capFor(cap, cap + 1, 0))
        assertNull(MlBudget.capFor(cap, 0, MlBudget.MAX + 100))
    }

    @Test
    fun `refuses out of range and untrusted blocks`() {
        val data = save()
        assertFalse(MlBudget.write(data, -100, 0))
        assertFalse(MlBudget.write(data, 0, MlBudget.MAX + 100))
        assertEquals(MlBudget.Values(3_327_200, 7_077_500), MlBudget.read(data))

        val broken = save()
        put(broken, MlBudget.TRANSFER_OFFSET + 4, 1)  // an unused word is no longer zero
        assertNull(MlBudget.read(broken))
        assertFalse(MlBudget.write(broken, 1_000_000, 1_000_000))
    }

    @Test
    fun `PES 2017 salary cap arithmetic uses cap minus annual salary`() {
        val cap = 241_806_000L
        val annualSalary = 66_236_500L
        val currentShown = cap - annualSalary
        assertEquals(175_569_500L, currentShown)
        assertEquals(cap + 5_000_000L, MlBudget.PES2017.capFor(cap, currentShown, currentShown + 5_000_000L))
        assertEquals(cap - 2_000_000L, MlBudget.PES2017.capFor(cap, currentShown, currentShown - 2_000_000L))
        assertEquals(annualSalary, MlBudget.PES2017.wages(cap, currentShown))

        // A cap below the wage bill gives a negative current shown value: refuse it, never clamp.
        val lowCap = 7_076_000L
        assertNull(MlBudget.PES2017.wages(lowCap, -59_262_700L))
        assertNull(MlBudget.PES2017.capFor(lowCap, -59_262_700L, 0L))
        assertNull(MlBudget.PES2017.capFor(lowCap, -59_262_700L, 10_000_000L))
        assertTrue(MlBudget.PES2017.salaryFormulaVerified)
    }

    @Test
    fun `PES 2017 cap word is read and only the cap word is written`() {
        val data = ByteArray(MlBudget.SALARY_OFFSET_2017 + 64)
        put(data, MlBudget.TRANSFER_OFFSET_2017, 1_893_585L)
        put(data, MlBudget.SALARY_OFFSET_2017, 2_418_060L)
        // Only the five words between the two money words must be zero; the words before the
        // transfer word belong to the preceding record (real first career has 0x0004F7F2 at -8).
        put(data, MlBudget.TRANSFER_OFFSET_2017 - 8, 0x0004F7F2L)
        for (gap in intArrayOf(-4, 4, 8, 12, 16, 20)) {
            put(data, MlBudget.TRANSFER_OFFSET_2017 + gap, 0L)
        }
        assertEquals(MlBudget.Values(189_358_500L, 241_806_000L), MlBudget.PES2017.read(data))
        val before = data.copyOf()
        assertTrue(MlBudget.PES2017.writeSalary(data, 246_806_000L))
        val changed = data.indices.filter { data[it] != before[it] }
        assertTrue(changed.all { it in MlBudget.SALARY_OFFSET_2017 until MlBudget.SALARY_OFFSET_2017 + 4 })

        val untrusted = data.copyOf()
        put(untrusted, MlBudget.TRANSFER_OFFSET_2017 + 8, 1L)
        assertNull(MlBudget.PES2017.read(untrusted))
        assertFalse(MlBudget.PES2017.writeSalary(untrusted, 246_806_000L))
    }

    @Test
    fun `edge cases are refused, never clamped`() {
        // Below the block, a huge value must fail, not wrap.
        assertFalse(MlBudget.write(blank(), -1L, 1_000_000L))
        assertFalse(MlBudget.write(blank(), 1_000_000L, MlBudget.MAX + 1))
        assertFalse(MlBudget.write(blank(), MlBudget.MAX + 100, 1_000_000L))
        // The largest accepted value is exactly MAX for both words.
        assertTrue(MlBudget.write(blank(), MlBudget.MAX, MlBudget.MAX))

        // A "salary the game shows now" above the cap is impossible: the game never shows that.
        val cap = 145_883_800L
        assertNull(MlBudget.capFor(cap, cap + 100, 1_000_000L))
        // A new salary above MAX is refused.
        assertNull(MlBudget.capFor(cap, 0, MlBudget.MAX + 100))
        // Raising the shown salary above the old cap raises the cap with it; it stays legal.
        // wages = cap - 10,000,000, so a new shown salary of cap + 5,000,000 needs cap + 140,883,800.
        val raised = MlBudget.capFor(cap, 10_000_000L, cap + 5_000_000L)!!
        assertEquals(286_767_600L, raised)
        // A new salary above the old cap is legal: the cap grows by the same difference.
        assertEquals(
            cap - 10_000_000L + 150_883_800L,
            MlBudget.capFor(cap, 10_000_000L, 150_883_800L)
        )

        // Untrusted or short buffers are never written.
        assertFalse(MlBudget.write(ByteArray(16), 1_000L, 1_000L))
        assertFalse(MlBudget.write(blank().also { it[MlBudget.TRANSFER_OFFSET + 4] = 1 }, 1_000L, 1_000L))
    }
}
