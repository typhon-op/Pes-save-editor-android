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

    // ------------------------------------------------------------ 0.2 and 0.3 releases

    private val repo = UpdateChecker.REPO_URL
    private val sha02 = "00bb20f09cb8c2343cdfa8e8da342cfcde88fa6487e76e3290c351446e191594"
    private val sha03 = "c".repeat(64)
    private val url02 = "$repo/releases/download/0.2/PES.SAVE.EDITOR.apk"
    private val url03 = "$repo/releases/download/0.3/PES.SAVE.EDITOR.apk"

    private val meta03 = """
        {"schema":1,"package":"com.typhon.peseditor","versionCode":13,"versionName":"0.3",
         "apk":"PES.SAVE.EDITOR.apk","sha256":"$sha03","size":2500000,"unsigned":true}
    """.trimIndent()

    private val hosted03 = """
        {"schema":1,"package":"com.typhon.peseditor","versionCode":13,"versionName":"0.3","tag":"0.3",
         "pageUrl":"$repo/releases/tag/0.3","apk":"PES.SAVE.EDITOR.apk","apkUrl":"$url03",
         "sha256":"$sha03","size":2500000,"unsigned":true}
    """.trimIndent()

    private val hosted02 = """
        {"schema":1,"package":"com.typhon.peseditor","versionCode":12,"versionName":"0.2","tag":"0.2",
         "pageUrl":"$repo/releases/tag/0.2","apk":"PES.SAVE.EDITOR.apk","apkUrl":"$url02",
         "sha256":"$sha02","size":2455713,"unsigned":false}
    """.trimIndent()

    private val api02NoMetadata = """
        {"tag_name":"0.2","name":"Pes save editor android v0.2",
         "html_url":"$repo/releases/tag/0.2",
         "assets":[{"name":"PES.SAVE.EDITOR.apk","size":2455713,"digest":"sha256:$sha02",
           "browser_download_url":"$url02"}]}
    """.trimIndent()

    private fun apiWithMetadata(
        tag: String,
        versionName: String,
        apkSize: Long,
        apkSha: String,
        metadata: String
    ): String = """
        {"tag_name":"$tag","name":"Pes save editor android v$versionName",
         "html_url":"$repo/releases/tag/$tag",
         "assets":[
           {"name":"PES.SAVE.EDITOR.apk","size":$apkSize,"digest":"sha256:$apkSha",
            "browser_download_url":"$repo/releases/download/$tag/PES.SAVE.EDITOR.apk"},
           {"name":"RELEASE.json",
            "browser_download_url":"$repo/releases/download/$tag/RELEASE.json"}
         ]}
    """.trimIndent()

    private fun releaseFetcher(
        api: String?,
        metadata: String? = null,
        raw: String? = null,
        apiCode: Int = if (api == null) 403 else 200
    ) = UpdateChecker.HttpFetcher { url, _ ->
        when {
            url.contains("api.github.com") -> UpdateChecker.HttpAnswer(apiCode, api ?: "")
            url.endsWith("/RELEASE.json") ->
                if (metadata != null) UpdateChecker.HttpAnswer(200, metadata) else UpdateChecker.HttpAnswer(404)
            url == UpdateChecker.RAW_METADATA_URL ->
                if (raw != null) UpdateChecker.HttpAnswer(200, raw) else UpdateChecker.HttpAnswer(404)
            else -> UpdateChecker.HttpAnswer(404)
        }
    }

    private val api03 = apiWithMetadata("0.3", "0.3", 2500000, sha03, meta03)

    @Test
    fun `0_2 installed sees 0_3 available with the 0_3 apk selected`() {
        val result = UpdateChecker.checkWith(releaseFetcher(api03, meta03, hosted03), "0.2", 12)
        assertTrue("result was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertEquals(13, result.release.code)
        assertEquals("0.3", result.release.name)
        assertEquals(url03, result.release.apkUrl)
        assertEquals("PES.SAVE.EDITOR.apk", result.release.apkName)
        assertEquals(sha03, result.release.apkSha256)
        assertEquals(2500000L, result.release.apkSize)
        assertNull(result.release.integrityProblem)
    }

    @Test
    fun `0_3 installed is up to date`() {
        val result = UpdateChecker.checkWith(releaseFetcher(api03, meta03, hosted03), "0.3", 13)
        assertTrue("result was $result", result is UpdateChecker.Result.UpToDate)
        result as UpdateChecker.Result.UpToDate
        assertEquals(13, result.release.code)
        assertEquals("0.3", result.release.name)
    }

    @Test
    fun `0_2 installed with release 0_2 is up to date`() {
        val result = UpdateChecker.checkWith(releaseFetcher(api02NoMetadata, null, hosted02), "0.2", 12)
        assertTrue("result was $result", result is UpdateChecker.Result.UpToDate)
        result as UpdateChecker.Result.UpToDate
        assertEquals(12, result.release.code)
        assertEquals("0.2", result.release.name)
        assertNull(result.release.integrityProblem)
    }

    @Test
    fun `0_1 installed sees release 0_2 available even without RELEASE json`() {
        val result = UpdateChecker.checkWith(releaseFetcher(api02NoMetadata, null, hosted02), "0.1", 11)
        assertTrue("result was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertEquals(12, result.release.code)
        assertEquals("0.2", result.release.name)
        assertEquals(url02, result.release.apkUrl)
        assertEquals(sha02, result.release.apkSha256)
        assertEquals(2455713L, result.release.apkSize)
        assertNull(result.release.integrityProblem)
    }

    @Test
    fun `API failure falls back to 0_3 metadata and selects the 0_3 apk`() {
        val result = UpdateChecker.checkWith(releaseFetcher(null, null, hosted03, apiCode = 403), "0.2", 12)
        assertTrue("result was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertEquals(13, result.release.code)
        assertEquals("0.3", result.release.name)
        assertEquals(url03, result.release.apkUrl)
        assertEquals(sha03, result.release.apkSha256)
        assertEquals(2500000L, result.release.apkSize)
    }

    @Test
    fun `API says 0_1 but fallback says 0_3 does not select 0_1`() {
        val api01NoMeta = apiRelease01
        val result = UpdateChecker.checkWith(releaseFetcher(api01NoMeta, null, hosted03), "0.2", 12)
        assertTrue("sources disagree, so the check must fail, was $result", result is UpdateChecker.Result.Failed)
        result as UpdateChecker.Result.Failed
        assertTrue(result.reason, result.reason.contains("disagree"))
        assertTrue(result.reason, result.reason.contains("0.1"))
        assertTrue(result.reason, result.reason.contains("0.3"))
        assertFalse("stale 0.1 must not be up to date", result is UpdateChecker.Result.UpToDate)

        val meta01 = "{\"versionCode\":11,\"versionName\":\"0.1\",\"apk\":\"PES.SAVE.EDITOR.apk\"," +
            "\"sha256\":\"${"a".repeat(64)}\",\"size\":123}"
        val api01WithMeta = apiWithMetadata("0.1", "0.1", 123, "a".repeat(64), meta01)
        val withMeta = UpdateChecker.checkWith(releaseFetcher(api01WithMeta, meta01, hosted03), "0.2", 12)
        assertTrue("sources disagree, was $withMeta", withMeta is UpdateChecker.Result.Failed)
        withMeta as UpdateChecker.Result.Failed
        assertTrue(withMeta.reason, withMeta.reason.contains("0.1"))
        assertTrue(withMeta.reason, withMeta.reason.contains("0.3"))
    }

    @Test
    fun `stale 0_1 hosted metadata does not hide release 0_2`() {
        val staleHosted01 = hosted12
            .replace("\"versionCode\":12", "\"versionCode\":11")
            .replace("\"versionName\":\"0.2\"", "\"versionName\":\"0.1\"")
            .replace("\"tag\":\"0.2\"", "\"tag\":\"0.1\"")
            .replace("releases/tag/0.2", "releases/tag/0.1")
            .replace("releases/download/0.2", "releases/download/0.1")
        val result = UpdateChecker.checkWith(releaseFetcher(api02NoMetadata, null, staleHosted01), "0.2", 12)
        assertTrue("stale 0.1 must not give up to date, was $result", result is UpdateChecker.Result.Failed)
        result as UpdateChecker.Result.Failed
        assertTrue(result.reason, result.reason.contains("0.2"))
        assertTrue(result.reason, result.reason.contains("0.1"))
    }

    @Test
    fun `hosted metadata pointing at an older release apk is not offered as a direct download`() {
        val staleLink = hosted03.replace(url03, url02)
        val result = UpdateChecker.checkWith(releaseFetcher(null, null, staleLink, apiCode = 403), "0.2", 12)
        assertTrue("result was $result", result is UpdateChecker.Result.Available)
        result as UpdateChecker.Result.Available
        assertNull("the old release apk must not be offered", result.release.apkUrl)
        assertNotNull(result.release.integrityProblem)
    }

    @Test
    fun `invalid SHA-256 or file size is not marked verified`() {
        // Fallback metadata with a malformed hash.
        val badHash = hosted03.replace(sha03, "not-a-hash")
        val noHash = UpdateChecker.checkWith(releaseFetcher(null, null, badHash, apiCode = 403), "0.2", 12)
        assertTrue("result was $noHash", noHash is UpdateChecker.Result.Available)
        noHash as UpdateChecker.Result.Available
        assertNull(noHash.release.apkUrl)
        assertNotNull(noHash.release.integrityProblem)
        assertNotNull(
            "missing hash must not verify",
            UpdateChecker.verifyArtifact(ByteArray(10), noHash.release)
        )

        // API metadata hash differs from the GitHub asset digest.
        val differentDigest = apiWithMetadata("0.3", "0.3", 2500000, "d".repeat(64), meta03)
        val hashMismatch = UpdateChecker.classifyWithMetadata(differentDigest, meta03, "0.2", 12)
        assertTrue("result was $hashMismatch", hashMismatch is UpdateChecker.Result.Available)
        hashMismatch as UpdateChecker.Result.Available
        assertNull(hashMismatch.release.apkUrl)
        assertTrue(hashMismatch.release.integrityProblem?.contains("SHA-256") == true)

        // API metadata size differs from the GitHub asset size.
        val differentSize = apiWithMetadata("0.3", "0.3", 2600000, sha03, meta03)
        val sizeMismatch = UpdateChecker.classifyWithMetadata(differentSize, meta03, "0.2", 12)
        assertTrue("result was $sizeMismatch", sizeMismatch is UpdateChecker.Result.Available)
        sizeMismatch as UpdateChecker.Result.Available
        assertNull(sizeMismatch.release.apkUrl)
        assertTrue(sizeMismatch.release.integrityProblem?.contains("size") == true)

        // Hosted metadata against a GitHub asset with a different digest: the hosted hash
        // agrees with RELEASE.json but not with the GitHub asset, so no direct APK is offered.
        val hostedDigestMismatch = UpdateChecker.checkWith(
            releaseFetcher(differentDigest, meta03, hosted03), "0.2", 12
        )
        assertTrue("result was $hostedDigestMismatch", hostedDigestMismatch is UpdateChecker.Result.Available)
        hostedDigestMismatch as UpdateChecker.Result.Available
        assertNull(hostedDigestMismatch.release.apkUrl)
        assertNotNull(hostedDigestMismatch.release.integrityProblem)

        // Hosted metadata hash differs from the GitHub RELEASE.json hash: sources disagree.
        val hostedBadHash = hosted03.replace(sha03, "e".repeat(64))
        val sourcesDisagree = UpdateChecker.checkWith(
            releaseFetcher(api03, meta03, hostedBadHash), "0.2", 12
        )
        assertTrue("result was $sourcesDisagree", sourcesDisagree is UpdateChecker.Result.Failed)
    }

    @Test
    fun `release tags with a leading v are compared numerically`() {
        val newer = """
            {"tag_name":"v0.3","name":"Pes save editor android v0.3",
             "html_url":"$repo/releases/tag/v0.3","assets":[]}
        """.trimIndent()
        val available = UpdateChecker.classify(newer, "0.2", 12)
        assertTrue("v0.3 must be newer than 0.2, was $available", available is UpdateChecker.Result.Available)
        available as UpdateChecker.Result.Available
        assertEquals("v0.3", available.release.name)

        val same = newer.replace("v0.3", "V0.2")
        val up = UpdateChecker.classify(same, "0.2", 12)
        assertTrue("V0.2 must match installed 0.2, was $up", up is UpdateChecker.Result.UpToDate)

        val uiFlavor = UpdateChecker.classify(newer, "0.2-UI02", 12)
        assertTrue("v0.3 must be newer than 0.2-UI02, was $uiFlavor", uiFlavor is UpdateChecker.Result.Available)
    }

    @Test
    fun `repository release metadata targets 0_3 and is internally consistent`() {
        val file = listOf(
            java.io.File("../release/latest.json"),
            java.io.File("../../release/latest.json")
        ).firstOrNull { it.isFile }
        assertNotNull("release/latest.json was not found", file)
        val text = file!!.readText()
        assertEquals(13, UpdateChecker.parseCode(text))
        assertEquals("0.3", UpdateChecker.parseName(text))
        assertNotNull(UpdateChecker.parseSha256(text))
        assertNotNull(UpdateChecker.parseSize(text))
        assertTrue(text, text.contains("\"tag\": \"0.3\"") || text.contains("\"tag\":\"0.3\""))
        assertTrue(text, text.contains("/releases/download/0.3/"))
        assertFalse("obsolete 0.1 fallback must be gone", text.contains("releases/tag/0.1"))
    }
}
