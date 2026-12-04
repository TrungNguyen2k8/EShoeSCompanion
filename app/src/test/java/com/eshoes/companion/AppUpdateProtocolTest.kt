package com.eshoes.companion

import com.eshoes.companion.update.AppUpdateProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateProtocolTest {

    @Test
    fun buildLatestReleaseApiUrl_matchesGitHubReleasesEndpoint() {
        assertEquals(
            "https://api.github.com/repos/TrungNguyen2k8/EShoeSCompanion/releases/latest",
            AppUpdateProtocol.buildLatestReleaseApiUrl("TrungNguyen2k8", "EShoeSCompanion")
        )
    }

    @Test
    fun isNewerVersion_handlesSemverPrefixMultiDigitAndPrerelease() {
        assertTrue(AppUpdateProtocol.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(AppUpdateProtocol.isNewerVersion("1.0.10", "1.0.2"))
        assertTrue(AppUpdateProtocol.isNewerVersion("v2.0", "1.9.9"))
        assertTrue(AppUpdateProtocol.isNewerVersion("1.0.1", "1.0.1-beta"))
        assertTrue(AppUpdateProtocol.isNewerVersion("1.0.2-beta", "1.0.1"))

        assertFalse(AppUpdateProtocol.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(AppUpdateProtocol.isNewerVersion("1.0.0", "1.0.1"))
        assertFalse(AppUpdateProtocol.isNewerVersion("1.0.1-beta", "1.0.1"))
        assertFalse(AppUpdateProtocol.isNewerVersion("invalid-tag", "1.0.0"))
    }

    @Test
    fun parseLatestReleaseJson_prefersReleaseApkOverDebugAndNonApkAssets() {
        val payload = """
            {
              "tag_name": "v1.1.0",
              "name": "E-ShoeS Companion v1.1.0",
              "draft": false,
              "prerelease": false,
              "body": "- Improved BLE reconnect stability\n- Faster GPS lock",
              "html_url": "https://github.com/TrungNguyen2k8/EShoeSCompanion/releases/tag/v1.1.0",
              "published_at": "2026-12-04T10:00:00Z",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://github.com/TrungNguyen2k8/EShoeSCompanion/releases/download/v1.1.0/checksums.txt"
                },
                {
                  "name": "app-debug.apk",
                  "size": 17000000,
                  "browser_download_url": "https://github.com/TrungNguyen2k8/EShoeSCompanion/releases/download/v1.1.0/app-debug.apk"
                },
                {
                  "name": "EShoeSCompanion-v1.1.0-release.apk",
                  "size": 16500000,
                  "browser_download_url": "https://github.com/TrungNguyen2k8/EShoeSCompanion/releases/download/v1.1.0/EShoeSCompanion-v1.1.0-release.apk"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateProtocol.parseLatestReleaseJson(payload)
        assertNotNull(release)
        release!!
        assertEquals("v1.1.0", release.tagName)
        assertEquals("1.1.0", release.versionName)
        assertEquals("EShoeSCompanion-v1.1.0-release.apk", release.apkAssetName)
        assertEquals(16_500_000L, release.apkSizeBytes)
        assertTrue(release.releaseNotes.contains("BLE reconnect"))
    }

    @Test
    fun parseLatestReleaseJson_rejectsDraftPrereleaseInsecureUrlOrMissingApk() {
        val draftJson = """
            {
              "tag_name": "v1.2.0",
              "draft": true,
              "prerelease": false,
              "assets": [
                { "name": "app.apk", "size": 1000, "browser_download_url": "https://example.com/app.apk" }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateProtocol.parseLatestReleaseJson(draftJson))

        val insecureUrlJson = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                { "name": "app.apk", "size": 1000, "browser_download_url": "http://example.com/app.apk" }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateProtocol.parseLatestReleaseJson(insecureUrlJson))

        val noApkJson = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                { "name": "notes.zip", "size": 1000, "browser_download_url": "https://example.com/notes.zip" }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateProtocol.parseLatestReleaseJson(noApkJson))

        assertNull(AppUpdateProtocol.parseLatestReleaseJson("{not-json"))
    }

    @Test
    fun formatBytesAndSanitizeVersion_produceCleanStrings() {
        assertEquals("16.9 MB", AppUpdateProtocol.formatBytes(17_735_217L))
        assertEquals("512 KB", AppUpdateProtocol.formatBytes(512 * 1024L))
        assertEquals("1.2.3-rc1", AppUpdateProtocol.sanitizeFilenameVersion("v1.2.3-rc1"))
        assertEquals("1.2.3_beta", AppUpdateProtocol.sanitizeFilenameVersion("v1.2.3/beta"))
    }
}
