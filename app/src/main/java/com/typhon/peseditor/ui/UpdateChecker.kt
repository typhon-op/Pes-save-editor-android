package com.typhon.peseditor.ui

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the newest GitHub Release of this project and compares it with the installed version.
 * Nothing is reported as an update unless GitHub returned a real release with a tag and a page
 * on this repository.
 */
object UpdateChecker {

    const val REPO_URL = "https://github.com/typhon-op/Save-editor"
    private const val API = "https://api.github.com/repos/typhon-op/Save-editor/releases/latest"
    private const val PAGE_PREFIX = "$REPO_URL/releases/"

    data class Release(val version: String, val pageUrl: String, val apkUrl: String?)

    sealed interface Result {
        val installed: String

        data class Available(override val installed: String, val release: Release) : Result
        data class UpToDate(override val installed: String, val release: Release) : Result
        data class NoRelease(override val installed: String) : Result
        data class Failed(override val installed: String, val reason: String) : Result
    }

    fun check(installed: String): Result = try {
        val conn = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "TYPHON-PES2018-Editor")
        }
        try {
            when (val code = conn.responseCode) {
                404 -> Result.NoRelease(installed)
                200 -> parse(conn.inputStream.bufferedReader().use { it.readText() }, installed)
                else -> Result.Failed(installed, "GitHub answered HTTP $code.")
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        Result.Failed(installed, e.message ?: "No connection to GitHub.")
    }

    private fun parse(body: String, installed: String): Result {
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            return Result.Failed(installed, "The GitHub answer was not readable.")
        }
        val tag = json.optString("tag_name").trim()
        val page = json.optString("html_url").trim()
        if (tag.isEmpty()) return Result.Failed(installed, "The GitHub answer has no release tag.")
        if (!page.startsWith(PAGE_PREFIX)) {
            return Result.Failed(installed, "The GitHub answer points at an unknown page.")
        }
        val version = normalise(tag)
        if (version.isEmpty()) return Result.Failed(installed, "The release tag has no version number.")
        var apk: String? = null
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                    apk = url
                    break
                }
            }
        }
        val release = Release(version, page, apk)
        return if (isNewer(version, installed)) {
            Result.Available(installed, release)
        } else {
            Result.UpToDate(installed, release)
        }
    }

    /** "v1.6.1-unsigned" -> "1.6.1". */
    fun normalise(tag: String): String {
        val trimmed = tag.trim().removePrefix("v").removePrefix("V")
        val match = Regex("^\\d+(\\.\\d+)*").find(trimmed) ?: return ""
        return match.value
    }

    fun isNewer(latest: String, installed: String): Boolean = compare(latest, installed) > 0

    /** Compares dotted version numbers; missing parts count as zero. */
    fun compare(a: String, b: String): Int {
        val left = a.split('.').map { it.toIntOrNull() ?: 0 }
        val right = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(left.size, right.size)) {
            val l = left.getOrElse(i) { 0 }
            val r = right.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }
        return 0
    }
}
