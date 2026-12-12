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
}
