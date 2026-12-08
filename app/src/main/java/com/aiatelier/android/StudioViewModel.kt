package com.aiatelier.android

import android.app.Application
import android.graphics.Bitmap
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

internal enum class ActivityStatus { RUNNING, COMPLETE, FAILED, CANCELLED }
internal data class UpscaleActivity(
    val startedAt: Long, val draftId: String, val name: String?, val quick: Boolean,
    val status: ActivityStatus = ActivityStatus.RUNNING, val resultId: String? = null,
    val error: Int? = null, val edits: Edits? = null, val hasCachedResult: Boolean = false,
    val removal: Boolean = false,
    val removalMethod: RemovalMethod? = null,
    val donor: DonorArea? = null,
    val highQuality: Boolean = false,
    val lamaContext: LamaContext = LamaContext.STANDARD,
    val elapsedMs: Long? = null,
    val texture: Boolean = false,
    val textureMs: Long? = null,
    val useEsrgan: Boolean = false,
    val connectPattern: Boolean = false,
    val upscaleOutput: UpscaleSize? = null,
    val detailStrength: Float? = null,
) {
    val textureRestoration get() = detailStrength != null || texture && connectPattern
    val legacyRemoval get() = removal && !highQuality
}

internal data class ModelStatus(val ready: Boolean, val partial: Boolean, val error: Int? = null)

internal class StudioViewModel(app: Application) : AndroidViewModel(app) {
    private val store = StudioStore(app)
    private val models = LocalModel.entries.associateWith { ModelStore(app, it) }
    private var modelJob: Job? = null
    private var modelStatuses by mutableStateOf(models.mapValues { (_, store) ->
        ModelStatus(store.installedFile() != null, store.hasPartialDownload())
    })
    var activeModel by mutableStateOf<LocalModel?>(null)
        private set
    var modelOperation by mutableStateOf<ModelOperation?>(null)
        private set
    suspend fun removalSelection(bitmap: Bitmap, geometry: MaskGeometry, point: MaskPoint, protect: Boolean) =
        withContext(Dispatchers.Default) {
            val model = models.getValue(LocalModel.CROP_SUBJECT).installedFile() ?: throw MissingModel()
            detectRemovalSelection(model, bitmap, geometry, point, protect) { coroutineContext.ensureActive() }
        }

    suspend fun cropSubject(bitmap: Bitmap) = withContext(Dispatchers.IO) {
        val model = models.getValue(LocalModel.CROP_SUBJECT).installedFile() ?: throw MissingModel()
        CropSubject.detect(model, bitmap)
    }

    suspend fun suggestSkinEdges(bitmap: Bitmap, geometry: MaskGeometry) = withContext(Dispatchers.IO) {
        val model = models.getValue(LocalModel.CROP_SUBJECT).installedFile() ?: throw MissingModel()
        suggestSkinEdgeStrokes(CropSubject.analyze(model, bitmap), geometry)
    }

    fun modelStatus(model: LocalModel) = modelStatuses.getValue(model)

    fun downloadModel(model: LocalModel) = modelWork(model, ModelStage.DOWNLOADING) { store, progress -> store.download(progress) }
    fun importModel(model: LocalModel, uri: Uri) = modelWork(model, ModelStage.IMPORTING) { store, progress ->
        store.import(uri, progress)
    }
    fun exportModel(model: LocalModel, uri: Uri) = modelWork(model, ModelStage.EXPORTING) { store, _ -> store.export(uri) }
    fun removeModel(model: LocalModel) = modelWork(model, ModelStage.REMOVING) { store, _ -> store.remove() }
    fun cancelModel() { modelJob?.cancel() }

