package com.aiatelier.android

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

import android.graphics.Bitmap
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType

internal data class OfflineResult(
    val original: Bitmap?, val enhanced: Bitmap, val file: java.io.File,
    val width: Int, val height: Int, val inputWidth: Int, val inputHeight: Int,
    val originalRegion: RegionImage?, val origin: ResultOrigin? = null, val savedDraft: Draft? = null,
)

@Composable
internal fun OfflineScreen(
    studio: StudioViewModel, draft: Draft?, result: OfflineResult?, onApply: () -> Unit, onModel: () -> Unit,
    fullscreen: Boolean, setFullscreen: (Boolean) -> Unit,
    scale: PhotoScale, selectScale: (PhotoScale) -> Unit, anchor: Offset, moveAnchor: (Offset) -> Unit,
    removal: Boolean = false,
    retry: UpscaleActivity?,
    lamaContext: LamaContext, onLamaContext: (LamaContext) -> Unit,
    restoreTexture: Boolean, onRestoreTexture: (Boolean) -> Unit,
    useEsrgan: Boolean, onUseEsrgan: (Boolean) -> Unit,
    connectPattern: Boolean, onConnectPattern: (Boolean) -> Unit,
) {
    var showOriginal by rememberSaveable(result?.file?.path) { mutableStateOf(false) }
    val original = showOriginal && result?.original != null
    if (result != null) {
        val label = stringResource(if (original) R.string.compare_before else R.string.compare_after)
        PhotoWorkspace(fullscreen, setFullscreen, scale, selectScale, image = { viewport ->
            OfflineResultImage(result, original, label, viewport, scale, anchor, moveAnchor)
        }, zoomTarget = PhotoZoomTarget(result.zoomSize(original), anchor, moveAnchor),
            toolTitle = if (result.savedDraft == null && draft != null) {
            if (removal) R.string.removal_title else R.string.ai_enhance
        } else null, compare = {
            if (result.original != null) {
                val comparison = if (original) R.string.compare_after else R.string.compare_before
                AtelierAction(ActionIcon.Compare, comparison, selected = original) { showOriginal = !original }
            }
        }, footer = {
            val icon = if (result.savedDraft == null) ActionIcon.Check else ActionIcon.Folder
            val labelId = if (result.savedDraft == null) R.string.ai_apply_new else R.string.open_draft
            AtelierAction(icon, labelId, emphasis = true, onClick = onApply, enabled = !studio.busy)
        }) {
            Text(stringResource(R.string.pixel_dimensions,
                if (original) result.inputWidth else result.width,
                if (original) result.inputHeight else result.height),
                Modifier.align(Alignment.CenterHorizontally))
            result.origin?.removalMethod?.let { method ->
                Text(stringResource(R.string.removal_method_used, stringResource(method.label)),
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            result.origin?.elapsedMs?.let { elapsed ->
                Text(stringResource(R.string.removal_elapsed, elapsed / 1000.0),
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            result.origin?.textureMs?.let { elapsed ->
                val applied = result.origin.removalMethod in setOf(RemovalMethod.LAMA_TEXTURE,
                    RemovalMethod.LAMA_ADAPTIVE_TEXTURE, RemovalMethod.LAMA_ESRGAN, RemovalMethod.LAMA_ADAPTIVE_ESRGAN,
                    RemovalMethod.LAMA_PATTERN)
                Text(stringResource(if (applied) R.string.removal_texture_elapsed else R.string.removal_texture_skipped,
                    elapsed / 1000.0), modifier = Modifier.align(Alignment.CenterHorizontally),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else if (draft == null) {
        Text(stringResource(R.string.offline_choose_image), Modifier.padding(12.dp))
    } else {
        UpscaleControls(studio, draft, onModel, removal, retry,
            lamaContext, onLamaContext, restoreTexture, onRestoreTexture, useEsrgan, onUseEsrgan,
            connectPattern, onConnectPattern, fullscreen, setFullscreen, scale, selectScale, anchor, moveAnchor)
    }
}

internal fun OfflineResult.zoomSize(original: Boolean): IntSize =
    if (original) IntSize(inputWidth, inputHeight) else IntSize(width, height)

@Composable
internal fun OfflineResultImage(
    result: OfflineResult, original: Boolean, label: String, viewport: Modifier,
    scale: PhotoScale, anchor: Offset, moveAnchor: (Offset) -> Unit,
) {
    if (scale != PhotoScale.FIT) {
        if (original && result.originalRegion != null) {
            RegionViewport(result.originalRegion, label, anchor, moveAnchor, viewport, scale.factor, preview = result.original)
        } else if (original && result.original != null) {
            PixelImage(result.original, label, anchor, moveAnchor, viewport, scale.factor)
        } else {
            val source by produceState<RegionImage?>(null, result.file) {
                value = imageOrNull { withContext(Dispatchers.IO) {
                    RegionImage(result.file, Edits(), correctExif = false)
                } }
            }
            val image = source
            if (image != null) {
                RegionViewport(image, label, anchor, moveAnchor, viewport, scale.factor, preview = result.enhanced)
            } else {
                Box(viewport, contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.offline_zoom_unavailable), color = Color.White)
                }
            }
        }
    } else {
        Image(
            (if (original) result.original ?: result.enhanced else result.enhanced).asImageBitmap(),
            label, viewport, contentScale = photoFit(result.zoomSize(original)),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpscaleControls(
    studio: StudioViewModel, draft: Draft, onModel: () -> Unit, removal: Boolean,
    retry: UpscaleActivity?,
    lamaContext: LamaContext, onLamaContext: (LamaContext) -> Unit,
    restoreTexture: Boolean, onRestoreTexture: (Boolean) -> Unit,
    useEsrgan: Boolean, onUseEsrgan: (Boolean) -> Unit,
    connectPattern: Boolean, onConnectPattern: (Boolean) -> Unit,
    fullscreen: Boolean, setFullscreen: (Boolean) -> Unit,
    scale: PhotoScale, selectScale: (PhotoScale) -> Unit, anchor: Offset, moveAnchor: (Offset) -> Unit,
) {
    var manualDonor by rememberSaveable(draft.id) { mutableStateOf(false) }
    var donor by rememberSaveable(draft.id) { mutableStateOf<DonorArea?>(null) }
    var advanced by rememberSaveable(draft.id) {
        mutableStateOf(lamaContext != LamaContext.STANDARD || restoreTexture || connectPattern)
    }
    val patternMode = removal && connectPattern
    val sampleStatus by key(draft, donor, lamaContext, patternMode) {
        produceState<Int?>(null) {
            val sample = donor
            if (patternMode && sample != null) value = studio.patternSampleStatus(draft, sample, lamaContext)
        }
    }
    val sampleError = patternMode && sampleStatus != null && sampleStatus != R.string.removal_pattern_ready
    val geometry by produceState<MaskGeometry?>(null, draft, removal) {
        if (removal) value = imageOrNull {
            val source = studio.regionImage(draft, Edits())
            MaskGeometry(source.width, source.height, draft.history.current)
        }
    }
    val preview by produceState<Bitmap?>(null, draft, removal) {
        value = imageOrNull {
            val source = if (removal) studio.preview(draft) else studio.thumbnail(draft)
            try {
                withContext(Dispatchers.IO) { studio.renderDraftPreview(draft, source) }
            } finally {
                // The thumbnail may also be the rendered result for an unedited draft.
                if (draft.history.current != Edits()) source.recycle()
            }
        }
    }
    val region by key(draft) {
        produceState<RegionImage?>(null) {
            value = imageOrNull { studio.regionImage(draft, draft.history.current) }
        }
    }
    var panSample by rememberSaveable(draft.id) { mutableStateOf(false) }
    val sampleEnabled = removal && (connectPattern || manualDonor && restoreTexture && !useEsrgan)
    val mask: @Composable ((IntSize) -> MaskWindow) -> Unit = { window ->
        val image = geometry
        if (image != null) {
            SelectionOverlay(image, draft.history.current.mask, true, false, false, 0f, window) {}
            if (sampleEnabled) {
                DonorOverlay(donor, !studio.busy && (scale == PhotoScale.FIT || !panSample), window, invalid = sampleError) { donor = it }
            }
        }
    }
    val label = stringResource(R.string.edited)
    val upscale = if (removal) null else rememberUpscaleOptions(studio, draft, retry, onModel, moveAnchor)
    PhotoWorkspace(fullscreen, setFullscreen, scale, selectScale, image = { viewport ->
        val image = region
        if (scale != PhotoScale.FIT && image != null) {
            RegionViewport(image, label, anchor, moveAnchor, viewport, scale.factor, pan = !sampleEnabled || panSample, preview = preview) { x, y ->
                mask { pixelMaskWindow(x, y, scale.factor) }
            }
        } else {
            Box(viewport, contentAlignment = Alignment.Center) {
                if (scale != PhotoScale.FIT) {
                    Text(stringResource(R.string.offline_zoom_unavailable), color = Color.White)
                } else {
                    val bitmap = preview
                    val imageGeometry = geometry
                    if (bitmap != null) {
                        val fit = image?.let { photoFit(IntSize(it.width, it.height)) } ?: ContentScale.Fit
                        Image(bitmap.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = fit)
                        if (imageGeometry != null) mask {
                            fitMaskWindow(it, IntSize(bitmap.width, bitmap.height), imageGeometry)
                        }
                    }
                }
            }
        }
    }, zoomTarget = region?.let { PhotoZoomTarget(IntSize(it.width, it.height), anchor, moveAnchor) },
        toolTitle = if (removal) R.string.removal_title else R.string.ai_enhance, compare = {
        if (sampleEnabled && scale != PhotoScale.FIT) {
            AtelierAction(ActionIcon.Pan, R.string.mask_pan, selected = panSample) { panSample = !panSample }
        }
    }, footer = {
        if (!studio.busy) upscale?.footer?.invoke()
        else if (removal) AtelierAction(ActionIcon.Close, R.string.cancel, onClick = studio::cancelOffline)
    }) {
        if (studio.busy && !removal) {
            UpscaleProgress(studio)
        } else if (studio.busy) {
            val progress = studio.offlineProgress
            if (progress == null || progress.second == 0) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.offline_preparing))
            } else {
                LinearProgressIndicator(progress = { progress.first.toFloat() / progress.second },
                    modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.offline_progress, progress.first, progress.second))
            }
        } else if (removal) {
            if (retry?.legacyRemoval == true) {
                Text(stringResource(R.string.removal_legacy_review), color = MaterialTheme.colorScheme.primary)
            }
            Text(stringResource(R.string.removal_lama_description))
            if (!studio.modelStatus(LocalModel.LAMA).ready || studio.activeModel == LocalModel.LAMA) {
                ModelControls(studio, LocalModel.LAMA)
            } else {
                AtelierAction(ActionIcon.Sliders, if (advanced) R.string.removal_hide_options else R.string.removal_options, selected = advanced,
                    onClick = { advanced = !advanced })
                if (advanced) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LamaContext.entries.forEach { context ->
                            FilterChip(lamaContext == context, { onLamaContext(context) },
                                label = { Text(stringResource(context.label)) })
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AtelierAction(ActionIcon.Texture, R.string.removal_restore_texture, selected = restoreTexture) {
                            onRestoreTexture(!restoreTexture)
                            onConnectPattern(false)
                        }
                        AtelierAction(ActionIcon.Pattern, R.string.removal_connect_pattern, selected = connectPattern) {
                            onConnectPattern(!connectPattern)
                            onRestoreTexture(false)
                        }
                    }
                    if (connectPattern) {
                        Text(stringResource(R.string.removal_pattern_hint))
                        if (donor != null) {
                            if (sampleStatus == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(stringResource(sampleStatus ?: R.string.removal_pattern_checking),
                                color = if (sampleError) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (restoreTexture && !connectPattern) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!useEsrgan, { onUseEsrgan(false) },
                                label = { Text(stringResource(R.string.removal_texture_patches)) })
                            FilterChip(useEsrgan, { onUseEsrgan(true) },
                                label = { Text(stringResource(R.string.model_esrgan_name)) })
                        }
                    }
                    if (restoreTexture && !useEsrgan && !connectPattern) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!manualDonor, { manualDonor = false },
                                label = { Text(stringResource(R.string.removal_donor_auto)) })
                            FilterChip(manualDonor, { manualDonor = true },
                                label = { Text(stringResource(R.string.removal_donor_manual)) })
                        }
                        if (manualDonor) Text(stringResource(R.string.removal_texture_donor_hint))
                    }
                }
                if (restoreTexture && useEsrgan && !connectPattern &&
                        (!studio.modelStatus(LocalModel.ESRGAN).ready || studio.activeModel == LocalModel.ESRGAN)) {
                        ModelControls(studio, LocalModel.ESRGAN)
                    } else AtelierAction(ActionIcon.RemoveObject, R.string.removal_title, emphasis = true,
                               enabled = studio.modelOperation == null && when {
                        connectPattern -> sampleStatus == R.string.removal_pattern_ready && geometry != null
                        restoreTexture && !useEsrgan && manualDonor -> donor != null && geometry != null
                        else -> true
                    },
                        onClick = {
                        studio.enhanceOffline(draft, removal = true,
                            donor = donor.takeIf { connectPattern || restoreTexture && manualDonor && !useEsrgan },
                            lamaContext = lamaContext, texture = restoreTexture, useEsrgan = useEsrgan,
                            connectPattern = connectPattern)
                    })
            }
        }
        if (!removal) {
            upscale?.controls?.invoke()
        }
    }
}

private const val CUSTOM_UPSCALE = "custom"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberUpscaleOptions(
    studio: StudioViewModel, draft: Draft, retry: UpscaleActivity? = null,
    onModel: () -> Unit, moveAnchor: (Offset) -> Unit,
): UpscaleOptions {
    val input by key(draft) {
        produceState<UpscaleSize?>(null) {
            value = imageOrNull {
                val image = studio.regionImage(draft, draft.history.current)
                UpscaleSize(image.width, image.height)
            } ?: UpscaleSize(0, 0)
        }
    }
    val source = input
    if (source == null) return UpscaleOptions({ LinearProgressIndicator(Modifier.fillMaxWidth()) })
    if (source.width <= 0 || source.height <= 0) {
        return UpscaleOptions({ Text(stringResource(R.string.preview_unavailable)) })
    }
    val previous = retry?.upscaleOutput
    val initialChoice = when {
        previous != null -> upscalePresets.firstOrNull { source.scaled(it.toDouble()) == previous } ?: CUSTOM_UPSCALE
        retry != null -> DEFAULT_UPSCALE
        else -> studio.lastUpscaleChoice
    }
    val defaultSize = previous ?: source.scaled((initialChoice.toDoubleOrNull() ?: DEFAULT_UPSCALE.toDouble()))
    var choice by rememberSaveable(draft.id, retry?.startedAt, source) { mutableStateOf(initialChoice) }
    var width by rememberSaveable(draft.id, retry?.startedAt, source) { mutableStateOf(defaultSize.width.toString()) }
    var height by rememberSaveable(draft.id, retry?.startedAt, source) { mutableStateOf(defaultSize.height.toString()) }
    var lock by rememberSaveable(draft.id, retry?.startedAt, source) {
        mutableStateOf(previous == null || source.scaled(defaultSize.width.toDouble() / source.width).height == defaultSize.height)
    }
    val primary = listOf("1.5", "2", "3", "4")
    var more by rememberSaveable(draft.id) { mutableStateOf(choice !in primary) }
    var preview by remember { mutableStateOf(false) }

    fun updateWidth(text: String) {
        width = text
        if (lock) height = text.toIntOrNull()?.let { source.scaled(it.toDouble() / source.width).height.toString() }.orEmpty()
    }
    fun updateHeight(text: String) {
        height = text
        if (lock) width = text.toIntOrNull()?.let { source.scaled(it.toDouble() / source.height).width.toString() }.orEmpty()
    }
    fun choose(value: String) {
        choice = value
        studio.rememberUpscaleChoice(value)
    }

    val target = if (choice == CUSTOM_UPSCALE) {
        UpscaleSize(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
    } else source.scaled(choice.toDoubleOrNull() ?: DEFAULT_UPSCALE.toDouble())
    val valid = target.validFor(source)
    val model = target.modelFor(source).takeIf { valid }
    val installed = model != null && studio.modelStatus(model).ready
    val downloadRequest = remember(model) { mutableStateOf(false) }
    val evaluated by key(source, target, studio.modelOperation, studio.busy) {
        produceState<UpscaleCheck?>(null) {
            if (valid && !studio.busy && studio.modelOperation == null) value = studio.checkUpscale(source, target)
        }
    }
    val assessment = evaluated
    val plan = assessment?.plan?.takeIf { it.error == null }
    return UpscaleOptions(controls = controls@{
        val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
        fun localized(factor: String) = java.text.NumberFormat.getNumberInstance(locale).format(factor.toDouble())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            primary.forEach { factor ->
                FilterChip(choice == factor, { choose(factor) }, label = {
                    Text(stringResource(R.string.upscale_factor, localized(factor)))
                }, enabled = studio.modelOperation == null)
            }
            FilterChip(more || choice !in primary, { more = !more }, label = {
                Text(stringResource(R.string.upscale_more))
            })
        }
        if (more) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            upscalePresets.filterNot { it in primary }.forEach { factor ->
                FilterChip(choice == factor, { choose(factor) }, label = {
                    Text(stringResource(R.string.upscale_factor, localized(factor)))
                }, enabled = studio.modelOperation == null)
            }
            FilterChip(choice == CUSTOM_UPSCALE, { choose(CUSTOM_UPSCALE) },
                label = { Text(stringResource(R.string.upscale_custom)) }, enabled = studio.modelOperation == null)
        }
        if (choice == CUSTOM_UPSCALE) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(width, { if (it.length <= 6 && it.all(Char::isDigit)) updateWidth(it) },
                    Modifier.weight(1f), label = { Text(stringResource(R.string.upscale_width)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = studio.modelOperation == null)
                OutlinedTextField(height, { if (it.length <= 6 && it.all(Char::isDigit)) updateHeight(it) },
                    Modifier.weight(1f), label = { Text(stringResource(R.string.upscale_height)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = studio.modelOperation == null)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val label = stringResource(R.string.upscale_lock_ratio)
                Switch(lock, {
                    lock = it
                    if (it) updateWidth(width)
                }, modifier = Modifier.semantics { contentDescription = label }, enabled = studio.modelOperation == null)
                Text(label)
            }
        }
        if (model == null) {
            Text(stringResource(R.string.upscale_custom_range), color = MaterialTheme.colorScheme.error)
            return@controls
        }
        val mp = java.text.NumberFormat.getNumberInstance(locale).apply {
            maximumFractionDigits = 1
            minimumFractionDigits = 1
        }.format(target.width.toLong() * target.height / 1_000_000.0)
        Text(stringResource(R.string.upscale_output_summary, source.width, source.height, target.width, target.height, mp))
        Text(stringResource(R.string.upscale_model_used, stringResource(model.title)),
            style = MaterialTheme.typography.bodySmall)
        if (target.width > source.width * 4L || target.height > source.height * 4L) {
            Text(stringResource(R.string.upscale_above_native), style = MaterialTheme.typography.bodySmall)
        }
        assessment?.plan?.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        assessment?.suggestedFactor?.let { factor ->
            TextButton(onClick = { choose(factor) }) { Text(stringResource(R.string.upscale_use_suggestion, localized(factor))) }
        }
        if (!installed || studio.activeModel == model) {
            key(model) { ModelControls(studio, model, downloadRequest) }
        } else {
            AtelierAction(ActionIcon.Info, R.string.model_info, onClick = onModel)
        }
        if (preview && plan != null && installed) {
            UpscalePreviewDialog(studio, draft, plan, moveAnchor) { preview = false }
        }
    }, footer = {
        if (model != null && !installed) {
            FilledTonalButton(enabled = studio.modelOperation == null, onClick = { downloadRequest.value = true }) {
                Text(stringResource(R.string.upscale_download_model))
            }
        } else {
            TextButton(enabled = plan != null && installed, onClick = { preview = true }) {
                Text(stringResource(R.string.upscale_preview))
            }
            FilledTonalButton(enabled = plan != null && installed,
                onClick = { plan?.let { studio.enhanceOffline(draft, upscale = it) } }) {
                Text(stringResource(R.string.upscale_run))
            }
        }
    })
}

internal class UpscaleOptions(
    val controls: @Composable () -> Unit,
    val footer: @Composable () -> Unit = {},
)

@Composable
internal fun UpscaleProgress(studio: StudioViewModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val progress = studio.offlineProgress
            if (progress == null || progress.second == 0) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.offline_preparing))
            } else {
                LinearProgressIndicator(progress = { progress.first.toFloat() / progress.second },
                    modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.offline_progress, progress.first, progress.second))
            }
        }
        AtelierAction(ActionIcon.Close, R.string.cancel, onClick = studio::cancelOffline)
    }
}

