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
 * Source 1: the GitHub REST API "latest release" endpoint. A release can carry a `RELEASE.json`
 * asset with an integer `versionCode`. GitHub also reports the size and SHA-256 digest of every
 * asset, so even an older release without `RELEASE.json` can be verified.
 *
 * Source 2 (fallback): `release/latest.json` in the repository, served by raw.githubusercontent.com.
 * That host does not use the GitHub REST API rate limit, so the check still works when the API
 * answers HTTP 403 or HTTP 429. It is also used when the API cannot be reached.
 *
 * The two sources are always compared when both answer. When they name different versions the
 * check fails with a clear message instead of trusting stale metadata from an older release.
 *
 * The APK is only offered as a direct download when the metadata carries a usable SHA-256 and
 * size for the asset of that exact release. Downloaded bytes are checked against those values by
 * [verifyArtifact] before they can count as an update. No GitHub token is used.
 */
object UpdateChecker {

    const val REPO_URL = "https://github.com/typhon-op/Pes-save-editor-android"
    private const val API = "https://api.github.com/repos/typhon-op/Pes-save-editor-android/releases/latest"
    const val RAW_METADATA_URL =
        "https://raw.githubusercontent.com/typhon-op/Pes-save-editor-android/editor1/release/latest.json"
    private const val PAGE_PREFIX = "$REPO_URL/releases/"
    private const val METADATA_ASSET = "RELEASE.json"
    private const val DEFAULT_APK_NAME = "PES.SAVE.EDITOR.apk"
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

    private data class Asset(
        val name: String,
        val url: String,
        val size: Long?,
        val sha256: String?
    )

    private data class ApiRelease(
        val page: String,
        val tag: String,
        val releaseName: String,
        val assets: List<Asset>
    )

    /** A version claim from one source, ready for comparison and display. */
    private data class Candidate(
        val name: String,
        val code: Int?,
        val versionKey: String,
        val release: Release,
        val hasMetadata: Boolean,
        val assets: List<Asset> = emptyList()
    )

    private data class Hosted(
        val name: String,
        val code: Int,
        val tag: String,
        val versionKey: String,
        val release: Release,
        val sha256: String?,
        val apkSize: Long?,
        val integrityProblem: String?
    )

    private class HostedOutcome(val candidate: Hosted?, val error: String?)

    private val networkFetcher = HttpFetcher { url, accept ->
        // raw.githubusercontent.com caches files for a short time; a changing query avoids a
        // stale fallback answer after a new release metadata file is pushed.
        val target = if (url == RAW_METADATA_URL) "$url?t=${System.currentTimeMillis()}" else url
        fetchUrl(target, accept)
    }

    fun check(installedName: String, installedCode: Int): Result =
        checkWith(networkFetcher, installedName, installedCode)

    /**
     * The complete update check with an injectable HTTP layer, so tests can simulate HTTP 403,
     * 404, 429, rate-limit headers, stale metadata and network failures.
     */
    fun checkWith(http: HttpFetcher, installedName: String, installedCode: Int): Result {
        var apiProblem: String? = null
        var apiStatus: Int? = null
        var apiCandidate: Candidate? = null
        try {
            val res = http.fetch(API, "application/vnd.github+json")
            apiStatus = res.code
            when (res.code) {
                200 -> {
                    val parsed = parseBody(res.body)
                    if (parsed == null) {
                        apiProblem = "The GitHub answer was not readable."
                    } else {
                        val metadataAsset = parsed.assets.firstOrNull {
                            it.name == METADATA_ASSET && it.url.startsWith("https://")
                        }
                        if (metadataAsset == null) {
                            apiCandidate = buildNoMetadataCandidate(parsed)
                        } else {
                            val meta = fetchMetadata(http, metadataAsset.url)
                            if (meta == null) {
                                apiProblem = "The release metadata is unreadable."
                            } else {
                                val built = buildMetadataCandidate(parsed, meta)
                                if (built == null) {
                                    apiProblem = "The release metadata has no version code. Open the release page."
                                } else {
                                    apiCandidate = built
                                }
                            }
                        }
                    }
                }
                404 -> apiProblem = "GitHub answered HTTP 404: the release was not found."
                else -> apiProblem = describeHttpError(res)
            }
        } catch (e: Exception) {
            apiProblem = "The request to GitHub failed: ${e.message ?: e.javaClass.simpleName}."
        }

        val hostedOutcome = tryHostedMetadata(http)
        val hosted = hostedOutcome.candidate

        if (apiCandidate != null) {
            if (hosted != null) {
                val conflict = reconcile(apiCandidate, hosted)
                if (conflict != null) return Result.Failed(installedName, conflict)
                return decideCandidate(merge(apiCandidate, hosted), installedName, installedCode)
            }
            return decideCandidate(apiCandidate, installedName, installedCode)
        }

        if (hosted != null) {
            return decideCandidate(hostedCandidate(hosted), installedName, installedCode)
        }
        if (apiStatus == 404) return Result.NoRelease(installedName)
        val note = hostedOutcome.error?.let { " The hosted version file failed too: $it." } ?: ""
        return Result.Failed(installedName, (apiProblem ?: "The update check failed.") + note)
    }

