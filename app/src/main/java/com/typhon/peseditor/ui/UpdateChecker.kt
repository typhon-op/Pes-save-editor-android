package com.typhon.peseditor.ui

import com.typhon.peseditor.core.Hashing
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the newest release of this project and compares numeric version codes.
 *
 * Source 1: the GitHub REST API "latest release" endpoint. A published release can carry a
 * `RELEASE.json` asset with an integer `versionCode`. The version name is shown but never used to
 * decide whether an update exists when a version code is known.
 *
 * Source 2 (fallback): `release/latest.json` in the repository, served by
 * raw.githubusercontent.com. That host does not use the GitHub REST API rate limit, so the check
 * still works when the API answers HTTP 403 or HTTP 429. The fallback is also used when the
 * release has no `RELEASE.json` asset and when the API cannot be reached.
 *
 * The APK is only offered as a direct download when the metadata carries a usable SHA-256 and
 * size for that exact asset. Downloaded bytes are checked against those values by
 * [verifyArtifact] before they can count as an update. No GitHub token is used.
 */
object UpdateChecker {

    const val REPO_URL = "https://github.com/typhon-op/Pes-save-editor-android"
    private const val API = "https://api.github.com/repos/typhon-op/Pes-save-editor-android/releases/latest"
    const val RAW_METADATA_URL =
        "https://raw.githubusercontent.com/typhon-op/Pes-save-editor-android/editor1/release/latest.json"
    private const val PAGE_PREFIX = "$REPO_URL/releases/"
    private const val METADATA_ASSET = "RELEASE.json"
    private const val MAX_METADATA_BYTES = 64 * 1024
    private const val MAX_RESPONSE_BYTES = 512 * 1024
    private const val USER_AGENT = "TYPHON-PES2018-Editor"

    data class Release(
        val name: String,
        val code: Int,
        val pageUrl: String,
        val apkUrl: String?,
        val apkName: String? = null,
        val apkSha256: String? = null,
        val apkSize: Long? = null,
        val integrityProblem: String? = null
    )

    sealed interface Result {
        val installed: String

        data class Available(override val installed: String, val release: Release) : Result
        data class UpToDate(override val installed: String, val release: Release) : Result
        data class NoRelease(override val installed: String) : Result
        data class Failed(override val installed: String, val reason: String) : Result
    }

    /** One HTTP answer, including the fields needed to explain rate limits. */
    data class HttpAnswer(
        val code: Int,
        val body: String = "",
        val rateLimitRemaining: Int? = null,
        val retryAfterSeconds: Int? = null
    )

    /** Small seam for tests: the checker only needs GET with an optional Accept header. */
    fun interface HttpFetcher {
        fun fetch(url: String, accept: String?): HttpAnswer
    }

    private class Body(val page: String, val releaseName: String, val apkUrl: String?, val metadataUrl: String?)

    private class HostedOutcome(val result: Result?, val error: String?)

    private val networkFetcher = HttpFetcher { url, accept -> fetchUrl(url, accept) }

    fun check(installedName: String, installedCode: Int): Result =
        checkWith(networkFetcher, installedName, installedCode)

    /**
     * The complete update check with an injectable HTTP layer, so tests can simulate HTTP 403,
     * 404, 429, rate-limit headers and network failures.
     */
    fun checkWith(http: HttpFetcher, installedName: String, installedCode: Int): Result {
        var apiProblem: String? = null
        var apiStatus: Int? = null
        try {
            val res = http.fetch(API, "application/vnd.github+json")
            apiStatus = res.code
            when (res.code) {
                200 -> {
                    val parsed = parseBody(res.body)
                    if (parsed == null) {
                        apiProblem = "The GitHub answer was not readable."
                    } else {
                        val metadataUrl = parsed.metadataUrl
                        if (metadataUrl == null) {
                            // No RELEASE.json asset on the release: try the hosted version file
                            // first, then fall back to comparing the release tag.
                            val hosted = tryHostedMetadata(http, installedName, installedCode)
                            if (hosted.result != null) return hosted.result
                            return classifyNoMetadata(parsed, installedName)
                        }
                        val meta = fetchMetadata(http, metadataUrl)
                        if (meta != null) return decide(parsed, meta, installedName, installedCode)
                        apiProblem = "The release metadata is unreadable."
                    }
                }
                404 -> apiProblem = "GitHub answered HTTP 404: the release was not found."
                else -> apiProblem = describeHttpError(res)
            }
        } catch (e: Exception) {
            apiProblem = "The request to GitHub failed: ${e.message ?: e.javaClass.simpleName}."
        }
        // The REST API was limited or unavailable: use the hosted version file instead.
        val hosted = tryHostedMetadata(http, installedName, installedCode)
        if (hosted.result != null) return hosted.result
        if (apiStatus == 404) return Result.NoRelease(installedName)
        val note = hosted.error?.let { " The hosted version file failed too: $it." } ?: ""
        return Result.Failed(installedName, (apiProblem ?: "The update check failed.") + note)
    }