    private fun modelWork(model: LocalModel, stage: ModelStage, run: suspend (ModelStore, (ModelOperation) -> Unit) -> Unit) {
        if (busy || modelOperation != null) return
        val modelStore = models.getValue(model)
        activeModel = model
        modelOperation = ModelOperation(stage)
        modelJob = viewModelScope.launch {
            var errorMessage: Int? = null
            try {
                withContext(Dispatchers.IO) {
                    run(modelStore) { operation -> Snapshot.withMutableSnapshot { modelOperation = operation } }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: InvalidModel) {
                errorMessage = R.string.model_invalid
            } catch (_: OutOfMemoryError) {
                errorMessage = R.string.image_limit
            } catch (_: Exception) {
                errorMessage = R.string.model_io_error
            } finally {
                modelStatuses = modelStatuses + (model to ModelStatus(
                    modelStore.installedFile() != null, modelStore.hasPartialDownload(), errorMessage))
                modelOperation = null
                activeModel = null
            }
        }
    }
    private val atelierPreferences = AtelierPreferences(app)
    var settings by mutableStateOf(atelierPreferences.read())
        private set

    fun updateSettings(value: AtelierSettings) {
        atelierPreferences.save(value)
        settings = value
    }
    private var offlineJob: Job? = null
    private val preferences = app.getSharedPreferences("upscale-activity", 0)
    val lastUpscaleChoice: String
        get() = preferences.getString("upscale_choice", DEFAULT_UPSCALE) ?: DEFAULT_UPSCALE

    fun rememberUpscaleChoice(choice: String) {
        preferences.edit().putString("upscale_choice", choice).apply()
    }
    var activities by mutableStateOf(emptyList<UpscaleActivity>())
        private set
    private var pendingActivity: Long? = null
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

    private val taskErrors = listOf(R.string.offline_storage_limit, R.string.offline_size_limit,
        R.string.image_limit, R.string.operation_failed, R.string.removal_empty, R.string.removal_area_limit,
        R.string.removal_donor_invalid) + PatternIssue.entries.map { it.label }

    init {
        work {
            val (storedDrafts, storedActivities) = withContext(Dispatchers.IO) {
                store.drafts() to loadActivities()
            }
            drafts = storedDrafts
            activities = storedActivities
        }
    }

    private fun loadActivities(): List<UpscaleActivity> = runCatching {
        val rows = org.json.JSONArray(preferences.getString("entries", "[]"))
        List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val status = ActivityStatus.valueOf(row.getString("status"))
            val id = row.getLong("time")
            val hasCache = status == ActivityStatus.COMPLETE && row.optString("result").isBlank() &&
                store.offlineFile(id).isFile
            if (status == ActivityStatus.RUNNING) store.offlineFile(id).delete()
            UpscaleActivity(id, row.getString("draft"), row.optString("name").ifBlank { null },
                row.getBoolean("quick"), if (status == ActivityStatus.RUNNING) ActivityStatus.CANCELLED else status,
                row.optString("result").ifBlank { null },
                taskErrors.firstOrNull { getApplication<Application>().resources.getResourceEntryName(it) == row.optString("error") },
                row.optJSONArray("edits")?.let(store::readEdits), hasCache, row.optBoolean("removal"),
                RemovalMethod.fromStored(row.optString("removalMethod")), DonorArea.fromJson(row.optJSONArray("donor")),
                row.optBoolean("highQuality"),
                LamaContext.entries.firstOrNull { it.name == row.optString("lamaContext") } ?: LamaContext.STANDARD,
                row.optLong("elapsedMs", -1).takeIf { it >= 0 }, row.optBoolean("texture"),
                row.optLong("textureMs", -1).takeIf { it >= 0 }, row.optBoolean("useEsrgan"),
                row.optBoolean("connectPattern"),
                row.optInt("outputWidth").takeIf { it > 0 }?.let { width ->
                    row.optInt("outputHeight").takeIf { it > 0 }?.let { UpscaleSize(width, it) }
                }, detailStrength = row.optDouble("detailStrength").toFloat().takeIf { it in 0.1f..1f })
        }
    }.getOrDefault(emptyList())

