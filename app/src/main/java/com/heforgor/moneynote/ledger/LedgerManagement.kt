package com.heforgor.moneynote.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import com.heforgor.moneynote.ui.MoneyNoteDialog
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.heforgor.moneynote.ui.Glyph
import kotlin.math.roundToInt

@Composable
internal fun CategoryManager(model: LedgerModel, kind: TradeKind, onBack: () -> Unit) {
    val all = model.snapshot.categories
    val showChildren = model.snapshot.showSubcategories(kind)
    var parentId by rememberSaveable { mutableStateOf<String?>(null) }
    val parent = all.firstOrNull { it.id == parentId }
    val visible = all.filter { it.active && it.kind == kind && it.parentId == parentId }
    val children = all.filter { it.active && it.kind == kind && it.parentId != null }.groupBy { it.parentId }
    var editing by remember { mutableStateOf<Category?>(null) }
    var deleting by remember { mutableStateOf<Pair<Category, CategoryImpact>?>(null) }
    val goBack: () -> Unit = { if (parentId == null) onBack() else parentId = null }
    androidx.activity.compose.BackHandler(parentId != null) { goBack() }
    Column(Modifier.fillMaxSize()) {
        EditorBar(parent?.name ?: "${kind.label}분류", goBack, MoneyNoteText.ScreenTitle) {
            if (parent != null) EditorIcon("대분류 이름 수정", Glyph.Edit, !model.busy) {
                model.showError(null)
                editing = parent
            }
            EditorIcon("분류 추가", Glyph.Add, !model.busy) {
                model.showError(null)
                editing = Category(ledgerId(), kind, "", "🧾", nextOrder(visible.map { it.orderIndex }), parentId,
                    subcategories = parentId == null && showChildren)
            }
        }
        LedgerError(model)
        if (parentId == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = EntryGutter), verticalAlignment = Alignment.CenterVertically) {
                Text("소분류 기능", Modifier.weight(1f), style = MoneyNoteText.Body)
                Switch(checked = showChildren, onCheckedChange = { model.setSubcategoryMode(kind, it) }, enabled = !model.busy,
                    colors = com.heforgor.moneynote.ui.theme.moneyNoteSwitchColors())
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (visible.isEmpty()) PanelEmpty()
        LazyColumn(Modifier.fillMaxWidth()) {
            itemsIndexed(visible, key = { _, item -> item.id }) { index, item ->
                val showCount = showChildren && item.parentId == null
                val branches = children[item.id].orEmpty()
                ManagedRow(
                    title = "${item.icon}  ${item.name}" + if (showCount && branches.isNotEmpty()) " (${branches.size})" else "",
                    detail = branches.takeIf { showCount && it.isNotEmpty() }?.joinToString(", ") { it.name },
                    enabled = !model.busy, index = index, size = visible.size,
                    onMove = { to -> model.categories(reordered(visible, index, to).mapIndexed { n, c ->
                        c.copy(orderIndex = n)
                    }) },
                    onEdit = {
                        model.showError(null)
                        if (showCount) parentId = item.id else editing = item
                    },
                    onDelete = {
                        model.showError(null)
                        deleting = item to model.categoryImpact(item.id)
                    },
                    categoryControls = true
                )
            }
        }
    }
    editing?.let { item ->
        var name by remember(item.id) { mutableStateOf(item.name) }
        var icon by remember(item.id) { mutableStateOf(item.icon) }
        MoneyNoteDialog(
            title = if (item.name.isBlank()) "분류 추가" else "분류 수정",
            onDismiss = { if (!model.busy) editing = null },
            actions = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoneyNoteButton("취소", { editing = null }, Modifier.weight(1f), enabled = !model.busy)
                    MoneyNoteButton("저장", {
                        model.categories(listOf(item.copy(name = name.trim(), icon = icon.trim().ifEmpty { "🧾" }))) {
                            editing = null
                        }
                    }, Modifier.weight(2f), enabled = !model.busy && name.isNotBlank(), emphasized = true)
                }
            }
        ) {
            EditField("분류명", name, { name = it }, max = 36)
            EditField("이모지 또는 기호", icon, { icon = it }, max = 12)
            DialogError(model)
        }
    }
    deleting?.let { (item, impact) ->
        CategoryDeleteDialog(model, item, impact, onClose = { deleting = null }, onDeleted = { deleting = null })
    }
}

