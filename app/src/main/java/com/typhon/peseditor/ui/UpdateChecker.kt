package com.typhon.peseditor.ui

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the newest GitHub Release of this project and compares numeric version codes.
 *
 * The release must carry a `RELEASE.json` asset with an integer `versionCode`. The version name
 * is shown but never used to decide whether an update exists. A missing or damaged metadata file
 * is reported as unverified; it never becomes "update available".
 */
object UpdateChecker {

    const val REPO_URL = "https://github.com/typhon-op/Save-editor"
    private const val API = "https://api.github.com/repos/typhon-op/Save-editor/releases/latest"
    private const val PAGE_PREFIX = "$REPO_URL/releases/"
    private const val METADATA_ASSET = "RELEASE.json"
    private const val MAX_METADATA_BYTES = 64 * 1024

    data class Release(
        val name: String,
        val code: Int,
        val pageUrl: String,
        val apkUrl: String?
    )

    sealed interface Result {
        val installed: String

        data class Available(override val installed: String, val release: Release) : Result
        data class UpToDate(override val installed: String, val release: Release) : Result
        data class NoRelease(override val installed: String) : Result
        data class Failed(override val installed: String, val reason: String) : Result
    }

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
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            return Result.Failed(installedName, "The GitHub answer was not readable.")
        }
        val page = json.optString("html_url").trim()
        if (!page.startsWith(PAGE_PREFIX)) {
            return Result.Failed(installedName, "The GitHub answer points at an unknown page.")
        }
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
        if (metadataUrl == null || !metadataUrl.startsWith("https://")) {
            return Result.Failed(installedName, "The release has no RELEASE.json metadata. Open the release page.")
        }
        val meta = fetchMetadata(metadataUrl)
            ?: return Result.Failed(installedName, "The release metadata is unreadable. Open the release page.")
        val code = parseCode(meta)
            ?: return Result.Failed(installedName, "The release metadata has no version code. Open the release page.")
        val release = Release(parseName(meta) ?: "version $code", code, page, apk)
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