    private fun record(activity: UpscaleActivity) {
        val updated = listOf(activity) + activities.filterNot { it.startedAt == activity.startedAt }
        activities = updated.take(30)
        val expired = updated.drop(30).filter { it.hasCachedResult }
        if (expired.isNotEmpty()) viewModelScope.launch(Dispatchers.IO) {
            expired.forEach { store.offlineFile(it.startedAt).delete() }
        }
        val rows = org.json.JSONArray()
        activities.forEach {
            rows.put(org.json.JSONObject().put("time", it.startedAt).put("draft", it.draftId)
                .put("name", it.name).put("quick", it.quick).put("status", it.status.name).put("removal", it.removal)
                .put("removalMethod", it.removalMethod?.name)
                .put("donor", it.donor?.toJson())
                .put("highQuality", it.highQuality)
                .put("lamaContext", it.lamaContext.name)
                .put("elapsedMs", it.elapsedMs)
                .put("texture", it.texture).put("textureMs", it.textureMs)
                .put("useEsrgan", it.useEsrgan)
                .put("connectPattern", it.connectPattern).put("detailStrength", it.detailStrength?.toDouble())
                .put("outputWidth", it.upscaleOutput?.width).put("outputHeight", it.upscaleOutput?.height)
                .put("result", it.resultId).put("edits", it.edits?.let(store::writeEdits))
                .put("error", it.error?.let { resource -> getApplication<Application>().resources.getResourceEntryName(resource) }))
        }
        preferences.edit().putString("entries", rows.toString()).apply()
    }

    fun open(draft: Draft) { selected = draft }
    fun close() { selected = null }
    fun consumeMessage() { message = null }

    fun importPhoto(uri: Uri) = work {
        val draft = withContext(Dispatchers.IO) { store.importPhoto(uri) }
        drafts = listOf(draft) + drafts
        open(draft)
    }

    suspend fun upscalePlan(input: UpscaleSize, output: UpscaleSize) = withContext(Dispatchers.IO) {
        store.upscalePlan(input, output)
    }

    suspend fun checkUpscale(input: UpscaleSize, output: UpscaleSize) = withContext(Dispatchers.IO) {
        store.checkUpscale(input, output)
    }

    suspend fun upscalePreviewThumbnail(draft: Draft) = withContext(Dispatchers.IO) {
        store.upscalePreviewThumbnail(draft)
    }

    suspend fun upscalePreview(draft: Draft, plan: UpscalePlan, center: androidx.compose.ui.geometry.Offset) =
        withContext(Dispatchers.Default) {
            val model = checkNotNull(models.getValue(plan.output.modelFor(plan.input)).installedFile())
            val context = coroutineContext
            store.upscalePreview(draft, plan, model, center) { context.ensureActive() }
        }

    suspend fun patternSampleStatus(draft: Draft, donor: DonorArea, context: LamaContext): Int =
        withContext(Dispatchers.IO) {
            val job = coroutineContext
            try {
                store.checkPatternSample(draft, donor, context) { job.ensureActive() }
                R.string.removal_pattern_ready
            } catch (error: InvalidPattern) {
                error.issue.label
            } catch (error: CancellationException) {
                throw error
            } catch (_: EmptySelection) {
                R.string.removal_empty
            } catch (_: RemovalAreaLimit) {
                R.string.removal_area_limit
            } catch (_: OutOfMemoryError) {
                R.string.image_limit
            } catch (_: Exception) {
                R.string.preview_unavailable
            }
        }

