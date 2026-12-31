package com.example.domain

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.data.model.SupabaseConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class RemoteUpdateInfo(
    val latestVersion: String,
    val versionCode: Int,
    val allowDownload: Boolean,
    val forceUpdate: Boolean,
    val apkUrl: String,
    val releaseNotes: String,
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE
) {
    val shouldPrompt: Boolean
        get() = allowDownload &&
            apkUrl.isNotBlank() &&
            versionCode > currentVersionCode
}

sealed class DownloadState {
    data object Idle : DownloadState()
    data class Downloading(
        val percent: Int,
        val downloadedMb: Float,
        val totalMb: Float
    ) : DownloadState()
    data class ReadyToInstall(val apkFile: File) : DownloadState()
    data class NeedsPermission(val apkFile: File) : DownloadState()
    data class Error(val message: String) : DownloadState()
}

class AppUpdateManager(
    private val context: Context,
    private val configRowId: String = "compliance_android"
) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .build()

    private val _availableUpdate = MutableStateFlow<RemoteUpdateInfo?>(null)
    val availableUpdate: StateFlow<RemoteUpdateInfo?> = _availableUpdate.asStateFlow()

    private val _downloadState = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val downloadState: StateFlow<DownloadState> = _downloadState.asStateFlow()

    private var dismissedVersionCode: Int? = null
    private var pendingApkFile: File? = null
    private var awaitingUnknownAppsPermission: Boolean = false

    val hasPendingPermissionInstall: Boolean
        get() = awaitingUnknownAppsPermission && pendingApkFile?.exists() == true

    suspend fun checkForUpdate(
        config: SupabaseConfig,
        ignoreDismissed: Boolean = false
    ): RemoteUpdateInfo? = withContext(Dispatchers.IO) {
        if (!config.isConfigured) return@withContext null

        val cleanBase = config.url.trim().trimEnd('/')
        val endpoint = "$cleanBase/rest/v1/app_config?id=eq.$configRowId" +
            "&select=latest_version,version_code,allow_download,force_update,apk_url,release_notes&limit=1"

        val request = Request.Builder()
            .url(endpoint)
            .get()
            .addHeader("apikey", config.anonKey.trim())
            .addHeader("Authorization", "Bearer ${config.anonKey.trim()}")
            .addHeader("Accept", "application/json")
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val body = response.body?.string().orEmpty()
                val arr = JSONArray(body)
                if (arr.length() == 0) return@runCatching null
                val row = arr.getJSONObject(0)

                val info = RemoteUpdateInfo(
                    latestVersion = row.optString("latest_version", "").ifBlank { "v${row.optInt("version_code", 0)}" },
                    versionCode = row.optInt("version_code", 0),
                    allowDownload = row.optBoolean("allow_download", false),
                    forceUpdate = row.optBoolean("force_update", false),
                    apkUrl = row.optString("apk_url", "").trim(),
                    releaseNotes = row.optString("release_notes", "").trim()
                )

                if (!info.shouldPrompt) {
                    _availableUpdate.value = null
                    return@runCatching null
                }
                if (!ignoreDismissed && !info.forceUpdate && dismissedVersionCode == info.versionCode) {
                    return@runCatching null
                }

                _availableUpdate.value = info
                info
            }
        }.getOrNull()
    }

    fun dismissUpdate() {
        val current = _availableUpdate.value ?: return
        if (current.forceUpdate) return
        dismissedVersionCode = current.versionCode
        _availableUpdate.value = null
        _downloadState.value = DownloadState.Idle
    }

    suspend fun downloadAndInstall(update: RemoteUpdateInfo) = withContext(Dispatchers.IO) {
        val url = update.apkUrl.trim()
        if (url.isBlank()) {
            _downloadState.value = DownloadState.Error("Update download link is missing.")
            return@withContext
        }

        _downloadState.value = DownloadState.Downloading(percent = 0, downloadedMb = 0f, totalMb = 0f)

        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.cacheDir
        val updatesDir = File(baseDir, "app_updates").apply { if (!exists()) mkdirs() }
        // Clean older APKs
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".apk")) {
                runCatching { file.delete() }
            }
        }

        val safeVer = update.latestVersion.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destFile = File(updatesDir, "jc_compliance_$safeVer.apk")

        val request = Request.Builder().url(url).get().build()

        runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download failed (HTTP ${response.code}).")
                }
                val body = response.body ?: throw IllegalStateException("Empty download response.")
                val totalBytes = body.contentLength()
                val totalMb = if (totalBytes > 0) totalBytes / (1024f * 1024f) else 0f

                var downloadedBytes = 0L
                var lastPct = -1

                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            val pct = if (totalBytes > 0) {
                                ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else {
                                0
                            }
                            if (pct != lastPct || totalBytes <= 0) {
                                lastPct = pct
                                _downloadState.value = DownloadState.Downloading(
                                    percent = pct,
                                    downloadedMb = downloadedBytes / (1024f * 1024f),
                                    totalMb = totalMb
                                )
                            }
                        }
                        output.flush()
                    }
                }
            }

            pendingApkFile = destFile
            _downloadState.value = DownloadState.ReadyToInstall(destFile)
            withContext(Dispatchers.Main) {
                triggerInstall(destFile)
            }
        }.onFailure { err ->
            runCatching { destFile.delete() }
            _downloadState.value = DownloadState.Error(
                err.message ?: "Unable to download update. Check your internet connection."
            )
        }
    }

    fun triggerInstall(apkFile: File): Boolean {
        if (!apkFile.exists()) {
            _downloadState.value = DownloadState.Error("Downloaded APK file was not found.")
            return false
        }
        pendingApkFile = apkFile

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            awaitingUnknownAppsPermission = true
            _downloadState.value = DownloadState.NeedsPermission(apkFile)
            runCatching {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(settingsIntent)
            }
            return false
        }

        awaitingUnknownAppsPermission = false
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            _downloadState.value = DownloadState.ReadyToInstall(apkFile)
            true
        }.getOrElse { err ->
            _downloadState.value = DownloadState.Error(err.message ?: "Could not launch package installer.")
            false
        }
    }

    fun resumePendingInstallIfPermitted(): Boolean {
        if (!hasPendingPermissionInstall) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            return false
        }
        val file = pendingApkFile ?: return false
        return triggerInstall(file)
    }
}