@Composable
private fun CategoryDeleteDialog(
    model: LedgerModel, item: Category, impact: CategoryImpact, onClose: () -> Unit, onDeleted: () -> Unit
) {
    val categories = model.snapshot.categories
    val byId = categories.associateBy { it.id }
    val options = categories.filter { candidate ->
        candidate.kind == item.kind && candidate.id != item.id && candidate.id !in impact.descendants &&
            candidate.selectable(byId[candidate.parentId]) &&
            (candidate.parentId == null || model.snapshot.showSubcategories(item.kind))
    }
    val canMove = impact.budgets == 0 && options.isNotEmpty()
    var move by remember(item.id) { mutableStateOf(false) }
    var destination by remember(item.id) { mutableStateOf<String?>(null) }
    MoneyNoteDialog(
        title = "분류를 삭제할까요?",
        onDismiss = { if (!model.busy) onClose() },
        actions = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MoneyNoteButton("취소", onClose, Modifier.weight(1f), enabled = !model.busy)
                MoneyNoteButton(
                    if (impact.referenced && !move) "숨기기" else "삭제",
                    { model.removeCategory(item.id, impact, destination.takeIf { move }, onDeleted) },
                    Modifier.weight(2f),
                    enabled = !model.busy && (!move || (canMove && options.any { it.id == destination })),
                    emphasized = true
                )
            }
        }
    ) {
        Text("${item.name} · 연결 거래 ${impact.trades}건 · 예산 ${impact.budgets}개", style = MoneyNoteText.Body)
        if (impact.descendants.isNotEmpty()) {
            Text("하위 소분류 ${impact.descendants.size}개에도 적용됩니다.", style = MoneyNoteText.Supporting)
        }
        if (impact.referenced) {
            CategoryDeleteChoice("기존 기록 유지", !move, !model.busy) { move = false }
            CategoryDeleteChoice("다른 분류로 이동", move, canMove && !model.busy) { move = true }
            if (!canMove) Text(
                if (impact.budgets > 0) "연결된 예산을 보존하기 위해 분류 이동을 사용할 수 없습니다."
                else "이동할 수 있는 같은 유형의 분류가 없습니다.",
                style = MoneyNoteText.Supporting
            )
            if (move && canMove) {
                options.forEach { category ->
                    CategoryDeleteChoice(categoryDisplayName(category, categories), destination == category.id, !model.busy) {
                        destination = category.id
                    }
                }
            }
        }
        DialogError(model)
    }
}

@Composable
private fun CategoryDeleteChoice(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
        selected, enabled = enabled, role = Role.RadioButton, onClick = onClick
    ), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Text(label, style = MoneyNoteText.Body)
    }
}

@Composable
internal fun AssetManager(model: LedgerModel, onBack: () -> Unit) {
    AssetWorkspace(model, initial = "settings", onExit = onBack)
}

