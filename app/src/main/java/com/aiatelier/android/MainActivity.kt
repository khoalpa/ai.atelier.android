package com.aiatelier.android

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import kotlin.math.roundToInt
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.CancellationException
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val studio by viewModels<StudioViewModel>()

    override fun attachBaseContext(newBase: Context) {
        val tag = AtelierPreferences(newBase).language().tag
        val localized = if (tag == null) newBase else {
            val configuration = Configuration(newBase.resources.configuration)
            configuration.setLocale(Locale.forLanguageTag(tag))
            newBase.createConfigurationContext(configuration)
        }
        super.attachBaseContext(localized)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = when (studio.settings.theme) {
                AtelierTheme.SYSTEM -> isSystemInDarkTheme()
                AtelierTheme.LIGHT -> false
                AtelierTheme.DARK -> true
            }
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
            MaterialTheme(colorScheme = if (dark) AtelierDarkColors else AtelierLightColors) {
                CompositionLocalProvider(LocalAtelierDarkTheme provides dark) {
                    Atelier(studio, window) { updated ->
                        val reload = studio.settings.language != updated.language
                        studio.updateSettings(updated)
                        if (reload) recreate()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Atelier(studio: StudioViewModel, window: Window, updateSettings: (AtelierSettings) -> Unit) {
    var aiOpen by rememberSaveable { mutableStateOf(false) }
    var removalOpen by rememberSaveable { mutableStateOf(false) }
    var legacyRetryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var lamaContext by rememberSaveable { mutableStateOf(LamaContext.STANDARD) }
    var restoreTexture by rememberSaveable { mutableStateOf(false) }
    var useEsrgan by rememberSaveable { mutableStateOf(false) }
    var connectPattern by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(HomePage.STUDIO) }
    var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var settingsFromTool by rememberSaveable { mutableStateOf(false) }
    val settingsOpen = settingsPage != null
    var showLibraryResults by rememberSaveable { mutableStateOf(false) }
    var inlineTool by rememberSaveable { mutableStateOf<AiEditorTool?>(null) }
    val editorState = rememberSaveableStateHolder()
    val review = studio.savedReview ?: studio.offlineResult.takeIf { aiOpen || inlineTool != null }
    val detail = aiOpen || studio.savedReview != null
    val context = LocalContext.current
    val draft = studio.selected
    val inlineReview = review.takeIf { inlineTool != null }
    val undoAi = draft?.takeIf { it.history.index == 0 }?.let(studio::aiEditSource)
    val redoAi = draft?.let(studio::aiEditRedo)
    var fullscreen by rememberSaveable(draft?.id) { mutableStateOf(false) }
    var photoScale by rememberSaveable(draft?.id) { mutableStateOf(PhotoScale.FIT) }
    var anchorX by rememberSaveable(draft?.id) { mutableFloatStateOf(0.5f) }
    var anchorY by rememberSaveable(draft?.id) { mutableFloatStateOf(0.5f) }
    val anchor = Offset(anchorX, anchorY)
    val moveAnchor: (Offset) -> Unit = { anchorX = it.x; anchorY = it.y }
    val setFullscreen: (Boolean) -> Unit = { fullscreen = it }
    val immersive = fullscreen && !settingsOpen && (detail || page == HomePage.STUDIO && draft != null)
    DisposableEffect(immersive, window) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (immersive) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (immersive) controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val legacyRetry = studio.activities.firstOrNull { it.startedAt == legacyRetryId && it.draftId == draft?.id }
    val toolDraft = legacyRetry?.edits?.let { draft?.copy(history = History().push(it)) } ?: draft
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            page = HomePage.STUDIO
            studio.importPhoto(uri)
        }
    }
    var documentId by rememberSaveable { mutableStateOf<String?>(null) }
    var documentResult by rememberSaveable { mutableStateOf<String?>(null) }
    var documentFormat by rememberSaveable { mutableStateOf(ExportFormat.PNG.name) }
    var documentQuality by rememberSaveable { mutableIntStateOf(95) }
    var documentReduce by rememberSaveable { mutableStateOf(false) }
    var exportOpen by rememberSaveable(draft?.id, review?.file?.path) { mutableStateOf(false) }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = documentId
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null && id != null) {
            studio.document(id, ExportFormat.valueOf(documentFormat), uri, documentQuality, documentResult, documentReduce)
        }
        documentId = null
        documentResult = null
    }

    val message = studio.message
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(context.getString(message))
            studio.consumeMessage()
        }
    }
    val goBack: () -> Unit = {
        when {
            settingsOpen -> settingsPage = when (settingsPage) {
                SettingsPage.LICENSE, SettingsPage.UPDATE -> SettingsPage.ABOUT
                SettingsPage.ROOT -> null
                SettingsPage.UPSCALE -> if (settingsFromTool) null else SettingsPage.PROCESSING
                SettingsPage.REMOVAL -> SettingsPage.PROCESSING
                SettingsPage.MODELS -> if (settingsFromTool) null else SettingsPage.ROOT
                else -> SettingsPage.ROOT
            }
            studio.savedReview != null && !studio.busy -> studio.closeSavedReview()
            inlineTool != null -> if (studio.busy) {
                if (inlineReview == null) studio.cancelOffline()
            } else {
                studio.discardOffline()
                inlineTool = null
            }
            aiOpen && (!studio.busy || review == null) -> aiOpen = false
            !detail && page != HomePage.STUDIO -> page = HomePage.STUDIO
            !detail && !studio.busy -> studio.close()
        }
    }
    BackHandler(enabled = settingsOpen || detail || inlineTool != null || page != HomePage.STUDIO || draft != null, onBack = goBack)
    val importPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    fun openDraft(item: Draft) {
        if (item.enhanced) studio.reviewSaved(item)
        else {
            studio.open(item)
            page = HomePage.STUDIO
        }
    }

    Scaffold(
        contentWindowInsets = if (immersive) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (!immersive && !settingsOpen) NavigationBar {
                if (!detail) HomePage.entries.forEach { destination ->
                    val label = stringResource(destination.title)
                    NavigationBarItem(selected = page == destination, enabled = inlineTool == null, onClick = { page = destination },
                        icon = { ActionTooltip(label) { Icon(destination.icon, contentDescription = label) } })
                }
            }
        },
        topBar = {
            if (!immersive) TopAppBar(
                title = {
                    val title = when {
                        settingsOpen -> stringResource(checkNotNull(settingsPage).title)
                        review != null -> stringResource(R.string.compare_title)
                        inlineTool != null -> stringResource(checkNotNull(inlineTool).title)
                        aiOpen && removalOpen -> stringResource(R.string.removal_title)
                        aiOpen -> stringResource(R.string.ai_nav)
                        page != HomePage.STUDIO -> stringResource(page.title)
                        draft != null -> draftTitle(draft)
                        else -> null
                    }
                    if (title == null) AtelierBrand(24.dp)
                    else Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    if (settingsOpen || detail || inlineTool != null) {
                        ToolbarAction(Icons.AutoMirrored.Filled.ArrowBack, R.string.back, settingsOpen || !studio.busy || review == null, goBack)
                    } else if (page == HomePage.STUDIO && draft != null) {
                        ToolbarAction(Icons.AutoMirrored.Filled.ArrowBack, R.string.back, !studio.busy, goBack)
                    }
                },
                actions = {
                    if (!settingsOpen && !detail && inlineTool == null && page == HomePage.STUDIO && draft != null) {
                        val history = draft.history
                        AtelierAction(ActionIcon.Undo, R.string.undo, enabled = !studio.busy && (history.index > 0 || undoAi != null)) {
                            if (undoAi != null) studio.undoAiEdit(draft, undoAi) else studio.update(history.undo())
                        }
                        AtelierAction(ActionIcon.Redo, R.string.redo, enabled = !studio.busy && (redoAi != null || history.index < history.entries.lastIndex)) {
                            if (redoAi != null) studio.redoAiEdit(draft, redoAi) else studio.update(history.redo())
                        }
                    }
                    if (!settingsOpen && (review != null || !detail && inlineTool == null && page == HomePage.STUDIO && draft != null)) {
                        AtelierAction(ActionIcon.Export, R.string.export_photo, onClick = { exportOpen = true }, enabled = !studio.busy)
                    }
                    if (!settingsOpen && !detail && inlineTool == null) {
                        ToolbarAction(Icons.Default.Settings, R.string.settings, true) {
                            settingsFromTool = false
                            settingsPage = SettingsPage.ROOT
                        }
                    }
                },
            )
        },
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            if (studio.busy && !detail && draft == null && page != HomePage.ACTIVITY) LinearProgressIndicator(Modifier.fillMaxWidth())
            when {
                settingsOpen -> key(settingsPage) {
                    SettingsScreen(checkNotNull(settingsPage), studio, studio.settings, { settingsPage = it }, updateSettings)
                }
                detail -> OfflineScreen(studio, toolDraft, review, onApply = {
                    if (studio.savedReview != null) studio.editSavedReview { page = HomePage.STUDIO }
                    else studio.applyOffline { aiOpen = false; page = HomePage.STUDIO }
                }, onModel = {
                    settingsFromTool = true
                    settingsPage = SettingsPage.UPSCALE
                }, fullscreen = immersive, setFullscreen = setFullscreen,
                    scale = photoScale, selectScale = { photoScale = it }, anchor = anchor, moveAnchor = moveAnchor,
                    removal = removalOpen,
                    retry = legacyRetry,
                    lamaContext = lamaContext, onLamaContext = { lamaContext = it },
                    restoreTexture = restoreTexture, onRestoreTexture = { restoreTexture = it },
                    useEsrgan = useEsrgan, onUseEsrgan = { useEsrgan = it },
                    connectPattern = connectPattern, onConnectPattern = { connectPattern = it })
                page == HomePage.LIBRARY -> Library(studio, showLibraryResults, { showLibraryResults = it },
                    importPhoto, ::openDraft)
                page == HomePage.ACTIVITY -> ActivityScreen(studio,
                    onPending = { item -> studio.reviewCached(item) {
                        legacyRetryId = null
                        removalOpen = item.removal
                        lamaContext = item.lamaContext
                        restoreTexture = item.texture
                        useEsrgan = item.useEsrgan
                        connectPattern = item.connectPattern
                        aiOpen = true
                    } },
                    onSaved = ::openDraft, onRetry = { item, source ->
                        studio.open(source)
                        if (item.legacyRemoval || !item.removal) {
                            studio.discardOffline()
                            legacyRetryId = item.startedAt
                        } else {
                            legacyRetryId = null
                            studio.enhanceOffline(item.edits?.let { source.copy(history = History().push(it)) } ?: source,
                                item.removal, item.donor, item.lamaContext, item.texture,
                                item.useEsrgan, item.connectPattern)
                        }
                        removalOpen = item.removal
                        lamaContext = if (item.legacyRemoval) LamaContext.STANDARD else item.lamaContext
                        restoreTexture = !item.legacyRemoval && item.texture
                        useEsrgan = !item.legacyRemoval && item.useEsrgan
                        connectPattern = !item.legacyRemoval && item.connectPattern
                        aiOpen = true
                    })
                draft == null -> StudioStart(studio, importPhoto, ::openDraft)
                else -> editorState.SaveableStateProvider(draft.id) {
                    Editor(draft, studio, immersive, setFullscreen, photoScale, { photoScale = it }, anchor, moveAnchor,
                        inlineTool = inlineTool, result = inlineReview,
                        selectAiTool = { tool ->
                            if (tool == AiEditorTool.EXPAND) photoScale = PhotoScale.FIT
                            if (tool == null) moveAnchor(Offset(anchor.x.coerceIn(0f, 1f), anchor.y.coerceIn(0f, 1f)))
                            studio.discardOffline()
                            inlineTool = tool
                        }, applyAi = { studio.applyOffline(inline = true) { inlineTool = null } }, onAiModel = {
                            settingsFromTool = true
                            settingsPage = SettingsPage.UPSCALE
                        }, onRemove = { texture ->
                        studio.discardOffline()
                        legacyRetryId = null
                        removalOpen = true
                        lamaContext = LamaContext.STANDARD
                        restoreTexture = texture
                        useEsrgan = false
                        connectPattern = false
                        aiOpen = true
                    })
                }
            }
            val target = review?.savedDraft ?: review?.let { Draft(it.origin?.draftId ?: "result") } ?: draft
            if (exportOpen && target != null && !settingsOpen) {
                ExportSheet(target, studio, review, studio.settings, onDismiss = { exportOpen = false }) { format, quality, reduce, share ->
                    if (share) studio.share(target, format, quality, review, reduce) { uri ->
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = format.mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri(null, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, context.getString(R.string.share)))
                    } else if (Build.VERSION.SDK_INT >= 29) {
                        studio.gallery(target, format, quality, review, reduce)
                    } else {
                        documentId = target.id
                        documentResult = review?.file?.path
                        documentFormat = format.name
                        documentQuality = quality
                        documentReduce = reduce
                        document.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = format.mime
                            putExtra(Intent.EXTRA_TITLE, format.filename(target.id))
                        })
                    }
                }
            }
        }
    }
}

