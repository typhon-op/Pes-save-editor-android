package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.ui.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun `a release without metadata is offered with the release page and no direct apk`() {
        val body = """
            {"tag_name":"v9.0","html_url":"https://github.com/typhon-op/Pes-save-editor-android/releases/tag/v9.0",
             "assets":[{"name":"app.apk","browser_download_url":"https://github.com/typhon-op/Pes-save-editor-android/releases/download/v9.0/app.apk"}]}
        """.trimIndent()
        val result = UpdateChecker.classify(body, "1.6.0-unsigned", 8)
        assertTrue("must be an available update, was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertEquals("v9.0", result.release.name)
        assertEquals(
            "https://github.com/typhon-op/Pes-save-editor-android/releases/tag/v9.0",
            result.release.pageUrl
        )
        assertNull("no direct download without metadata", result.release.apkUrl)
        assertNotNull("the missing metadata must be reported", result.release.integrityProblem)
    }

    @Test
    fun `a release with no assets and a matching tag is up to date with the release page`() {
        val body = """
            {"tag_name":"V0.1","name":"Pes save editor android v0.1","html_url":"https://github.com/typhon-op/Pes-save-editor-android/releases/tag/V0.1","assets":[]}
        """.trimIndent()
        val result = UpdateChecker.classify(body, "0.1", 11)
        assertTrue("must be up to date, was $result", result is UpdateChecker.Result.UpToDate)
        result as UpdateChecker.Result.UpToDate
        assertEquals("V0.1", result.release.name)
        assertEquals(
            "https://github.com/typhon-op/Pes-save-editor-android/releases/tag/V0.1",
            result.release.pageUrl
        )
        assertNull(result.release.apkUrl)
        assertNotNull(result.release.integrityProblem)
    }

    @Test
    fun `a release with a newer tag than the installed version is an update`() {
        val body = """
            {"tag_name":"V0.2","name":"Pes save editor android v0.2","html_url":"https://github.com/typhon-op/Pes-save-editor-android/releases/tag/V0.2","assets":[]}
        """.trimIndent()
        val result = UpdateChecker.classify(body, "0.1", 11)
        assertTrue("must be an available update, was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertEquals("V0.2", result.release.name)
        assertEquals(
            "https://github.com/typhon-op/Pes-save-editor-android/releases/tag/V0.2",
            result.release.pageUrl
        )
        assertNull(result.release.apkUrl)
    }

    @Test
    fun `a foreign page is rejected`() {
        val body = """
            {"html_url":"https://example.com/releases/1","assets":[]}
        """.trimIndent()
        assertTrue(UpdateChecker.classify(body, "0.1", 9) is UpdateChecker.Result.Failed)
    }

    private val body = """
        {"html_url":"https://github.com/typhon-op/Pes-save-editor-android/releases/tag/v0.2",
         "assets":[
           {"name":"RELEASE.json","browser_download_url":"https://github.com/typhon-op/Pes-save-editor-android/releases/download/v0.2/RELEASE.json"},
           {"name":"app.apk","browser_download_url":"https://github.com/typhon-op/Pes-save-editor-android/releases/download/v0.2/app.apk"}
         ]}
    """.trimIndent()

    @Test
    fun `metadata integrity fields are parsed and validated`() {
        val meta = "{\"sha256\":\"${"a".repeat(64)}\",\"size\":123}"
        assertEquals("a".repeat(64), UpdateChecker.parseSha256(meta))
        assertNull(UpdateChecker.parseSha256("{\"sha256\":\"abc\"}"))
        assertNull(UpdateChecker.parseSha256("{\"sha256\":\"${"z".repeat(64)}\"}"))
        assertEquals(123L, UpdateChecker.parseSize(meta))
        assertNull(UpdateChecker.parseSize("{\"size\":0}"))
        assertNull(UpdateChecker.parseSize("{}"))
    }

    @Test
    fun `metadata without integrity is not offered as a direct apk`() {
        val meta = "{\"versionCode\":10,\"versionName\":\"0.2\",\"apk\":\"app.apk\"}"
        val result = UpdateChecker.classifyWithMetadata(body, meta, "0.1", 9)

        assertTrue("result was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertNull("no direct link without a hash", result.release.apkUrl)
        assertNotNull(result.release.integrityProblem)
    }

    @Test
    fun `verified metadata offers the direct apk`() {
        val meta = "{\"versionCode\":10,\"versionName\":\"0.2\",\"apk\":\"app.apk\"," +
            "\"sha256\":\"${"a".repeat(64)}\",\"size\":123}"
        val result = UpdateChecker.classifyWithMetadata(body, meta, "0.1", 9)

        assertTrue("result was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertNotNull(result.release.apkUrl)
        assertNull(result.release.integrityProblem)
        assertEquals(123L, result.release.apkSize)
    }

    @Test
    fun `artifact size and hash mismatches are rejected`() {
        val bytes = ByteArray(10) { it.toByte() }
        val release = UpdateChecker.Release(
            name = "0.2", code = 10,
            pageUrl = "https://github.com/typhon-op/Pes-save-editor-android/releases/tag/v0.2",
            apkUrl = "https://github.com/typhon-op/Pes-save-editor-android/releases/download/v0.2/app.apk",
            apkName = "app.apk",
            apkSha256 = Hashing.sha256(bytes),
            apkSize = bytes.size.toLong()
        )

        assertNull(UpdateChecker.verifyArtifact(bytes, release))
        assertNotNull("short file must be refused", UpdateChecker.verifyArtifact(bytes.copyOf(9), release))
        assertNotNull(
            "wrong hash must be refused",
            UpdateChecker.verifyArtifact(bytes, release.copy(apkSha256 = "b".repeat(64)))
        )
        assertNotNull(
            "missing hash must be refused",
            UpdateChecker.verifyArtifact(bytes, release.copy(apkSha256 = null))
        )
        assertNotNull(
            "missing size must be refused",
            UpdateChecker.verifyArtifact(bytes, release.copy(apkSize = null))
        )
    }
}
