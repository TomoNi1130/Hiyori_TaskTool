package jp.hiyori.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate

internal enum class FolderStatusFilter(val label: String) {
    OPEN("未完了"),
    COMPLETED("完了"),
    ALL("全て");

    fun matches(entry: PlannerEntry): Boolean = when (this) {
        OPEN -> !entry.completed
        COMPLETED -> entry.completed
        ALL -> true
    }
}

private data class FolderNameRequest(val parent: String?, val existing: PlannerFolder? = null)
private val treeIndent = 16.dp
private const val maxVisualDepth = 6

private fun Modifier.treeGuides(branches: List<Boolean>, color: Color): Modifier = drawBehind {
    val firstVisible = (branches.size - maxVisualDepth).coerceAtLeast(0)
    val center = size.height / 2
    val stroke = 1.dp.toPx()
    for (index in firstVisible until branches.size) {
        val x = (24.dp + treeIndent * (index - firstVisible)).toPx()
        val parent = index == branches.lastIndex
        if (branches[index] || parent) {
            val end = if (branches[index]) size.height else center
            drawLine(color, Offset(x, 0f), Offset(x, end), stroke)
        }
        if (parent) {
            drawLine(color, Offset(x, center), Offset(x + 7.dp.toPx(), center), stroke)
        }
    }
}

internal sealed interface FolderRow {
    val branches: List<Boolean>
    data class Heading(val folder: PlannerFolder, override val branches: List<Boolean>) : FolderRow
    data class Task(val entry: PlannerEntry, override val branches: List<Boolean>) : FolderRow
    data object Unfiled : FolderRow { override val branches: List<Boolean> = emptyList() }
}

internal fun folderRows(tree: FolderTree, entries: List<PlannerEntry>, folder: String?): List<FolderRow> {
    val byFolder = entries.groupBy { tree[it.category]?.id }
    val sort = compareBy<PlannerEntry> { it.completed }
        .thenBy { !it.isTaskEntry }
        .thenBy { it.deadline ?: Long.MAX_VALUE }
        .thenBy { it.day ?: Long.MAX_VALUE }
        .thenBy { it.title }
    val pending = ArrayDeque<FolderRow>()

    fun enqueue(tasks: List<PlannerEntry>, children: List<PlannerFolder>, parentBranches: List<Boolean>?) {
        fun branch(hasNextSibling: Boolean) = parentBranches?.plus(hasNextSibling).orEmpty()

        children.asReversed().forEachIndexed { fromEnd, child ->
            pending.addLast(FolderRow.Heading(child, branch(fromEnd > 0)))
        }
        tasks.sortedWith(sort).asReversed().forEachIndexed { fromEnd, entry ->
            pending.addLast(FolderRow.Task(entry, branch(fromEnd > 0 || children.isNotEmpty())))
        }
    }

    if (folder == null) {
        val unfiled = byFolder[null].orEmpty()
        if (unfiled.isNotEmpty()) {
            enqueue(unfiled, emptyList(), emptyList())
            pending.addLast(FolderRow.Unfiled)
        }
        enqueue(emptyList(), tree.children(null), null)
    } else {
        enqueue(byFolder[folder].orEmpty(), tree.children(folder), null)
    }
    return buildList {
        while (pending.isNotEmpty()) {
            val row = pending.removeLast()
            add(row)
            if (row is FolderRow.Heading) {
                val id = row.folder.id
                enqueue(byFolder[id].orEmpty(), tree.children(id), row.branches)
            }
        }
    }
}

