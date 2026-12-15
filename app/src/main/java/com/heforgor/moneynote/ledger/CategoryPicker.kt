package com.heforgor.moneynote.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import com.heforgor.moneynote.ui.theme.MoneyNoteText

internal fun categoryDisplayName(category: Category, categories: List<Category>): String {
    val parentName = categories.firstOrNull { it.id == category.parentId }?.name
    return if (parentName == null) category.name else "${category.name} ($parentName)"
}

@Composable
internal fun CategoryPicker(
    snapshot: LedgerSnapshot, kind: TradeKind, selected: String?,
    onClose: () -> Unit, onEdit: () -> Unit, includeOverall: Boolean = false, hasSelection: Boolean = true,
    onPick: (String?) -> Unit
) {
    val active = snapshot.categories.filter { it.active && it.kind == kind }
    val roots = active.filter { it.parentId == null }
    val groups = active.filter { it.parentId != null }.groupBy { it.parentId }
    val split = snapshot.showSubcategories(kind)
    var browsing by rememberSaveable(kind, selected) {
        mutableStateOf(active.firstOrNull { it.id == selected }?.let { it.parentId ?: it.id })
    }
    val parent = roots.firstOrNull { it.id == browsing }
    InputPanel("분류", onClose, onEdit, scrollContent = !split) {
        when {
            roots.isEmpty() && !includeOverall -> PanelEmpty()
            !split -> {
                val ids = if (includeOverall) listOf(null) + roots.map { it.id } else roots.map { it.id }
                val labels = (if (includeOverall) listOf("∑" to "전체") else emptyList()) +
                    roots.map { it.icon to it.name }
                ChoiceGrid(labels, isAsset = false, selectedIndex = if (hasSelection) ids.indexOf(selected) else -1) { onPick(ids[it]) }
            }
            else -> Row(Modifier.fillMaxWidth().height(248.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight()) {
                    if (includeOverall) item { CategoryPickerRow("∑ 전체", hasSelection && selected == null) { onPick(null) } }
                    items(roots, key = { it.id }) { root ->
                        val branches = groups[root.id].orEmpty().isNotEmpty()
                        CategoryPickerRow("${root.icon} ${root.name}", parent?.id == root.id || selected == root.id, branches) {
                            if (branches) browsing = root.id else onPick(root.id)
                        }
                    }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(Modifier.weight(1f).fillMaxHeight()) {
                    if (parent != null) {
                        item { CategoryPickerRow("${parent.name} 전체", selected == parent.id) { onPick(parent.id) } }
                        items(groups[parent.id].orEmpty(), key = { it.id }) { child ->
                            CategoryPickerRow("${child.icon} ${child.name}", selected == child.id) { onPick(child.id) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryPickerRow(label: String, selected: Boolean, hasChildren: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val foreground = if (selected) colors.onPrimaryContainer else colors.onSurface
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(if (selected) colors.primaryContainer else colors.surface)
            .selectable(selected, role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = MoneyNoteText.Body, color = foreground)
        if (hasChildren) LineIcon(Glyph.Right, foreground)
    }
    HorizontalDivider(color = colors.outlineVariant)
}
