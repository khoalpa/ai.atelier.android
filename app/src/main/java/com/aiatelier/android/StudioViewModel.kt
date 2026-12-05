package com.aiatelier.android

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class StudioViewModel(app: Application) : AndroidViewModel(app) {
    private val store = StudioStore(app)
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

    fun applyAi(file: java.io.File) = work {
        val draft = withContext(Dispatchers.IO) { store.importAi(file) }
        drafts = listOf(draft) + drafts
        open(draft)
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
