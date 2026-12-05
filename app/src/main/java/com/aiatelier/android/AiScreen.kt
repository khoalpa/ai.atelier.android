package com.aiatelier.android

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal class AiViewModel(app: Application) : AndroidViewModel(app) {
    private val jobs = AiJobs(app)
    private val studio = StudioStore(app)

    var connection by mutableStateOf<Peer?>(null)
        private set
    var list by mutableStateOf(emptyList<AiJob>())
        private set
    var availability by mutableStateOf<Int?>(null)
        private set
    var error by mutableStateOf<Int?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var candidate by mutableStateOf<Candidate?>(null)
        private set

    suspend fun refresh() {
        val session = withContext(Dispatchers.IO) { runCatching { jobs.peer() }.getOrNull() }
        connection = session
        if (session == null) {
            list = emptyList()
            availability = null
            return
        }
        try {
            val state = withContext(Dispatchers.IO) {
                val current = jobs.list()
                current.filterNot { it.terminal }.forEach { job ->
                    try {
                        jobs.sync(job.id)
                    } catch (problem: MobileHttpError) {
                        if (problem.status == 401) throw problem
                    } catch (_: java.io.IOException) {
                        // Keep the durable outbox for the next sync.
                    }
                }
                val capabilities = jobs.capabilities()
                jobs.list() to capabilities
            }
            list = state.first
            availability = when {
                !state.second.optBoolean("serviceReady") -> R.string.ai_desktop_offline
                !state.second.optBoolean("modelReady") -> R.string.ai_model_missing
                else -> R.string.ai_ready
            }
        } catch (problem: CancellationException) {
            throw problem
        } catch (problem: Exception) {
            list = withContext(Dispatchers.IO) { jobs.list() }
            availability = if (problem is MobileHttpError && problem.status == 401) R.string.ai_revoked
                else R.string.ai_disconnected
        }
    }

    fun pair(invite: String) = launch {
        withContext(Dispatchers.IO) { jobs.pair(invite) }
        refresh()
    }

    fun disconnect() = launch {
        withContext(Dispatchers.IO) { jobs.disconnect() }
        candidate = null
        refresh()
    }

    fun forget() = launch {
        withContext(Dispatchers.IO) { jobs.forget() }
        candidate = null
        refresh()
    }

    fun submit(draft: Draft) = launch {
        withContext(Dispatchers.IO) { jobs.submit(draft) }
        refresh()
    }

    fun cancel(job: AiJob) = launch {
        withContext(Dispatchers.IO) { jobs.cancel(job.id) }
        refresh()
    }

    fun review(job: AiJob) = launch {
        candidate = withContext(Dispatchers.IO) {
            val (before, after) = jobs.fetch(job)
            Candidate(studio.aiPreview(before), studio.aiPreview(after), after)
        }
    }

    fun closeReview() { candidate = null }

    private fun launch(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                action()
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: ImageLimit) {
                error = R.string.image_limit
            } catch (_: OutOfMemoryError) {
                error = R.string.image_limit
            } catch (_: Exception) {
                error = R.string.ai_operation_failed
            } finally {
                busy = false
            }
        }
    }
}

internal data class Candidate(val before: Bitmap, val after: Bitmap, val file: File)