@Composable
internal fun TagManager(
    model: LedgerModel, initial: Set<String>, onBack: () -> Unit, onConfirm: (Set<String>) -> Unit
) {
    var selected by rememberSaveable { mutableStateOf(ArrayList(initial)) }
    var editing by remember { mutableStateOf<Tag?>(null) }
    var deleting by remember { mutableStateOf<Tag?>(null) }
    val tags = model.snapshot.tags.filter { it.active }
    Column(Modifier.fillMaxSize()) {
        EditorBar("태그선택", onBack) {
            EditorIcon("태그 추가", Glyph.Add, !model.busy) { editing = Tag(ledgerId(), "") }
        }
        LedgerError(model)
        Text("거래를 묶어 찾을 수 있도록 태그를 추가하세요. 여러 개를 선택할 수 있습니다.",
            Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            if (tags.isEmpty()) PanelEmpty()
            LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp)) {
                itemsIndexed(tags, key = { _, tag -> tag.id }) { _, tag ->
                    Surface(color = MaterialTheme.colorScheme.surface) {
                        Row(
                            Modifier.fillMaxWidth().padding(end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = tag.id in selected, enabled = !model.busy,
                                onCheckedChange = { checked ->
                                    selected = ArrayList(if (checked) selected + tag.id else selected - tag.id)
                                })
                            Text(tag.name, Modifier.weight(1f))
                            EditorIcon("태그 수정", Glyph.Edit, !model.busy) { editing = tag }
                            EditorIcon("태그 삭제", Glyph.Delete, !model.busy) { deleting = tag }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
        Button(onClick = { onConfirm(selected.toSet()) }, enabled = !model.busy,
            modifier = Modifier.fillMaxWidth().padding(12.dp), shape = LedgerShape) { Text("확인") }
    }
    editing?.let { tag ->
        var name by remember(tag.id) { mutableStateOf(tag.name) }
        AlertDialog(
            onDismissRequest = { if (!model.busy) editing = null },
            title = { Text(if (tag.name.isBlank()) "태그 추가" else "태그 수정") },
            text = {
                Column {
                    EditField("이름", name, { name = it }, max = 36)
                    DialogError(model)
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && !model.busy, onClick = {
                    model.tag(tag.copy(name = name.trim())) { editing = null }
                }) { Text("저장") }
            },
            dismissButton = { TextButton(onClick = { editing = null }, enabled = !model.busy) { Text("취소") } }
        )
    }
    deleting?.let { tag ->
        ConfirmAction("태그를 삭제할까요?", "기존 거래와 태그 연결은 보존됩니다.",
            { deleting = null }, "삭제") {
            deleting = null
            model.tag(tag.copy(active = false)) {
                if (model.original?.revision == null || tag.id !in model.original?.tagIds.orEmpty()) {
                    selected = ArrayList(selected - tag.id)
                }
            }
        }
    }
}

@Composable
internal fun ManagedRow(
    title: String, detail: String?, enabled: Boolean, index: Int, size: Int,
    onMove: (Int) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit,
    categoryControls: Boolean = false, showEdit: Boolean = true, showDelete: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {}
) {
    var drag by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(1) }
    val move by rememberUpdatedState(onMove)
    Surface(
        Modifier.fillMaxWidth().zIndex(if (drag != 0f) 1f else 0f)
            .offset { IntOffset(0, drag.roundToInt()) }.onSizeChanged { rowHeight = it.height.coerceAtLeast(1) },
        color = MaterialTheme.colorScheme.surface
    ) {
        Column {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (categoryControls) {
                    if (showDelete) ManagedDeleteIcon(enabled, onDelete)
                    ManagedRowText(title, detail, Modifier.weight(1f))
                    actions()
                    if (showEdit) EditorIcon("수정", Glyph.Edit, enabled, onEdit)
                }
                Box(
                    Modifier.size(44.dp).semantics {
                        customActions = buildList {
                            if (enabled && index > 0) add(CustomAccessibilityAction("위로 이동") { move(index - 1); true })
                            if (enabled && index < size - 1) add(CustomAccessibilityAction("아래로 이동") {
                                move(index + 1); true
                            })
                        }
                    }.pointerInput(enabled, index, size) {
                        if (!enabled) return@pointerInput
                        detectDragGesturesAfterLongPress(
                            onDragCancel = { drag = 0f },
                            onDragEnd = {
                                val to = (index + (drag / rowHeight).roundToInt()).coerceIn(0, size - 1)
                                drag = 0f
                                if (index != to) move(to)
                            }
                        ) { change, delta ->
                            change.consume()
                            drag += delta.y
                        }
                    },
                    contentAlignment = Alignment.Center
                ) { com.heforgor.moneynote.ui.LineIcon(Glyph.Drag, MaterialTheme.colorScheme.onSurfaceVariant, 18) }
                if (!categoryControls) {
                    ManagedRowText(title, detail, Modifier.weight(1f))
                    actions()
                    if (showEdit) EditorIcon("수정", Glyph.Edit, enabled, onEdit)
                    if (showDelete) EditorIcon("삭제", Glyph.Delete, enabled, onDelete)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
internal fun ManagedDeleteIcon(enabled: Boolean, onDelete: () -> Unit) {
    IconButton(onClick = onDelete, enabled = enabled, modifier = Modifier.semantics { contentDescription = "삭제" }) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                Spacer(Modifier.size(width = 10.dp, height = 2.5.dp).background(Color.White, CircleShape))
            }
        }
    }
}

@Composable
private fun ManagedRowText(title: String, detail: String?, modifier: Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        detail?.let { Text(it, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
internal fun EditField(
    label: String, value: String, onChange: (String) -> Unit,
    max: Int, keyboard: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(value, { if (it.length <= max) onChange(it) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, shape = LedgerShape,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard))
}

@Composable
private fun DialogError(model: LedgerModel) {
    model.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}

private fun nextOrder(positions: List<Int>): Int = (positions.maxOrNull() ?: -1) + 1
internal fun <T> reordered(items: List<T>, from: Int, to: Int): List<T> =
    items.toMutableList().apply { add(to, removeAt(from)) }