@Composable
internal fun draftTitle(draft: Draft) = draft.name ?: stringResource(R.string.draft_name, draft.id.take(8))

@Composable
private fun ColumnScope.Library(
    studio: StudioViewModel, results: Boolean, selectResults: (Boolean) -> Unit,
    onImport: () -> Unit, onOpen: (Draft) -> Unit,
) {
    val items = studio.drafts.filter { it.enhanced == results }
    var renaming by remember { mutableStateOf<Draft?>(null) }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AtelierAction(ActionIcon.ImportPhoto, R.string.import_photo, emphasis = true,
            enabled = !studio.busy, onClick = onImport)
        AtelierAction(ActionIcon.Draft, R.string.drafts, selected = !results) { selectResults(false) }
        AtelierAction(ActionIcon.Result, R.string.results, selected = results) { selectResults(true) }
    }
    if (items.isEmpty() && !studio.busy) {
        Box(Modifier.fillMaxWidth().weight(1f).padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(if (results) R.string.no_results else R.string.empty_library))
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items, key = { it.id }) { draft ->
                DraftCard(draft, studio, onOpen = { onOpen(draft) }, onRename = { renaming = draft })
            }
        }
    }
    renaming?.let { draft ->
        val initial = draftTitle(draft)
        var name by remember(draft.id) { mutableStateOf(initial) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.rename_draft)) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                AtelierAction(ActionIcon.Check, R.string.save_photo, emphasis = true, enabled = name.isNotBlank() && !studio.busy, onClick = {
                    studio.rename(draft, name)
                    renaming = null
                })
            },
            dismissButton = { AtelierAction(ActionIcon.Close, R.string.cancel, onClick = { renaming = null }) },
        )
    }
}

