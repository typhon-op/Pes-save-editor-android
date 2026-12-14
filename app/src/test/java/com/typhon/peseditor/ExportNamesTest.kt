package com.typhon.peseditor

import com.typhon.peseditor.export.ExportNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Duplicate export names. A new file is never named with a number after ".zip": the counter goes
 * before the extension, so the name still ends in ".zip" and the console still accepts it.
 */
class ExportNamesTest {

    @Test
    fun `a free name is kept exactly`() {
        assertEquals(
            "PES2018_ML_Export.zip",
            ExportNames.freeName("PES2018_ML_Export.zip", emptySet())
        )
    }

    @Test
    fun `a taken name gets a counter before the extension`() {
        assertEquals(
            "PES2018_ML_Export_1.zip",
            ExportNames.freeName("PES2018_ML_Export.zip", setOf("PES2018_ML_Export.zip"))
        )
        assertEquals(
            "PES2018_ML_Export_2.zip",
            ExportNames.freeName(
                "PES2018_ML_Export.zip",
                setOf("PES2018_ML_Export.zip", "PES2018_ML_Export_1.zip")
            )
        )
    }

    @Test
    fun `the counter is case insensitive`() {
        assertEquals(
            "PES2018_ML_Export_1.zip",
            ExportNames.freeName("PES2018_ML_Export.zip", setOf("pes2018_ml_export.ZIP"))
        )
    }

    @Test
    fun `a full range of counters falls back to New`() {
        val taken = HashSet<String>()
        taken.add("PES2018_ML_Export.zip")
        for (i in 1..99) taken.add("PES2018_ML_Export_$i.zip")
        assertEquals("PES2018_ML_Export_New.zip", ExportNames.freeName("PES2018_ML_Export.zip", taken))
        taken.add("PES2018_ML_Export_New.zip")
        assertNull(ExportNames.freeName("PES2018_ML_Export.zip", taken))
    }

    @Test
    fun `no generated name has a number after zip`() {
        val taken = setOf("PES2018_ML_Export.zip", "PES2018_ML_Export_1.zip")
        val name = ExportNames.freeName("PES2018_ML_Export.zip", taken)!!
        assertTrue(name, ExportNames.isCleanArchiveName(name))
        assertTrue(name.endsWith(".zip"))
        assertFalse(name.contains(".zip("))
    }

    @Test
    fun `a system-style duplicate name is not clean`() {
        assertFalse(ExportNames.isCleanArchiveName("PES2018_ML_Export.zip(1)"))
        assertFalse(ExportNames.isCleanArchiveName("PES2018_ML_Export"))
        assertTrue(ExportNames.isCleanArchiveName("PES2018_ML_Modified_New.zip"))
    }
}