@Composable
internal fun FolderScreen(
    tree: FolderTree,
    store: PlannerFolderStore,
    entries: List<PlannerEntry>,
    selected: String?,
    statusFilter: FolderStatusFilter = FolderStatusFilter.OPEN,
    onSelect: (String?) -> Unit,
    onEdit: (PlannerEntry) -> Unit,
    onToggle: (PlannerEntry) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var nameRequest by remember { mutableStateOf<FolderNameRequest?>(null) }
    var moving by remember { mutableStateOf<PlannerFolder?>(null) }
    var deleting by remember { mutableStateOf<PlannerFolder?>(null) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    LaunchedEffect(selected, statusFilter) { list.scrollToItem(0) }
    val filteredEntries = remember(entries, statusFilter) { entries.filter(statusFilter::matches) }
    val rows = remember(tree, filteredEntries, selected) { folderRows(tree, filteredEntries, selected) }
    val totalCounts = remember(tree, entries) {
        val result = mutableMapOf<String, Int>()
        entries.forEach { entry ->
            tree.path(entry.category).forEach { result[it.id] = (result[it.id] ?: 0) + 1 }
        }
        result
    }
    val visibleCounts = remember(tree, filteredEntries) {
        val result = mutableMapOf<String, Int>()
        filteredEntries.forEach { entry ->
            tree.path(entry.category).forEach { result[it.id] = (result[it.id] ?: 0) + 1 }
        }
        result
    }
    val canDelete: (PlannerFolder) -> Boolean = { folder ->
        totalCounts[folder.id] == null && tree.children(folder.id).isEmpty()
    }
    val current = tree[selected]
    val today = LocalDate.now().toEpochDay()

    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(colors.surface)) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth()) {
                if (current != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FolderBreadcrumbs(tree, selected, onSelect, Modifier.fillMaxWidth())
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        FolderIcon(tree.color(current.id)?.ink ?: colors.primary, Modifier.padding(end = 8.dp).size(29.dp))
                        Text(current.title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold)
                        Text("${visibleCounts[current.id] ?: 0}件", color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelLarge)
                        FolderActions(current, canDelete(current),
                            onAdd = { nameRequest = FolderNameRequest(current.id) },
                            onRename = { nameRequest = FolderNameRequest(current.parentId, current) },
                            onMove = { moving = current },
                            onDelete = { deleting = current },
                        )
                    }
                }
                if (rows.any { it is FolderRow.Task && it.entry.deadline != null }) {
                    Text(
                        "締切", Modifier.fillMaxWidth().padding(end = 16.dp, top = 4.dp, bottom = 5.dp),
                        color = colors.onSurfaceVariant, textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium,
                    )
                }
                HorizontalDivider(color = colors.outlineVariant)
            }
        }
        if (rows.isEmpty()) {
            val emptyMessage = when (statusFilter) {
                FolderStatusFilter.COMPLETED -> "完了済みの予定・タスクはありません。"
                FolderStatusFilter.OPEN -> if (current != null && (totalCounts[current.id] ?: 0) > 0) {
                    "未完了の予定・タスクはありません。"
                } else {
                    "フォルダやタスクを追加できます。"
                }
                FolderStatusFilter.ALL -> "フォルダやタスクを追加できます。"
            }
            Text(
                emptyMessage,
                Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("folder-browser-list"),
                state = list, contentPadding = PaddingValues(top = 4.dp, bottom = plannerAddClearance)) {
                items(rows, key = { row ->
                    when (row) {
                        is FolderRow.Task -> "task:${row.entry.id}"
                        is FolderRow.Heading -> "folder:${row.folder.id}"
                        FolderRow.Unfiled -> "unfiled"
                    }
                }) { row ->
                    when (row) {
                        is FolderRow.Heading -> {
                            val folder = row.folder
                            FolderHeading(
                                folder, row.branches, tree.color(folder.id), visibleCounts[folder.id] ?: 0,
                                onOpen = { onSelect(folder.id) },
                            ) {
                                FolderActions(folder, canDelete(folder),
                                    onAdd = { nameRequest = FolderNameRequest(folder.id) },
                                    onRename = { nameRequest = FolderNameRequest(folder.parentId, folder) },
                                    onMove = { moving = folder },
                                    onDelete = { deleting = folder },
                                )
                            }
                        }
                        is FolderRow.Task -> FolderTask(row.entry, row.branches, today, tree.color(row.entry.category),
                            onEdit = { onEdit(row.entry) }, onToggle = { onToggle(row.entry) })
                        FolderRow.Unfiled -> Text("フォルダなし",
                            Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, bottom = 6.dp),
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }

    nameRequest?.let { request ->
        FolderNameDialog(
            tree = tree, store = store, parent = request.parent, existing = request.existing,
            keepCreatingAvailable = request.existing == null,
            onDismiss = { nameRequest = null },
            onSave = { _, keepCreating ->
                if (!keepCreating) nameRequest = null
            },
        )
    }
    moving?.let { folder ->
        FolderPickerDialog(tree, folder.parentId, "移動先のフォルダ", "最上位", movingId = folder.id,
            onDismiss = { moving = null },
            onChoose = { destination ->
                moving = null
                scope.launch {
                    try {
                        store.save(folder.id, folder.title, destination, folder.colorKey)
                        onMessage("フォルダを移動しました。")
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: FolderFailure) {
                        onMessage(error.message.orEmpty())
                    } catch (_: Exception) {
                        onMessage("フォルダを移動できませんでした。")
                    }
                }
            },
        )
    }
    deleting?.let { folder ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("空のフォルダを削除") },
            text = { Text("「${folder.title}」を削除しますか？") },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("キャンセル") } },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        try {
                            store.delete(folder.id)
                            if (selected == folder.id) onSelect(folder.parentId)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: FolderFailure) {
                            onMessage(error.message.orEmpty())
                        } catch (_: Exception) {
                            onMessage("フォルダを削除できませんでした。")
                        }
                    }
                }) { Text("削除") }
            },
        )
    }
}