@Composable
private fun DraftCard(draft: Draft, studio: StudioViewModel, onOpen: () -> Unit, onRename: () -> Unit) {
    val size by produceState<RegionImage?>(null, draft.id, draft.history.current) {
        value = imageOrNull { studio.regionImage(draft, draft.history.current) }
    }
    var menu by remember { mutableStateOf(false) }
    ElevatedCard(onClick = onOpen, enabled = !studio.busy) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.25f).background(ViewportColor), contentAlignment = Alignment.Center) {
            DraftThumbnail(studio, draft, Modifier.fillMaxSize())
            if (draft.enhanced) Surface(Modifier.align(Alignment.TopStart).padding(8.dp),
                color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small) {
                Text("3×", Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(draftTitle(draft), maxLines = 1, overflow = TextOverflow.Ellipsis)
                size?.let { Text(stringResource(R.string.pixel_dimensions, it.width, it.height),
                    style = MaterialTheme.typography.labelMedium) }
                Text(displayTime(draft.updatedAt), style = MaterialTheme.typography.labelSmall)
            }
            Box {
                ToolbarAction(Icons.Default.MoreVert, R.string.draft_options, !studio.busy) { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.rename_draft)) },
                        leadingIcon = { Icon(ActionIcon.Edit.vector, contentDescription = null) },
                        onClick = {
                            menu = false
                            onRename()
                        },
                    )
                }
            }
        }
    }
}

