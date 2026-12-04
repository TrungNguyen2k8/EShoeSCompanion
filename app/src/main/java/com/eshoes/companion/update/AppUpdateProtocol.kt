package com.eshoes.companion.update

import com.eshoes.companion.model.AppReleaseInfo
import org.json.JSONObject

/**
 * Pure protocol & version-comparison helpers for GitHub Releases API self-update.
 */
object AppUpdateProtocol {

    private val NON_ALNUM_REGEX = Regex("[^A-Za-z0-9._-]")

    fun buildLatestReleaseApiUrl(owner: String, repo: String): String =
        "https://api.github.com/repos/${owner.trim()}/${repo.trim()}/releases/latest"

    fun normalizeVersion(rawVersion: String): String =
        rawVersion.trim().removePrefix("v").removePrefix("V").trim()

    /**
     * Semantic version comparison supporting arbitrary numeric segments (e.g. 1.0.10 > 1.0.2)
     * and optional pre-release suffixes (e.g. 1.0.1 > 1.0.1-beta, 1.0.2-beta > 1.0.1).
     */
    fun isNewerVersion(latestVersion: String, currentVersion: String): Boolean {
        val latest = parseVersion(latestVersion) ?: return false
        val current = parseVersion(currentVersion) ?: return false

        val maxParts = maxOf(latest.numericParts.size, current.numericParts.size)
        for (i in 0 until maxParts) {
            val l = latest.numericParts.getOrElse(i) { 0 }
            val c = current.numericParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }

        // Same numeric core: stable release > pre-release; otherwise compare pre-release lexically
        return when {
            latest.preRelease == null && current.preRelease != null -> true
            latest.preRelease != null && current.preRelease == null -> false
            latest.preRelease != null && current.preRelease != null ->
                latest.preRelease.compareTo(current.preRelease, ignoreCase = true) > 0
            else -> false
        }
    }

    /**
     * Parses a GitHub `/releases/latest` JSON payload and selects the best HTTPS `.apk` asset.
     * Returns null if the release is a draft/prerelease, malformed, or has no HTTPS `.apk` asset.
     */
    fun parseLatestReleaseJson(jsonText: String): AppReleaseInfo? {
        if (jsonText.isBlank()) return null

        val root = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            return null
        }

        if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) {
            return null
        }

        val tagName = root.optString("tag_name", "").trim()
        if (tagName.isEmpty()) return null
        val versionName = normalizeVersion(tagName)
        if (parseVersion(versionName) == null) return null

        val assets = root.optJSONArray("assets") ?: return null
        var bestAsset: ApkAsset? = null
        var bestScore = Int.MIN_VALUE

        for (i in 0 until assets.length()) {
            val assetObj = assets.optJSONObject(i) ?: continue
            val name = assetObj.optString("name", "").trim()
            val url = assetObj.optString("browser_download_url", "").trim()
            val size = assetObj.optLong("size", 0L).coerceAtLeast(0L)

            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (!url.startsWith("https://", ignoreCase = true)) continue

            var score = 0
            if (name.contains("release", ignoreCase = true)) score += 10
            if (name.contains("universal", ignoreCase = true)) score += 5
            if (name.contains("eshoes", ignoreCase = true)) score += 3
            if (name.contains("debug", ignoreCase = true)) score -= 2

            if (score > bestScore) {
                bestScore = score
                bestAsset = ApkAsset(name = name, url = url, sizeBytes = size)
            }
        }

        val selectedApk = bestAsset ?: return null
        val releaseName = root.optString("name", "").trim().ifEmpty { "Version $versionName" }
        val releaseNotes = root.optString("body", "").trim()
        val htmlUrl = root.optString("html_url", "").trim()
        val publishedAt = root.optString("published_at", "").trim()

        return AppReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            releaseName = releaseName,
            releaseNotes = releaseNotes,
            apkAssetName = selectedApk.name,
            apkDownloadUrl = selectedApk.url,
            apkSizeBytes = selectedApk.sizeBytes,
            htmlUrl = htmlUrl,
            publishedAt = publishedAt
        )
    }

    fun sanitizeFilenameVersion(version: String): String =
        normalizeVersion(version).replace(NON_ALNUM_REGEX, "_").ifBlank { "latest" }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return if (mb >= 1.0) {
            String.format(java.util.Locale.US, "%.1f MB", mb)
        } else {
            String.format(java.util.Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
        }
    }

    private data class ParsedVersion(
        val numericParts: List<Int>,
        val preRelease: String?
    )

    private data class ApkAsset(
        val name: String,
        val url: String,
        val sizeBytes: Long
    )

    private fun parseVersion(raw: String): ParsedVersion? {
        val cleaned = normalizeVersion(raw).substringBefore('+')
        if (cleaned.isEmpty()) return null

        val dashIndex = cleaned.indexOf('-')
        val core = if (dashIndex >= 0) cleaned.substring(0, dashIndex) else cleaned
        val preRelease = if (dashIndex >= 0) {
            cleaned.substring(dashIndex + 1).trim().ifEmpty { null }
        } else {
            null
        }

        val parts = core.split('.')
        if (parts.isEmpty()) return null

        val numericParts = parts.map { part ->
            part.toIntOrNull() ?: return null
        }
        return ParsedVersion(numericParts = numericParts, preRelease = preRelease)
    }
}