@Composable
private fun FolderBreadcrumbs(tree: FolderTree, selected: String?, onSelect: (String?) -> Unit, modifier: Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onSelect(null) }, contentPadding = PaddingValues(horizontal = 5.dp)) { Text("すべて") }
        tree.path(selected).dropLast(1).forEach { folder ->
            Text("/", color = MaterialTheme.colorScheme.outline)
            TextButton(onClick = { onSelect(folder.id) }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                Text(folder.title)
            }
        }
    }
}

@Composable
private fun FolderHeading(
    folder: PlannerFolder, branches: List<Boolean>, color: FolderColor?, count: Int,
    onOpen: () -> Unit, actions: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ink = color?.ink ?: colors.primary
    Row(
        Modifier.fillMaxWidth().treeGuides(branches, colors.outlineVariant)
            .padding(start = 15.dp + treeIndent * branches.size.coerceAtMost(maxVisualDepth), end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onOpen),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FolderIcon(ink)
            Text(folder.title, Modifier.weight(1f), fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall)
            if (count > 0) {
                Text("${count}件", Modifier.padding(end = 4.dp),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
        }
        actions()
    }
}

@Composable
private fun FolderIcon(color: Color, modifier: Modifier = Modifier.size(19.dp)) {
    Icon(painterResource(R.drawable.ic_folder_outline), contentDescription = null, modifier = modifier, tint = color)
}

@Composable
private fun FolderActions(
    folder: PlannerFolder, canDelete: Boolean, onAdd: () -> Unit, onRename: () -> Unit,
    onMove: () -> Unit, onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Filled.MoreVert, "${folder.title}の操作", Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("サブフォルダを追加") }, onClick = { open = false; onAdd() })
            DropdownMenuItem(text = { Text("名前・色を編集") }, onClick = { open = false; onRename() })
            DropdownMenuItem(text = { Text("別の場所に移動") }, onClick = { open = false; onMove() })
            DropdownMenuItem(text = { Text("空のフォルダを削除") }, enabled = canDelete,
                onClick = { open = false; onDelete() })
        }
    }
}

