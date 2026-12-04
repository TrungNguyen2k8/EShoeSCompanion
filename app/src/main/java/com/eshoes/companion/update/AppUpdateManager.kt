package com.eshoes.companion.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.eshoes.companion.model.AppReleaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String, val latestTag: String?) : UpdateCheckResult
    data object NoReleasePublished : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/**
 * Checks GitHub Releases API for newer versions of E-ShoeS Companion, downloads the release APK
 * into app cache storage over HTTPS, and builds Android PackageInstaller intents via FileProvider.
 */
class AppUpdateManager(
    private val context: Context
) {
    private val appContext = context.applicationContext

    suspend fun checkForUpdate(
        currentVersion: String,
        owner: String,
        repo: String
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val apiUrl = AppUpdateProtocol.buildLatestReleaseApiUrl(owner, repo)
        var connection: HttpURLConnection? = null
        try {
            connection = openHttpsConnection(
                urlString = apiUrl,
                userAgent = "EShoeSCompanion/$currentVersion",
                accept = "application/vnd.github+json",
                extraHeaders = mapOf("X-GitHub-Api-Version" to "2022-11-28")
            )

            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val release = AppUpdateProtocol.parseLatestReleaseJson(body)
                        ?: return@withContext UpdateCheckResult.NoReleasePublished

                    if (AppUpdateProtocol.isNewerVersion(release.versionName, currentVersion)) {
                        UpdateCheckResult.UpdateAvailable(release)
                    } else {
                        UpdateCheckResult.UpToDate(
                            currentVersion = currentVersion,
                            latestTag = release.tagName
                        )
                    }
                }

                HttpURLConnection.HTTP_NOT_FOUND -> UpdateCheckResult.NoReleasePublished

                HttpURLConnection.HTTP_FORBIDDEN -> UpdateCheckResult.Error(
                    "Update check temporarily rate-limited. Please try again later."
                )

                else -> UpdateCheckResult.Error(
                    "Unable to check updates (HTTP $code)"
                )
            }
        } catch (e: IOException) {
            UpdateCheckResult.Error("No internet connection — unable to check updates")
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Unable to check updates")
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun downloadApk(
        release: AppReleaseInfo,
        currentVersion: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val updatesDir = File(appContext.cacheDir, UPDATES_DIR_NAME)
        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return@withContext Result.failure(IOException("Unable to create update cache folder"))
        }

        // Clean stale APKs or partial downloads before downloading a new release
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                file.delete()
            }
        }

        val safeVersion = AppUpdateProtocol.sanitizeFilenameVersion(release.versionName)
        val partFile = File(updatesDir, "EShoeSCompanion-$safeVersion.apk.part")
        val finalFile = File(updatesDir, "EShoeSCompanion-$safeVersion.apk")

        var connection: HttpURLConnection? = null
        try {
            connection = openHttpsConnection(
                urlString = release.apkDownloadUrl,
                userAgent = "EShoeSCompanion/$currentVersion",
                accept = "application/vnd.android.package-archive, application/octet-stream"
            )

            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext Result.failure(
                    IOException("Download failed (HTTP $responseCode)")
                )
            }

            val contentLength = connection.contentLengthLong
            val expectedTotal = when {
                contentLength > 0L -> contentLength
                release.apkSizeBytes > 0L -> release.apkSizeBytes
                else -> -1L
            }

            var downloaded = 0L
            var lastReportedPercent = -1
            var lastReportMs = 0L

            connection.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break

                        output.write(buffer, 0, read)
                        downloaded += read

                        val percent = if (expectedTotal > 0L) {
                            ((downloaded * 100L) / expectedTotal).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                        val now = System.currentTimeMillis()
                        if (percent != lastReportedPercent || now - lastReportMs >= PROGRESS_EMIT_INTERVAL_MS) {
                            lastReportedPercent = percent
                            lastReportMs = now
                            onProgress(downloaded, expectedTotal.coerceAtLeast(downloaded), percent)
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L) {
                partFile.delete()
                return@withContext Result.failure(IOException("Downloaded update file is empty"))
            }
            if (contentLength > 0L && downloaded != contentLength) {
                partFile.delete()
                return@withContext Result.failure(IOException("Download was interrupted before completion"))
            }

            if (finalFile.exists()) {
                finalFile.delete()
            }
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            onProgress(downloaded, downloaded, 100)
            Result.success(finalFile)
        } catch (e: Exception) {
            partFile.delete()
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    fun canRequestPackageInstalls(): Boolean =
        appContext.packageManager.canRequestPackageInstalls()

    fun buildUnknownSourcesSettingsIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildInstallApkIntent(apkFile: File): Intent {
        val apkUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun openHttpsConnection(
        urlString: String,
        userAgent: String,
        accept: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): HttpURLConnection {
        var currentUrl = urlString
        repeat(MAX_REDIRECTS) {
            if (!currentUrl.startsWith("https://", ignoreCase = true)) {
                throw IOException("Refusing non-HTTPS update URL")
            }

            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", accept)
                extraHeaders.forEach { (key, value) ->
                    setRequestProperty(key, value)
                }
            }

            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308
            ) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect response missing Location header")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects while contacting update server")
    }

    companion object {
        private const val UPDATES_DIR_NAME = "updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val DOWNLOAD_BUFFER_BYTES = 16 * 1024
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val PROGRESS_EMIT_INTERVAL_MS = 120L
        private const val MAX_REDIRECTS = 6
    }
}