    /**
     * The pure decision for a release JSON body. A release without metadata is decided from its
     * release tag; with metadata the RELEASE.json asset is fetched from the network.
     */
    fun classify(body: String, installedName: String, installedCode: Int): Result {
        val parsed = parseBody(body)
            ?: return Result.Failed(installedName, "The GitHub answer was not readable.")
        val metadataAsset = parsed.assets.firstOrNull {
            it.name == METADATA_ASSET && it.url.startsWith("https://")
        } ?: return decideCandidate(buildNoMetadataCandidate(parsed), installedName, installedCode)
        val metadata = fetchMetadata(networkFetcher, metadataAsset.url)
            ?: return Result.Failed(installedName, "The release metadata is unreadable. Open the release page.")
        val candidate = buildMetadataCandidate(parsed, metadata)
            ?: return Result.Failed(installedName, "The release metadata has no version code. Open the release page.")
        return decideCandidate(candidate, installedName, installedCode)
    }

    /**
     * The decision step with metadata already supplied. Exposed so tests can cover the integrity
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
        val candidate = buildMetadataCandidate(parsed, metadata)
            ?: return Result.Failed(installedName, "The release metadata has no version code. Open the release page.")
        return decideCandidate(candidate, installedName, installedCode)
    }

    private fun tryHostedMetadata(http: HttpFetcher): HostedOutcome {
        return try {
            val res = http.fetch(RAW_METADATA_URL, null)
            if (res.code != 200) {
                return HostedOutcome(null, "the hosted file answered HTTP ${res.code}")
            }
            val hosted = parseHosted(res.body)
            if (hosted == null) HostedOutcome(null, "the hosted file is not valid version metadata")
            else HostedOutcome(hosted, null)
        } catch (e: Exception) {
            HostedOutcome(null, "the hosted file could not be reached: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Reads the hosted metadata that does not depend on the GitHub REST API. It carries the same
     * version and integrity fields as RELEASE.json plus `tag`, `pageUrl` and `apkUrl`.
     */
    private fun parseHosted(metadata: String): Hosted? {
        val json = try {
            JSONObject(metadata)
        } catch (e: Exception) {
            return null
        }
        val code = parseCode(metadata) ?: return null
        val tag = json.optString("tag").trim()
        val name = parseName(metadata) ?: tag.ifBlank { "version $code" }
        val page = json.optString("pageUrl").trim().ifBlank {
            if (tag.isNotEmpty()) "$REPO_URL/releases/tag/$tag" else ""
        }
        if (!page.startsWith(PAGE_PREFIX)) return null
        val apkName = json.optString("apk").trim().ifBlank { null }
        val declaredUrl = json.optString("apkUrl").trim().takeIf { it.startsWith("https://") }
        val sha = parseSha256(metadata)
        val size = parseSize(metadata)
        val pageTag = page.substringAfter("$REPO_URL/releases/tag/", "")
        val problem = when {
            apkName == null -> "The release metadata names no APK file."
            sha == null -> "The release metadata has no valid SHA-256."
            size == null -> "The release metadata has no valid file size."
            declaredUrl == null -> "The release metadata has no APK download link."
            !declaredUrl.endsWith("/$apkName") -> "The APK link does not match the metadata file name."
            pageTag.isNotEmpty() && !declaredUrl.contains("/releases/download/$pageTag/") ->
                "The APK link does not belong to release $pageTag."
            tag.isNotEmpty() && !declaredUrl.contains("/releases/download/$tag/") ->
                "The APK link does not belong to release $tag."
            else -> null
        }
        val release = Release(
            name = name,
            code = code,
            pageUrl = page,
            apkUrl = if (problem == null) declaredUrl else null,
            apkName = apkName,
            apkSha256 = sha,
            apkSize = size,
            integrityProblem = problem
        )
        return Hosted(name, code, tag, tag.ifBlank { name }, release, sha, size, problem)
    }

