package com.aiatelier.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val LocalAtelierDarkTheme = staticCompositionLocalOf { false }

@Composable
internal fun AtelierBrand(size: Dp) {
    val dark = LocalAtelierDarkTheme.current
    val background = colorResource(
        if (dark) R.color.atelier_logo_dark_background else R.color.atelier_logo_light_background
    )
    val frame = colorResource(
        if (dark) R.color.atelier_logo_dark_frame else R.color.atelier_logo_light_frame
    )
    val spark = colorResource(
        if (dark) R.color.atelier_logo_dark_spark else R.color.atelier_logo_light_spark
    )

    val name = stringResource(R.string.app_name)
    BoxWithConstraints {
        val showName = maxWidth >= size + 100.dp
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(size).background(background, RoundedCornerShape(25))) {
                Icon(
                    painterResource(R.drawable.atelier_logo_frame),
                    contentDescription = if (showName) null else name,
                    modifier = Modifier.matchParentSize(),
                    tint = frame,
                )
                Icon(painterResource(R.drawable.atelier_logo_spark), null, Modifier.matchParentSize(), tint = spark)
            }
            if (showName) {
                Text(
                    name,
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