    fun enhanceOffline(
        draft: Draft, removal: Boolean = false, donor: DonorArea? = null,
        lamaContext: LamaContext = LamaContext.STANDARD,
        texture: Boolean = false,
        useEsrgan: Boolean = false,
        connectPattern: Boolean = false,
        upscale: UpscalePlan? = null,
        detailStrength: Float? = null,
    ) {
        val required = if (detailStrength != null) LocalModel.ESRGAN else if (removal) LocalModel.LAMA else {
            val plan = requireNotNull(upscale)
            plan.error?.let { message = it; return }
            plan.output.modelFor(plan.input)
        }
        if (busy || modelOperation != null) return
        val model = models.getValue(required).installedFile()
        if (model == null) {
            modelStatuses = modelStatuses + (required to modelStatus(required).copy(ready = false))
            message = if (required == LocalModel.LAMA) R.string.model_lama_required else R.string.model_required
            return
        }
        val usePattern = removal && connectPattern
        val needsEsrgan = removal && texture && useEsrgan && !usePattern
        val esrgan = if (needsEsrgan) models.getValue(LocalModel.ESRGAN).installedFile() else null
        if (needsEsrgan && esrgan == null) {
            modelStatuses = modelStatuses + (LocalModel.ESRGAN to modelStatus(LocalModel.ESRGAN).copy(ready = false))
            message = R.string.model_esrgan_required
            return
        }
        discardOffline()
        val time = maxOf(System.currentTimeMillis(), (activities.maxOfOrNull { it.startedAt } ?: 0) + 1)
        val activity = UpscaleActivity(time, draft.id, draft.name, quick = false, edits = draft.history.current,
            removal = removal, donor = donor, highQuality = removal, lamaContext = lamaContext, texture = texture,
            useEsrgan = needsEsrgan, connectPattern = usePattern, upscaleOutput = upscale?.output,
            detailStrength = detailStrength)
        record(activity)
        busy = true
        offlineJob = viewModelScope.launch {
            var file: java.io.File? = null
            var finished = activity.copy(status = ActivityStatus.FAILED)
            try {
                val candidate = withContext(Dispatchers.Default) {
                    val context = coroutineContext
                    val output = store.offlineFile(activity.startedAt)
                    file = output
                    val progress: (Int, Int) -> Unit = { done, total ->
                        context.ensureActive()
                        if (total > 0) Snapshot.withMutableSnapshot { offlineProgress = done to total }
                    }
                    if (removal) store.removeOffline(draft, output, donor.takeIf { texture || usePattern },
                        model, lamaContext, texture, esrgan, usePattern, progress, detailStrength)
                    else store.enhanceOffline(draft, output, model, requireNotNull(upscale), progress)
                }
                offlineResult = candidate
                pendingActivity = activity.startedAt
                finished = activity.copy(status = ActivityStatus.COMPLETE, hasCachedResult = true,
                    removalMethod = candidate.origin?.removalMethod, elapsedMs = candidate.origin?.elapsedMs,
                    textureMs = candidate.origin?.textureMs)
            } catch (error: CancellationException) {
                finished = activity.copy(status = ActivityStatus.CANCELLED)
                throw error
            } catch (_: OfflineStorageLimit) {
                message = R.string.offline_storage_limit
            } catch (_: EmptySelection) {
                message = R.string.removal_empty
            } catch (_: RemovalAreaLimit) {
                message = R.string.removal_area_limit
            } catch (error: InvalidPattern) {
                message = error.issue.label
            } catch (_: MissingModel) {
                message = R.string.skin_edge_model_required
            } catch (_: ImageLimit) {
                message = R.string.offline_size_limit
            } catch (_: OutOfMemoryError) {
                message = R.string.image_limit
            } catch (_: Exception) {
                message = R.string.operation_failed
            } finally {
                if (offlineResult == null) file?.delete()
                record(if (finished.status == ActivityStatus.FAILED) finished.copy(error = message) else finished)
                offlineProgress = null
                busy = false
            }
        }
    }

