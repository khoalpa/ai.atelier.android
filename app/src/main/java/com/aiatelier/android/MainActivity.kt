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
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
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
    val editorOpen = !settingsOpen && !detail && page == HomePage.STUDIO && draft != null
    var editorMenu by remember { mutableStateOf(false) }
    var fileInfo by rememberSaveable(draft?.id) { mutableStateOf(false) }
    val openSettings = {
        settingsFromTool = false
        settingsPage = SettingsPage.ROOT
    }
    val inlineReview = review.takeIf { inlineTool != null }
    val undoAi = draft?.takeIf { it.history.index == 0 }?.let(studio::aiEditSource)
    val redoAi = draft?.let(studio::aiEditRedo)
    var fullscreen by rememberSaveable(draft?.id) { mutableStateOf(false) }
    var photoZoom by rememberSaveable(draft?.id) { mutableFloatStateOf(PhotoScale.FIT.factor) }
    val photoScale = PhotoScale(photoZoom)
    val setPhotoScale: (PhotoScale) -> Unit = { photoZoom = it.factor }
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
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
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
            if (!immersive && !settingsOpen && !detail && (page != HomePage.STUDIO || draft == null)) NavigationBar {
                HomePage.entries.forEach { destination ->
                    val label = stringResource(destination.title)
                    NavigationBarItem(selected = page == destination, enabled = inlineTool == null, onClick = { page = destination },
                        icon = { Icon(destination.icon, contentDescription = null) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
        },
        topBar = {
            if (!immersive) TopAppBar(
                title = {
                    val title = when {
                        settingsOpen -> stringResource(checkNotNull(settingsPage).title)
                        page == HomePage.STUDIO && draft != null && studio.savedReview == null -> draftTitle(draft)
                        review != null -> stringResource(R.string.compare_title)
                        aiOpen && removalOpen -> stringResource(R.string.removal_title)
                        aiOpen -> stringResource(R.string.ai_nav)
                        page != HomePage.STUDIO -> stringResource(page.title)
                        draft != null -> draftTitle(draft)
                        else -> null
                    }
                    if (editorOpen && title != null) EditorFileTitle(title) { fileInfo = true }
                    else if (title == null) AtelierBrand(24.dp)
                    else Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    if (settingsOpen || detail || inlineTool != null) {
                        ToolbarAction(Icons.AutoMirrored.Filled.ArrowBack, R.string.back, settingsOpen || !studio.busy || review == null, goBack)
                    } else if (page == HomePage.STUDIO && draft != null) {
                        ToolbarAction(Icons.AutoMirrored.Filled.ArrowBack, R.string.back, !studio.busy) {
                            backDispatcher?.onBackPressed() ?: goBack()
                        }
                    }
                },
                actions = {
                    if (editorOpen) {
                        Button(onClick = { exportOpen = true }, enabled = !studio.busy && (inlineTool == null || review != null),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            Text(stringResource(R.string.export_photo), maxLines = 1)
                        }
                        Box {
                            ToolbarAction(Icons.Default.MoreVert, R.string.upscale_more, true) { editorMenu = true }
                            DropdownMenu(expanded = editorMenu, onDismissRequest = { editorMenu = false }) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.editor_file_info)) }, onClick = {
                                    editorMenu = false
                                    fileInfo = true
                                })
                                DropdownMenuItem(text = { Text(stringResource(R.string.settings)) },
                                    enabled = inlineTool == null, onClick = {
                                        editorMenu = false
                                        openSettings()
                                    })
                            }
                        }
                    } else if (!settingsOpen && review != null) {
                        LabeledPhotoAction(R.string.export_photo, onClick = { exportOpen = true }, enabled = !studio.busy)
                    }
                    if (!editorOpen && !settingsOpen && !detail && inlineTool == null) {
                        ToolbarAction(Icons.Default.Settings, R.string.settings, true, openSettings)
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
                    scale = photoScale, selectScale = setPhotoScale, anchor = anchor, moveAnchor = moveAnchor,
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
                                item.useEsrgan, item.connectPattern, detailStrength = item.detailStrength)
                        }
                        removalOpen = item.removal
                        lamaContext = if (item.legacyRemoval) LamaContext.STANDARD else item.lamaContext
                        restoreTexture = !item.legacyRemoval && item.texture
                        useEsrgan = !item.legacyRemoval && item.useEsrgan
                        connectPattern = !item.legacyRemoval && item.connectPattern
                        aiOpen = true
                    })
                draft == null -> StudioStart(studio, importPhoto, ::openDraft, onViewAll = {
                    showLibraryResults = false
                    page = HomePage.LIBRARY
                })
                else -> editorState.SaveableStateProvider(draft.id) {
                    Editor(draft, studio, immersive, setFullscreen, photoScale, setPhotoScale, anchor, moveAnchor,
                        undo = {
                            if (undoAi != null) studio.undoAiEdit(draft, undoAi) else studio.update(draft.history.undo())
                        }, redo = {
                            if (redoAi != null) studio.redoAiEdit(draft, redoAi) else studio.update(draft.history.redo())
                        }, canUndo = undoAi != null || draft.history.index > 0,
                        canRedo = redoAi != null || draft.history.index < draft.history.entries.lastIndex,
                        inlineTool = inlineTool, result = inlineReview,
                        selectAiTool = { tool ->
                            if (tool == null) moveAnchor(Offset(anchor.x.coerceIn(0f, 1f), anchor.y.coerceIn(0f, 1f)))
                            studio.discardOffline()
                            inlineTool = tool
                        }, applyAi = { studio.applyOffline(inline = true) { inlineTool = null } }, onAiModel = {
                            settingsFromTool = true
                            settingsPage = SettingsPage.UPSCALE
                        })
                }
            }
            if (editorOpen && fileInfo) {
                EditorFileInfo(studio, draft) { fileInfo = false }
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
    undo: () -> Unit, redo: () -> Unit, canUndo: Boolean, canRedo: Boolean,
    inlineTool: AiEditorTool?, result: OfflineResult?, selectAiTool: (AiEditorTool?) -> Unit,
    applyAi: () -> Unit, onAiModel: () -> Unit,
) {
    val history = draft.history
    var edge by rememberSaveable { mutableStateOf(ExpandEdge.RIGHT) }
    var mirrorExpansion by rememberSaveable { mutableStateOf(false) }
    var expansion by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.Saver(
        save = { intArrayOf(it.left, it.right, it.top, it.bottom) },
        restore = { Expansion(it[0], it[1], it[2], it[3]) },
    )) { mutableStateOf(Expansion()) }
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
    val removalOpen = tool == Tool.REMOVE
    val textureOpen = tool == Tool.TEXTURE
    val regionEffectOpen = removalOpen || textureOpen
    var textureMode by remember(tool) { mutableStateOf(TextureMode.DETAIL) }
    var detailStrength by remember(tool) { mutableFloatStateOf(0.35f) }
    var choosingSample by remember(tool) { mutableStateOf(false) }
    var textureSample by remember(tool) { mutableStateOf<DonorArea?>(null) }
    val textureModelReady = studio.modelStatus(textureMode.model).ready
    var removalTool by remember(tool) { mutableStateOf(RemovalSelectionTool.BRUSH) }
    var protected by remember(tool) { mutableStateOf(emptyList<MaskStroke>()) }
    var removalTap by remember(tool) { mutableStateOf<MaskPoint?>(null) }
    var removalHint by remember(tool) { mutableStateOf<Int?>(null) }
    var wideRemoval by remember(tool) { mutableStateOf(false) }
    val removalResult = studio.offlineResult.takeIf {
        regionEffectOpen && it?.origin?.draftId == draft.id && it.origin.removalMethod != null
    }
    val lamaReady = studio.modelStatus(LocalModel.LAMA).ready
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
    DisposableEffect(regionEffectOpen) {
        onDispose {
            if (regionEffectOpen) studio.discardOffline()
        }
    }
    BackHandler(enabled = tool != null) {
        if (regionEffectOpen && (studio.busy || removalResult != null)) {
            studio.discardOffline()
            before = false
            return@BackHandler
        }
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
            fullscreen, setFullscreen,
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
    var edgePreview by remember(tool, stagedEffect) { mutableStateOf(false) }
    var edgePreviewAttempt by remember(tool) { mutableIntStateOf(0) }
    var suggestEdges by remember(tool) { mutableStateOf(false) }
    var edgeSuggestionMessage by remember(tool) { mutableStateOf<Int?>(null) }
    val subjectReady = studio.modelStatus(LocalModel.CROP_SUBJECT).ready
    val canPreviewEdges = edgeModelReady && edgeStrength > 0f && edgeStrokes.any { !it.erase }
    LaunchedEffect(skinEdgeOpen, suggestEdges, subjectReady, source, original, history) {
        val image = source
        val input = original
        if (!skinEdgeOpen || !suggestEdges || !subjectReady || image == null || input == null) return@LaunchedEffect
        val baseline = history.current.copy(mask = emptyList())
        val suggestion = try {
            val bitmap = if (baseline == Edits()) input else studio.renderStudioPreview(draft, input, baseline)
            studio.suggestSkinEdges(bitmap, MaskGeometry(image.width, image.height, baseline))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        when {
            suggestion == null -> edgeSuggestionMessage = R.string.skin_edge_detection_failed
            suggestion.isEmpty() -> edgeSuggestionMessage = R.string.skin_edge_no_suggestion
            else -> selection?.let {
                selection = it.push(it.current.copy(mask = suggestion + it.current.mask))
                before = false
                showMask = true
            }
        }
        suggestEdges = false
    }
    val localColor = colorOpen && colorStrokes.isNotEmpty()
    val colorChanged = workingEdits.brightness != 0f || workingEdits.contrast != 0f || workingEdits.saturation != 0f
    val appliedColor = if (localColor) {
        val current = history.current
        val effect = LocalColorEdit(workingEdits.brightness, workingEdits.contrast, workingEdits.saturation, colorStrokes)
        if (colorChanged) current.copy(localColors = current.localColors + effect, mask = colorStrokes) else current
    } else workingEdits
    val baselineEdits = remember(appliedColor) { appliedColor.copy(mask = emptyList()) }
    val edits = if (skinEdgeOpen && edgePreview && canPreviewEdges) {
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
    val edited by key(original, draft.id, previewEdits, edgeModelReady, edgePreviewAttempt) {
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
        skinEdgeOpen && edgePreview -> R.string.skin_edge_after
        before -> R.string.original
        else -> R.string.edited
    })
    val geometry = remember(source, previewEdits) {
        source?.let { MaskGeometry(it.width, it.height, previewEdits) }
    }
    LaunchedEffect(removalTap) {
        val point = removalTap ?: return@LaunchedEffect
        val bitmap = edited ?: return@LaunchedEffect
        val frame = geometry ?: return@LaunchedEffect
        val protect = removalTool == RemovalSelectionTool.PROTECT
        try {
            val suggestion = studio.removalSelection(bitmap, frame, point, protect)
            if (suggestion.isEmpty()) removalHint = R.string.removal_tap_missed
            else if (protect) protected = suggestion
            else selection?.let { selection = it.push(it.current.copy(mask = it.current.mask + suggestion)) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            removalHint = R.string.preview_unavailable
        } finally {
            removalTap = null
        }
    }
    val maskHistory = selection
    val strokes = maskHistory?.current?.mask.orEmpty()
    val brushOpen = maskHistory != null
    val overlay: (@Composable ((IntSize) -> MaskWindow) -> Unit)? =
        if (!before && geometry != null && (brushOpen || strokes.isNotEmpty())) {
            { window ->
                val detect = removalOpen && removalTool.usesModel()
                SelectionOverlay(geometry, strokes, showMask,
                    brushOpen && !moveOnly && !choosingSample && showMask && (!regionEffectOpen ||
                        !studio.busy && removalTap == null && (!detect || subjectReady && edited != null)),
                    erase, brushSize * minOf(geometry.width, geometry.height), window,
                    lasso = regionEffectOpen && removalTool == RemovalSelectionTool.LASSO,
                    tap = if (detect) { point -> removalHint = null; removalTap = point } else null,
                ) { stroke ->
                    selection?.let { selection = it.push(it.current.copy(mask = it.current.mask + stroke)) }
                }
                if (textureOpen && textureMode == TextureMode.SAMPLE && showMask) {
                    DonorOverlay(textureSample, choosingSample && !moveOnly, window,
                        geometry = geometry) {
                        textureSample = it
                        choosingSample = false
                    }
                }
                if (removalOpen && protected.isNotEmpty()) {
                    SelectionOverlay(geometry, protected, showMask, false, false, 0f, window,
                        tint = Color(0xFF51CFFF)) {}
                }
            }
        } else null
    val region = if (previewEdits == Edits()) source else if (scale == PhotoScale.FIT && edited == null) null else key(previewEdits, edgeModelReady) {
        val editedRegion by produceState<RegionImage?>(null, draft.id) {
            value = imageOrNull { studio.regionImage(draft, previewEdits) }
        }
        editedRegion
    }
    val expansionOpen = inlineTool == AiEditorTool.EXPAND
    val adjustExpansion = expansionOpen && result == null
    val input = geometry?.let { UpscaleSize(it.width, it.height) }
    val showOriginalResult = showInput && result?.original != null
    val upscale = if (inlineTool == AiEditorTool.UPSCALE) {
        rememberUpscaleOptions(studio, draft, onModel = onAiModel, moveAnchor = moveAnchor)
    } else null
    val originalRegion = source
    val dimensions = if (originalRegion != null && geometry != null) {
        val output = if (trimPreview) MaskGeometry(originalRegion.width, originalRegion.height, workingEdits) else geometry
        if (originalRegion.width == output.width && originalRegion.height == output.height) {
            stringResource(R.string.pixel_dimensions, output.width, output.height)
        } else {
            stringResource(R.string.studio_dimensions, originalRegion.width, originalRegion.height, output.width, output.height)
        }
    } else null
    val toolScroll = rememberScrollState()
    val overview: (@Composable () -> Unit)? = if (tool == null && inlineTool == null) {
        {
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (studio.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 8.dp))
                    else if (dimensions != null) Text(dimensions, style = MaterialTheme.typography.labelSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                AtelierAction(ActionIcon.Undo, R.string.undo, enabled = !studio.busy && canUndo, onClick = undo)
                AtelierAction(ActionIcon.Redo, R.string.redo, enabled = !studio.busy && canRedo, onClick = redo)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val toolWidth = (maxWidth / if (maxWidth < 345.dp) 3.25f else 4.25f).coerceIn(76.dp, 112.dp)
                Row(Modifier.fillMaxWidth().horizontalScroll(toolScroll)) {
                    EditorToolButton(ActionIcon.Crop, R.string.crop, toolWidth,
                        enabled = !studio.busy && original != null && source != null) {
                        before = false
                        tool = Tool.CROP
                    }
                    EditorToolButton(ActionIcon.Rotate, R.string.rotate_flip, toolWidth, enabled = !studio.busy) {
                        before = false
                        editing = workingEdits
                        tool = Tool.TRANSFORM
                    }
                    EditorToolButton(ActionIcon.Sliders, R.string.color, toolWidth, enabled = !studio.busy && original != null) {
                        before = false
                        colorStrokes = emptyList()
                        editing = workingEdits
                        tool = Tool.COLOR
                    }
                    EditorToolButton(ActionIcon.Upscale, R.string.ai_enhance, toolWidth,
                        enabled = !studio.busy && displayed != null && !previewFailed) {
                        before = false
                        selectAiTool(AiEditorTool.UPSCALE)
                    }
                    EditorToolButton(ActionIcon.Expand, R.string.expand_title, toolWidth,
                        enabled = !studio.busy && displayed != null && geometry != null && !previewFailed) {
                        before = false
                        edge = ExpandEdge.RIGHT
                        expansion = Expansion()
                        selectAiTool(AiEditorTool.EXPAND)
                    }
                    EditorToolButton(ActionIcon.SkinEdge, R.string.skin_edge_title, toolWidth,
                        enabled = !studio.busy && original != null && geometry != null) {
                        edgeStrength = 0.3f
                        openSelection()
                        tool = Tool.SKIN_EDGE
                    }
                    EditorToolButton(ActionIcon.RemoveObject, R.string.removal_title, toolWidth,
                        enabled = !studio.busy && original != null && geometry != null) {
                        openSelection()
                        tool = Tool.REMOVE
                    }
                    EditorToolButton(ActionIcon.Texture, R.string.removal_restore_texture, toolWidth,
                        enabled = !studio.busy && original != null && geometry != null) {
                        openSelection()
                        tool = Tool.TEXTURE
                    }
                }
            }
        }
    } else null

    val expansionOutputOffset = if (expansionOpen && !showOriginalResult) {
        Offset(expansion.left.toFloat(), expansion.top.toFloat())
    } else Offset.Zero
    val comparisonSize = result?.let { it.zoomSize(showOriginalResult) }
    val comparisonAnchor = if (expansionOpen && result != null && comparisonSize != null) {
        Offset((anchor.x * result.inputWidth + expansionOutputOffset.x) / comparisonSize.width,
            (anchor.y * result.inputHeight + expansionOutputOffset.y) / comparisonSize.height)
    } else anchor
    val moveComparisonAnchor: (Offset) -> Unit = { point ->
        if (expansionOpen && result != null && comparisonSize != null) {
            moveAnchor(Offset((point.x * comparisonSize.width - expansionOutputOffset.x) / result.inputWidth,
                (point.y * comparisonSize.height - expansionOutputOffset.y) / result.inputHeight))
        } else moveAnchor(point)
    }
    val zoomTarget = when {
        adjustExpansion -> null
        comparisonSize != null -> PhotoZoomTarget(comparisonSize, comparisonAnchor, moveComparisonAnchor)
        removalResult != null -> PhotoZoomTarget(removalResult.zoomSize(before), anchor, moveAnchor)
        geometry != null && original != null -> PhotoZoomTarget(IntSize(geometry.width, geometry.height), anchor, moveAnchor)
        else -> null
    }
    PhotoWorkspace(fullscreen, setFullscreen, scale, { selectScale(it); moveOnly = false },
        toolTitle = inlineTool?.title ?: tool?.title,
        showScale = !adjustExpansion,
        overview = overview,
        zoomTarget = zoomTarget,
        onPinchScale = selectScale,
        scrollKey = Triple(tool, inlineTool, result != null),
        image = { viewport ->
            if (removalResult != null) {
                OfflineResultImage(removalResult, before,
                    stringResource(if (before) R.string.compare_before else R.string.compare_after),
                    viewport, scale, anchor, moveAnchor)
            } else if (result != null) {
                val comparisonLabel = stringResource(if (showOriginalResult) R.string.compare_before else R.string.compare_after)
                if (expansionOpen && scale == PhotoScale.FIT) {
                    val output = !showOriginalResult
                    val bitmap = if (output) result.enhanced else checkNotNull(result.original)
                    ExpansionViewport(viewport, bitmap, UpscaleSize(result.inputWidth, result.inputHeight),
                        expansion, comparisonLabel, enabled = false, selectedEdge = edge, changeEdge = { _, _ -> },
                        comparison = true, expandedResult = output)
                } else OfflineResultImage(result, showOriginalResult, comparisonLabel, viewport, scale,
                    comparisonAnchor, moveComparisonAnchor)
            } else if (adjustExpansion && input != null && displayed != null && !previewFailed) {
                ExpansionViewport(viewport, displayed, input, expansion, label,
                    enabled = !studio.busy, selectedEdge = edge, changeEdge = { side, amount ->
                        edge = side
                        expansion = expansion.with(side, amount)
                    })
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
                                modifier = Modifier.fillMaxSize(), contentScale = geometry?.let {
                                    photoFit(IntSize(it.width, it.height))
                                } ?: ContentScale.Fit)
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
            if (regionEffectOpen) {
                AtelierAction(ActionIcon.Compare, if (before) R.string.compare_after else R.string.compare_before,
                    selected = before, enabled = removalResult != null) { before = !before }
            } else if (inlineTool != null) {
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
                }
            }
        },
        footer = {
            if (inlineTool != null) {
                if (studio.busy) {
                    if (expansionOpen) AtelierAction(ActionIcon.Close, R.string.cancel, onClick = studio::cancelOffline)
                } else if (result == null) {
                    AtelierAction(ActionIcon.Close, R.string.cancel) { selectAiTool(null) }
                    upscale?.footer?.invoke()
                    if (expansionOpen && input != null && displayed != null && !previewFailed &&
                        studio.modelStatus(LocalModel.LAMA).ready
                    ) {
                        LabeledPhotoAction(R.string.expand_generate,
                            enabled = expansion.hasExtension && expansion.fits(input) && studio.modelOperation == null) {
                            mirrorExpansion = false
                            studio.expandOffline(draft, expansion)
                        }
                    }
                } else {
                    AtelierAction(ActionIcon.Sliders, R.string.ai_adjust_settings) {
                        studio.discardOffline()
                    }
                    if (expansionOpen) {
                        AtelierAction(ActionIcon.Refresh, R.string.expand_regenerate,
                            enabled = studio.modelOperation == null) {
                            mirrorExpansion = !mirrorExpansion
                            studio.expandOffline(draft, expansion, mirrorExpansion)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    AtelierAction(ActionIcon.Close, R.string.cancel) { selectAiTool(null) }
                    LabeledPhotoAction(if (upscale == null) R.string.apply_edit else R.string.upscale_save_copy,
                        onClick = applyAi)
                }
            } else if (regionEffectOpen) {
                if (studio.busy) {
                    AtelierAction(ActionIcon.Close, R.string.cancel, enabled = removalResult == null,
                        onClick = studio::cancelOffline)
                } else if (removalResult != null) {
                    AtelierAction(ActionIcon.Sliders, R.string.removal_edit_mask) {
                        studio.discardOffline()
                        before = false
                    }
                    Spacer(Modifier.weight(1f))
                    AtelierAction(ActionIcon.Close, R.string.cancel) {
                        studio.discardOffline()
                        tool = null
                    }
                    LabeledPhotoAction(R.string.apply_edit) {
                        studio.applyOffline(inline = true) {}
                    }
                } else {
                    AtelierAction(ActionIcon.Undo, R.string.undo, enabled = removalTap == null &&
                        (maskHistory?.index ?: 0) > 0) { selection = maskHistory?.undo() }
                    AtelierAction(ActionIcon.Redo, R.string.redo, enabled = removalTap == null &&
                        maskHistory != null && maskHistory.index < maskHistory.entries.lastIndex) {
                        selection = maskHistory?.redo()
                    }
                    Spacer(Modifier.weight(1f))
                    AtelierAction(ActionIcon.Close, R.string.cancel) { selection = null; tool = null }
                    val sampleMode = textureOpen && textureMode == TextureMode.SAMPLE
                    val ready = if (textureOpen) textureModelReady else lamaReady
                    LabeledPhotoAction(R.string.upscale_preview,
                        enabled = ready && studio.modelOperation == null && removalTap == null &&
                            strokes.any { !it.erase } && (!sampleMode || textureSample != null)) {
                        val mask = strokes + protected.map { it.copy(erase = true) }
                        val staged = draft.copy(history = history.push(history.current.copy(mask = mask)))
                        before = false
                        choosingSample = false
                        studio.enhanceOffline(staged, removal = true,
                            lamaContext = if (wideRemoval) LamaContext.HIGH else LamaContext.ADAPTIVE,
                            donor = textureSample.takeIf { sampleMode }, texture = sampleMode,
                            connectPattern = sampleMode,
                            detailStrength = detailStrength.takeIf { textureOpen && !sampleMode })
                    }
                }
            } else if (brushOpen) {
                AtelierAction(ActionIcon.Undo, R.string.undo, enabled = maskHistory.index > 0) { selection = maskHistory.undo() }
                AtelierAction(ActionIcon.Redo, R.string.redo, enabled = maskHistory.index < maskHistory.entries.lastIndex) {
                    selection = maskHistory.redo()
                }
                Spacer(Modifier.weight(1f))
                AtelierAction(ActionIcon.Close, R.string.cancel) {
                    if (skinEdgeOpen && edgePreview) {
                        edgePreview = false
                        showMask = true
                    } else {
                        selection = null
                        if (!colorOpen) tool = null
                    }
                    before = false
                }
                LabeledPhotoAction(if (skinEdgeOpen) R.string.apply_edit else R.string.mask_confirm,
                    enabled = !studio.busy && strokes.any { !it.erase } &&
                        (!skinEdgeOpen || !before && edgePreview && edited != null && edits != baselineEdits)) {
                    when {
                        colorOpen -> {
                            if (!localColor) editing = history.current.copy(brightness = 0f, contrast = 0f, saturation = 0f)
                            colorStrokes = strokes
                        }
                        skinEdgeOpen -> studio.update(history.push(history.current.copy(skinEdges = edits.skinEdges)))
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
                LabeledPhotoAction(R.string.apply_edit,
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
            if (studio.busy && upscale != null && result == null) {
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
            }
            if (result != null) {
                Text(stringResource(R.string.pixel_dimensions,
                    if (showOriginalResult) result.inputWidth else result.width,
                    if (showOriginalResult) result.inputHeight else result.height))
            }
            if (inlineTool == AiEditorTool.UPSCALE) {
                if (!studio.busy && result == null) upscale?.controls?.invoke()
            } else if (!studio.busy && result == null && input != null && displayed != null && !previewFailed) {
                ExpansionControls(studio, input, expansion, edge, { edge = it }, { expansion = it })
            }
            return@PhotoWorkspace
        }
        if (studio.busy) {
            val progress = studio.offlineProgress.takeIf { regionEffectOpen }
            if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { progress.first.toFloat() / progress.second },
                modifier = Modifier.fillMaxWidth())
        }
        if (showEdgeModel) {
            Text(stringResource(R.string.skin_edge_model_required), style = MaterialTheme.typography.bodySmall)
            ModelControls(studio, LocalModel.ESRGAN)
        }
        if (dimensions != null) Text(dimensions, style = MaterialTheme.typography.labelMedium)
        if (removalResult != null || regionEffectOpen && studio.busy) return@PhotoWorkspace
        if (brushOpen) {
            if (removalOpen) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val actions = listOf(
                        Triple(RemovalSelectionTool.OBJECT, ActionIcon.Sparkles, R.string.removal_tap),
                        Triple(RemovalSelectionTool.PROTECT, ActionIcon.Eye, R.string.removal_protect),
                        Triple(RemovalSelectionTool.LASSO, ActionIcon.Selection, R.string.removal_lasso),
                    )
                    for ((mode, icon, title) in actions) {
                        AtelierAction(icon, title, selected = removalTool == mode && !moveOnly,
                            enabled = removalTap == null) {
                            removalTool = mode
                            moveOnly = false
                            erase = false
                            showMask = true
                            removalHint = null
                        }
                    }
                    if (protected.isNotEmpty()) {
                        AtelierAction(ActionIcon.Close, R.string.removal_clear_protection,
                            enabled = removalTap == null) { protected = emptyList() }
                    }
                }
                if (removalTool.usesModel()) {
                    Text(stringResource(if (removalTool == RemovalSelectionTool.PROTECT)
                        R.string.removal_protect_hint else R.string.removal_tap_hint),
                        style = MaterialTheme.typography.bodySmall)
                    if (!subjectReady) ModelControls(studio, LocalModel.CROP_SUBJECT)
                }
                if (removalTap != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                removalHint?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                if (!lamaReady) ModelControls(studio, LocalModel.LAMA)
                FilterChip(selected = wideRemoval, onClick = { wideRemoval = !wideRemoval },
                    label = { Text(stringResource(R.string.removal_quality_high)) })
            }
            if (textureOpen) {
                TextureControls(studio, textureMode, { mode ->
                    textureMode = mode
                    choosingSample = false
                }, detailStrength, { detailStrength = it }, choosingSample, textureSample != null) {
                    choosingSample = !choosingSample
                    moveOnly = false
                    showMask = true
                    before = false
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (textureOpen) {
                    AtelierAction(ActionIcon.Selection, R.string.texture_outline,
                        selected = removalTool == RemovalSelectionTool.LASSO && !choosingSample && !moveOnly) {
                        choosingSample = false
                        removalTool = RemovalSelectionTool.LASSO
                        erase = false
                        moveOnly = false
                        showMask = true
                    }
                }
                if (skinEdgeOpen) {
                    AtelierAction(ActionIcon.Sparkles, R.string.skin_edge_detect, selected = suggestEdges,
                        enabled = !studio.busy && source != null && original != null) {
                        edgeSuggestionMessage = null
                        suggestEdges = !suggestEdges
                    }
                }
                if (!skinEdgeOpen && history.current.mask.any { !it.erase } && strokes != history.current.mask) {
                    AtelierAction(ActionIcon.Selection, R.string.mask_reuse) {
                        selection = maskHistory.push(maskHistory.current.copy(mask = history.current.mask))
                        showMask = true
                        before = false
                    }
                }
                AtelierAction(ActionIcon.Brush, R.string.mask_brush,
                    selected = !erase && !moveOnly && !choosingSample && (!regionEffectOpen || removalTool == RemovalSelectionTool.BRUSH),
                    enabled = removalTap == null) {
                    choosingSample = false
                    removalTool = RemovalSelectionTool.BRUSH
                    erase = false
                    moveOnly = false
                    showMask = true
                    before = false
                }
                AtelierAction(ActionIcon.Eraser, R.string.mask_eraser, selected = erase && !moveOnly && !choosingSample,
                    enabled = removalTap == null) {
                    choosingSample = false
                    removalTool = RemovalSelectionTool.BRUSH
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
            if (!choosingSample && (!regionEffectOpen || removalTool == RemovalSelectionTool.BRUSH) &&
                (!skinEdgeOpen || showMask && !moveOnly && !before)) {
                Control(R.string.mask_size, brushSize, 0.002f..0.15f) { brushSize = it }
            }
            if (skinEdgeOpen) {
                if (suggestEdges) {
                    if (subjectReady) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else ModelControls(studio, LocalModel.CROP_SUBJECT)
                }
                edgeSuggestionMessage?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                Text(stringResource(R.string.skin_edge_hint), style = MaterialTheme.typography.bodySmall)
                Control(R.string.skin_edge_strength, edgeStrength, 0f..1f) {
                    edgeStrength = it
                    before = false
                }
                TextButton(enabled = canPreviewEdges, onClick = {
                    if (edgePreview && previewFailed) edgePreviewAttempt++
                    edgePreview = !edgePreview || previewFailed
                    before = false
                    showMask = !edgePreview
                }) {
                    Text(stringResource(if (edgePreview && !previewFailed) R.string.skin_edge_edit_selection
                        else R.string.upscale_preview))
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
                LabeledPhotoAction(R.string.export_photo,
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

private enum class Tool(val title: Int) {
    CROP(R.string.crop),
    TRANSFORM(R.string.rotate_flip),
    COLOR(R.string.color),
    REMOVE(R.string.removal_title),
    TEXTURE(R.string.removal_restore_texture),
    SKIN_EDGE(R.string.skin_edge_title),
}

@Composable
internal fun Control(label: Int, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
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

