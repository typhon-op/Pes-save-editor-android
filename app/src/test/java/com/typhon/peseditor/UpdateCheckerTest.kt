package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.ui.UpdateChecker
import org.junit.Assert.assertEquals
import java.io.IOException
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

    // ---------------------------------------------------------------- simulated HTTP flow

    private fun routed(
        api: () -> UpdateChecker.HttpAnswer,
        raw: () -> UpdateChecker.HttpAnswer
    ) = UpdateChecker.HttpFetcher { url, _ ->
        when {
            url.contains("api.github.com") -> api()
            url == UpdateChecker.RAW_METADATA_URL -> raw()
            else -> UpdateChecker.HttpAnswer(404)
        }
    }

    private val hosted12 = """
        {"schema":1,"versionCode":12,"versionName":"0.2","tag":"0.2",
         "pageUrl":"https://github.com/typhon-op/Pes-save-editor-android/releases/tag/0.2",
         "apk":"PES.SAVE.EDITOR.apk",
         "apkUrl":"https://github.com/typhon-op/Pes-save-editor-android/releases/download/0.2/PES.SAVE.EDITOR.apk",
         "sha256":"${"a".repeat(64)}","size":123}
    """.trimIndent()

    private val apiRelease01 = """
        {"tag_name":"0.1","name":"Pes save editor android v0.1",
         "html_url":"https://github.com/typhon-op/Pes-save-editor-android/releases/tag/0.1",
         "assets":[{"name":"PES.SAVE.EDITOR.apk",
           "browser_download_url":"https://github.com/typhon-op/Pes-save-editor-android/releases/download/0.1/PES.SAVE.EDITOR.apk"}]}
    """.trimIndent()

    @Test
    fun `HTTP 403 rate limit falls back to the hosted version file and compares versionCode`() {
        val fetcher = routed(
            api = {
                UpdateChecker.HttpAnswer(
                    403,
                    "{\"message\":\"API rate limit exceeded for 1.2.3.4. (But here's the good news: Authenticated requests get a higher rate limit.)\"}",
                    rateLimitRemaining = 0,
                    retryAfterSeconds = 60
                )
            },
            raw = { UpdateChecker.HttpAnswer(200, hosted12) }
        )
        val result = UpdateChecker.checkWith(fetcher, "0.1", 11)
        assertTrue("result was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertEquals(12, result.release.code)
        assertNotNull("verified metadata offers the direct apk", result.release.apkUrl)
        assertNull(result.release.integrityProblem)
    }

    @Test
    fun `HTTP 403 rate limit with no fallback reports GitHub's message and retry delay`() {
        val fetcher = routed(
            api = {
                UpdateChecker.HttpAnswer(
                    403,
                    "{\"message\":\"API rate limit exceeded for 1.2.3.4.\"}",
                    rateLimitRemaining = 0,
                    retryAfterSeconds = 60
                )
            },
            raw = { UpdateChecker.HttpAnswer(404) }
        )
        val result = UpdateChecker.checkWith(fetcher, "0.1", 11)
        assertTrue("result was $result", result is UpdateChecker.Result.Failed)
        result as UpdateChecker.Result.Failed
        assertTrue(result.reason, result.reason.contains("HTTP 403"))
        assertTrue(result.reason, result.reason.contains("API rate limit exceeded for 1.2.3.4."))
        assertTrue(result.reason, result.reason.contains("Try again in 60 seconds"))
        assertTrue(result.reason, result.reason.contains("hosted file answered HTTP 404"))
    }

    @Test
    fun `HTTP 429 is reported as a rate limit with the Retry-After value`() {
        val failed = UpdateChecker.checkWith(
            routed(
                api = {
                    UpdateChecker.HttpAnswer(
                        429,
                        "{\"message\":\"You have exceeded a secondary rate limit.\"}",
                        retryAfterSeconds = 120
                    )
                },
                raw = { UpdateChecker.HttpAnswer(404) }
            ),
            "0.1", 11
        )
        assertTrue("result was $failed", failed is UpdateChecker.Result.Failed)
        failed as UpdateChecker.Result.Failed
        assertTrue(failed.reason, failed.reason.contains("HTTP 429"))
        assertTrue(failed.reason, failed.reason.contains("secondary rate limit"))
        assertTrue(failed.reason, failed.reason.contains("Try again in 120 seconds"))

        val fallbackOk = UpdateChecker.checkWith(
            routed(
                api = { UpdateChecker.HttpAnswer(429, "{\"message\":\"rate limit\"}") },
                raw = { UpdateChecker.HttpAnswer(200, hosted12) }
            ),
            "0.1", 11
        )
        assertTrue("result was $fallbackOk", fallbackOk is UpdateChecker.Result.Available)
    }

    @Test
    fun `a non rate limit HTTP 403 reports the API error body`() {
        val result = UpdateChecker.checkWith(
            routed(
                api = { UpdateChecker.HttpAnswer(403, "{\"message\":\"Forbidden by policy\"}") },
                raw = { UpdateChecker.HttpAnswer(404) }
            ),
            "0.1", 11
        )
        assertTrue("result was $result", result is UpdateChecker.Result.Failed)
        result as UpdateChecker.Result.Failed
        assertTrue(result.reason, result.reason.contains("GitHub answered HTTP 403"))
        assertTrue(result.reason, result.reason.contains("Forbidden by policy"))
        assertFalse(result.reason, result.reason.contains("rate limit is reached"))
    }

    @Test
    fun `HTTP 404 without hosted metadata reports no release, with hosted metadata it succeeds`() {
        val none = UpdateChecker.checkWith(
            routed(api = { UpdateChecker.HttpAnswer(404) }, raw = { UpdateChecker.HttpAnswer(404) }),
            "0.1", 11
        )
        assertTrue("result was $none", none is UpdateChecker.Result.NoRelease)

        val hosted = UpdateChecker.checkWith(
            routed(api = { UpdateChecker.HttpAnswer(404) }, raw = { UpdateChecker.HttpAnswer(200, hosted12) }),
            "0.1", 11
        )
        assertTrue("result was $hosted", hosted is UpdateChecker.Result.Available)
    }

    @Test
    fun `network failures fall back to hosted metadata and report the cause when both fail`() {
        val fallbackOk = UpdateChecker.checkWith(
            routed(
                api = { throw IOException("connect timed out") },
                raw = { UpdateChecker.HttpAnswer(200, hosted12) }
            ),
            "0.1", 11
        )
        assertTrue("result was $fallbackOk", fallbackOk is UpdateChecker.Result.Available)

        val bothFail = UpdateChecker.checkWith(
            routed(
                api = { throw IOException("connect timed out") },
                raw = { throw IOException("unknown host") }
            ),
            "0.1", 11
        )
        assertTrue("result was $bothFail", bothFail is UpdateChecker.Result.Failed)
        bothFail as UpdateChecker.Result.Failed
        assertTrue(bothFail.reason, bothFail.reason.contains("connect timed out"))
        assertTrue(bothFail.reason, bothFail.reason.contains("unknown host"))
    }

    @Test
    fun `hosted metadata compares versionCode, not versionName`() {
        val sameCodeNewerName = hosted12
            .replace("\"versionCode\":12", "\"versionCode\":11")
            .replace("\"versionName\":\"0.2\"", "\"versionName\":\"9.9\"")
        val up = UpdateChecker.checkWith(
            routed(api = { UpdateChecker.HttpAnswer(403, "{}") }, raw = { UpdateChecker.HttpAnswer(200, sameCodeNewerName) }),
            "9.9", 11
        )
        assertTrue("same versionCode must be up to date, was $up", up is UpdateChecker.Result.UpToDate)

        val newerCodeSameName = hosted12
            .replace("\"versionName\":\"0.2\"", "\"versionName\":\"0.1\"")
            .replace("\"tag\":\"0.2\"", "\"tag\":\"0.1\"")
        val newer = UpdateChecker.checkWith(
            routed(api = { UpdateChecker.HttpAnswer(403, "{}") }, raw = { UpdateChecker.HttpAnswer(200, newerCodeSameName) }),
            "0.1", 11
        )
        assertTrue("newer versionCode must be an update, was $newer", newer is UpdateChecker.Result.Available)
    }

    @Test
    fun `hosted metadata without SHA-256 or size offers no direct apk`() {
        val noHash = hosted12.replace("\"sha256\":\"${"a".repeat(64)}\",", "")
        val result = UpdateChecker.checkWith(
            routed(api = { UpdateChecker.HttpAnswer(403, "{}") }, raw = { UpdateChecker.HttpAnswer(200, noHash) }),
            "0.1", 11
        )
        assertTrue("result was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertNull(result.release.apkUrl)
        assertNotNull(result.release.integrityProblem)
    }

    @Test
    fun `API release without RELEASE json uses hosted metadata for the versionCode compare`() {
        val current = hosted12
            .replace("\"versionCode\":12", "\"versionCode\":11")
            .replace("\"versionName\":\"0.2\"", "\"versionName\":\"0.1\"")
            .replace("\"tag\":\"0.2\"", "\"tag\":\"0.1\"")
        val result = UpdateChecker.checkWith(
            routed(api = { UpdateChecker.HttpAnswer(200, apiRelease01) }, raw = { UpdateChecker.HttpAnswer(200, current) }),
            "0.1", 11
        )
        assertTrue("result was $result", result is UpdateChecker.Result.UpToDate)
        result as UpdateChecker.Result.UpToDate
        assertEquals(11, result.release.code)
        assertEquals(
            "https://github.com/typhon-op/Pes-save-editor-android/releases/tag/0.2",
            result.release.pageUrl
        )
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