    fun expandOffline(draft: Draft, expansion: Expansion, mirrored: Boolean = false) {
        if (busy || modelOperation != null) return
        val required = LocalModel.LAMA
        val model = models.getValue(required).installedFile()
        if (model == null) {
            modelStatuses = modelStatuses + (required to modelStatus(required).copy(ready = false))
            message = R.string.model_lama_required
            return
        }
        val previous = offlineResult
        busy = true
        offlineJob = viewModelScope.launch {
            var file: java.io.File? = null
            try {
                offlineResult = withContext(Dispatchers.IO) {
                    val context = coroutineContext
                    val output = store.offlineFile().also { file = it }
                    store.expandOffline(draft, output, model, expansion, mirrored) { context.ensureActive() }
                }
                previous?.file?.delete()
            } catch (error: CancellationException) {
                throw error
            } catch (_: OfflineStorageLimit) {
                message = R.string.offline_storage_limit
            } catch (_: ImageLimit) {
                message = R.string.offline_size_limit
            } catch (_: OutOfMemoryError) {
                message = R.string.image_limit
            } catch (_: MissingModel) {
                message = R.string.skin_edge_model_required
            } catch (_: Exception) {
                message = R.string.operation_failed
            } finally {
                if (offlineResult?.file != file) file?.delete()
                busy = false
            }
        }
    }

    fun cancelOffline() { offlineJob?.cancel() }

    fun discardOffline() {
        cancelOffline()
        if (pendingActivity == null) offlineResult?.file?.delete()
        offlineResult = null
        pendingActivity = null
    }

    private val inlineAiRedo = mutableMapOf<String, String>()

    fun aiEditSource(result: Draft): Draft? {
        val origin = result.origin?.takeIf { it.inlineEdit } ?: return null
        return drafts.firstOrNull { it.id == origin.draftId && it.history.current == origin.edits }
    }

    fun aiEditRedo(source: Draft): Draft? {
        val id = inlineAiRedo[source.id] ?: return null
        return drafts.firstOrNull { it.id == id && aiEditSource(it)?.id == source.id }
    }

    fun undoAiEdit(result: Draft, source: Draft) {
        inlineAiRedo[source.id] = result.id
        open(source)
    }

    fun redoAiEdit(source: Draft, result: Draft) {
        inlineAiRedo.remove(source.id)
        open(result)
    }

    fun applyOffline(inline: Boolean = false, onApplied: () -> Unit) = work {
        val current = offlineResult ?: return@work
        val source = selected.takeIf { inline }
        val saved = current.savedDraft
        val origin = current.origin?.let { if (source == null) it else it.copy(
            inlineEdit = true,
            edits = if (it.removalMethod == null) it.edits else source.history.current,
        ) }
        val draft = saved ?: withContext(Dispatchers.IO) { store.importAi(current.file, origin) }
        if (saved == null) {
            drafts = listOf(draft) + drafts
            activities.firstOrNull { it.startedAt == pendingActivity }?.let {
                record(it.copy(resultId = draft.id, hasCachedResult = false))
            }
            withContext(Dispatchers.IO) { current.file.delete() }
            discardOffline()
        }
        if (source != null) inlineAiRedo.remove(source.id)
        open(draft)
        onApplied()
    }

    fun reviewCached(item: UpscaleActivity, onReady: () -> Unit) = work {
        if (pendingActivity != item.startedAt || offlineResult == null) {
            val original = drafts.firstOrNull { it.id == item.draftId }
            val method = if (item.removal) item.removalMethod ?: RemovalMethod.UNRECORDED else null
            val origin = item.edits?.let { ResultOrigin(item.draftId, it, item.quick, method, item.elapsedMs, item.textureMs) }
            val file = withContext(Dispatchers.IO) { store.offlineFile(item.startedAt) }
            if (!file.isFile) {
                record(item.copy(hasCachedResult = false))
                message = R.string.result_unavailable
                return@work
            }
            offlineResult = withContext(Dispatchers.IO) { store.reviewFile(file, origin, original) }
            pendingActivity = item.startedAt
        }
        onReady()
    }

    fun reviewSaved(draft: Draft) = work {
        val original = drafts.firstOrNull { it.id == draft.origin?.draftId }
        val result = withContext(Dispatchers.IO) { store.savedReview(draft, original) }
        // Keep a pending result available from Activity while reviewing a saved image.
        savedReview = result
    }

    var savedReview by mutableStateOf<OfflineResult?>(null)
        private set

    fun closeSavedReview() { savedReview = null }