    /**
     * The pure decision for a release JSON body. A release without metadata is decided from the
     * release tag; with metadata the RELEASE.json asset is fetched from the network.
     */
    fun classify(body: String, installedName: String, installedCode: Int): Result {
        val parsed = parseBody(body)
            ?: return Result.Failed(installedName, "The GitHub answer was not readable.")
        val metadata = parsed.metadataUrl?.let { fetchMetadata(networkFetcher, it) }
            ?: if (parsed.metadataUrl == null) {
                return classifyNoMetadata(parsed, installedName)
            } else {
                return Result.Failed(installedName, "The release metadata is unreadable. Open the release page.")
            }
        return decide(parsed, metadata, installedName, installedCode)
    }

    private fun classifyNoMetadata(parsed: Body, installedName: String): Result {
        // A release without metadata still counts as an update, but only the release page is
        // offered: there is nothing trusted to verify a direct APK download against.
        val release = Release(
            name = parsed.releaseName.ifBlank { "GitHub release" },
            code = 0,
            pageUrl = parsed.page,
            apkUrl = null,
            integrityProblem = "The release has no RELEASE.json metadata."
        )
        // Without metadata there is no versionCode to compare. A tag that matches the
        // installed version name (for example V0.1 and 0.1) means the app is current.
        if (sameVersion(parsed.releaseName, installedName)) {
            return Result.UpToDate(installedName, release)
        }
        return Result.Available(installedName, release)
    }

    /**
     * The decision step with metadata already fetched. Exposed so tests can cover the integrity
     * rules without a network call.
     */
    fun classifyWithMetadata(
        body: String,
        metadata: String,
        installedName: String,
        installedCode: Int
    ): Result {
        val parsed = parseBody(body)
            ?: return Result.Failed(installedName, "The GitHub answer was not readable.")
        return decide(parsed, metadata, installedName, installedCode)
    }

    private fun tryHostedMetadata(http: HttpFetcher, installedName: String, installedCode: Int): HostedOutcome {
        return try {
            val res = http.fetch(RAW_METADATA_URL, null)
            if (res.code != 200) {
                return HostedOutcome(null, "the hosted file answered HTTP ${res.code}")
            }
            val result = classifyHostedMetadata(res.body, installedName, installedCode)
            if (result == null) HostedOutcome(null, "the hosted file is not valid version metadata")
            else HostedOutcome(result, null)
        } catch (e: Exception) {
            HostedOutcome(null, "the hosted file could not be reached: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Reads the hosted metadata that does not depend on the GitHub REST API. It carries the same
     * version and integrity fields as RELEASE.json plus `tag`, `pageUrl` and `apkUrl`.
     */
    private fun classifyHostedMetadata(metadata: String, installedName: String, installedCode: Int): Result? {
        val code = parseCode(metadata) ?: return null
        val json = try {
            JSONObject(metadata)
        } catch (e: Exception) {
            return null
        }
        val tag = json.optString("tag").trim()
        val page = json.optString("pageUrl").trim().ifBlank {
            if (tag.isNotEmpty()) "$REPO_URL/releases/tag/$tag" else ""
        }
        if (!page.startsWith(PAGE_PREFIX)) return null
        val apkUrl = json.optString("apkUrl").trim().takeIf { it.startsWith("https://") }
        val body = Body(
            page = page,
            releaseName = tag.ifBlank { "version $code" },
            apkUrl = apkUrl,
            metadataUrl = null
        )
        return decide(body, metadata, installedName, installedCode)
    }

    private fun parseBody(body: String): Body? {
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            return null
        }
        val page = json.optString("html_url").trim()
        if (!page.startsWith(PAGE_PREFIX)) return null
        var apk: String? = null
        var metadataUrl: String? = null
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (name == METADATA_ASSET) metadataUrl = url
                if (apk == null && name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                    apk = url
                }
            }
        }
        if (metadataUrl != null && !metadataUrl.startsWith("https://")) return null
        val tag = json.optString("tag_name").trim()
        val name = json.optString("name").trim()
        return Body(page, tag.ifBlank { name }, apk, metadataUrl)
    }

    /** True when the release tag names the installed version, ignoring a leading "v". */
    private fun sameVersion(tag: String, installedName: String): Boolean {
        fun norm(value: String): String = value.trim().trimStart('v', 'V')
        val a = norm(tag)
        val b = norm(installedName)
        return a.isNotEmpty() && a == b
    }

