package com.aiatelier.android

import android.graphics.Bitmap
import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Date

internal enum class HomePage(@param:StringRes val title: Int, val icon: ImageVector) {
    STUDIO(R.string.studio, Icons.Default.Home),
    LIBRARY(R.string.library, Icons.AutoMirrored.Filled.List),
    ACTIVITY(R.string.activity, Icons.Default.DateRange),
}

@Composable
internal fun ToolbarAction(icon: ImageVector, @StringRes label: Int, enabled: Boolean, action: () -> Unit) {
    AtelierAction(icon, label, enabled = enabled, onClick = action)
}

@Composable
internal fun displayTime(time: Long): String {
    val context = LocalContext.current
    val date = Date(time)
    return "${DateFormat.getDateFormat(context).format(date)} · ${DateFormat.getTimeFormat(context).format(date)}"
}

@Composable
internal fun StudioStart(studio: StudioViewModel, onImport: () -> Unit, onOpen: (Draft) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AtelierAction(ActionIcon.ImportPhoto, R.string.import_photo, emphasis = true,
            onClick = onImport, enabled = !studio.busy)
        val recent = studio.drafts.firstOrNull { !it.enhanced }
        if (recent == null) {
            if (!studio.busy) Text(stringResource(R.string.empty_library))
        } else {
            Text(stringResource(R.string.continue_editing), style = MaterialTheme.typography.titleMedium)
            ElevatedCard(onClick = { onOpen(recent) }, enabled = !studio.busy) {
                DraftThumbnail(studio, recent, Modifier.fillMaxWidth().height(168.dp))
                Text(draftTitle(recent), Modifier.padding(12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun ActivityScreen(
    studio: StudioViewModel, onPending: (UpscaleActivity) -> Unit, onSaved: (Draft) -> Unit,
    onRetry: (UpscaleActivity, Draft) -> Unit,
) {
    if (studio.activities.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.no_activity))
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(studio.activities.sortedByDescending { it.startedAt }, key = { it.startedAt }) { item ->
            val source = studio.drafts.firstOrNull { it.id == item.draftId }
            val result = studio.drafts.firstOrNull { it.id == item.resultId }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        (result ?: source)?.let { DraftThumbnail(studio, it, Modifier.size(56.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(if (item.removal) R.string.removal_title else R.string.ai_enhance),
                                style = MaterialTheme.typography.titleMedium)
                            item.upscaleOutput?.let { size ->
                                Text(stringResource(R.string.pixel_dimensions, size.width, size.height),
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            Text(item.name ?: source?.let { draftTitle(it) } ?: displayTime(item.startedAt),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (item.name != null || source != null) {
                                Text(displayTime(item.startedAt), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    val status = when (item.status) {
                        ActivityStatus.RUNNING -> R.string.offline_preparing
                        ActivityStatus.COMPLETE -> R.string.task_complete
                        ActivityStatus.FAILED -> item.error ?: R.string.operation_failed
                        ActivityStatus.CANCELLED -> R.string.task_cancelled
                    }
                    if (item.status == ActivityStatus.RUNNING) {
                        val progress = studio.offlineProgress
                        if (progress != null && progress.second > 0) {
                            LinearProgressIndicator(progress = { progress.first.toFloat() / progress.second },
                                modifier = Modifier.fillMaxWidth())
                            Text(stringResource(R.string.offline_progress, progress.first, progress.second))
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(stringResource(status))
                        }
                        AtelierAction(ActionIcon.Close, R.string.cancel, onClick = studio::cancelOffline)
                    } else {
                        Text(stringResource(status))
                        if (result != null || item.hasCachedResult) {
                            AtelierAction(ActionIcon.Compare, R.string.compare_title, enabled = !studio.busy, onClick = {
                                if (result != null) onSaved(result) else onPending(item)
                            })
                        }
                        if (source != null && (item.legacyRemoval || !item.removal && item.quick ||
                                result == null && !item.hasCachedResult)) {
                            AtelierAction(ActionIcon.Refresh, if (item.legacyRemoval) R.string.removal_retry_lama else R.string.retry,
                                enabled = !studio.busy, onClick = { onRetry(item, source) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DraftThumbnail(studio: StudioViewModel, draft: Draft, modifier: Modifier) {
    val bitmap by produceState<Bitmap?>(null, draft.id, draft.history.current) {
        value = imageOrNull { studio.editedThumbnail(draft) }
    }
    Box(modifier.background(ViewportColor), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}
