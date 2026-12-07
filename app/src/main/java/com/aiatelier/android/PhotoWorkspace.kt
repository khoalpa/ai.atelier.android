package com.aiatelier.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun PhotoWorkspace(
    fullscreen: Boolean,
    setFullscreen: (Boolean) -> Unit,
    scale: PhotoScale,
    selectScale: (PhotoScale) -> Unit,
    image: @Composable (Modifier) -> Unit,
    showScale: Boolean = true,
    scrollKey: Any? = null,
    compare: @Composable RowScope.() -> Unit = {},
    footer: @Composable RowScope.() -> Unit = {},
    controls: @Composable ColumnScope.() -> Unit,
) {
    var toolsVisible by rememberSaveable { mutableStateOf(true) }
    BackHandler(fullscreen) { setFullscreen(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelHeight = (maxHeight * if (fullscreen) 0.34f else 0.42f)
            .coerceIn(120.dp, 290.dp).coerceAtMost(maxHeight * 0.65f)
        val scroll = key(scrollKey) { rememberScrollState() }
        val imageInsets = if (fullscreen) Modifier else Modifier.padding(horizontal = 12.dp)
            .padding(bottom = panelHeight)
        image(Modifier.fillMaxSize().then(imageInsets).background(ViewportColor))
        if (!fullscreen || toolsVisible) {
            val panelInsets = if (fullscreen) Modifier.navigationBarsPadding() else Modifier

            Surface(Modifier.align(Alignment.BottomCenter).then(panelInsets), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().height(panelHeight)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        if (showScale) ViewScale(scale, selectScale)
                        compare()
                        if (!fullscreen) {
                            AtelierAction(ActionIcon.Fullscreen, R.string.photo_fullscreen) {
                                toolsVisible = true
                                setFullscreen(true)
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)
                        .padding(horizontal = 12.dp), content = controls)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.End, content = footer)
                }
            }
        }
        if (fullscreen) {
            Surface(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp),
                shape = MaterialTheme.shapes.large) {
                Row {
                    AtelierAction(ActionIcon.Toolbar,
                        if (toolsVisible) R.string.photo_hide_tools else R.string.photo_show_tools,
                        selected = toolsVisible) { toolsVisible = !toolsVisible }
                    AtelierAction(ActionIcon.ExitFullscreen, R.string.photo_exit_fullscreen) {
                        setFullscreen(false)
                    }
                }
            }
        }
    }
}
