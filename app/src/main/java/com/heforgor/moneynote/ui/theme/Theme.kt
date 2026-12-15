package com.heforgor.moneynote.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkSurface = Color(0xFF222328)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFF28B91),
    onPrimary = Color(0xFF292B32),
    primaryContainer = Color(0xFF39282E),
    onPrimaryContainer = Color(0xFFF28B91),
    secondary = Color(0xFF8DAFE8),
    background = Color(0xFF17181C),
    onBackground = Color(0xFFF0F0F3),
    surface = DarkSurface,
    surfaceContainerHigh = DarkSurface,
    scrim = Color.Black,
    onSurface = Color(0xFFF0F0F3),
    surfaceVariant = Color(0xFF303137),
    onSurfaceVariant = Color(0xFF9698A3),
    outlineVariant = Color(0xFF303137)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFD85A65),
    onPrimary = Color(0xFF292B32),
    primaryContainer = Color(0xFFFBECEF),
    onPrimaryContainer = Color(0xFFD85A65),
    secondary = Color(0xFF537DBB),
    background = Color(0xFFF7F7F9),
    onBackground = Color(0xFF292B32),
    surface = Color.White,
    surfaceContainerHigh = Color.White,
    scrim = Color.Black,
    onSurface = Color(0xFF292B32),
    surfaceVariant = Color(0xFFF7F7F9),
    onSurfaceVariant = Color(0xFF858892),
    outlineVariant = Color(0xFFECECF0)
)

internal object MoneyNoteDesign {
    val ScreenGutter = 16.dp
    val DialogPadding = 20.dp
    val ControlGap = 8.dp
    val ControlMinHeight = 48.dp
    val ControlShape = RoundedCornerShape(10.dp)
    val DividerWidth = 1.dp
    const val SmallIconSize = 20
    const val SelectionDurationMillis = 140
    const val PanelEnterMillis = 190
    const val PanelExitMillis = 170
    const val DetailScrimAlpha = 0.38f
    const val SlidePanelScrimAlpha = 0.42f
    const val DisabledContentAlpha = 0.38f
}

private val MoneyNoteShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

@Composable
fun MONEYNOTETheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        shapes = MoneyNoteShapes,
        content = content
    )
}
