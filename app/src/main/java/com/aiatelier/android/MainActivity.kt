package com.aiatelier.android

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val studio by viewModels<StudioViewModel>()
    private val ai by viewModels<AiViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) { Atelier(studio, ai) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Atelier(studio: StudioViewModel, ai: AiViewModel) {
    var aiOpen by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val draft = studio.selected
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(studio::importPhoto)
    }
    var documentId by rememberSaveable { mutableStateOf<String?>(null) }
    var documentFormat by rememberSaveable { mutableStateOf(ExportFormat.PNG.name) }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = documentId
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null && id != null) {
            studio.document(id, ExportFormat.valueOf(documentFormat), uri)
        }
        documentId = null
    }

    val message = studio.message
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(context.getString(message))
            studio.consumeMessage()
        }
    }
    BackHandler(enabled = aiOpen || draft != null) {
        if (aiOpen) {
            if (ai.candidate != null) ai.closeReview() else aiOpen = false
        } else if (!studio.busy) studio.close()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(when {
                    aiOpen -> R.string.ai_title
                    draft == null -> R.string.app_name
                    else -> R.string.studio
                })) },
                navigationIcon = {
                    if (aiOpen) TextButton(onClick = { ai.closeReview(); aiOpen = false }) {
                        Text(stringResource(if (draft == null) R.string.library else R.string.studio))
                    } else if (draft != null) TextButton(onClick = studio::close, enabled = !studio.busy) {
                        Text(stringResource(R.string.library))
                    }
                },
                actions = {
                    if (!aiOpen) TextButton(onClick = { aiOpen = true }, enabled = !studio.busy) {
                        Text(stringResource(R.string.ai_nav))
                    }
                    if (!aiOpen && draft == null) TextButton(
                        enabled = !studio.busy,
                        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    ) { Text(stringResource(R.string.import_photo)) }
                },
            )
        },
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            if (studio.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (aiOpen) {
                AiScreen(ai, draft) { file ->
                    aiOpen = false
                    studio.applyAi(file)
                }
            } else if (draft == null) {
                Library(studio)
            } else key(draft.id) {
                Editor(draft, studio) { format, share ->
                    if (share) studio.share(draft, format) { uri ->
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = format.mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri(null, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, context.getString(R.string.share)))
                    } else if (Build.VERSION.SDK_INT >= 29) {
                        studio.gallery(draft, format)
                    } else {
                        documentId = draft.id
                        documentFormat = format.name
                        document.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = format.mime
                            putExtra(Intent.EXTRA_TITLE, format.filename(draft.id))
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun Library(studio: StudioViewModel) {
    if (studio.drafts.isEmpty() && !studio.busy) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.empty_library))
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.recent_drafts), style = MaterialTheme.typography.titleMedium) }
        items(studio.drafts, key = { it.id }) { draft ->
            val bitmap by produceState<Bitmap?>(null, draft.id) { value = imageOrNull { studio.thumbnail(draft) } }
            ElevatedCard(Modifier.fillMaxWidth().clickable(enabled = !studio.busy) { studio.open(draft) }) {
                Box(Modifier.fillMaxWidth().height(156.dp), contentAlignment = Alignment.Center) {
                    val image = bitmap
                    if (image != null) Image(image.asImageBitmap(), stringResource(R.string.open_draft),
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    else Text(stringResource(R.string.open_draft))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.Editor(draft: Draft, studio: StudioViewModel, onExport: (ExportFormat, Boolean) -> Unit) {
    val history = draft.history
    val original by produceState<Bitmap?>(null, draft.id) { value = imageOrNull { studio.preview(draft) } }
    val reduced by produceState<Boolean?>(null, draft.id) { value = imageOrNull { studio.reduced(draft) } }
    var editing by remember { mutableStateOf<Edits?>(null) }
    var tool by remember { mutableStateOf<Tool?>(null) }
    var before by rememberSaveable { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.PNG) }
    var previewFailed by remember { mutableStateOf(false) }
    val edits = editing ?: history.current
    val edited by produceState<Bitmap?>(null, original, edits) {
        val input = original
        if (input != null) {
            value = imageOrNull { withContext(Dispatchers.Default) { renderEdits(input, edits) } }
            previewFailed = value == null
        }
    }
    val displayed = if (before) original else edited ?: original
    Box(Modifier.fillMaxWidth().weight(1f).padding(12.dp), contentAlignment = Alignment.Center) {
        if (displayed == null || previewFailed && !before) Text(stringResource(R.string.preview_unavailable))
        else Image(displayed.asImageBitmap(), stringResource(if (before) R.string.original else R.string.edited),
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(max = 290.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        if (tool != null && editing != null) {
            val staged = editing ?: history.current
            if (tool == Tool.CROP) {
                Control(R.string.crop_left, staged.left, 0f..(0.9f - staged.right)) { editing = staged.copy(left = it) }
                Control(R.string.crop_right, staged.right, 0f..(0.9f - staged.left)) { editing = staged.copy(right = it) }
                Control(R.string.crop_top, staged.top, 0f..(0.9f - staged.bottom)) { editing = staged.copy(top = it) }
                Control(R.string.crop_bottom, staged.bottom, 0f..(0.9f - staged.top)) { editing = staged.copy(bottom = it) }
            } else {
                Control(R.string.brightness, staged.brightness, -0.5f..0.5f) { editing = staged.copy(brightness = it) }
                Control(R.string.contrast, staged.contrast, -0.9f..1f) { editing = staged.copy(contrast = it) }
                Control(R.string.saturation, staged.saturation, -1f..1f) { editing = staged.copy(saturation = it) }
            }
            Row {
                TextButton(onClick = { editing = null; tool = null }) { Text(stringResource(R.string.cancel)) }
                Button(onClick = { studio.update(history.push(staged)); editing = null; tool = null }) {
                    Text(stringResource(R.string.apply_edit))
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(enabled = !studio.busy && history.index > 0, onClick = { studio.update(history.undo()) }) {
                    Text(stringResource(R.string.undo))
                }
                TextButton(enabled = !studio.busy && history.index < history.entries.lastIndex,
                    onClick = { studio.update(history.redo()) }) { Text(stringResource(R.string.redo)) }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(enabled = !studio.busy, onClick = { before = false; studio.update(history.push(edits.rotate())) }) {
                    Text(stringResource(R.string.rotate))
                }
                TextButton(enabled = !studio.busy, onClick = { before = false; studio.update(history.push(edits.mirror())) }) {
                    Text(stringResource(R.string.flip))
                }
                TextButton(enabled = !studio.busy, onClick = { before = false; editing = edits; tool = Tool.CROP }) {
                    Text(stringResource(R.string.crop))
                }
                TextButton(enabled = !studio.busy, onClick = { before = false; editing = edits; tool = Tool.COLOR }) {
                    Text(stringResource(R.string.color))
                }
            }
            FlowRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                OutlinedButton(onClick = { before = !before }, enabled = original != null) {
                    Text(stringResource(if (before) R.string.show_edited else R.string.show_original))
                }
                Button(onClick = { exporting = true }, enabled = !studio.busy && original != null && reduced != null) {
                    Text(stringResource(R.string.export_photo))
                }
            }
        }
    }
    if (exporting) {
        AlertDialog(
            onDismissRequest = { exporting = false },
            title = { Text(stringResource(R.string.export_photo)) },
            text = {
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExportFormat.entries.forEach { choice ->
                            FilterChip(selected = format == choice, onClick = { format = choice }, label = { Text(choice.name) })
                        }
                    }
                    if (reduced == true) Text(stringResource(R.string.export_reduced))
                }
            },
            confirmButton = {
                TextButton(onClick = { exporting = false; onExport(format, false) }) { Text(stringResource(R.string.save_photo)) }
            },
            dismissButton = {
                TextButton(onClick = { exporting = false; onExport(format, true) }) { Text(stringResource(R.string.share)) }
            },
        )
    }
}

private enum class Tool { CROP, COLOR }

@Composable
private fun Control(label: Int, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
    Slider(value = value, onValueChange = onChange, valueRange = range, enabled = range.endInclusive > range.start)
}

private suspend fun <T> imageOrNull(block: suspend () -> T): T? = try {
    block()
} catch (error: CancellationException) {
    throw error
} catch (_: OutOfMemoryError) {
    null
} catch (_: Exception) {
    null
}