private val AtelierDarkColors = darkColorScheme(
    primary = Color(0xFFF3BD65), onPrimary = Color(0xFF241805),
    primaryContainer = Color(0xFF332718), onPrimaryContainer = Color(0xFFFFD58B),
    secondaryContainer = Color(0xFF332718), onSecondaryContainer = Color(0xFFFFD58B),
    background = Color(0xFF080B10), onBackground = Color(0xFFF4F7FA),
    surface = Color(0xFF10161F), onSurface = Color(0xFFF4F7FA),
    surfaceContainer = Color(0xFF151D28), surfaceContainerLow = Color(0xFF10161F),
    onSurfaceVariant = Color(0xFF9AA8B8), outline = Color(0xFF778697),
)

private val AtelierLightColors = lightColorScheme(
    primary = Color(0xFF875411), onPrimary = Color.White,
    primaryContainer = Color(0xFFF8EAD3), onPrimaryContainer = Color(0xFF69400A),
    secondaryContainer = Color(0xFFF8EAD3), onSecondaryContainer = Color(0xFF69400A),
    background = Color(0xFFF6F5F2), onBackground = Color(0xFF29241C),
    surface = Color(0xFFF6F5F2), onSurface = Color(0xFF29241C),
    surfaceContainer = Color(0xFFF0EDE7), surfaceContainerLow = Color.White,
    onSurfaceVariant = Color(0xFF6C5E4C), outline = Color(0xFF92816A),
)

