package com.heforgor.moneynote.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import com.heforgor.moneynote.ui.theme.MoneyNoteDesign
import com.heforgor.moneynote.ui.theme.MoneyNoteText

@Composable
internal fun MoneyNoteDialog(
    title: String,
    onDismiss: () -> Unit,
    actions: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = colors.surface,
            contentColor = colors.onSurface
        ) {
            Column(
                Modifier.padding(MoneyNoteDesign.DialogPadding),
                verticalArrangement = Arrangement.spacedBy(MoneyNoteDesign.ScreenGutter)
            ) {
                Text(title, style = MoneyNoteText.DialogTitle)
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(MoneyNoteDesign.ScreenGutter),
                    content = content
                )
                actions()
            }
        }
    }
}

@Composable
internal fun MoneyNoteButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasized: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val sizedModifier = modifier.heightIn(min = MoneyNoteDesign.ControlMinHeight)
    val padding = PaddingValues(MoneyNoteDesign.ControlGap)
    val disabledText = colors.onSurface.copy(alpha = MoneyNoteDesign.DisabledContentAlpha)
    val text: @Composable () -> Unit = {
        Text(label, style = MoneyNoteText.Button, textAlign = TextAlign.Center)
    }
    if (emphasized) {
        Button(
            onClick = onClick, modifier = sizedModifier, enabled = enabled,
            shape = MoneyNoteDesign.ControlShape, contentPadding = padding,
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.primary, contentColor = Color.White, disabledContentColor = disabledText
            )
        ) { text() }
    } else {
        OutlinedButton(
            onClick = onClick, modifier = sizedModifier, enabled = enabled,
            shape = MoneyNoteDesign.ControlShape, contentPadding = padding,
            border = BorderStroke(MoneyNoteDesign.DividerWidth, colors.outlineVariant),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = colors.surface, contentColor = colors.onSurface, disabledContentColor = disabledText
            )
        ) { text() }
    }
}
