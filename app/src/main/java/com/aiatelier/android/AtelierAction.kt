package com.aiatelier.android

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class ActionIcon(path: String) {
    Close("M6,6 L18,18 M18,6 L6,18"),
    Check("M4,12 L9,17 L20,6"),
    Clock("M21,12 A9,9 0 1,1 3,12 A9,9 0 1,1 21,12 M12,7 V12 L15,14"),
    Refresh("M20,10 A8,8 0 1,0 20,16 M20,4 V10 H14"),
    ImportPhoto("M14,4 H4 V20 H20 V11 M4,17 L9,12 L13,16 L16,13 L20,17 M15,6 H23 M19,2 V10"),
    Compare("M10,4 H3 V20 H10 M14,4 H21 V20 H14 M12,2 V22 M3,16 L7,12 L10,15 M14,16 L17,12 L21,16"),
    Export("M12,4 V15 M8,8 L12,4 L16,8 M5,12 V20 H19 V12"),
    Download("M12,3 V16 M7,11 L12,16 L17,11 M4,20 H20"),
    Save("M4,3 H17 L21,7 V21 H3 V3 Z M7,3 V9 H16 V3 M7,21 V14 H17 V21"),
    Rotate("M3,12 A9,9 0 1,1 12,21 M3,6 V12 H9 M10,8 H17 V15 H10 Z"),
    RotateRight("M21,12 A9,9 0 1,0 12,21 M21,6 V12 H15 M7,8 H14 V15 H7 Z"),
    Flip("M12,3 V21 M3,18 H8 V6 Z M21,18 H16 V6 Z"),
    FlipVertical("M3,12 H21 M6,3 V8 H18 Z M6,21 V16 H18 Z"),
    Crop("M6,2 V18 H22 M2,6 H18 V22"),
    Sliders("M4,6 H8 M12,6 H20 M8,4 V8 M4,12 H14 M18,12 H20 M14,10 V14 M4,18 H8 M12,18 H20 M8,16 V20"),
    Selection("M4,8 V4 H8 M10,4 H14 M16,4 H20 V8 M20,10 V14 M20,16 V20 H16 M14,20 H10 M8,20 H4 V16 M4,14 V10"),
    RemoveObject("M3,7 V3 H7 M17,3 H21 V7 M21,17 V21 H17 M7,21 H3 V17 M7,12 H17"),
    Upscale("M10,5 H3 V21 H21 V14 M12,12 L21,3 M15,3 H21 V9 M6,14 Q11,12 10,15 L8,16 Q12,17 7,19 M12,15 L16,19 M16,15 L12,19"),
    Expand("M3,7 H13 V20 H3 Z M16,7 H21 V20 H16 M15,13 H22 M19,10 L22,13 L19,16"),
    SkinEdge("M15,3 C15,7 14,9 10,10 C6,11 4,14 4,20 M20,5 V10 M17.5,7.5 H22.5 M13,15 L11,17"),
    Sparkles("M11,2 L13.5,8.5 L20,11 L13.5,13.5 L11,20 L8.5,13.5 L2,11 L8.5,8.5 Z M19,15 V22 M15.5,18.5 H22.5"),
    Share("M7,11 L16,6 M7,13 L16,18 M8,12 A2.5,2.5 0 1,1 3,12 A2.5,2.5 0 1,1 8,12 M21,5 A2.5,2.5 0 1,1 16,5 A2.5,2.5 0 1,1 21,5 M21,19 A2.5,2.5 0 1,1 16,19 A2.5,2.5 0 1,1 21,19"),
    Trash("M3,6 H21 M9,6 V3 H15 V6 M6,6 L7,21 H17 L18,6 M10,10 V17 M14,10 V17"),
    Info("M21,12 A9,9 0 1,1 3,12 A9,9 0 1,1 21,12 M12,11 V17 M12,7 V7.2"),
    Play("M7,4 L20,12 L7,20 Z"),
    Copy("M8,8 H21 V21 H8 Z M3,16 V3 H16"),
    Edit("M4,16 L16,4 L20,8 L8,20 L3,21 Z M13,7 L17,11"),
    Folder("M3,6 H10 L12,8 H21 V20 H3 Z"),
    Package("M4,8 L12,4 L20,8 V18 L12,22 L4,18 Z M4,8 L12,12 L20,8 M12,12 V22 M8,6 L16,10"),
    Brush("M8,15 L17,4 Q20,2 20,5 L12,16 Z M8,15 Q4,14 4,19 L2,21 Q10,23 12,16"),
    Eraser("M4,13 L13,4 Q14,3 15,4 L21,10 Q22,11 21,12 L13,20 H10 Z M8,9 L17,18 M13,20 H22"),
    Pan("M8,13 V6 Q8,4 10,5 V11 V4 Q11,2 13,4 V11 V5 Q15,3 16,5 V12 V7 Q18,5 19,7 V15 Q19,21 13,21 H11 Q8,21 6,18 L3,14 Q2,12 4,12 Z"),
    Eye("M2,12 Q12,1 22,12 Q12,23 2,12 Z M15,12 A3,3 0 1,1 9,12 A3,3 0 1,1 15,12"),
    EyeOff("M2,12 Q4,9 8,7 M10,6 Q17,5 22,12 Q20,15 17,17 M14,18 Q8,20 2,12 M3,3 L21,21"),
    Undo("M9,5 L3,11 L9,17 M3,11 H14 Q20,11 20,19"),
    Redo("M15,5 L21,11 L15,17 M21,11 H10 Q4,11 4,19"),
    Draft("M4,3 H13 L17,7 V10 M13,3 V8 H17 M4,3 V21 H11 M12,17 L19,10 L22,13 L15,20 L11,21 Z"),
    Result("M3,4 H21 V20 H3 Z M6,12 L10,16 L18,8"),
    Texture("M4,4 H20 V20 H4 Z M9,4 V20 M15,4 V20 M4,9 H20 M4,15 H20"),
    Pattern("M3,6 H10 V18 H3 Z M14,6 H21 V18 H14 Z M7,12 H17"),
    Fullscreen("M9,3 H3 V9 M15,3 H21 V9 M21,15 V21 H15 M9,21 H3 V15"),
    ExitFullscreen("M3,9 H9 V3 M21,9 H15 V3 M21,15 H15 V21 M3,15 H9 V21"),
    Toolbar("M3,5 H21 V19 H3 Z M3,13 H21 M7,16 H8 M12,16 H13 M17,16 H18"),
    Fit("M9,3 H3 V9 M15,3 H21 V9 M21,15 V21 H15 M9,21 H3 V15 M7,8 H17 V16 H7 Z"),
    Pixels("M2,9 L4.5,7 V17 M2,17 H7 M11,10 V10.2 M11,14 V14.2 M15,9 L17.5,7 V17 M15,17 H20"),
    PixelsDouble("M2,9 Q4,5 7,8 Q9,10 6,13 L2,17 H8 M11,10 V10.2 M11,14 V14.2 M15,9 L17.5,7 V17 M15,17 H20"),
    Before("M10,4 H3 V20 H10 Z M14,4 H21 V20 H14"),
    After("M14,4 H21 V20 H14 Z M10,4 H3 V20 H10");

    val vector: ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()
}