    fun editSavedReview(onOpened: () -> Unit) {
        val draft = savedReview?.savedDraft ?: return
        closeSavedReview()
        open(draft)
        onOpened()
    }

    override fun onCleared() {
        discardOffline()
        super.onCleared()
    }

    fun update(history: History, onSaved: () -> Unit = {}) {
        val current = selected ?: return
        if (current.history == history) {
            onSaved()
            return
        }
        work {
            val changed = current.copy(history = history, updatedAt = System.currentTimeMillis())
            withContext(Dispatchers.IO) { store.save(changed) }
            inlineAiRedo.remove(current.id)
            drafts = listOf(changed) + drafts.filterNot { it.id == changed.id }
            if (selected?.id == changed.id) {
                selected = changed
                onSaved()
            }
        }
    }

    fun rename(draft: Draft, name: String) = work {
        val changed = draft.copy(name = name.trim(), updatedAt = System.currentTimeMillis())
        withContext(Dispatchers.IO) { store.save(changed) }
        drafts = listOf(changed) + drafts.filterNot { it.id == draft.id }
        if (selected?.id == draft.id) selected = changed
    }

    suspend fun editedThumbnail(draft: Draft) = withContext(Dispatchers.IO) {
        val source = store.thumbnail(draft)
        var rendered: android.graphics.Bitmap? = null
        try {
            store.renderDraftEdits(draft, source, draft.history.current).also { rendered = it }
        } finally {
            if (source !== rendered) source.recycle()
        }
    }

    suspend fun thumbnail(draft: Draft) = withContext(Dispatchers.IO) { store.thumbnail(draft) }
    suspend fun regionImage(draft: Draft, edits: Edits) = withContext(Dispatchers.IO) { store.regionImage(draft, edits) }

    fun renderDraftPreview(draft: Draft, bitmap: Bitmap) = store.renderDraftEdits(draft, bitmap, draft.history.current)

    suspend fun renderStudioPreview(draft: Draft, bitmap: Bitmap, edits: Edits) =
        withContext(Dispatchers.Default) {
            store.renderDraftEdits(draft, bitmap, edits, check = { ensureActive() })
        }

    suspend fun preview(draft: Draft) = withContext(Dispatchers.IO) { store.preview(draft).bitmap }
    suspend fun canReduceExport(draft: Draft, result: OfflineResult?) =
        withContext(Dispatchers.IO) { store.requiresReducedExport(draft, result?.file) }

    suspend fun exportSize(draft: Draft, format: ExportFormat, result: OfflineResult?, reduce: Boolean) =
        withContext(Dispatchers.IO) { store.exportSize(draft, format, result?.file, reduce) }

    fun gallery(draft: Draft, format: ExportFormat, quality: Int, result: OfflineResult? = null, reduce: Boolean = false) = work {
        withContext(Dispatchers.IO) { store.saveToGallery(draft, format, quality, result?.file, reduce) }
        message = R.string.saved
    }

    fun document(id: String, format: ExportFormat, uri: Uri, quality: Int, resultPath: String? = null, reduce: Boolean = false) = work {
        withContext(Dispatchers.IO) {
            val result = if (resultPath == null) null else {
                listOfNotNull(offlineResult, savedReview).firstOrNull { it.file.path == resultPath }
                    ?: error("Missing result")
            }
            val draft = if (result != null) Draft(id) else {
                store.drafts().firstOrNull { it.id == id } ?: error("Missing draft")
            }
            store.saveToDocument(draft, format, uri, quality, result?.file, reduce)
        }
        message = R.string.saved
    }

    fun share(draft: Draft, format: ExportFormat, quality: Int, result: OfflineResult? = null, reduce: Boolean = false, openChooser: (Uri) -> Unit) = work {
        val uri = withContext(Dispatchers.IO) { store.share(draft, format, quality, result?.file, reduce) }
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
            } catch (_: MissingModel) {
                message = R.string.skin_edge_model_required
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

