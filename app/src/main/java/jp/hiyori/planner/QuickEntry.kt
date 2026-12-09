package jp.hiyori.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

internal fun EntryDraft.withType(task: Boolean): EntryDraft {
    if (task == isTask) return this
    return if (task) {
        val due = deadline ?: day
        copy(
            isTask = true,
            day = null,
            endDay = null,
            endMinute = null,
            deadline = due,
            remind = remind && due != null && minute != null,
        )
    } else {
        val scheduled = day ?: deadline
        copy(
            isTask = false,
            day = scheduled,
            deadline = null,
            remind = remind && scheduled != null && minute != null,
        )
    }
}

internal fun EntryDraft.withDates(start: Long?, end: Long? = null): EntryDraft {
    if (isTask) {
        return if (start == null) {
            copy(day = null, deadline = null, endDay = null, minute = null, endMinute = null, remind = false, repeat = RepeatRule.NONE)
        } else {
            copy(day = null, deadline = start, endDay = null, endMinute = null)
        }
    }
    if (start == null) {
        return copy(day = null, endDay = null, minute = null, endMinute = null, remind = false, repeat = RepeatRule.NONE)
    }
    val last = end?.takeIf { it > start }
    return copy(day = start, endDay = last, endMinute = endMinute?.takeIf { last != null || it > (minute ?: 1439) })
}

internal fun EntryDraft.quickDateLabel(): String {
    if (isTask) {
        val due = deadline?.let(LocalDate::ofEpochDay) ?: return "締切なし"
        return "締切 ${fullDayLabel(due)}"
    }
    val start = day?.let(LocalDate::ofEpochDay) ?: return "日付未定"
    val last = endDay?.let(LocalDate::ofEpochDay) ?: return fullDayLabel(start)
    return if (start.year == last.year) "${dayLabel(start)} 〜 ${dayLabel(last)}"
    else "${fullDayLabel(start)} 〜 ${fullDayLabel(last)}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickEntrySheet(
    draft: EntryDraft,
    folders: FolderTree,
    categoryStep: Boolean,
    busy: Boolean,
    canSave: Boolean,
    errorMessage: String?,
    onChange: (EntryDraft) -> Unit,
    onConfirmName: () -> Unit,
    onEditName: () -> Unit,
    onChooseDates: () -> Unit,
    onDetails: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focus = remember { FocusRequester() }
    var showFolders by rememberSaveable(draft.id, categoryStep) { mutableStateOf(categoryStep) }
    val today = LocalDate.now().toEpochDay()
    val offset = draft.day?.let { start -> draft.endDay?.minus(start) }
    fun chooseStart(start: Long) = onChange(
        if (draft.isTask) draft.withDates(start) else draft.withDates(start, offset?.let { start + it }),
    )

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = state, dragHandle = null) {
        val keyboard = LocalSoftwareKeyboardController.current
        val focusManager = LocalFocusManager.current
        val scroll = rememberScrollState()
        fun confirmName() {
            if (!canSave) return
            keyboard?.hide()
            focusManager.clearFocus()
            onConfirmName()
        }
        LaunchedEffect(state, categoryStep) {
            scroll.scrollTo(0)
            if (!categoryStep) {
                snapshotFlow { state.currentValue }.first { it == SheetValue.Expanded }
                focus.requestFocus()
                keyboard?.show()
            }
        }
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("予定・タスクを登録", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = onDismiss, enabled = !busy) {
                        Icon(Icons.Filled.Close, "登録を閉じる")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !draft.isTask,
                        onClick = { onChange(draft.withType(false)) },
                        label = { Text("予定") },
                        enabled = !busy,
                    )
                    FilterChip(
                        selected = draft.isTask,
                        onClick = { onChange(draft.withType(true)) },
                        label = { Text("タスク") },
                        enabled = !busy,
                    )
                }
                if (categoryStep) {
                    QuickFolderField(
                        folders, draft.category, folders.breadcrumb(draft.category), showFolders, !busy,
                        onToggle = { showFolders = !showFolders },
                        onChoose = { id ->
                            onChange(draft.copy(category = id.orEmpty()))
                            showFolders = false
                        },
                    )
                } else {
                    OutlinedTextField(
                        value = draft.title,
                        onValueChange = { onChange(draft.copy(title = it)) },
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        label = { Text(if (draft.isTask) "タスク名" else "名前") },
                        enabled = !busy,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { confirmName() }),
                    )
                }
                val activeDate = if (draft.isTask) draft.deadline else draft.day
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(activeDate == today, { chooseStart(today) }, { Text("今日") }, enabled = !busy)
                    FilterChip(activeDate == today + 1, { chooseStart(today + 1) }, { Text("明日") }, enabled = !busy)
                    FilterChip(
                        activeDate == null,
                        { onChange(draft.withDates(null)) },
                        { Text(if (draft.isTask) "締切なし" else "日付なし") },
                        enabled = !busy,
                    )
                }
                TextButton(
                    onClick = {
                        keyboard?.hide()
                        if (draft.isTask) {
                            val current = draft.deadline?.let(LocalDate::ofEpochDay) ?: LocalDate.now()
                            context.showPlannerDatePicker(current) { picked ->
                                onChange(draft.withDates(picked.toEpochDay()))
                            }
                        } else {
                            onChooseDates()
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.semantics {
                        contentDescription = if (draft.isTask) "締切日を選ぶ" else "日付・期間を選ぶ"
                    },
                ) {
                    Icon(Icons.Filled.DateRange, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(draft.quickDateLabel())
                }
                if (errorMessage != null) Text(errorMessage, color = MaterialTheme.colorScheme.error)
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    if (categoryStep) {
                        TextButton(onClick = onEditName, enabled = !busy) { Text("名前を編集") }
                    }
                    TextButton(onClick = {
                        keyboard?.hide()
                        onDetails()
                    }, enabled = !busy) { Text("詳細") }
                }
                if (categoryStep) {
                    Button(onClick = onSave, enabled = canSave) { Text("保存") }
                } else {
                    Button(onClick = ::confirmName, enabled = canSave) { Text("決定") }
                }
            }
        }
    }
}