    private fun decide(body: Body, metadata: String, installedName: String, installedCode: Int): Result {
        val code = parseCode(metadata)
            ?: return Result.Failed(installedName, "The release metadata has no version code. Open the release page.")
        val declaredName = try {
            JSONObject(metadata).optString("apk").trim().ifBlank { null }
        } catch (e: Exception) {
            null
        }
        val sha = parseSha256(metadata)
        val size = parseSize(metadata)
        val integrityProblem = when {
            declaredName == null -> "The release metadata names no APK file."
            sha == null -> "The release metadata has no valid SHA-256."
            size == null -> "The release metadata has no valid file size."
            body.apkUrl == null || !body.apkUrl.endsWith(declaredName) ->
                "The release has no APK asset that matches the metadata."
            else -> null
        }
        // A direct link is offered only when the metadata can verify the downloaded bytes.
        val release = Release(
            name = parseName(metadata) ?: body.releaseName.ifBlank { "version $code" },
            code = code,
            pageUrl = body.page,
            apkUrl = if (integrityProblem == null) body.apkUrl else null,
            apkName = declaredName,
            apkSha256 = sha,
            apkSize = size,
            integrityProblem = integrityProblem
        )
        return if (code > installedCode) {
            Result.Available(installedName, release)
        } else {
            Result.UpToDate(installedName, release)
        }
    }

    fun parseCode(metadata: String): Int? = try {
        val code = JSONObject(metadata).optInt("versionCode", -1)
        if (code in 1..Int.MAX_VALUE) code else null
    } catch (e: Exception) {
        null
    }

    fun parseName(metadata: String): String? = try {
        JSONObject(metadata).optString("versionName").trim().ifBlank { null }
    } catch (e: Exception) {
        null
    }

    /** SHA-256 of the APK declared by the release metadata, or null when it is unusable. */
    fun parseSha256(metadata: String): String? = try {
        val sha = JSONObject(metadata).optString("sha256").trim().lowercase()
        if (sha.length == 64 && sha.all { it in "0123456789abcdef" }) sha else null
    } catch (e: Exception) {
        null
    }

    /** APK size declared by the release metadata, or null when it is unusable. */
    fun parseSize(metadata: String): Long? = try {
        val size = JSONObject(metadata).optLong("size", -1L)
        if (size > 0) size else null
    } catch (e: Exception) {
        null
    }

    /**
     * Checks downloaded bytes against the trusted release metadata.
     *
     * Returns null when the bytes are complete and match, otherwise a user-facing reason.
     * A missing hash or size is a refusal, never a pass.
     */
    fun verifyArtifact(bytes: ByteArray, release: Release): String? {
        val expectedSize = release.apkSize ?: return "The release has no verified file size."
        val expectedHash = release.apkSha256 ?: return "The release has no verified SHA-256."
        if (bytes.size.toLong() != expectedSize) {
            return "The downloaded file is incomplete or has the wrong size."
        }
        if (Hashing.sha256(bytes) != expectedHash) {
            return "The downloaded file does not match the release hash."
        }
        return null
    }

    /** True when [latestCode] is a valid published release newer than the installed code. */
    fun isNewer(latestCode: Int, installedCode: Int): Boolean = latestCode > installedCode

    /** Turns a non-200 API answer into a message that includes GitHub's own error text. */
    private fun describeHttpError(res: HttpAnswer): String {
        val message = extractApiMessage(res.body)
        val rate = isRateLimited(res, message)
        val detail = if (message.isNotEmpty()) " GitHub says: $message" else ""
        val retrySeconds = res.retryAfterSeconds?.takeIf { it > 0 }
        return when {
            rate && retrySeconds != null ->
                "The GitHub API rate limit is reached (HTTP ${res.code}).$detail Try again in $retrySeconds seconds."
            rate ->
                "The GitHub API rate limit is reached (HTTP ${res.code}).$detail Try again later."
            else -> "GitHub answered HTTP ${res.code}.$detail"
        }
    }

    private fun extractApiMessage(body: String): String {
        val raw = body.trim()
        if (raw.isEmpty()) return ""
        val message = try {
            JSONObject(raw).optString("message").trim().ifBlank { raw }
        } catch (e: Exception) {
            raw
        }
        return message.replace(Regex("\\s+"), " ").take(220)
    }

    private fun isRateLimited(res: HttpAnswer, message: String): Boolean {
        if (res.code == 429) return true
        if (message.contains("rate limit", ignoreCase = true)) return true
        return res.code == 403 && res.rateLimitRemaining == 0
    }

    private fun fetchMetadata(http: HttpFetcher, url: String): String? = try {
        val res = http.fetch(url, null)
        if (res.code != 200 || res.body.toByteArray(Charsets.UTF_8).size > MAX_METADATA_BYTES) null else res.body
    } catch (e: Exception) {
        null
    }

    private fun fetchUrl(url: String, accept: String?): HttpAnswer {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            if (!accept.isNullOrBlank()) setRequestProperty("Accept", accept)
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { readLimited(it, MAX_RESPONSE_BYTES) } ?: ""
            return HttpAnswer(
                code = code,
                body = body,
                rateLimitRemaining = conn.getHeaderField("x-ratelimit-remaining")?.trim()?.toIntOrNull(),
                retryAfterSeconds = conn.getHeaderField("retry-after")?.trim()?.toIntOrNull()
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun readLimited(stream: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        stream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                val room = limit - out.size()
                if (room <= 0) break
                out.write(buffer, 0, minOf(read, room))
            }
        }
        return out.toString("UTF-8")
    }
}