@Composable
private fun FolderTask(
    entry: PlannerEntry, branches: List<Boolean>, today: Long, category: FolderColor?,
    onEdit: () -> Unit, onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isTask = entry.isTaskEntry
    val overdue = isTask && !entry.completed && entry.deadline != null && entry.deadline < today
    val accent = if (overdue) overdueInk else (category?.accent ?: colors.primary)
    val shape = RoundedCornerShape(6.dp)
    val frame = if (isTask && !entry.completed) Modifier.border(1.2.dp, accent, shape) else Modifier
    Column(Modifier.fillMaxWidth().treeGuides(branches, colors.outlineVariant)
        .padding(start = 8.dp + treeIndent * branches.size.coerceAtMost(maxVisualDepth))) {
        Row(
            Modifier.fillMaxWidth().padding(end = 8.dp, top = 1.dp, bottom = 1.dp)
                .clip(shape)
                .background(category?.taskBackground ?: colors.surface)
                .then(frame)
                .heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(entry.completed, { onToggle() }, modifier = Modifier.semantics {
                contentDescription = "${entry.title}の完了"
            })
            Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClickLabel = "編集", onClick = onEdit)
                .padding(vertical = 7.dp).padding(end = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isTask) {
                            Text(
                                "タスク",
                                Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(if (entry.completed) colors.surfaceVariant else accent)
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                color = if (entry.completed) colors.onSurfaceVariant else Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            entry.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isTask && !entry.completed) FontWeight.Bold else FontWeight.Medium,
                            color = if (entry.completed) colors.onSurfaceVariant else colors.onSurface,
                            textDecoration = if (entry.completed) TextDecoration.LineThrough else null,
                        )
                    }
                    entry.day?.takeUnless { isTask || (it == entry.deadline && entry.endDay == null) }?.let { day ->
                        val label = if (entry.endDay == null) dayLabel(LocalDate.ofEpochDay(day)) else entry.scheduledDateLabel()
                        Text("予定 $label", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
                entry.deadline?.let { deadline ->
                    val late = deadline < today && !entry.completed
                    val ink = if (late) overdueInk else if (entry.completed) colors.onSurfaceVariant else colors.primary
                    val date = LocalDate.ofEpochDay(deadline)
                    val label = when {
                        deadline == today -> "今日"
                        date.year == LocalDate.ofEpochDay(today).year -> "${date.monthValue}/${date.dayOfMonth}"
                        else -> "${date.year}/${date.monthValue}/${date.dayOfMonth}"
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(label, color = ink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                        if (late) Text("期限切れ", color = ink, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
internal fun FolderPickerDialog(
    tree: FolderTree, initial: String?, title: String, rootLabel: String,
    onDismiss: () -> Unit, onChoose: (String?) -> Unit,
    movingId: String? = null, onCreate: ((String?) -> Unit)? = null,
) {
    var selected by rememberSaveable(initial, movingId) { mutableStateOf(initial) }
    val flattened = remember(tree, movingId) { tree.depthFirst(movingId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(tree.breadcrumb(selected).ifEmpty { rootLabel },
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                    item { FolderChoice(rootLabel, selected == null, 0, null) { selected = null } }
                    items(flattened, key = { it.first.id }) { (folder, depth) ->
                        FolderChoice(folder.title, selected == folder.id, depth + 1, tree.color(folder.id)) {
                            selected = folder.id
                        }
                    }
                }
                if (onCreate != null) {
                    TextButton(onClick = { onCreate(selected) }) {
                        Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                        Text(if (selected == null) "新規フォルダ" else "配下にフォルダを作る", Modifier.padding(start = 4.dp))
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } },
        confirmButton = { Button(onClick = { onChoose(selected) }) { Text("ここを選ぶ") } },
    )
}

@Composable
internal fun FolderChoice(label: String, selected: Boolean, depth: Int, color: FolderColor?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick).heightIn(min = 44.dp)
            .padding(start = (depth.coerceAtMost(5) * 13 + 7).dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (depth > 0) FolderIcon(color?.ink ?: colors.primary, Modifier.size(16.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
        if (selected) Text("選択中", color = colors.primary, style = MaterialTheme.typography.labelSmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FolderNameDialog(
    tree: FolderTree, store: PlannerFolderStore, parent: String?, existing: PlannerFolder?,
    onDismiss: () -> Unit, onSave: (PlannerFolder, Boolean) -> Unit, keepCreatingAvailable: Boolean = false,
) {
    var title by rememberSaveable(existing?.id, parent) { mutableStateOf(existing?.title.orEmpty()) }
    var color by rememberSaveable(existing?.id, parent) { mutableStateOf(existing?.colorKey) }
    var keepCreating by rememberSaveable { mutableStateOf(false) }
    var editingCustomHex by rememberSaveable { mutableStateOf<String?>(null) }
    var creatingCustomColor by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val customColorMap = remember(tree.customColors) { tree.customColors.associate { it.hex to it.label } }
    val allCustomOptions = remember(tree.customColors, color) {
        val saved = tree.customColors.map { FolderColor.fromHex(it.hex, it.label) }
        val activeHex = color?.let(FolderColor::normalizeHex)
        if (activeHex != null && saved.none { it.key == activeHex }) {
            saved + FolderColor.fromHex(activeHex)
        } else saved
    }

    if (creatingCustomColor || editingCustomHex != null) {
        val targetHex = editingCustomHex
        CustomColorDialog(
            initialHex = targetHex,
            initialLabel = targetHex?.let { customColorMap[it].orEmpty() }.orEmpty(),
            onDismiss = {
                creatingCustomColor = false
                editingCustomHex = null
            },
            onDelete = targetHex?.takeIf { it in customColorMap }?.let { hex ->
                {
                    creatingCustomColor = false
                    editingCustomHex = null
                    if (color == hex) color = null
                    scope.launch { store.deleteCustomColor(hex) }
                }
            },
            onSave = { hex, label ->
                creatingCustomColor = false
                editingCustomHex = null
                color = hex
                scope.launch {
                    runCatching { store.saveCustomColor(hex, label) }
                }
            },
        )
        return
    }

    fun save() {
        if (busy || title.isBlank()) return
        busy = true
        error = null
        scope.launch {
            try {
                val folder = store.save(existing?.id, title, parent, color)
                if (keepCreating) title = ""
                onSave(folder, keepCreating)
            } catch (cause: FolderFailure) {
                error = cause.message
            } catch (cause: CancellationException) {
                throw cause
            } catch (_: Exception) {
                error = "フォルダを保存できませんでした。"
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (existing == null) "新規フォルダ" else "フォルダを編集") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val focus = remember { FocusRequester() }
                var positioned by remember { mutableStateOf(false) }
                LaunchedEffect(positioned, busy) {
                    if (positioned && !busy) focus.requestFocus()
                }
                Text(tree.breadcrumb(parent).ifEmpty { "最上位" },
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    title, { title = it; error = null },
                    Modifier.fillMaxWidth().focusRequester(focus).onGloballyPositioned { positioned = true },
                    label = { Text("フォルダ名") }, singleLine = true, enabled = !busy, isError = error != null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }),
                    supportingText = { error?.let { Text(it) } },
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("フォルダの色", style = MaterialTheme.typography.labelMedium)
                    Row {
                        val selectedHex = color?.let(FolderColor::normalizeHex)
                        if (selectedHex != null) {
                            TextButton(onClick = { editingCustomHex = selectedHex }, enabled = !busy) {
                                Text("色を調整")
                            }
                        }
                        TextButton(onClick = { creatingCustomColor = true }, enabled = !busy) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("色を作る", Modifier.padding(start = 2.dp))
                        }
                    }
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    FilterChip(color == null, { color = null }, label = { Text("既定の色") }, enabled = !busy)
                    (FolderColor.entries + allCustomOptions).forEach { item ->
                        FilterChip(
                            selected = color.equals(item.key, ignoreCase = true),
                            onClick = { color = item.key },
                            label = { Text(item.label) },
                            enabled = !busy,
                            leadingIcon = { Box(Modifier.size(10.dp).background(item.accent, CircleShape)) },
                        )
                    }
                }
                if (keepCreatingAvailable) {
                    Row(Modifier.heightIn(min = 44.dp).toggleable(keepCreating, enabled = !busy, role = Role.Checkbox) {
                        keepCreating = it
                    },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(keepCreating, onCheckedChange = null)
                        Spacer(Modifier.width(9.dp))
                        Text("続けて同じ場所に作る", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("キャンセル") } },
        confirmButton = { Button(onClick = ::save, enabled = !busy && title.isNotBlank()) { Text("保存") } },
    )
}