internal val ViewportColor = Color(0xFF242426)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.Editor(
    draft: Draft, studio: StudioViewModel, fullscreen: Boolean, setFullscreen: (Boolean) -> Unit,
    scale: PhotoScale, selectScale: (PhotoScale) -> Unit, anchor: Offset, moveAnchor: (Offset) -> Unit,
    inlineTool: AiEditorTool?, result: OfflineResult?, selectAiTool: (AiEditorTool?) -> Unit,
    applyAi: () -> Unit, onAiModel: () -> Unit, onRemove: (Boolean) -> Unit,
) {
    val history = draft.history
    var edge by rememberSaveable { mutableStateOf(ExpandEdge.RIGHT) }
    var pixels by rememberSaveable { mutableIntStateOf(0) }
    var showInput by rememberSaveable(result?.file?.path) { mutableStateOf(false) }
    var edgeStrength by remember { mutableStateOf(0.4f) }
    val originalLoad by produceState<Result<Bitmap>?>(null, draft.id) {
        val bitmap = imageOrNull { studio.preview(draft) }
        value = if (bitmap != null) Result.success(bitmap)
            else Result.failure(IllegalStateException("Unable to decode preview"))
    }
    val original = originalLoad?.getOrNull()
    var editing by remember { mutableStateOf<Edits?>(null) }
    var tool by remember { mutableStateOf<Tool?>(null) }
    var showTrim by remember(tool) { mutableStateOf(false) }
    var selection by remember(draft.id, history) { mutableStateOf<History?>(null) }
    var colorStrokes by remember(history) { mutableStateOf<List<MaskStroke>>(emptyList()) }
    var erase by remember { mutableStateOf(false) }
    var moveOnly by remember { mutableStateOf(false) }
    var showMask by remember { mutableStateOf(true) }
    var brushSize by remember { mutableStateOf(0.025f) }
    var before by rememberSaveable { mutableStateOf(false) }
    var previewFailed by remember { mutableStateOf(false) }
    fun openSelection(strokes: List<MaskStroke> = emptyList()) {
        selection = History(listOf(Edits(mask = strokes)))
        before = false
        erase = false
        moveOnly = false
        showMask = true
    }
    LaunchedEffect(history) {
        if (editing != null) {
            editing = null
            tool = null
        }
        if ((tool == Tool.REMOVE || tool == Tool.TEXTURE || tool == Tool.SKIN_EDGE) && selection == null) tool = null
    }
    BackHandler(enabled = tool != null) {
        if (tool != Tool.COLOR || selection == null) {
            editing = null
            tool = null
        }
        selection = null
        before = false
    }
    val workingEdits = editing ?: history.current
    val source by produceState<RegionImage?>(null, draft.id) {
        value = imageOrNull { studio.regionImage(draft, Edits()) }
    }
    if (tool == Tool.CROP && source != null) {
        val initial = history.current
        val uncropped = remember(initial) {
            initial.copy(left = 0f, right = 0f, top = 0f, bottom = 0f, mask = emptyList(), straighten = 0f)
        }
        val bitmap by produceState<Bitmap?>(null, draft.id, original, uncropped) {
            value = original?.let { input -> imageOrNull { studio.renderStudioPreview(draft, input, uncropped) } }
        }
        val image = checkNotNull(source)
        val sideways = initial.rotation % 180 != 0
        CropEditor(bitmap, if (sideways) image.height else image.width,
            if (sideways) image.width else image.height, initial, studio,
            cancel = { tool = null },
            apply = { studio.update(history.push(it)); tool = null })
        return
    }
    val skinEdgeOpen = tool == Tool.SKIN_EDGE
    val colorOpen = tool == Tool.COLOR
    val edgeModelReady = studio.modelStatus(LocalModel.ESRGAN).ready
    val showEdgeModel = !edgeModelReady && (skinEdgeOpen || workingEdits.skinEdges.isNotEmpty())
    val edgeStrokes = selection?.current?.mask.orEmpty()
    val stagedEffect = SkinEdgeEdit(edgeStrength, edgeStrokes)
    val localColor = colorOpen && colorStrokes.isNotEmpty()
    val colorChanged = workingEdits.brightness != 0f || workingEdits.contrast != 0f || workingEdits.saturation != 0f
    val appliedColor = if (localColor) {
        val current = history.current
        val effect = LocalColorEdit(workingEdits.brightness, workingEdits.contrast, workingEdits.saturation, colorStrokes)
        if (colorChanged) current.copy(localColors = current.localColors + effect, mask = colorStrokes) else current
    } else workingEdits
    val baselineEdits = remember(appliedColor) { appliedColor.copy(mask = emptyList()) }
    val edits = if (skinEdgeOpen && edgeModelReady && edgeStrength > 0f && edgeStrokes.any { !it.erase }) {
        baselineEdits.copy(skinEdges = baselineEdits.skinEdges + stagedEffect)
    } else baselineEdits
    val trimPreview = tool == Tool.TRANSFORM && showTrim && !before &&
        !edits.keepCorners && edits.straighten != 0f && scale == PhotoScale.FIT
    val previewEdits = when {
        trimPreview -> edits.copy(keepCorners = true)
        !before -> edits
        tool == null -> Edits()
        else -> history.current.copy(mask = emptyList())
    }
    var lastPreview by remember(draft.id, history, tool, original) { mutableStateOf<Bitmap?>(null) }
    val colorBaselineEdits = remember(history) { history.current.copy(mask = emptyList()) }
    var colorBaseline by remember(draft.id, history, tool, original) { mutableStateOf<Bitmap?>(null) }
    val edited by key(original, draft.id, previewEdits, edgeModelReady) {
        produceState<Bitmap?>(null) {
            val input = original
            if (input != null) {
                previewFailed = false
                value = if (previewEdits == Edits()) input
                    else imageOrNull { studio.renderStudioPreview(draft, input, previewEdits) }
                previewFailed = value == null
                if ((tool == Tool.TRANSFORM || colorOpen) && !before && value != null) lastPreview = value
                if (colorOpen && previewEdits == colorBaselineEdits && value != null) colorBaseline = value
            }
        }
    }
    val displayed = when {
        before && tool == null -> original
        before && colorOpen -> edited ?: colorBaseline
        (tool == Tool.TRANSFORM || colorOpen) && !before && edited == null && !previewFailed -> lastPreview ?: original
        previewEdits.skinEdges.isNotEmpty() -> edited
        else -> edited ?: original
    }
    val label = stringResource(when {
        skinEdgeOpen && before -> R.string.skin_edge_before
        skinEdgeOpen -> R.string.skin_edge_after
        before -> R.string.original
        else -> R.string.edited
    })
    val geometry = remember(source, previewEdits) {
        source?.let { MaskGeometry(it.width, it.height, previewEdits) }
    }
    val maskHistory = selection
    val strokes = maskHistory?.current?.mask.orEmpty()
    val brushOpen = maskHistory != null
    val overlay: (@Composable ((IntSize) -> MaskWindow) -> Unit)? =
        if (!before && geometry != null && (brushOpen || strokes.isNotEmpty())) {
            { window ->
                SelectionOverlay(geometry, strokes, showMask, brushOpen && !moveOnly && showMask,
                    erase, brushSize * minOf(geometry.width, geometry.height), window) { stroke ->
                    selection?.let { selection = it.push(it.current.copy(mask = it.current.mask + stroke)) }
                }
            }
        } else null
    val region = if (scale == PhotoScale.FIT) null else if (previewEdits == Edits()) source else key(previewEdits, edgeModelReady) {
        val editedRegion by produceState<RegionImage?>(null, draft.id) {
            value = imageOrNull { studio.regionImage(draft, previewEdits) }
        }
        editedRegion
    }
    val expansionOpen = inlineTool == AiEditorTool.EXPAND
    val adjustExpansion = expansionOpen && result == null
    val input = geometry?.let { UpscaleSize(it.width, it.height) }
    val expansion = input?.let { Expansion(edge, pixels.coerceIn(0, expansionLimit(it, edge))) }
    val showOriginalResult = showInput && result?.original != null
    PhotoWorkspace(fullscreen, setFullscreen, scale, { selectScale(it); moveOnly = false },
        showScale = !adjustExpansion,
        scrollKey = inlineTool to (result != null),
        image = { viewport ->
            if (result != null) {
                val comparisonLabel = stringResource(if (showOriginalResult) R.string.compare_before else R.string.compare_after)
                val offset = if (expansionOpen && !showOriginalResult) {
                    Offset((expansion?.left() ?: 0).toFloat(), (expansion?.top() ?: 0).toFloat())
                } else Offset.Zero
                val dimensions = if (expansionOpen && !showOriginalResult) Offset(result.width.toFloat(), result.height.toFloat())
                    else Offset(result.inputWidth.toFloat(), result.inputHeight.toFloat())
                val resultAnchor = if (expansionOpen) Offset(
                    (anchor.x * result.inputWidth + offset.x) / dimensions.x,
                    (anchor.y * result.inputHeight + offset.y) / dimensions.y,
                ) else anchor
                if (expansionOpen && scale == PhotoScale.FIT && expansion != null) {
                    val output = !showOriginalResult
                    val bitmap = if (output) result.enhanced else checkNotNull(result.original)
                    ExpansionViewport(viewport, bitmap, UpscaleSize(result.inputWidth, result.inputHeight),
                        expansion, comparisonLabel, enabled = false, setPixels = {},
                        comparison = true, expandedResult = output)
                } else OfflineResultImage(result, showOriginalResult, comparisonLabel, viewport, scale, resultAnchor) { point ->
                    if (expansionOpen) moveAnchor(Offset(
                        (point.x * dimensions.x - offset.x) / result.inputWidth,
                        (point.y * dimensions.y - offset.y) / result.inputHeight,
                    )) else moveAnchor(point)
                }
            } else if (adjustExpansion && input != null && expansion != null && displayed != null && !previewFailed) {
                ExpansionViewport(viewport, displayed, input, expansion, label,
                    enabled = !studio.busy, setPixels = { pixels = it })
            } else if (scale != PhotoScale.FIT && region != null) {
                RegionViewport(region, label, anchor, moveAnchor, viewport, scale.factor, pan = before || !brushOpen || moveOnly || !showMask, preview = displayed) { x, y ->
                    overlay?.invoke { pixelMaskWindow(x, y, scale.factor) }
                }
            } else {
                Box(viewport, contentAlignment = Alignment.Center) {
                    when {
                        originalLoad == null -> LinearProgressIndicator()
                        scale != PhotoScale.FIT -> Text(stringResource(R.string.offline_zoom_unavailable), color = Color.White)
                        displayed == null && previewEdits.skinEdges.isNotEmpty() && edgeModelReady && !previewFailed ->
                            LinearProgressIndicator()
                        displayed == null && colorOpen && !previewFailed -> LinearProgressIndicator()
                        displayed == null || previewFailed && !before -> Text(stringResource(R.string.preview_unavailable), color = Color.White)
                        else -> {
                            Image(displayed.asImageBitmap(), label,
                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            if (tool == Tool.TRANSFORM && !before) {
                                val trimFrame = if (trimPreview && edited != null && original != null) {
                                    val input = checkNotNull(original)
                                    val sideways = edits.rotation % 180 != 0
                                    val crop = if (sideways) edits.crop(input.height, input.width)
                                        else edits.crop(input.width, input.height)
                                    StraightenFrame(crop.width, crop.height, edits.straighten, false)
                                } else null
                                StraightenGrid(displayed.width, displayed.height, trimFrame)
                            }
                            if (geometry != null && (edited != null || edits == Edits())) overlay?.invoke {
                                fitMaskWindow(it, IntSize(displayed.width, displayed.height), geometry)
                            }
                        }
                    }
                }
            }
        },
        compare = {
            if (inlineTool != null) {
                if (result?.original != null) {
                    AtelierAction(ActionIcon.Compare,
                        if (showOriginalResult) R.string.compare_after else R.string.compare_before,
                        selected = showOriginalResult) { showInput = !showOriginalResult }
                }
            } else if (colorOpen) {
                ColorCompare(before, original != null) { before = it }
            } else {
                val comparisonLabel = when {
                    tool != null && before -> R.string.compare_after
                    tool != null -> R.string.compare_before
                    before -> R.string.show_edited
                    else -> R.string.show_original
                }
                AtelierAction(ActionIcon.Compare, comparisonLabel, selected = before, enabled = original != null) {
                    before = !before
                    if (skinEdgeOpen) showMask = false
                }
            }
        },
        footer = {
            if (inlineTool != null) {
                if (studio.busy) {
                    if (result == null) AtelierAction(ActionIcon.Close, R.string.cancel, onClick = studio::cancelOffline)
                } else {
                    AtelierAction(ActionIcon.Close, R.string.cancel) { selectAiTool(null) }
                    if (result != null) {
                        AtelierAction(ActionIcon.Sliders, R.string.ai_adjust_settings) {
                            studio.discardOffline()
                            if (expansionOpen) selectScale(PhotoScale.FIT)
                        }
                        AtelierAction(ActionIcon.Check, R.string.apply_edit, emphasis = true, onClick = applyAi)
                    }
                }
            } else if (brushOpen) {
                AtelierAction(ActionIcon.Undo, R.string.undo, enabled = maskHistory.index > 0) { selection = maskHistory.undo() }
                AtelierAction(ActionIcon.Redo, R.string.redo, enabled = maskHistory.index < maskHistory.entries.lastIndex) {
                    selection = maskHistory.redo()
                }
                Spacer(Modifier.weight(1f))
                AtelierAction(ActionIcon.Close, R.string.cancel) {
                    selection = null
                    if (!colorOpen) tool = null
                    before = false
                }
                AtelierAction(ActionIcon.Check, if (skinEdgeOpen) R.string.apply_edit else R.string.mask_confirm,
                    emphasis = true, enabled = !studio.busy && strokes.any { !it.erase } &&
                        (!skinEdgeOpen || edgeModelReady && edited != null && edits != baselineEdits)) {
                    when {
                        colorOpen -> {
                            if (!localColor) editing = history.current.copy(brightness = 0f, contrast = 0f, saturation = 0f)
                            colorStrokes = strokes
                        }
                        skinEdgeOpen -> studio.update(history.push(history.current.copy(skinEdges = edits.skinEdges, mask = strokes)))
                        else -> {
                            val texture = tool == Tool.TEXTURE
                            studio.update(history.push(history.current.copy(mask = strokes))) { onRemove(texture) }
                        }
                    }
                    selection = null
                    if (!colorOpen) tool = null
                    before = false
                }
            } else if (tool != null && editing != null) {
                val staged = editing ?: history.current
                if (tool == Tool.TRANSFORM) {
                    AtelierAction(ActionIcon.Refresh, R.string.transform_reset, enabled = staged != history.current) {
                        editing = history.current
                        before = false
                    }
                    Spacer(Modifier.weight(1f))
                }
                if (colorOpen) {
                    val reset = staged.copy(brightness = 0f, contrast = 0f, saturation = 0f)
                    AtelierAction(ActionIcon.Refresh, R.string.color_reset_all, enabled = staged != reset) {
                        editing = reset
                        before = false
                    }
                    Spacer(Modifier.weight(1f))
                }
                AtelierAction(ActionIcon.Close, R.string.cancel) {
                    editing = null
                    tool = null
                    before = false
                }
                AtelierAction(ActionIcon.Check, R.string.apply_edit, emphasis = true,
                    enabled = !studio.busy && (!colorOpen || appliedColor != history.current && edited != null)) {
                    studio.update(history.push(if (colorOpen) appliedColor else staged))
                    editing = null
                    tool = null
                    before = false
                }
            }
        },
    ) {
        if (inlineTool != null) {
            if (studio.busy) {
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
            if (result != null) {
                Text(stringResource(R.string.pixel_dimensions,
                    if (showOriginalResult) result.inputWidth else result.width,
                    if (showOriginalResult) result.inputHeight else result.height))
            }
            if (inlineTool == AiEditorTool.UPSCALE) {
                UpscaleOptions(studio, draft, visible = result == null, onModel = onAiModel)
            } else if (!studio.busy && result == null && input != null && expansion != null && displayed != null && !previewFailed) {
                ExpansionControls(studio, input, expansion, { edge = it }, { pixels = it }) {
                    studio.expandOffline(draft, expansion)
                }
            }
            return@PhotoWorkspace
        }
        if (studio.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (showEdgeModel) {
            Text(stringResource(R.string.skin_edge_model_required), style = MaterialTheme.typography.bodySmall)
            ModelControls(studio, LocalModel.ESRGAN)
        }
        val originalRegion = source
        if (originalRegion != null && geometry != null) {
            val output = if (trimPreview) MaskGeometry(originalRegion.width, originalRegion.height, workingEdits)
                else geometry
            Text(stringResource(R.string.studio_dimensions, originalRegion.width, originalRegion.height,
                output.width, output.height), style = MaterialTheme.typography.labelMedium)
        }
        if (brushOpen) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (history.current.mask.any { !it.erase } && strokes != history.current.mask) {
                    AtelierAction(ActionIcon.Selection, R.string.mask_reuse) {
                        selection = maskHistory.push(maskHistory.current.copy(mask = history.current.mask))
                        showMask = true
                        before = false
                    }
                }
                AtelierAction(ActionIcon.Brush, R.string.mask_brush, selected = !erase && !moveOnly) {
                    erase = false
                    moveOnly = false
                    showMask = true
                    before = false
                }
                AtelierAction(ActionIcon.Eraser, R.string.mask_eraser, selected = erase && !moveOnly) {
                    erase = true
                    moveOnly = false
                    showMask = true
                    before = false
                }
                if (scale != PhotoScale.FIT) {
                    AtelierAction(ActionIcon.Pan, R.string.mask_pan, selected = moveOnly) { moveOnly = !moveOnly }
                }
                AtelierAction(if (showMask) ActionIcon.Eye else ActionIcon.EyeOff,
                    R.string.mask_overlay, selected = showMask) {
                    showMask = !showMask
                    if (showMask) before = false
                }
            }
            if (!skinEdgeOpen || showMask) {
                Control(R.string.mask_size, brushSize, 0.002f..0.15f) { brushSize = it }
            }
            if (skinEdgeOpen) {
                Text(stringResource(R.string.skin_edge_hint), style = MaterialTheme.typography.bodySmall)
                Control(R.string.skin_edge_strength, edgeStrength, 0f..1f) {
                    edgeStrength = it
                    before = false
                    showMask = false
                }
            }
        } else if (tool != null && editing != null) {
            val staged = editing ?: history.current
            if (tool == Tool.TRANSFORM) {
                TransformControls(staged, showTrim && scale == PhotoScale.FIT, {
                    if (scale != PhotoScale.FIT) selectScale(PhotoScale.FIT)
                    showTrim = !showTrim || scale != PhotoScale.FIT
                    before = false
                }) {
                    editing = it
                    before = false
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !localColor, onClick = {
                        colorStrokes = emptyList()
                        editing = history.current
                        before = false
                    }, enabled = localColor, label = { Text(stringResource(R.string.color_whole_image)) })
                    FilterChip(selected = localColor, onClick = { openSelection(colorStrokes) },
                        enabled = geometry != null, label = { Text(stringResource(R.string.color_local)) })
                }
                ColorControls(staged) {
                    editing = it
                    before = false
                }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    AtelierAction(ActionIcon.Crop, R.string.crop,
                        enabled = !studio.busy && original != null && source != null, onClick = { before = false; tool = Tool.CROP })
                    AtelierAction(ActionIcon.Rotate, R.string.rotate_flip,
                        enabled = !studio.busy, onClick = { before = false; editing = workingEdits; tool = Tool.TRANSFORM })
                    AtelierAction(ActionIcon.Sliders, R.string.color,
                        enabled = !studio.busy && original != null,
                        onClick = {
                            before = false
                            colorStrokes = emptyList()
                            editing = workingEdits
                            tool = Tool.COLOR
                        })
                    AtelierAction(ActionIcon.Upscale, R.string.ai_enhance,
                        enabled = !studio.busy && displayed != null && !previewFailed) {
                        before = false
                        selectAiTool(AiEditorTool.UPSCALE)
                    }
                    AtelierAction(ActionIcon.Expand, R.string.expand_title,
                        enabled = !studio.busy && displayed != null && geometry != null && !previewFailed) {
                        before = false
                        edge = ExpandEdge.RIGHT
                        pixels = 0
                        selectAiTool(AiEditorTool.EXPAND)
                    }
                    AtelierAction(ActionIcon.SkinEdge, R.string.skin_edge_title,
                        enabled = !studio.busy && original != null && geometry != null) {
                        edgeStrength = 0.4f
                        openSelection()
                        tool = Tool.SKIN_EDGE
                    }
                    AtelierAction(ActionIcon.RemoveObject, R.string.removal_title,
                        enabled = !studio.busy && original != null && geometry != null) {
                        openSelection()
                        tool = Tool.REMOVE
                    }
                    AtelierAction(ActionIcon.Texture, R.string.removal_restore_texture,
                        enabled = !studio.busy && original != null && geometry != null) {
                        openSelection()
                        tool = Tool.TEXTURE
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(
    draft: Draft, studio: StudioViewModel, result: OfflineResult?, defaults: AtelierSettings, onDismiss: () -> Unit,
    onExport: (ExportFormat, Int, Boolean, Boolean) -> Unit,
) {
    var format by rememberSaveable { mutableStateOf(defaults.format) }
    var quality by rememberSaveable { mutableFloatStateOf(defaults.jpegQuality.toFloat()) }
    var reduce by rememberSaveable { mutableStateOf(false) }
    val canReduce by produceState(false, draft, result) {
        value = imageOrNull { studio.canReduceExport(draft, result) } == true
    }
    val reducedExport = canReduce && reduce
    val size by key(draft, result, format, reducedExport) {
        produceState<Result<ExportSize>?>(null) {
            val dimensions = imageOrNull { studio.exportSize(draft, format, result, reducedExport) }
            value = dimensions?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("Export dimensions unavailable"))
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)
            .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.export_photo), style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportFormat.entries.forEach { choice ->
                    FilterChip(selected = format == choice, onClick = { format = choice }, label = { Text(choice.name) })
                }
            }
            if (format == ExportFormat.JPEG) {
                Text(stringResource(R.string.jpeg_quality, quality.roundToInt()))
                Slider(value = quality, onValueChange = { quality = it }, valueRange = 1f..100f)
            }
            if (canReduce) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !reduce, onClick = { reduce = false },
                        label = { Text(stringResource(R.string.export_full_size)) })
                    FilterChip(selected = reduce, onClick = { reduce = true },
                        label = { Text(stringResource(R.string.export_smaller_size)) })
                }
            }
            val output = size?.getOrNull()
            when {
                output != null -> {
                    Text(stringResource(R.string.export_dimensions, output.width, output.height))
                    if (output.reduced) Text(stringResource(R.string.export_reduced))
                }
                size == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> Text(stringResource(R.string.preview_unavailable))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                AtelierAction(ActionIcon.Share, R.string.share, enabled = output != null && !studio.busy, onClick = {
                    onDismiss()
                    onExport(format, quality.roundToInt(), reducedExport, true)
                })
                AtelierAction(ActionIcon.Save, R.string.save_photo, emphasis = true,
                    enabled = output != null && !studio.busy, onClick = {
                    onDismiss()
                    onExport(format, quality.roundToInt(), reducedExport, false)
                })
            }
        }
    }
}

private enum class AiEditorTool(val title: Int) {
    UPSCALE(R.string.ai_enhance), EXPAND(R.string.expand_title),
}

private enum class Tool { CROP, TRANSFORM, COLOR, REMOVE, TEXTURE, SKIN_EDGE }

@Composable
private fun Control(label: Int, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
    Slider(value = value, onValueChange = onChange, valueRange = range, enabled = range.endInclusive > range.start)
}

internal suspend fun <T> imageOrNull(block: suspend () -> T): T? = try {
    block()
} catch (error: CancellationException) {
    throw error
} catch (_: OutOfMemoryError) {
    null
} catch (_: Exception) {
    null
}

