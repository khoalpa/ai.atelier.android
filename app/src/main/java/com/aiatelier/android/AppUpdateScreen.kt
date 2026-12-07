package com.aiatelier.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONException

@Composable
internal fun AppUpdateScreen(versionLine: String) {
    val context = LocalContext.current
    val store = remember(context) { AppUpdateStore(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var operation by remember { mutableStateOf<Job?>(null) }
    var lastChecked by remember { mutableLongStateOf(store.lastChecked) }
    var update by remember { mutableStateOf<AtelierUpdate?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf<Int?>(null) }
    var progress by remember { mutableIntStateOf(-1) }

    fun run(statusText: Int, failureText: Int, action: suspend () -> Unit) {
        if (operation != null) return
        status = statusText
        operation = scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                status = null
                throw error
            } catch (_: InvalidAtelierUpdate) {
                status = R.string.update_invalid
            } catch (_: IOException) {
                status = failureText
            } catch (_: JSONException) {
                status = failureText
            } finally {
                operation = null
                progress = -1
            }
        }
    }

    fun install(file: File) {
        if (!file.isFile) {
            apk = null
            status = R.string.update_download_failed
            return
        }
        try {
            if (!context.packageManager.canRequestPackageInstalls()) {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", context.packageName, null)))
                status = R.string.update_allow_install
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
            status = null
        } catch (_: ActivityNotFoundException) {
            status = R.string.update_install_failed
        } catch (_: SecurityException) {
            status = R.string.update_install_failed
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(versionLine, style = MaterialTheme.typography.titleMedium)
        if (lastChecked != 0L) {
            Text(stringResource(R.string.update_last_check, DateUtils.formatDateTime(context, lastChecked,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR)))
        }
        update?.let { candidate ->
            Text(stringResource(R.string.update_available, candidate.versionName,
                Formatter.formatFileSize(context, candidate.size)), style = MaterialTheme.typography.titleMedium)
            if (candidate.notes.isNotBlank()) Text(candidate.notes)
        }
        status?.let { Text(stringResource(it)) }
        if (operation != null) {
            if (progress < 0 || progress == 100) LinearProgressIndicator(Modifier.fillMaxWidth())
            else {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.settings_percent, progress))
            }
            AtelierAction(ActionIcon.Close, R.string.cancel, onClick = { operation?.cancel() })
        } else {
            val candidate = update
            val downloaded = apk
            if (candidate != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AtelierAction(if (downloaded == null) ActionIcon.Download else ActionIcon.Package, if (downloaded == null) R.string.update_download else R.string.update_install, emphasis = true,
                        onClick = {
                        if (downloaded != null) install(downloaded)
                        else run(R.string.update_downloading, R.string.update_download_failed) {
                            progress = 0
                            apk = store.download(candidate) { progress = it }
                            install(checkNotNull(apk))
                        }
                    })
                    AtelierAction(ActionIcon.Clock, R.string.update_later, onClick = {
                        update = null
                        apk = null
                        status = null
                    })
                }
            } else {
                AtelierAction(ActionIcon.Refresh, R.string.update_check, emphasis = true, onClick = {
                    run(R.string.update_checking, R.string.update_check_failed) {
                        update = store.check()
                        lastChecked = store.lastChecked
                        status = if (update == null) R.string.update_current else null
                    }
                })
            }
        }
    }
}