@Composable
private fun QuickFolderField(
    folders: FolderTree,
    category: String,
    breadcrumb: String,
    expanded: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    onChoose: (String?) -> Unit,
) {
    OutlinedButton(
        onClick = onToggle,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("quick-category").semantics {
            stateDescription = if (expanded) "展開中" else "折りたたみ中"
        },
    ) {
        Text(breadcrumb.ifEmpty { "カテゴリを選ぶ" }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
    }
    if (expanded) {
        val choices = remember(folders) { folders.depthFirst() }
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 210.dp).testTag("quick-categories")) {
                item { FolderChoice("カテゴリなし", category.isEmpty(), 0, null) { onChoose(null) } }
                items(choices, key = { it.first.id }) { (folder, depth) ->
                    FolderChoice(folder.title, category == folder.id, depth + 1, folders.color(folder.id)) {
                        onChoose(folder.id)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickDatePicker(draft: EntryDraft, onDismiss: () -> Unit, onApply: (Long, Long?) -> Unit) {
    fun utcMillis(day: Long): Long = LocalDate.ofEpochDay(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    fun epochDay(millis: Long): Long = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()

    val today = LocalDate.now().toEpochDay()
    val start = draft.day
    val end = draft.endDay
    val firstYear = LocalDate.ofEpochDay(start ?: today).year
    val lastYear = LocalDate.ofEpochDay(end ?: start ?: today).year
    val state = rememberDateRangePickerState(
        initialDisplayedMonthMillis = utcMillis(start ?: today),
        yearRange = minOf(1900, firstYear)..maxOf(2100, lastYear),
    )
    val chosenStart = state.selectedStartDateMillis?.let(::epochDay)
    val chosenEnd = state.selectedEndDateMillis?.let(::epochDay)
    val summary = when {
        chosenStart == null -> "1日なら日付を1回、期間なら開始日と終了日をタップ"
        chosenEnd == null -> "${dayLabel(LocalDate.ofEpochDay(chosenStart))}  終了日を選ぶか「決定」"
        else -> "${fullDayLabel(LocalDate.ofEpochDay(chosenStart))} 〜 ${fullDayLabel(LocalDate.ofEpochDay(chosenEnd))}"
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                Text(
                    "日付・期間を選ぶ",
                    Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    summary,
                    Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                DateRangePicker(
                    state, modifier = Modifier.weight(1f),
                    title = null, headline = null, showModeToggle = false,
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = onDismiss) { Text("戻る") }
                    Button(
                        enabled = state.selectedStartDateMillis != null,
                        onClick = {
                            val first = state.selectedStartDateMillis?.let(::epochDay) ?: return@Button
                            onApply(first, state.selectedEndDateMillis?.let(::epochDay))
                        },
                    ) { Text("決定") }
                }
            }
        }
    }
}