@Composable
internal fun AiScreen(ai: AiViewModel, draft: Draft?, onApply: (File) -> Unit) {
    var invite by remember { mutableStateOf("") }
    var qrError by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf(false) }
    var before by remember { mutableStateOf(false) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            val decoded = runCatching {
                val colors = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(colors, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val source = RGBLuminanceSource(bitmap.width, bitmap.height, colors)
                QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
            }.getOrNull()
            if (decoded == null) qrError = true
            else {
                invite = decoded
                qrError = false
            }
        }
    }

    LaunchedEffect(ai) {
        while (true) {
            if (!ai.busy) ai.refresh()
            delay(3_000)
        }
    }

    val candidate = ai.candidate
    if (candidate != null) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(
                (if (before) candidate.before else candidate.after).asImageBitmap(),
                stringResource(if (before) R.string.original else R.string.edited),
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentScale = ContentScale.Fit,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { before = !before }) {
                    Text(stringResource(if (before) R.string.show_edited else R.string.show_original))
                }
                Button(onClick = { ai.closeReview(); onApply(candidate.file) }) {
                    Text(stringResource(R.string.ai_apply_new))
                }
            }
            TextButton(onClick = ai::closeReview) { Text(stringResource(R.string.cancel)) }
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            if (ai.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            ai.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        }
        if (ai.connection == null || ai.availability == R.string.ai_revoked) {
            item {
                OutlinedTextField(invite, { invite = it; qrError = false }, Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    label = { Text(stringResource(R.string.ai_invite)) }, singleLine = true)
                if (qrError) Text(stringResource(R.string.ai_qr_failed))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(enabled = !ai.busy, onClick = {
                        runCatching { camera.launch(null) }.onFailure { qrError = true }
                    }) { Text(stringResource(R.string.ai_scan)) }
                    Button(enabled = !ai.busy && invite.isNotBlank(), onClick = {
                        ai.pair(invite)
                        invite = ""
                    }) { Text(stringResource(R.string.ai_pair)) }
                }
            }
        } else {
            item {
                ai.availability?.let { Text(stringResource(it), style = MaterialTheme.typography.titleMedium) }
                Text(ai.connection?.origin.orEmpty())
                if (ai.availability == R.string.ai_disconnected) TextButton(enabled = !ai.busy, onClick = { forgetting = true }) {
                    Text(stringResource(R.string.ai_forget))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (draft != null) Button(
                        enabled = !ai.busy && ai.availability == R.string.ai_ready,
                        onClick = { sending = true },
                    ) { Text(stringResource(R.string.ai_enhance)) }
                    TextButton(enabled = !ai.busy, onClick = ai::disconnect) {
                        Text(stringResource(R.string.ai_disconnect))
                    }
                }
            }
            items(ai.list, key = { it.id }) { job ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        val title = if (job.cancel && !job.terminal) R.string.ai_cancelling else when (job.status) {
                            "sending" -> R.string.ai_sending
                            "queued" -> R.string.ai_queued
                            "running" -> when (job.stage) {
                                "enhance-processing" -> R.string.ai_processing
                                "enhance-saving" -> R.string.ai_saving
                                else -> R.string.ai_running
                            }
                            "cancelling" -> R.string.ai_cancelling
                            "completed" -> R.string.ai_completed
                            "cancelled" -> R.string.ai_cancelled
                            else -> R.string.ai_failed
                        }
                        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                        Text(job.id.take(8))
                        if (!job.terminal) TextButton(enabled = !ai.busy && !job.cancel, onClick = { ai.cancel(job) }) {
                            Text(stringResource(R.string.cancel))
                        }
                        if (job.status == "completed") TextButton(enabled = !ai.busy, onClick = {
                            before = false
                            ai.review(job)
                        }) { Text(stringResource(R.string.ai_compare)) }
                    }
                }
            }
        }
    }

    if (forgetting) AlertDialog(
        onDismissRequest = { forgetting = false },
        title = { Text(stringResource(R.string.ai_forget)) },
        text = { Text(stringResource(R.string.ai_forget_detail)) },
        confirmButton = { Button(onClick = { forgetting = false; ai.forget() }) { Text(stringResource(R.string.ai_forget)) } },
        dismissButton = { TextButton(onClick = { forgetting = false }) { Text(stringResource(R.string.cancel)) } },
    )

    if (sending && draft != null) AlertDialog(
        onDismissRequest = { sending = false },
        title = { Text(stringResource(R.string.ai_enhance)) },
        text = { Text(stringResource(R.string.ai_confirm)) },
        confirmButton = { Button(onClick = { sending = false; ai.submit(draft) }) { Text(stringResource(R.string.ai_send)) } },
        dismissButton = { TextButton(onClick = { sending = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
