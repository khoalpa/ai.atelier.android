package com.aiatelier.android

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import kotlin.math.roundToInt

internal enum class SettingsPage(val title: Int) {
    ROOT(R.string.settings), APPEARANCE(R.string.settings_interface), LANGUAGE(R.string.settings_language),
    PROCESSING(R.string.settings_processing), EXPORT(R.string.export_photo),
    UPSCALE(R.string.ai_enhance), REMOVAL(R.string.removal_title),
    ABOUT(R.string.settings_about), UPDATE(R.string.update_title), LICENSE(R.string.settings_license), MODELS(R.string.model_manage),
}

private enum class SettingDialog(val title: Int) {
    FORMAT(R.string.settings_export_format),
    QUALITY(R.string.settings_jpeg_quality),
}

@Composable
internal fun SettingsScreen(
    page: SettingsPage, studio: StudioViewModel, settings: AtelierSettings, navigate: (SettingsPage) -> Unit,
    update: (AtelierSettings) -> Unit,
) {
    var dialog by rememberSaveable(page) { mutableStateOf<SettingDialog?>(null) }
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val packageInfo = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0) }
    val versionLine = stringResource(R.string.settings_version, packageInfo.versionName.orEmpty(),
        PackageInfoCompat.getLongVersionCode(packageInfo))
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
            .padding(top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (page == SettingsPage.ROOT) 8.dp else 16.dp),
    ) {
        when (page) {
            SettingsPage.ROOT -> {
                SettingsEntry(Icons.Default.Settings, stringResource(R.string.settings_interface),
                    stringResource(settings.theme.label)) { navigate(SettingsPage.APPEARANCE) }
                SettingsEntry(Icons.AutoMirrored.Filled.List, stringResource(R.string.settings_language),
                    stringResource(settings.language.label)) { navigate(SettingsPage.LANGUAGE) }
                SettingsEntry(Icons.Default.Star, stringResource(R.string.settings_processing),
                    stringResource(R.string.settings_processing_summary)) {
                    navigate(SettingsPage.PROCESSING)
                }
                SettingsEntry(Icons.Default.Build, stringResource(R.string.model_manage),
                    stringResource(R.string.settings_models_summary,
                        LocalModel.entries.count { studio.modelStatus(it).ready }, LocalModel.entries.size)) {
                    navigate(SettingsPage.MODELS)
                }
                val exportSummary = if (settings.format == ExportFormat.JPEG) {
                    stringResource(R.string.settings_export_summary, settings.jpegQuality)
                } else settings.format.name
                SettingsEntry(Icons.Default.Share, stringResource(R.string.export_photo), exportSummary) {
                    navigate(SettingsPage.EXPORT)
                }
                SettingsEntry(Icons.Default.Info, stringResource(R.string.settings_about), versionLine) {
                    navigate(SettingsPage.ABOUT)
                }
            }
            SettingsPage.APPEARANCE -> {
                SettingsGroup(stringResource(R.string.settings_theme)) {
                    SettingsOptions(AtelierTheme.entries.map { stringResource(it.label) }, settings.theme.ordinal) {
                        update(settings.copy(theme = AtelierTheme.entries[it]))
                    }
                }
            }
            SettingsPage.LANGUAGE -> {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    SettingsOptions(AtelierLanguage.entries.map { stringResource(it.label) }, settings.language.ordinal) {
                        val language = AtelierLanguage.entries[it]
                        if (language != settings.language) update(settings.copy(language = language))
                    }
                }
            }
            SettingsPage.PROCESSING -> {
                SettingsGroup {
                    SettingsRow(stringResource(R.string.ai_enhance), stringResource(R.string.upscale_settings_summary), true) {
                        navigate(SettingsPage.UPSCALE)
                    }
                    SettingsRow(stringResource(R.string.removal_title), stringResource(R.string.model_lama_name), true) {
                        navigate(SettingsPage.REMOVAL)
                    }
                }
            }
            SettingsPage.EXPORT -> {
                SettingsGroup {
                    SettingsRow(stringResource(R.string.settings_export_format), settings.format.name) {
                        dialog = SettingDialog.FORMAT
                    }
                    if (settings.format == ExportFormat.JPEG) {
                        SettingsRow(stringResource(R.string.settings_jpeg_quality),
                            stringResource(R.string.settings_percent, settings.jpegQuality)) {
                            dialog = SettingDialog.QUALITY
                        }
                    }
                }
            }
            SettingsPage.UPSCALE -> {
                Text(stringResource(R.string.upscale_settings_summary))
                Text(stringResource(R.string.offline_description))
            }
            SettingsPage.MODELS -> LocalModel.entries.forEach { model ->
                key(model) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Box(Modifier.fillMaxWidth().padding(16.dp)) { ModelControls(studio, model) }
                    }
                }
            }
            SettingsPage.REMOVAL -> {
                Text(stringResource(R.string.model_lama_name), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.settings_removal_steps))
                Text(stringResource(R.string.removal_lama_description))
            }
            SettingsPage.ABOUT -> {
                val app = stringResource(R.string.app_name)
                val offline = stringResource(R.string.settings_offline)
                val info = listOf(app, versionLine, context.packageName, offline).joinToString("\n")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AtelierBrand(40.dp)
                    Text(versionLine)
                    Text(offline)
                }
                SettingsRow(stringResource(R.string.update_title), next = true) { navigate(SettingsPage.UPDATE) }
                SettingsRow(stringResource(R.string.settings_license), next = true) { navigate(SettingsPage.LICENSE) }
                AtelierAction(ActionIcon.Copy, R.string.settings_copy, onClick = {
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(app, info))
                    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.settings_copied, Toast.LENGTH_SHORT).show()
                })
            }
            SettingsPage.UPDATE -> AppUpdateScreen(versionLine)
            SettingsPage.LICENSE -> {
                val license by produceState<String?>(null, context) {
                    value = imageOrNull { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        context.assets.open("licenses/ESPCN.txt").bufferedReader().use { it.readText() }
                    } }.orEmpty()
                }
                val content = license
                if (content == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else SelectionContainer {
                    Text(content.ifBlank { stringResource(R.string.settings_license_unavailable) })
                }
            }
        }
    }
    val dismiss = { dialog = null }
    when (dialog) {
        SettingDialog.FORMAT -> SettingsChoices(SettingDialog.FORMAT.title,
            ExportFormat.entries.map { it.name }, settings.format.ordinal, dismiss) {
            update(settings.copy(format = ExportFormat.entries[it]))
        }
        SettingDialog.QUALITY -> {
            var quality by rememberSaveable { mutableFloatStateOf(settings.jpegQuality.toFloat()) }
            AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(SettingDialog.QUALITY.title)) },
                text = {
                    Column {
                        Text(stringResource(R.string.settings_percent, quality.roundToInt()))
                        Slider(value = quality, onValueChange = { quality = it }, valueRange = 1f..100f)
                    }
                },
                confirmButton = {
                    AtelierAction(ActionIcon.Check, R.string.apply_edit,
                        onClick = { dismiss(); update(settings.copy(jpegQuality = quality.roundToInt())) })
                }, dismissButton = { AtelierAction(ActionIcon.Close, R.string.cancel, onClick = dismiss) })
        }
        null -> Unit
    }
}

@Composable
private fun SettingsEntry(icon: ImageVector, title: String, summary: String, open: () -> Unit) {
    Surface(onClick = open, modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(summary, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SettingsGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(content = content)
        }
    }
}

@Composable
private fun SettingsRow(title: String, value: String? = null, next: Boolean = false, open: () -> Unit) {
    Surface(onClick = open, color = androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (next) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null)
        }
    }
}

@Composable
private fun SettingsChoices(title: Int, choices: List<String>, selected: Int, dismiss: () -> Unit, choose: (Int) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(title)) }, text = {
        Box(Modifier.verticalScroll(rememberScrollState())) {
            SettingsOptions(choices, selected) { dismiss(); choose(it) }
        }
    }, confirmButton = { AtelierAction(ActionIcon.Close, R.string.cancel, onClick = dismiss) })
}

@Composable
private fun SettingsOptions(choices: List<String>, selected: Int, choose: (Int) -> Unit) {
    Column(Modifier.selectableGroup()) {
        choices.forEachIndexed { index, label ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(index == selected, role = Role.RadioButton, onClick = { choose(index) })
                .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = index == selected, onClick = null)
                Text(label, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
