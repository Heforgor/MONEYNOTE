package com.heforgor.moneynote.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.heforgor.moneynote.R

private val Pretendard = FontFamily(
    Font(R.font.pretendard_regular, FontWeight.Normal),
    Font(R.font.pretendard_medium, FontWeight.Medium),
    Font(R.font.pretendard_semibold, FontWeight.SemiBold),
    Font(R.font.pretendard_bold, FontWeight.Bold),
)

private fun TextStyle.pretendard(weight: FontWeight = FontWeight.Medium): TextStyle =
    copy(fontFamily = Pretendard, fontWeight = weight).compact()

private fun TextStyle.compact(): TextStyle = copy(
    fontSize = (fontSize.value * 0.9f).coerceAtLeast(11f).sp,
    lineHeight = (lineHeight.value * 0.9f).sp
)

private val defaults = Typography()

val Typography = Typography(
    displayLarge = defaults.displayLarge.pretendard(FontWeight.Bold),
    displayMedium = defaults.displayMedium.pretendard(FontWeight.Bold),
    displaySmall = defaults.displaySmall.pretendard(FontWeight.Bold),
    headlineLarge = defaults.headlineLarge.pretendard(FontWeight.SemiBold),
    headlineMedium = defaults.headlineMedium.pretendard(FontWeight.SemiBold),
    headlineSmall = defaults.headlineSmall.pretendard(FontWeight.SemiBold),
    titleLarge = defaults.titleLarge.pretendard(FontWeight.SemiBold),
    titleMedium = defaults.titleMedium.pretendard(FontWeight.SemiBold),
    titleSmall = defaults.titleSmall.pretendard(FontWeight.SemiBold),
    bodyLarge = defaults.bodyLarge.pretendard(),
    bodyMedium = defaults.bodyMedium.pretendard(),
    bodySmall = defaults.bodySmall.pretendard(FontWeight.Normal),
    labelLarge = defaults.labelLarge.pretendard(FontWeight.SemiBold),
    labelMedium = defaults.labelMedium.pretendard(),
    labelSmall = defaults.labelSmall.pretendard()
)

internal object MoneyNoteText {
    val ScreenTitle = Typography.titleMedium.copy(fontSize = 20.sp, lineHeight = 26.sp).compact()
    val DialogTitle = Typography.titleLarge
    val Body = Typography.bodyLarge
    val InputValue = Body.copy(fontSize = 18.sp, lineHeight = 24.sp).compact()
    val Button = Typography.labelLarge.copy(fontSize = 16.sp, lineHeight = 22.sp).compact()
    val Supporting = Typography.bodyMedium
    val Amount = InputValue
    val DayNumber = defaults.titleMedium.pretendard(FontWeight.Bold)
        .copy(fontSize = 24.sp, lineHeight = 30.sp).compact()
    val PanelTitle = Typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 24.sp).compact()
    val KeyNumber = Typography.titleMedium.copy(fontSize = 24.sp, lineHeight = 28.sp).compact()
    val QuickAmount = Typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 24.sp).compact()
    val QuickLine = Body.copy(lineHeight = 18.sp)
}
