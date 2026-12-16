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

internal object MoneyNotePalette {
    val Red = Color(0xFFF26770)
    val Transfer = Color(0xFF555861)
    val Sky = Color(0xFF73BCE3)
    val Chart = listOf(
        Red, Color(0xFFFA9859), Color(0xFFF8D44D), Color(0xFFF7EB32),
        Color(0xFFB8E951), Color(0xFF78D96D), Color(0xFF61DFCC), Sky,
        Color(0xFFA587D9), Color(0xFFE374CD), Color(0xFFD861A0),
    )
}

private val DarkSurface = Color(0xFF222328)

private val DarkColorScheme = darkColorScheme(
    primary = MoneyNotePalette.Red,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF39282E),
    onPrimaryContainer = MoneyNotePalette.Red,
    secondary = MoneyNotePalette.Sky,
    background = Color(0xFF17181C),
    onBackground = Color(0xFFF0F0F3),
    surface = DarkSurface,
    surfaceContainerHigh = DarkSurface,
    scrim = Color.Black,
    onSurface = Color(0xFFF0F0F3),
    surfaceVariant = Color(0xFF303137),
    onSurfaceVariant = Color(0xFF9698A3),
    outline = Color(0xFF777984),
    outlineVariant = Color(0xFF303137),
)

private val LightColorScheme = lightColorScheme(
    primary = MoneyNotePalette.Red,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFBECEF),
    onPrimaryContainer = MoneyNotePalette.Red,
    secondary = MoneyNotePalette.Sky,
    background = Color(0xFFF7F7F9),
    onBackground = Color(0xFF292B32),
    surface = Color.White,
    surfaceContainerHigh = Color.White,
    scrim = Color.Black,
    onSurface = Color(0xFF292B32),
    surfaceVariant = Color(0xFFF7F7F9),
    onSurfaceVariant = Color(0xFF858892),
    outline = Color(0xFF92939D),
    outlineVariant = Color(0xFFECECF0),
)

internal object MoneyNoteDesign {
    val ScreenGutter = 16.dp
    val DialogPadding = 20.dp
    val ControlGap = 8.dp
    val ControlMinHeight = 48.dp
    val ControlShape = RoundedCornerShape(10.dp)
    val ControlBorderWidth = 1.5.dp
    val DividerWidth = 1.dp
    const val SMALL_ICON_SIZE = 20
    const val SELECTION_DURATION_MILLIS = 140
    const val PANEL_ENTER_MILLIS = 190
    const val PANEL_EXIT_MILLIS = 170
    const val DETAIL_SCRIM_ALPHA = 0.38f
    const val SLIDE_PANEL_SCRIM_ALPHA = 0.42f
    const val DISABLED_CONTENT_ALPHA = 0.38f
}

@Composable
internal fun moneyNoteSwitchColors(): androidx.compose.material3.SwitchColors =
    androidx.compose.material3.SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        uncheckedThumbColor = Color.White,
        checkedTrackColor = MoneyNotePalette.Red,
        uncheckedTrackColor = MaterialTheme.colorScheme.outlineVariant,
        uncheckedBorderColor = MaterialTheme.colorScheme.outline,
    )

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
