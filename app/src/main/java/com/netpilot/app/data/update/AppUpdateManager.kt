package com.netpilot.app.data.update

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.netpilot.app.BuildConfig
import com.netpilot.app.domain.engine.AppVersionPolicy
import com.netpilot.app.domain.engine.Sha256
import com.netpilot.app.domain.engine.UpdateManifestParser
import com.netpilot.app.domain.model.UpdateInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

sealed class UpdateCheckResult {
    data object UpToDate : UpdateCheckResult()
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    data class Failed(val reason: UpdateCheckFailure) : UpdateCheckResult()
}

enum class UpdateCheckFailure { NETWORK, INVALID_MANIFEST }

sealed class UpdateDownloadResult {
    data class Success(val file: File) : UpdateDownloadResult()
    data class Failed(val reason: UpdateDownloadFailure) : UpdateDownloadResult()
}

enum class UpdateDownloadFailure { NETWORK, INVALID_URL, CHECKSUM_MISMATCH, MISSING_CHECKSUM, IO }

enum class InstallOutcome { INSTALLER_OPENED, PERMISSION_SETTINGS_OPENED, FAILED }

/**
 * In-app OTA updater (docs/08-roadmap-testing.md — M6).
 * Uses only HttpURLConnection from the JDK/Android SDK; no third-party HTTP libs.
 * Network access happens for one silent version.json check on app open and when the
 * user explicitly taps check/download, and only HTTPS read-only GET requests to
 * trusted GitHub Releases hosts are allowed.
 */
