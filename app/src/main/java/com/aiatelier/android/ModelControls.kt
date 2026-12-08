package com.aiatelier.android

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

private enum class ModelConfirmation { DOWNLOAD, REMOVE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelControls(
    studio: StudioViewModel, model: LocalModel = LocalModel.ESPCN,
    downloadRequest: MutableState<Boolean>? = null,
) {
    var confirmation by rememberSaveable { mutableStateOf<ModelConfirmation?>(null) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { uri -> studio.importModel(model, uri) }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        it?.let { uri -> studio.exportModel(model, uri) }
    }
    val size = android.text.format.Formatter.formatFileSize(LocalContext.current, model.size)
    val operation = studio.modelOperation.takeIf { studio.activeModel == model }
    val enabled = !studio.busy && studio.modelOperation == null
    val modelStatus = studio.modelStatus(model)
    val status = when (operation?.stage) {
        ModelStage.DOWNLOADING -> R.string.model_downloading
        ModelStage.IMPORTING -> R.string.model_importing
        ModelStage.CHECKING -> R.string.model_checking
        ModelStage.EXPORTING -> R.string.model_exporting
        ModelStage.REMOVING -> R.string.model_removing
        null -> when {
            modelStatus.ready -> R.string.model_ready
            modelStatus.error != null -> R.string.model_error
            modelStatus.partial -> R.string.model_download_paused
            else -> R.string.model_missing
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.model_metadata, stringResource(model.title), model.version, size, model.license),
            style = MaterialTheme.typography.titleMedium)
        Text(stringResource(status))
        if (operation != null) {
            if (operation.stage == ModelStage.DOWNLOADING || operation.stage == ModelStage.IMPORTING) {
                LinearProgressIndicator(progress = { operation.bytes.toFloat() / model.size },
                    modifier = Modifier.fillMaxWidth())
                AtelierAction(ActionIcon.Close, R.string.cancel, onClick = studio::cancelModel)
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        } else {
            modelStatus.error?.let {
                Text(stringResource(it), color = MaterialTheme.colorScheme.error)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (downloadRequest == null) {
                    AtelierAction(ActionIcon.Download, if (modelStatus.partial) R.string.model_resume else R.string.model_download,
                        emphasis = true, enabled = enabled, onClick = { confirmation = ModelConfirmation.DOWNLOAD })
                }
                AtelierAction(ActionIcon.Folder, if (modelStatus.ready) R.string.model_reimport else R.string.model_import,
                    enabled = enabled, onClick = { import.launch(arrayOf("*/*")) })
                if (modelStatus.ready) {
                    AtelierAction(ActionIcon.Export, R.string.model_export, enabled = enabled, onClick = { export.launch(model.filename) })
                }
                if (modelStatus.ready || modelStatus.partial) {
                    AtelierAction(ActionIcon.Trash, R.string.model_remove,
                        enabled = enabled, onClick = { confirmation = ModelConfirmation.REMOVE })
                }
            }
        }
    }
    val requested = if (downloadRequest?.value == true) ModelConfirmation.DOWNLOAD else confirmation
    requested?.let { action ->
        val dismiss = {
            confirmation = null
            downloadRequest?.value = false
        }
        val download = action == ModelConfirmation.DOWNLOAD
        val network = LocalContext.current.getSystemService(ConnectivityManager::class.java)
        val capabilities = network.getNetworkCapabilities(network.activeNetwork)
        val connection = when {
            capabilities == null -> R.string.model_no_connection
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> R.string.model_wifi
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> R.string.model_cellular
            else -> R.string.model_other_network
        }
        val title = if (download) R.string.model_download else R.string.model_remove
        AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(title)) },
            text = { Text(if (download) stringResource(R.string.model_download_details, size, stringResource(connection))
                else stringResource(R.string.model_remove_details, stringResource(model.title))) },
            confirmButton = {
                AtelierAction(if (download) ActionIcon.Check else ActionIcon.Trash, title, emphasis = true,
                    enabled = enabled && (!download || capabilities != null), onClick = {
                    dismiss()
                    if (download) studio.downloadModel(model) else studio.removeModel(model)
                })
            },
            dismissButton = { AtelierAction(ActionIcon.Close, R.string.cancel, onClick = { confirmation = null }) })
    }
}