@Composable
internal fun DonorOverlay(
    selected: DonorArea?, enabled: Boolean, window: (IntSize) -> MaskWindow, invalid: Boolean = false,
    geometry: MaskGeometry? = null,
    update: (DonorArea) -> Unit,
) {
    var drag by remember { mutableStateOf<DonorArea?>(null) }
    val currentWindow by rememberUpdatedState(window)
    val currentUpdate by rememberUpdatedState(update)
    val label = stringResource(R.string.removal_donor_manual)
    val pointer = if (enabled) Modifier.pointerInput(geometry) {
        var start = Offset.Zero
        detectDragGestures(onDragStart = { start = it; drag = null }, onDragCancel = { drag = null },
            onDragEnd = {
                drag?.let { if (it.right > it.left && it.bottom > it.top) currentUpdate(it) }
                drag = null
            }) { change, _ ->
            change.consume()
            val viewport = currentWindow(size)
            val clip = viewport.clip
            if (clip.contains(start) && clip.width > 0f && clip.height > 0f) {
                val end = change.position
                val origin = if (geometry == null) clip.topLeft else viewport.origin
                val width = geometry?.let { it.width * viewport.scaleX } ?: clip.width
                val height = geometry?.let { it.height * viewport.scaleY } ?: clip.height
                fun x(value: Float) = ((value.coerceIn(clip.left, clip.right) - origin.x) / width).coerceIn(0f, 1f)
                fun y(value: Float) = ((value.coerceIn(clip.top, clip.bottom) - origin.y) / height).coerceIn(0f, 1f)
                drag = DonorArea(x(minOf(start.x, end.x)), y(minOf(start.y, end.y)),
                    x(maxOf(start.x, end.x)), y(maxOf(start.y, end.y)))
            }
        }
    } else Modifier
    val outline = if (invalid && drag == null) MaterialTheme.colorScheme.error else Color(0xFF56D9F0)
    Canvas(Modifier.fillMaxSize().then(pointer).semantics { contentDescription = label }) {
        val area = (if (enabled) drag else null) ?: selected ?: return@Canvas
        val viewport = window(IntSize(size.width.toInt(), size.height.toInt()))
        val clip = viewport.clip
        val origin = if (geometry == null) clip.topLeft else viewport.origin
        val width = geometry?.let { it.width * viewport.scaleX } ?: clip.width
        val height = geometry?.let { it.height * viewport.scaleY } ?: clip.height
        val topLeft = origin + Offset(area.left * width, area.top * height)
        val dimensions = androidx.compose.ui.geometry.Size((area.right - area.left) * width,
            (area.bottom - area.top) * height)
        clipRect(clip.left, clip.top, clip.right, clip.bottom) {
            drawRect(outline.copy(alpha = 0.25f), topLeft, dimensions)
            drawRect(outline, topLeft, dimensions, style = Stroke(2.dp.toPx()))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ViewScale(scale: PhotoScale, select: (PhotoScale) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AtelierAction(ActionIcon.Fit, R.string.offline_fit, selected = scale == PhotoScale.FIT) {
            select(PhotoScale.FIT)
        }
        FilterChip(selected = scale == PhotoScale.ACTUAL, onClick = { select(PhotoScale.ACTUAL) },
            label = { Text(stringResource(R.string.photo_zoom_100)) })
        FilterChip(selected = scale == PhotoScale.DOUBLE, onClick = { select(PhotoScale.DOUBLE) },
            label = { Text(stringResource(R.string.photo_zoom_200)) })
    }
}

@Composable
private fun PixelImage(
    bitmap: Bitmap, label: String, anchor: Offset, move: (Offset) -> Unit, modifier: Modifier, zoom: Float,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Canvas(modifier.pixelPan(bitmap.width, bitmap.height, anchor, move, zoom)
        .semantics { contentDescription = label }) {
        val x = pixelAxis(bitmap.width, size.width.toInt(), anchor.x, zoom)
        val y = pixelAxis(bitmap.height, size.height.toInt(), anchor.y, zoom)
        if (x.length > 0 && y.length > 0) {
            val crop = IntSize(x.length, y.length)
            drawImage(image, IntOffset(x.source, y.source), crop, IntOffset(x.destination, y.destination),
                IntSize((x.length * zoom).roundToInt(), (y.length * zoom).roundToInt()),
                filterQuality = FilterQuality.None)
        }
    }
}

@Composable
internal fun RegionViewport(
    image: RegionImage, label: String, anchor: Offset, move: (Offset) -> Unit, modifier: Modifier, zoom: Float,
    pan: Boolean = true,
    preview: Bitmap? = null,
    overlay: (@Composable (PixelAxis, PixelAxis) -> Unit)? = null,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val x = pixelAxis(image.width, size.width, anchor.x, zoom)
    val y = pixelAxis(image.height, size.height, anchor.y, zoom)
    val previewOnly = zoom < 1f
    key(image) {
        var region by remember { mutableStateOf<PixelRegion?>(null) }
        var failed by remember { mutableStateOf(false) }
        val window = rememberUpdatedState(Triple(x, y, previewOnly))
        LaunchedEffect(Unit) {
            snapshotFlow { window.value }.conflate().collect { (visibleX, visibleY, usePreview) ->
                if (usePreview || visibleX.length <= 0 || visibleY.length <= 0) return@collect
                val nearX = visibleX.padded(image.width, visibleX.length / 8)
                val nearY = visibleY.padded(image.height, visibleY.length / 8)
                if (region?.covers(nearX, nearY) == true) return@collect

                val bufferX = visibleX.padded(image.width, visibleX.length / 4)
                val bufferY = visibleY.padded(image.height, visibleY.length / 4)
                val next = imageOrNull { withContext(Dispatchers.IO) { image.read(bufferX, bufferY) } }
                failed = next == null
                if (next != null) region = next
            }
        }
        val gestures = if (pan) Modifier.pixelPan(image.width, image.height, anchor, move, zoom) else Modifier
        val tile = region.takeUnless { previewOnly }
        val fallback = remember(preview) { preview?.asImageBitmap() }
        val bitmap = remember(tile) { tile?.bitmap?.asImageBitmap() }
        Box(modifier.onSizeChanged { size = it }.then(gestures)
            .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            if (bitmap != null || fallback != null) {
                Canvas(Modifier.fillMaxSize()) {
                    val left = x.destination.toFloat()
                    val top = y.destination.toFloat()
                    clipRect(left, top, left + x.length * zoom, top + y.length * zoom) {
                        if (fallback != null && tile?.covers(x, y) != true) {
                            translate(left - x.source * zoom, top - y.source * zoom) {
                                scale(image.width.toFloat() * zoom / fallback.width,
                                    image.height.toFloat() * zoom / fallback.height, pivot = Offset.Zero) {
                                    drawImage(fallback)
                                }
                            }
                        }
                        if (bitmap != null && tile != null) {
                            translate(left + (tile.x - x.source) * zoom, top + (tile.y - y.source) * zoom) {
                                scale(zoom, zoom, pivot = Offset.Zero) {
                                    drawImage(bitmap, srcSize = IntSize(bitmap.width, bitmap.height),
                                        filterQuality = FilterQuality.None)
                                }
                            }
                        }
                    }
                }
                if (x.length > 0 && y.length > 0) overlay?.invoke(x, y)
            }
            if (!previewOnly && failed && tile?.covers(x, y) != true) {
                Text(stringResource(R.string.offline_zoom_unavailable), color = Color.White)
            } else if (bitmap == null && fallback == null) {
                CircularProgressIndicator()
            }
        }
    }
}

private fun PixelRegion.covers(x: PixelAxis, y: PixelAxis): Boolean =
    this.x <= x.source && this.y <= y.source &&
        this.x + bitmap.width >= x.source + x.length && this.y + bitmap.height >= y.source + y.length

@Composable
private fun Modifier.pixelPan(
    width: Int, height: Int, anchor: Offset, move: (Offset) -> Unit, zoom: Float,
): Modifier {
    val currentAnchor by rememberUpdatedState(anchor)
    val currentMove by rememberUpdatedState(move)
    val currentZoom by rememberUpdatedState(zoom)
    return pointerInput(width, height) {
        var position = Offset.Zero
        detectDragGestures(
            onDragStart = { position = currentAnchor },
        ) { change, amount ->
            change.consume()
            val factor = currentZoom
            position = Offset(
                zoomAnchorOnAxis(width, size.width, position.x, factor, factor,
                    size.width / 2f, size.width / 2f + amount.x),
                zoomAnchorOnAxis(height, size.height, position.y, factor, factor,
                    size.height / 2f, size.height / 2f + amount.y),
            )
            currentMove(position)
        }
    }
}