class AppUpdateManager(
    context: Context,
    private val manifestUrl: String = BuildConfig.UPDATE_MANIFEST_URL,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext

    fun updateDirectory(): File = File(appContext.cacheDir, UPDATES_DIR_NAME)

    fun updateApkFile(): File = File(updateDirectory(), APK_FILE_NAME)

    fun hasDownloadedUpdate(): Boolean {
        val file = updateApkFile()
        return file.isFile && file.length() > 0L
    }

    fun canRequestPackageInstalls(): Boolean =
        appContext.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(): Boolean {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    suspend fun checkForUpdate(currentVersionCode: Int): UpdateCheckResult = withContext(ioDispatcher) {
        try {
            val json = fetchManifestText()
            val info = UpdateManifestParser.parse(json).getOrElse {
                return@withContext UpdateCheckResult.Failed(UpdateCheckFailure.INVALID_MANIFEST)
            }
            if (AppVersionPolicy.isUpdateAvailable(currentVersionCode, info)) {
                UpdateCheckResult.Available(info)
            } else {
                UpdateCheckResult.UpToDate
            }
        } catch (_: IOException) {
            UpdateCheckResult.Failed(UpdateCheckFailure.NETWORK)
        } catch (_: SecurityException) {
            UpdateCheckResult.Failed(UpdateCheckFailure.INVALID_MANIFEST)
        } catch (_: IllegalArgumentException) {
            UpdateCheckResult.Failed(UpdateCheckFailure.INVALID_MANIFEST)
        }
    }

    /**
     * Deletes any previous update files, downloads the APK into
     * cacheDir/updates/netpilot-update.apk via a .part file, reports progress
     * in 0f..1f and verifies SHA-256 when the manifest provides it.
     */
    private val downloadMutex = Mutex()

    suspend fun downloadUpdate(
        info: UpdateInfo,
        onProgress: (Float) -> Unit,
    ): UpdateDownloadResult = downloadMutex.withLock {
        withContext(ioDispatcher) {
        if (!AppVersionPolicy.isTrustedApkUrl(info.apkUrl)) {
            return@withContext UpdateDownloadResult.Failed(UpdateDownloadFailure.INVALID_URL)
        }
        val expectedSha = info.sha256
        if (expectedSha.isNullOrBlank()) {
            return@withContext UpdateDownloadResult.Failed(UpdateDownloadFailure.MISSING_CHECKSUM)
        }
        val dir = updateDirectory()
        if (dir.exists()) {
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
        if (!dir.exists() && !dir.mkdirs()) {
            return@withContext UpdateDownloadResult.Failed(UpdateDownloadFailure.IO)
        }
        val partFile = File(dir, "$APK_FILE_NAME.part")
        val targetFile = updateApkFile()
        var connection: HttpURLConnection? = null
        var succeeded = false
        try {
            connection = openGetConnection(info.apkUrl, ACCEPT_BINARY)
            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("Unexpected HTTP status $responseCode")
            }
            val totalBytes = connection.contentLengthLong
            var downloadedBytes = 0L
            onProgress(0f)
            connection.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        // Leaving the screen clears the ViewModel and cancels this
                        // coroutine: stop the download instead of draining it in the
                        // background (the .part file is removed in the finally block).
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        val progress = if (totalBytes > 0L) {
                            (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat()
                        } else {
                            UNKNOWN_LENGTH_PROGRESS
                        }
                        onProgress(progress.coerceIn(0f, 1f))
                    }
                    output.flush()
                }
            }
            val actualSha = Sha256.sha256Hex(partFile, SHA256_BUFFER_SIZE)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                return@withContext UpdateDownloadResult.Failed(UpdateDownloadFailure.CHECKSUM_MISMATCH)
            }
            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                try {
                    partFile.copyTo(targetFile, overwrite = true)
                } catch (io: IOException) {
                    targetFile.delete()
                    throw io
                }
            }
            succeeded = true
            onProgress(1f)
            UpdateDownloadResult.Success(targetFile)
        } catch (e: IOException) {
            val reason = if (isNetworkFailure(e)) {
                UpdateDownloadFailure.NETWORK
            } else {
                UpdateDownloadFailure.IO
            }
            UpdateDownloadResult.Failed(reason)
        } catch (_: SecurityException) {
            UpdateDownloadResult.Failed(UpdateDownloadFailure.INVALID_URL)
        } catch (_: IllegalArgumentException) {
            UpdateDownloadResult.Failed(UpdateDownloadFailure.INVALID_URL)
        } finally {
            connection?.disconnect()
            if (partFile.exists()) {
                partFile.delete()
            }
            if (!succeeded && targetFile.exists()) {
                targetFile.delete()
            }
        }
        }
    }

    /**
     * Opens the system installer for the downloaded APK through FileProvider.
     * If the user has not allowed installs from this source yet, opens the
     * corresponding system settings screen instead.
     */
    fun installDownloadedUpdate(expectedSha256: String? = null): InstallOutcome {
        val file = updateApkFile()
        if (!file.isFile || file.length() <= 0L) return InstallOutcome.FAILED
        if (expectedSha256.isNullOrBlank()) return InstallOutcome.FAILED
        val actualSha = try {
            Sha256.sha256Hex(file, SHA256_BUFFER_SIZE)
        } catch (_: IOException) {
            ""
        }
        if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
            file.delete()
            return InstallOutcome.FAILED
        }
        if (!canRequestPackageInstalls()) {
            return if (openInstallPermissionSettings()) {
                InstallOutcome.PERMISSION_SETTINGS_OPENED
            } else {
                InstallOutcome.FAILED
            }
        }
        return try {
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME_TYPE)
                clipData = ClipData.newRawUri("apk", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            InstallOutcome.INSTALLER_OPENED
        } catch (_: ActivityNotFoundException) {
            InstallOutcome.FAILED
        } catch (_: SecurityException) {
            InstallOutcome.FAILED
        } catch (_: IllegalArgumentException) {
            InstallOutcome.FAILED
        }
    }

    private fun fetchManifestText(): String {
        val connection = openGetConnection(manifestUrl.trim(), ACCEPT_JSON)
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("Unexpected HTTP status $code")
            }
            connection.inputStream.use { input ->
                val bytes = readLimited(input, MAX_MANIFEST_BYTES)
                return String(bytes, Charsets.UTF_8)
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Opens a GET connection, validating every redirect target against trusted hosts. */
    private fun openGetConnection(url: String, accept: String): HttpURLConnection {
        var currentUrl = url
        repeat(MAX_REDIRECTS + 1) {
            if (!AppVersionPolicy.isTrustedReleaseUrl(currentUrl)) {
                throw IllegalArgumentException("Untrusted update URL")
            }
            val parsedUrl = URL(currentUrl)
            val underlyingNetwork = findUnderlyingNetwork()
            val rawConnection = if (underlyingNetwork != null) {
                try {
                    underlyingNetwork.openConnection(parsedUrl)
                } catch (_: Exception) {
                    parsedUrl.openConnection()
                }
            } else {
                parsedUrl.openConnection()
            }
            val connection = rawConnection as? HttpURLConnection
                ?: throw IOException("Unsupported URL connection for ${parsedUrl.protocol}")
            connection.apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                connection.connect()
                val code = connection.responseCode
                if (code in REDIRECT_CODES) {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    if (location.isNullOrBlank()) throw IOException("Redirect without Location")
                    currentUrl = URL(URL(currentUrl), location).toString()
                    return@repeat
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    connection.disconnect()
                    throw IOException("HTTP $code")
                }
                return connection
            } catch (t: Throwable) {
                connection.disconnect()
                throw t
            }
        }
        throw IOException("Too many redirects")
    }

    @Suppress("DEPRECATION")
    private fun findUnderlyingNetwork(): Network? {
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return null
        var fallback: Network? = null
        var validated: Network? = null
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return network
                if (validated == null) validated = network
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && fallback == null) fallback = network
            if (fallback == null) fallback = network
        }
        return validated ?: fallback
    }

    private fun readLimited(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(4 * 1024)
        while (true) {
            val read = input.read(chunk)
            if (read < 0) break
            if (buffer.size() + read > maxBytes) {
                throw IOException("Manifest too large")
            }
            buffer.write(chunk, 0, read)
        }
        return buffer.toByteArray()
    }

    private fun isNetworkFailure(e: IOException): Boolean =
        e is UnknownHostException || e is SocketTimeoutException ||
            e.message?.contains("HTTP ", ignoreCase = true) == true ||
            e.message?.contains("status", ignoreCase = true) == true

    companion object {
        private const val UPDATES_DIR_NAME = "updates"
        private const val APK_FILE_NAME = "netpilot-update.apk"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val BUFFER_SIZE = 8 * 1024
        private const val SHA256_BUFFER_SIZE = 8 * 1024
        private const val MAX_MANIFEST_BYTES = 64 * 1024
        private const val MAX_REDIRECTS = 5
        private const val UNKNOWN_LENGTH_PROGRESS = 0f
        private const val ACCEPT_JSON = "application/json"
        private const val ACCEPT_BINARY = "application/octet-stream"
        private const val USER_AGENT = "Netpilot-Updater"
        private val REDIRECT_CODES = setOf(
            HttpURLConnection.HTTP_MOVED_PERM,
            HttpURLConnection.HTTP_MOVED_TEMP,
            HttpURLConnection.HTTP_SEE_OTHER,
            307,
            308,
        )
    }
}
