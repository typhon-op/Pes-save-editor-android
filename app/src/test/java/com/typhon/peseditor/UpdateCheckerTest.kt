package com.typhon.peseditor

import com.typhon.peseditor.ui.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun `installed code 8 sees code 9 as an update whatever the name says`() {
        assertTrue(UpdateChecker.isNewer(9, 8))
        assertFalse(UpdateChecker.isNewer(8, 9))
        assertFalse(UpdateChecker.isNewer(9, 9))
    }

    @Test
    fun `metadata version code is read and validated`() {
        assertEquals(9, UpdateChecker.parseCode("{\"versionCode\":9}"))
        assertNull(UpdateChecker.parseCode("{\"versionCode\":0}"))
        assertNull(UpdateChecker.parseCode("{\"versionCode\":\"nine\"}"))
        assertNull(UpdateChecker.parseCode("not json"))
        assertNull(UpdateChecker.parseCode("{}"))
    }

    @Test
    fun `release name is separate from the code`() {
        assertEquals("0.1", UpdateChecker.parseName("{\"versionCode\":9,\"versionName\":\"0.1\"}"))
        assertNull(UpdateChecker.parseName("{\"versionCode\":9}"))
    }

    @Test
    fun `a release without metadata is never reported as an update`() {
        val body = """
            {"tag_name":"v9.0","html_url":"https://github.com/typhon-op/Save-editor/releases/tag/v9.0",
             "assets":[{"name":"app.apk","browser_download_url":"https://example.com/app.apk"}]}
        """.trimIndent()
        val result = UpdateChecker.classify(body, "1.6.0-unsigned", 8)
        assertTrue("must be unverified, was $result", result is UpdateChecker.Result.Failed)
    }

    @Test
    fun `a foreign page is rejected`() {
        val body = """
            {"html_url":"https://example.com/releases/1","assets":[]}
        """.trimIndent()
        assertTrue(UpdateChecker.classify(body, "0.1", 9) is UpdateChecker.Result.Failed)
    }
}
