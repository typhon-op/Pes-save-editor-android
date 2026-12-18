package com.typhon.peseditor.ui

import com.typhon.peseditor.core.Hashing
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the newest GitHub Release of this project and compares numeric version codes.
 *
 * The release must carry a `RELEASE.json` asset with an integer `versionCode`. The version name
 * is shown but never used to decide whether an update exists. A missing or damaged metadata file
 * is reported as unverified; it never becomes "update available".
 *
 * The APK is only offered as a direct download when the metadata carries a usable SHA-256 and
 * size for that exact asset. Downloaded bytes are checked against those values by
 * [verifyArtifact] before they can count as an update.
 */
object UpdateChecker {

    const val REPO_URL = "https://github.com/typhon-op/Pes-save-editor-android"
    private const val API = "https://api.github.com/repos/typhon-op/Pes-save-editor-android/releases/latest"
    private const val PAGE_PREFIX = "$REPO_URL/releases/"
    private const val METADATA_ASSET = "RELEASE.json"
    private const val MAX_METADATA_BYTES = 64 * 1024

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

    private class Body(val page: String, val releaseName: String, val apkUrl: String?, val metadataUrl: String?)

    fun check(installedName: String, installedCode: Int): Result = try {
        val conn = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "TYPHON-PES2018-Editor")
        }
        try {
            when (val code = conn.responseCode) {
                404 -> Result.NoRelease(installedName)
                200 -> classify(conn.inputStream.bufferedReader().use { it.readText() }, installedName, installedCode)
                else -> Result.Failed(installedName, "GitHub answered HTTP $code.")
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        Result.Failed(installedName, e.message ?: "No connection to GitHub.")
    }

    /** Pure enough to test: the body is one release, [installedCode] is BuildConfig.VERSION_CODE. */
    fun classify(body: String, installedName: String, installedCode: Int): Result {
        val parsed = parseBody(body)
            ?: return Result.Failed(installedName, "The GitHub answer was not readable.")
        val metadataUrl = parsed.metadataUrl
        if (metadataUrl == null) {
            // A release without RELEASE.json still counts as an update, but only the release
            // page is offered: there is nothing trusted to verify a direct APK download against.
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
        val meta = fetchMetadata(metadataUrl)
            ?: return Result.Failed(installedName, "The release metadata is unreadable. Open the release page.")
        return decide(parsed, meta, installedName, installedCode)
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

    private fun fetchMetadata(url: String): String? = try {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "TYPHON-PES2018-Editor")
        }
        try {
            if (conn.responseCode != 200) {
                null
            } else {
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                conn.inputStream.use { stream ->
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        if (out.size() > MAX_METADATA_BYTES) break
                    }
                }
                if (out.size() > MAX_METADATA_BYTES) null else out.toString("UTF-8")
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        null
    }
}