    private fun parseBody(body: String): ApiRelease? {
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            return null
        }
        val page = json.optString("html_url").trim()
        if (!page.startsWith(PAGE_PREFIX)) return null
        val assets = mutableListOf<Asset>()
        val array = json.optJSONArray("assets")
        if (array != null) {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                val url = obj.optString("browser_download_url").trim()
                if (name.isEmpty() || !url.startsWith("https://")) continue
                val size = obj.optLong("size", -1L).takeIf { it > 0 }
                val digest = obj.optString("digest").trim().lowercase()
                val sha = if (digest.startsWith("sha256:")) {
                    val value = digest.removePrefix("sha256:")
                    value.takeIf { candidate -> candidate.length == 64 && candidate.all { it in "0123456789abcdef" } }
                } else {
                    null
                }
                assets.add(Asset(name, url, size, sha))
            }
        }
        val tag = json.optString("tag_name").trim()
        val name = json.optString("name").trim()
        return ApiRelease(page, tag, name, assets)
    }

    private fun preferredApk(assets: List<Asset>): Asset? =
        assets.firstOrNull { it.name == DEFAULT_APK_NAME }
            ?: assets.firstOrNull { it.name.equals(DEFAULT_APK_NAME, ignoreCase = true) }
            ?: assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) && it.url.startsWith("https://") }

    private fun apkAssetsOf(parsed: ApiRelease): List<Asset> = parsed.assets.filter {
        it.name.endsWith(".apk", ignoreCase = true) && it.url.startsWith("https://")
    }

    private fun buildNoMetadataCandidate(parsed: ApiRelease): Candidate {
        val asset = preferredApk(apkAssetsOf(parsed))
        val sha = asset?.sha256
        val size = asset?.size
        val problem = when {
            asset == null -> "The release has no APK asset."
            sha == null || size == null -> "The release has no valid APK size and SHA-256."
            else -> null
        }
        val label = parsed.tag.ifBlank { parsed.releaseName }.ifBlank { "GitHub release" }
        val release = Release(
            name = label,
            code = 0,
            pageUrl = parsed.page,
            apkUrl = if (problem == null) asset?.url else null,
            apkName = asset?.name,
            apkSha256 = sha,
            apkSize = size,
            integrityProblem = problem
        )
        return Candidate(
            name = label,
            code = null,
            versionKey = label,
            release = release,
            hasMetadata = false,
            assets = parsed.assets
        )
    }

    private fun buildMetadataCandidate(parsed: ApiRelease, metadata: String): Candidate? {
        val code = parseCode(metadata) ?: return null
        val apkAssets = apkAssetsOf(parsed)
        val declaredName = try {
            JSONObject(metadata).optString("apk").trim().ifBlank { null }
        } catch (e: Exception) {
            null
        }
        val metaName = parseName(metadata)
        val sha = parseSha256(metadata)
        val size = parseSize(metadata)
        val asset = if (declaredName != null) {
            apkAssets.firstOrNull { it.name == declaredName }
        } else {
            preferredApk(apkAssets)
        }
        val problem = when {
            declaredName == null -> "The release metadata names no APK file."
            sha == null -> "The release metadata has no valid SHA-256."
            size == null -> "The release metadata has no valid file size."
            asset == null -> "The release has no APK asset that matches the metadata."
            asset.sha256 != null && asset.sha256 != sha -> "The release asset SHA-256 does not match the metadata."
            asset.size != null && asset.size != size -> "The release asset size does not match the metadata."
            else -> null
        }
        val name = metaName ?: parsed.tag.ifBlank { parsed.releaseName }.ifBlank { "version $code" }
        val release = Release(
            name = name,
            code = code,
            pageUrl = parsed.page,
            apkUrl = if (problem == null) asset?.url else null,
            apkName = declaredName ?: asset?.name,
            apkSha256 = sha,
            apkSize = size,
            integrityProblem = problem
        )
        return Candidate(
            name = name,
            code = code,
            versionKey = metaName ?: parsed.tag.ifBlank { name },
            release = release,
            hasMetadata = true,
            assets = parsed.assets
        )
    }

    /** True when the release tag names the installed version, ignoring a leading "v". */
    private fun sameVersion(tag: String, installedName: String): Boolean {
        val cmp = compareVersionNames(tag, installedName)
        if (cmp != null) return cmp == 0
        fun norm(value: String): String = value.trim().trimStart('v', 'V')
        val a = norm(tag)
        val b = norm(installedName)
        return a.isNotEmpty() && a == b
    }

    private fun versionParts(value: String): List<Int>? {
        val match = Regex("(?i)(?:^|[^0-9.])v?(\\d+(?:\\.\\d+)*)").find(value.trim()) ?: return null
        val parts = match.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }
        return parts.ifEmpty { null }
    }

    /** Numeric version comparison, or null when either value has no version number. */
    fun compareVersionNames(a: String, b: String): Int? {
        val pa = versionParts(a) ?: return null
        val pb = versionParts(b) ?: return null
        val count = maxOf(pa.size, pb.size)
        for (i in 0 until count) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return if (x < y) -1 else 1
        }
        return 0
    }

    private fun versionsAgree(a: String, b: String): Boolean {
        val cmp = compareVersionNames(a, b)
        if (cmp != null) return cmp == 0
        fun norm(value: String): String = value.trim().trimStart('v', 'V').lowercase()
        val na = norm(a)
        return na.isNotEmpty() && na == norm(b)
    }

    /** Returns a user-facing conflict text when the API and fallback metadata disagree. */
    private fun reconcile(api: Candidate, hosted: Hosted): String? {
        val codeConflict = api.code != null && api.code != hosted.code
        if (codeConflict || !versionsAgree(api.versionKey, hosted.versionKey)) {
            val apiCode = api.code?.let { "versionCode $it" } ?: "no versionCode"
            return "The release sources disagree: GitHub reports ${api.name} ($apiCode) but " +
                "release/latest.json reports ${hosted.name} (versionCode ${hosted.code})."
        }
        if (api.hasMetadata) {
            val apiSha = api.release.apkSha256
            val apiSize = api.release.apkSize
            if (apiSha != null && hosted.sha256 != null && apiSha != hosted.sha256) {
                return "The release sources disagree: GitHub metadata and release/latest.json give " +
                    "different SHA-256 values for the APK."
            }
            if (apiSize != null && hosted.apkSize != null && apiSize != hosted.apkSize) {
                return "The release sources disagree: GitHub metadata and release/latest.json give " +
                    "different file sizes for the APK."
            }
        }
        return null
    }

    /**
     * Uses the hosted metadata (it carries `tag`, `pageUrl` and `apkUrl`) after it agreed with the
     * GitHub release, then checks its APK link, size and hash against the GitHub release asset.
     */
    private fun merge(api: Candidate, hosted: Hosted): Candidate {
        val base = hosted.release
        var problem = hosted.integrityProblem
        if (problem == null && base.apkUrl != null) {
            val asset = api.assets.firstOrNull {
                it.name == base.apkName && it.url.startsWith("https://")
            }
            when {
                asset == null ->
                    problem = "The GitHub release has no APK asset that matches the metadata."
                asset.url != base.apkUrl ->
                    problem = "The APK link does not match the GitHub release asset."
                base.apkSha256 != null && asset.sha256 != null && base.apkSha256 != asset.sha256 ->
                    problem = "The release metadata SHA-256 does not match the GitHub release asset."
                base.apkSize != null && asset.size != null && base.apkSize != asset.size ->
                    problem = "The release metadata size does not match the GitHub release asset."
            }
        }
        val release = base.copy(
            integrityProblem = problem,
            apkUrl = if (problem == null) base.apkUrl else null
        )
        return Candidate(hosted.name, hosted.code, hosted.versionKey, release, true, api.assets)
    }

    private fun hostedCandidate(hosted: Hosted): Candidate = Candidate(
        name = hosted.name,
        code = hosted.code,
        versionKey = hosted.versionKey,
        release = hosted.release,
        hasMetadata = true
    )

    private fun decideCandidate(candidate: Candidate, installedName: String, installedCode: Int): Result {
        val available = if (candidate.code != null) {
            candidate.code > installedCode
        } else {
            val cmp = compareVersionNames(candidate.versionKey, installedName)
            if (cmp != null) cmp > 0 else !sameVersion(candidate.versionKey, installedName)
        }
        return if (available) {
            Result.Available(installedName, candidate.release)
        } else {
            Result.UpToDate(installedName, candidate.release)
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
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("Pragma", "no-cache")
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
