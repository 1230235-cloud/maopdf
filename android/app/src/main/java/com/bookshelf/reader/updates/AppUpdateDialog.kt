package com.bookshelf.reader.updates

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bookshelf.reader.BuildConfig
import com.bookshelf.reader.core.ui.theme.BrassAccent
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun AppUpdateDialog(
    update: AvailableAppUpdate,
    updateManager: AppUpdateManager,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var isDownloading by remember(update.id) { mutableStateOf(false) }
    var progress by remember(update.id) { mutableFloatStateOf(0f) }
    var downloadedApk by remember(update.id) { mutableStateOf<File?>(null) }
    var awaitingPermissionReturn by remember(update.id) { mutableStateOf(false) }
    var errorMessage by remember(update.id) { mutableStateOf<String?>(null) }

    // Resume installation automatically after granting "Install unknown apps" permission
    DisposableEffect(lifecycleOwner, downloadedApk, awaitingPermissionReturn) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingPermissionReturn) {
                val readyApk = downloadedApk
                if (readyApk != null && updateManager.canRequestPackageInstalls()) {
                    awaitingPermissionReturn = false
                    updateManager.launchApkInstaller(context, readyApk)
                    onDismiss()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun installOrRequestPermission(apkFile: File) {
        if (updateManager.canRequestPackageInstalls()) {
            updateManager.launchApkInstaller(context, apkFile)
            onDismiss()
        } else {
            awaitingPermissionReturn = true
            updateManager.openInstallPermissionSettings(context)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        title = {
            Text(
                text = "Update Available (${update.versionName})",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Installed version: ${BuildConfig.VERSION_NAME} → New version: ${update.versionName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = BrassAccent
                )

                if (!update.releaseNotes.isNullOrBlank()) {
                    Text(
                        text = update.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else {
                    Text(
                        text = "A newer version of maopdf is ready to download and install.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isDownloading) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = BrassAccent
                    )
                    Text(
                        text = "Downloading update… ${(progress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (awaitingPermissionReturn && downloadedApk != null) {
                    Text(
                        text = "Allow 'Install unknown apps' for maopdf, then tap Install.",
                        style = MaterialTheme.typography.bodySmall,
                        color = BrassAccent
                    )
                }

                errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isDownloading,
                onClick = {
                    val ready = downloadedApk
                    if (ready != null && ready.exists()) {
                        installOrRequestPermission(ready)
                        return@Button
                    }

                    isDownloading = true
                    progress = 0.02f
                    errorMessage = null
                    scope.launch {
                        updateManager.downloadUpdateApk(update) { p ->
                            progress = p
                        }.onSuccess { file ->
                            isDownloading = false
                            downloadedApk = file
                            installOrRequestPermission(file)
                        }.onFailure { err ->
                            isDownloading = false
                            errorMessage = err.message ?: "Update download failed."
                        }
                    }
                }
            ) {
                Text(
                    when {
                        isDownloading -> "Downloading…"
                        downloadedApk != null -> "Install Update"
                        else -> "Update Now"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isDownloading) {
                Text("Later")
            }
        }
    )
}
