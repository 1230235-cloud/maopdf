package com.bookshelf.reader.updates

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.bookshelf.reader.BuildConfig
import com.bookshelf.reader.core.config.AppConfig
import com.bookshelf.reader.core.network.SupabaseHttpClient
import java.io.File

data class AvailableAppUpdate(
    val id: String,
    val versionCode: Int,
    val versionName: String,
    val releaseNotes: String?,
    val fileSizeBytes: Long?,
    val downloadUrl: String
)

class AppUpdateManager(
    private val context: Context,
    private val api: SupabaseHttpClient
) {
    suspend fun checkForAvailableUpdate(): AvailableAppUpdate? =
        runCatching {
            val latest = api.fetchLatestGitHubRelease(AppConfig.GITHUB_RELEASES_REPO) ?: return null
            if (latest.draft || latest.prerelease) return null

            val apkAsset = latest.assets.firstOrNull { asset ->
                asset.name.endsWith(".apk", ignoreCase = true) && asset.browserDownloadUrl.isNotBlank()
            } ?: return null

            val parsedVersion = parseSemver(latest.tagName)
                ?: parseSemver(apkAsset.name)
                ?: return null

            if (parsedVersion.second > BuildConfig.VERSION_CODE) {
                AvailableAppUpdate(
                    id = latest.tagName,
                    versionCode = parsedVersion.second,
                    versionName = parsedVersion.first,
                    releaseNotes = latest.body?.trim()?.takeIf { it.isNotEmpty() },
                    fileSizeBytes = apkAsset.size.takeIf { it > 0L },
                    downloadUrl = apkAsset.browserDownloadUrl
                )
            } else {
                null
            }
        }.getOrNull()

    suspend fun downloadUpdateApk(
        update: AvailableAppUpdate,
        onProgress: (Float) -> Unit
    ): Result<File> = runCatching {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val targetApk = File(updatesDir, "maopdf-${update.versionName}.apk")

        // Remove stale cached APKs from older releases
        updatesDir.listFiles()?.forEach { existing ->
            if (existing.name != targetApk.name) {
                existing.delete()
            }
        }

        if (targetApk.exists() && update.fileSizeBytes != null && targetApk.length() == update.fileSizeBytes) {
            onProgress(1f)
            return@runCatching targetApk
        }

        api.downloadFileFromUrl(
            downloadUrl = update.downloadUrl,
            expectedBytes = update.fileSizeBytes,
            destinationFile = targetApk,
            onProgress = onProgress
        )

        targetApk
    }

    fun canRequestPackageInstalls(): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(activityContext: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${activityContext.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activityContext.startActivity(intent)
    }

    fun launchApkInstaller(activityContext: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            activityContext,
            "${activityContext.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activityContext.startActivity(installIntent)
    }

    private fun parseSemver(raw: String): Pair<String, Int>? {
        val match = SEMVER_REGEX.find(raw) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val patch = match.groupValues[3].toIntOrNull() ?: return null
        val versionName = "$major.$minor.$patch"
        val versionCode = major * 10000 + minor * 100 + patch
        return versionName to versionCode
    }

    companion object {
        private val SEMVER_REGEX = Regex("""(\d+)\.(\d+)\.(\d+)""")
    }
}
