package com.aiatelier.android

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class StudioViewModel(app: Application) : AndroidViewModel(app) {
    private val store = StudioStore(app)
    private var offlineJob: Job? = null
    var offlineResult by mutableStateOf<OfflineResult?>(null)
        private set
    var offlineProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var drafts by mutableStateOf(emptyList<Draft>())
        private set
    var selected by mutableStateOf<Draft?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<Int?>(null)
        private set

    init {
        work { drafts = withContext(Dispatchers.IO) { store.drafts() } }
    }

    fun open(draft: Draft) { selected = draft }
    fun close() { selected = null }
    fun consumeMessage() { message = null }

    fun importPhoto(uri: Uri) = work {
        val draft = withContext(Dispatchers.IO) { store.importPhoto(uri) }
        drafts = listOf(draft) + drafts
        open(draft)
    }

    fun enhanceOffline(draft: Draft) {
        if (busy) return
        discardOffline()
        busy = true
        offlineJob = viewModelScope.launch {
            var file: java.io.File? = null
            try {
                val candidate = withContext(Dispatchers.Default) {
                    val context = coroutineContext
                    val output = store.offlineFile()
                    file = output
                    store.enhanceOffline(draft, output) { done, total ->
                        context.ensureActive()
                        Snapshot.withMutableSnapshot { offlineProgress = done to total }
                    }
                }
                offlineResult = candidate
            } catch (error: CancellationException) {
                throw error
            } catch (_: OutOfMemoryError) {
                message = R.string.image_limit
            } catch (_: Exception) {
                message = R.string.operation_failed
            } finally {
                if (offlineResult == null) file?.delete()
                offlineProgress = null
                busy = false
            }
        }
    }

    fun cancelOffline() { offlineJob?.cancel() }

    fun discardOffline() {
        cancelOffline()
        offlineResult?.file?.delete()
        offlineResult = null
    }

    fun applyOffline(onApplied: () -> Unit) = work {
        val current = offlineResult ?: return@work
        val draft = withContext(Dispatchers.IO) { store.importAi(current.file) }
        drafts = listOf(draft) + drafts
        open(draft)
        discardOffline()
        onApplied()
    }

    override fun onCleared() {
        discardOffline()
        super.onCleared()
    }

    fun update(history: History) {
        val current = selected ?: return
        if (current.history == history) return
        work {
            val changed = current.copy(history = history)
            withContext(Dispatchers.IO) { store.save(changed) }
            drafts = listOf(changed) + drafts.filterNot { it.id == changed.id }
            if (selected?.id == changed.id) selected = changed
        }
    }

    suspend fun thumbnail(draft: Draft) = withContext(Dispatchers.IO) { store.thumbnail(draft) }
    suspend fun preview(draft: Draft) = withContext(Dispatchers.IO) { store.preview(draft).bitmap }
    suspend fun reduced(draft: Draft) = withContext(Dispatchers.IO) { store.requiresReducedExport(draft) }

    fun gallery(draft: Draft, format: ExportFormat) = work {
        withContext(Dispatchers.IO) { store.saveToGallery(draft, format) }
        message = R.string.saved
    }

    fun document(id: String, format: ExportFormat, uri: Uri) = work {
        withContext(Dispatchers.IO) {
            val draft = store.drafts().firstOrNull { it.id == id } ?: error("Missing draft")
            store.saveToDocument(draft, format, uri)
        }
        message = R.string.saved
    }

    fun share(draft: Draft, format: ExportFormat, openChooser: (Uri) -> Unit) = work {
        val uri = withContext(Dispatchers.IO) { store.share(draft, format) }
        openChooser(uri)
    }

    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (_: ImageLimit) {
                message = R.string.image_limit
            } catch (_: OutOfMemoryError) {
                message = R.string.image_limit
            } catch (_: Exception) {
                message = R.string.operation_failed
            } finally {
                busy = false
            }
        }
    }
}
