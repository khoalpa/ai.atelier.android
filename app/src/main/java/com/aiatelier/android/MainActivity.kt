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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    val review = studio.savedReview ?: studio.offlineResult.takeIf { aiOpen }
    val detail = aiOpen || studio.savedReview != null
    val context = LocalContext.current
    val draft = studio.selected
    var fullscreen by rememberSaveable(draft?.id) { mutableStateOf(false) }
    var pixelMode by rememberSaveable(draft?.id) { mutableStateOf(false) }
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
    var exportOpen by rememberSaveable(draft?.id, review?.file?.path) { mutableStateOf(false) }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = documentId
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null && id != null) {
            studio.document(id, ExportFormat.valueOf(documentFormat), uri, documentQuality, documentResult)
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
                else -> SettingsPage.ROOT
            }
            studio.savedReview != null && !studio.busy -> studio.closeSavedReview()
            aiOpen && (!studio.busy || review == null) -> aiOpen = false
            !detail && page != HomePage.STUDIO -> page = HomePage.STUDIO
            !detail && !studio.busy -> studio.close()
        }
    }
    BackHandler(enabled = settingsOpen || detail || page != HomePage.STUDIO || draft != null, onBack = goBack)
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
                    NavigationBarItem(selected = page == destination, onClick = { page = destination },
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
                    if (settingsOpen || detail) {
                        ToolbarAction(Icons.AutoMirrored.Filled.ArrowBack, R.string.back, settingsOpen || !studio.busy || review == null, goBack)
                    } else if (page == HomePage.STUDIO && draft != null) {
                        ToolbarAction(Icons.AutoMirrored.Filled.ArrowBack, R.string.back, !studio.busy, goBack)
                    }
                },
                actions = {
                    if (!settingsOpen && !detail && page == HomePage.STUDIO && draft != null) {
                        val history = draft.history
                        AtelierAction(ActionIcon.Undo, R.string.undo, enabled = !studio.busy && history.index > 0) {
                            studio.update(history.undo())
                        }
                        AtelierAction(ActionIcon.Redo, R.string.redo, enabled = !studio.busy && history.index < history.entries.lastIndex) {
                            studio.update(history.redo())
                        }
                    }
                    if (!settingsOpen && (review != null || !detail && page == HomePage.STUDIO && draft != null)) {
                        AtelierAction(ActionIcon.Export, R.string.export_photo, onClick = { exportOpen = true }, enabled = !studio.busy)
                    }
                    if (!settingsOpen && !detail) {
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
                    pixelMode = pixelMode, selectScale = { pixelMode = it }, anchor = anchor, moveAnchor = moveAnchor,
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
                else -> key(draft.id) {
                    Editor(draft, studio, immersive, setFullscreen, pixelMode, { pixelMode = it }, anchor, moveAnchor, onEnhance = {
                        studio.discardOffline()
                        legacyRetryId = null
                        removalOpen = false
                        aiOpen = true
                    }, onRemove = {
                        studio.discardOffline()
                        legacyRetryId = null
                        removalOpen = true
                        lamaContext = LamaContext.STANDARD
                        restoreTexture = false
                        useEsrgan = false
                        connectPattern = false
                        aiOpen = true
                    })
                }
            }
            val target = review?.savedDraft ?: review?.let { Draft(it.origin?.draftId ?: "result") } ?: draft
            if (exportOpen && target != null && !settingsOpen) {
                ExportSheet(target, studio, review, studio.settings, onDismiss = { exportOpen = false }) { format, quality, share ->
                    if (share) studio.share(target, format, quality, review) { uri ->
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = format.mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri(null, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, context.getString(R.string.share)))
                    } else if (Build.VERSION.SDK_INT >= 29) {
                        studio.gallery(target, format, quality, review)
                    } else {
                        documentId = target.id
                        documentResult = review?.file?.path
                        documentFormat = format.name
                        documentQuality = quality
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
    pixelMode: Boolean, selectScale: (Boolean) -> Unit, anchor: Offset, moveAnchor: (Offset) -> Unit,
    onEnhance: () -> Unit, onRemove: () -> Unit,
) {
    val history = draft.history
    var edgeStrength by remember { mutableStateOf(0.4f) }
    val original by produceState<Bitmap?>(null, draft.id) { value = imageOrNull { studio.preview(draft) } }
    var editing by remember { mutableStateOf<Edits?>(null) }
    var tool by remember { mutableStateOf<Tool?>(null) }
    var selection by remember(draft.id, history) { mutableStateOf<History?>(null) }
    var erase by remember { mutableStateOf(false) }
    var moveOnly by remember { mutableStateOf(false) }
    var showMask by remember { mutableStateOf(true) }
    var brushSize by remember { mutableStateOf(0.025f) }
    var before by rememberSaveable { mutableStateOf(false) }
    var previewFailed by remember { mutableStateOf(false) }
    LaunchedEffect(history) {
        if (editing != null) {
            editing = null
            tool = null
        }
        if ((tool == Tool.SELECTION || tool == Tool.SKIN_EDGE) && selection == null) tool = null
    }
    BackHandler(enabled = tool != null) { editing = null; selection = null; tool = null; before = false }
    val workingEdits = editing ?: history.current
    val source by produceState<RegionImage?>(null, draft.id) {
        value = imageOrNull { studio.regionImage(draft, Edits()) }
    }
    val skinEdgeOpen = tool == Tool.SKIN_EDGE
    val edgeStrokes = selection?.current?.mask.orEmpty()
    val stagedEffect = SkinEdgeEdit(edgeStrength, edgeStrokes)
    val baselineEdits = remember(workingEdits) { workingEdits.copy(mask = emptyList()) }
    val edits = if (skinEdgeOpen && edgeStrength > 0f && edgeStrokes.any { !it.erase }) {
        baselineEdits.copy(skinEdges = baselineEdits.skinEdges + stagedEffect)
    } else baselineEdits
    val previewEdits = when {
        !before -> edits
        tool == null -> Edits()
        else -> history.current.copy(mask = emptyList())
    }
    val edited by key(original, source, previewEdits) {
        produceState<Bitmap?>(null) {
            val input = original
            if (input != null) {
                previewFailed = false
                value = imageOrNull { withContext(Dispatchers.Default) { renderEdits(input, previewEdits,
                    sourceWidth = source?.width ?: input.width, sourceHeight = source?.height ?: input.height) } }
                previewFailed = value == null
            }
        }
    }
    val displayed = if (before && tool == null) original else edited ?: original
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
    val strokes = maskHistory?.current?.mask ?: workingEdits.mask
    val brushOpen = (tool == Tool.SELECTION || skinEdgeOpen) && maskHistory != null
    val overlay: (@Composable ((IntSize) -> MaskWindow) -> Unit)? =
        if (!before && geometry != null && (brushOpen || strokes.isNotEmpty())) {
            { window ->
                SelectionOverlay(geometry, strokes, showMask, brushOpen && !moveOnly && showMask,
                    erase, brushSize * minOf(geometry.width, geometry.height), window) { stroke ->
                    selection?.let { selection = it.push(it.current.copy(mask = it.current.mask + stroke)) }
                }
            }
        } else null
    val region = if (previewEdits == Edits()) source else key(previewEdits) {
        val editedRegion by produceState<RegionImage?>(null, draft.id) {
            value = imageOrNull { studio.regionImage(draft, previewEdits) }
        }
        editedRegion
    }
    PhotoWorkspace(fullscreen, setFullscreen, pixelMode, { selectScale(it); moveOnly = false },
        image = { viewport ->
            if (pixelMode && region != null) {
                RegionViewport(region, label, anchor, moveAnchor, viewport, pan = before || !brushOpen || moveOnly || !showMask) { x, y ->
                    overlay?.invoke { pixelMaskWindow(x, y) }
                }
            } else {
                Box(viewport, contentAlignment = Alignment.Center) {
                    when {
                        pixelMode -> Text(stringResource(R.string.offline_zoom_unavailable), color = Color.White)
                        displayed == null || previewFailed && !before -> Text(stringResource(R.string.preview_unavailable), color = Color.White)
                        else -> {
                            Image(displayed.asImageBitmap(), label,
                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            if (geometry != null && (edited != null || edits == Edits())) overlay?.invoke {
                                fitMaskWindow(it, IntSize(displayed.width, displayed.height), geometry)
                            }
                        }
                    }
                }
            }
        },
        compare = {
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
        },
        footer = {
            if (brushOpen) {
                AtelierAction(ActionIcon.Undo, R.string.undo, enabled = maskHistory.index > 0) { selection = maskHistory.undo() }
                AtelierAction(ActionIcon.Redo, R.string.redo, enabled = maskHistory.index < maskHistory.entries.lastIndex) {
                    selection = maskHistory.redo()
                }
                Spacer(Modifier.weight(1f))
                AtelierAction(ActionIcon.Close, R.string.cancel) {
                    selection = null
                    tool = null
                    before = false
                }
                AtelierAction(ActionIcon.Check, R.string.apply_edit, emphasis = true,
                    enabled = !studio.busy && (!skinEdgeOpen || edits != baselineEdits)) {
                    val applied = if (skinEdgeOpen) history.current.copy(skinEdges = edits.skinEdges)
                        else maskHistory.current
                    studio.update(history.push(applied))
                    selection = null
                    tool = null
                    before = false
                }
            } else if (tool != null && editing != null) {
                val staged = editing ?: history.current
                AtelierAction(ActionIcon.Close, R.string.cancel) {
                    editing = null
                    tool = null
                    before = false
                }
                AtelierAction(ActionIcon.Check, R.string.apply_edit, emphasis = true, enabled = !studio.busy) {
                    studio.update(history.push(staged))
                    editing = null
                    tool = null
                    before = false
                }
            }
        },
    ) {
        if (studio.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val originalRegion = source
        if (originalRegion != null && region != null) {
            Text(stringResource(R.string.studio_dimensions, originalRegion.width, originalRegion.height,
                region.width, region.height), style = MaterialTheme.typography.labelMedium)
        }
        if (brushOpen) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                if (pixelMode) {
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
                Row {
                    AtelierAction(ActionIcon.Rotate, R.string.rotate, onClick = { editing = staged.rotate() })
                    AtelierAction(ActionIcon.Flip, R.string.flip, onClick = { editing = staged.mirror() })
                }
            } else if (tool == Tool.CROP) {
                Control(R.string.crop_left, staged.left, 0f..(0.9f - staged.right)) { editing = staged.copy(left = it) }
                Control(R.string.crop_right, staged.right, 0f..(0.9f - staged.left)) { editing = staged.copy(right = it) }
                Control(R.string.crop_top, staged.top, 0f..(0.9f - staged.bottom)) { editing = staged.copy(top = it) }
                Control(R.string.crop_bottom, staged.bottom, 0f..(0.9f - staged.top)) { editing = staged.copy(bottom = it) }
            } else {
                Control(R.string.brightness, staged.brightness, -0.5f..0.5f) { editing = staged.copy(brightness = it) }
                Control(R.string.contrast, staged.contrast, -0.9f..1f) { editing = staged.copy(contrast = it) }
                Control(R.string.saturation, staged.saturation, -1f..1f) { editing = staged.copy(saturation = it) }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    AtelierAction(ActionIcon.Crop, R.string.crop,
                        enabled = !studio.busy, onClick = { before = false; editing = workingEdits; tool = Tool.CROP })
                    AtelierAction(ActionIcon.Rotate, R.string.rotate_flip,
                        enabled = !studio.busy, onClick = { before = false; editing = workingEdits; tool = Tool.TRANSFORM })
                    AtelierAction(ActionIcon.Sliders, R.string.color,
                        enabled = !studio.busy, onClick = { before = false; editing = workingEdits; tool = Tool.COLOR })
                    AtelierAction(ActionIcon.Selection, R.string.mask_selection,
                        enabled = !studio.busy && original != null && geometry != null, onClick = {
                        before = false
                        selection = History(listOf(workingEdits))
                        erase = false
                        moveOnly = false
                        showMask = true
                        tool = Tool.SELECTION
                    })
                    AtelierAction(ActionIcon.Upscale, R.string.ai_enhance,
                        enabled = !studio.busy && original != null, onClick = onEnhance)
                    AtelierAction(ActionIcon.SkinEdge, R.string.skin_edge_title,
                        enabled = !studio.busy && original != null && geometry != null) {
                        before = false
                        edgeStrength = 0.4f
                        selection = History(listOf(workingEdits))
                        erase = false
                        moveOnly = false
                        showMask = true
                        tool = Tool.SKIN_EDGE
                    }
                    if (workingEdits.mask.any { !it.erase }) {
                        AtelierAction(ActionIcon.RemoveObject, R.string.removal_title, onClick = onRemove, enabled = !studio.busy)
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
    onExport: (ExportFormat, Int, Boolean) -> Unit,
) {
    var format by rememberSaveable { mutableStateOf(defaults.format) }
    var quality by rememberSaveable { mutableFloatStateOf(defaults.jpegQuality.toFloat()) }
    val size by produceState<Result<ExportSize>?>(null, draft, result, format) {
        value = null
        val dimensions = imageOrNull { studio.exportSize(draft, format, result) }
        value = dimensions?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("Export dimensions unavailable"))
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
                    onExport(format, quality.roundToInt(), true)
                })
                AtelierAction(ActionIcon.Save, R.string.save_photo, emphasis = true,
                    enabled = output != null && !studio.busy, onClick = {
                    onDismiss()
                    onExport(format, quality.roundToInt(), false)
                })
            }
        }
    }
}

private enum class Tool { CROP, TRANSFORM, COLOR, SELECTION, SKIN_EDGE }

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