@Composable
internal fun AtelierAction(
    icon: ActionIcon,
    @StringRes label: Int,
    enabled: Boolean = true,
    emphasis: Boolean = false,
    selected: Boolean? = null,
    onClick: () -> Unit,
) = AtelierAction(icon.vector, label, enabled, emphasis, selected, onClick)

@Composable
internal fun AtelierAction(
    icon: ImageVector,
    @StringRes label: Int,
    enabled: Boolean = true,
    emphasis: Boolean = false,
    selected: Boolean? = null,
    onClick: () -> Unit,
) {
    val description = stringResource(label)
    val button = Modifier.size(48.dp).semantics { contentDescription = description }
    val glyph: @Composable () -> Unit = { Icon(icon, contentDescription = null, Modifier.size(24.dp)) }
    ActionTooltip(description) {
        when {
            selected != null -> IconToggleButton(
                checked = selected,
                onCheckedChange = { onClick() },
                modifier = button,
                enabled = enabled,
                colors = IconButtonDefaults.iconToggleButtonColors(
                    checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
                content = glyph,
            )
            emphasis -> FilledIconButton(onClick, modifier = button, enabled = enabled, content = glyph)
            else -> IconButton(onClick, modifier = button, enabled = enabled, content = glyph)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionTooltip(description: String, content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(description) } },
        state = rememberTooltipState(),
        content = content,
    )
}
