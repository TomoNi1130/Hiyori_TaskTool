package jp.hiyori.planner

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

internal data class EntryDraft(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val day: Long?,
    val minute: Int? = null,
    val editing: Boolean = false,
    val remind: Boolean = false,
    val repeat: RepeatRule = RepeatRule.NONE,
    val repeatCount: String = "4",
    val deadline: Long? = null,
    val category: String = "",
    val endMinute: Int? = null,
    val endDay: Long? = null,
    val notes: String = "",
    val location: String = "",
    val isTask: Boolean = false,
) {
    companion object {
        val saver = listSaver<EntryDraft?, Any>(
            save = { draft ->
                if (draft == null) emptyList() else
                    listOf(
                        draft.id, draft.title, draft.day ?: Long.MIN_VALUE, draft.minute ?: -1, draft.editing, draft.remind,
                        draft.repeat.name, draft.repeatCount, draft.deadline ?: Long.MIN_VALUE,
                        draft.category, draft.endMinute ?: -1, draft.endDay ?: Long.MIN_VALUE,
                        draft.notes, draft.location, draft.isTask,
                    )
            },
            restore = { values ->
                EntryDraft(
                    id = values[0] as String,
                    title = values[1] as String,
                    day = (values[2] as Long).takeUnless { it == Long.MIN_VALUE },
                    minute = (values[3] as Int).takeIf { it >= 0 },
                    editing = values[4] as Boolean,
                    remind = values.getOrNull(5) as? Boolean ?: false,
                    repeat = (values.getOrNull(6) as? String)?.let(RepeatRule::valueOf) ?: RepeatRule.NONE,
                    repeatCount = values.getOrNull(7) as? String ?: "4",
                    deadline = (values.getOrNull(8) as? Long)?.takeUnless { it == Long.MIN_VALUE },
                    category = values.getOrNull(9) as? String ?: "",
                    endMinute = (values.getOrNull(10) as? Int)?.takeIf { it >= 0 },
                    endDay = (values.getOrNull(11) as? Long)?.takeUnless { it == Long.MIN_VALUE },
                    notes = values.getOrNull(12) as? String ?: "",
                    location = values.getOrNull(13) as? String ?: "",
                    isTask = values.getOrNull(14) as? Boolean ?: false,
                )
            },
        )
    }
}

@Composable
internal fun EntryEditor(
    draft: EntryDraft,
    onChange: (EntryDraft) -> Unit,
    onDismiss: () -> Unit,
    dao: PlannerDao,
    folders: FolderTree,
    folderStore: PlannerFolderStore,
    reminders: PlannerReminders,
    permission: ReminderPermission,
    onAllowNotifications: () -> Unit,
    onAllowExactAlarm: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val date = draft.day?.let(LocalDate::ofEpochDay)
    val endDate = draft.endDay?.let(LocalDate::ofEpochDay)
    val deadlineDate = draft.deadline?.let(LocalDate::ofEpochDay)
    val durationDays = if (draft.day != null && draft.endDay != null) draft.endDay - draft.day else 0L
    var busy by remember { mutableStateOf(false) }
    var showDetails by rememberSaveable(draft.id) { mutableStateOf(draft.editing) }
    var showDatePicker by rememberSaveable(draft.id) { mutableStateOf(false) }
    var categoryStep by rememberSaveable(draft.id) { mutableStateOf(false) }
    var showNotes by rememberSaveable(draft.id) { mutableStateOf(draft.notes.isNotBlank() || draft.location.isNotBlank()) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showFolderPicker by rememberSaveable { mutableStateOf(false) }
    var creatingFolder by rememberSaveable { mutableStateOf(false) }
    var newFolderParent by rememberSaveable { mutableStateOf<String?>(null) }
    val title = draft.title.trim()
    val count = draft.repeatCount.toIntOrNull()
    val validCount = draft.repeat == RepeatRule.NONE || count in 2..maxOccurrences

    fun write(failure: String, ids: List<String> = listOf(draft.id), operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        errorMessage = null
        scope.launch {
            try {
                reminders.update(ids, operation)
                onDismiss()
            } catch (error: CancellationException) {
                throw error
            } catch (error: FolderFailure) {
                errorMessage = error.message
            } catch (_: Exception) {
                errorMessage = failure
            } finally {
                busy = false
            }
        }
    }

    fun save() {
        if (title.isEmpty() || !validCount) return
        val hasTargetDate = if (draft.isTask) draft.deadline != null else draft.day != null
        val remind = draft.remind && draft.minute != null && hasTargetDate
        if (draft.editing) {
            write("保存できませんでした。もう一度お試しください。") {
                folderStore.placeTask(draft.category) {
                    check(
                        dao.edit(
                            id = draft.id,
                            title = title,
                            day = if (draft.isTask) null else draft.day,
                            minute = draft.minute,
                            remind = remind,
                            deadline = draft.deadline,
                            category = draft.category,
                            endMinute = if (draft.isTask) null else draft.endMinute,
                            endDay = if (draft.isTask) null else draft.endDay,
                            notes = draft.notes.ifBlank { null },
                            location = draft.location.ifBlank { null },
                            isTask = draft.isTask,
                        ) == 1,
                    )
                }
            }
        } else if (draft.isTask) {
            val deadlines = draft.deadline?.let { repeatDays(it, draft.repeat, count ?: 1) } ?: listOf(null)
            val entries = deadlines.mapIndexed { index, due ->
                PlannerEntry(
                    id = if (index == 0) draft.id else "${draft.id}-$index",
                    title = title,
                    day = null,
                    minuteOfDay = draft.minute,
                    remind = remind,
                    deadline = due,
                    category = draft.category,
                    endMinute = null,
                    endDay = null,
                    notes = draft.notes.ifBlank { null },
                    location = draft.location.ifBlank { null },
                    isTask = true,
                )
            }
            write("保存できませんでした。もう一度お試しください。", entries.map(PlannerEntry::id)) {
                folderStore.placeTask(draft.category) { dao.insertAll(entries) }
            }
        } else {
            val days = draft.day?.let { repeatDays(it, draft.repeat, count ?: 1) } ?: listOf(null)
            val entries = days.mapIndexed { index, day ->
                PlannerEntry(
                    id = if (index == 0) draft.id else "${draft.id}-$index",
                    title = title,
                    day = day,
                    minuteOfDay = draft.minute,
                    remind = remind,
                    deadline = draft.deadline,
                    category = draft.category,
                    endMinute = draft.endMinute,
                    endDay = day?.plus(durationDays)?.takeIf { durationDays > 0 },
                    notes = draft.notes.ifBlank { null },
                    location = draft.location.ifBlank { null },
                    isTask = false,
                )
            }
            write("保存できませんでした。もう一度お試しください。", entries.map(PlannerEntry::id)) {
                folderStore.placeTask(draft.category) { dao.insertAll(entries) }
            }
        }
    }

    if (showDatePicker) {
        QuickDatePicker(draft, onDismiss = { showDatePicker = false }) { start, end ->
            onChange(draft.withDates(start, end))
            showDatePicker = false
        }
        return
    }

    if (!showDetails) {
        QuickEntrySheet(
            draft, folders, categoryStep, busy, !busy && title.isNotEmpty() && validCount, errorMessage,
            onChange = onChange,
            onConfirmName = { categoryStep = true },
            onEditName = { categoryStep = false },
            onChooseDates = { showDatePicker = true },
            onDetails = { showDetails = true },
            onSave = ::save,
            onDismiss = onDismiss,
        )
        return
    }

    if (creatingFolder) {
        FolderNameDialog(folders, folderStore, newFolderParent, existing = null,
            onDismiss = { creatingFolder = false },
            onSave = { folder, _ ->
                creatingFolder = false
                showFolderPicker = false
                onChange(draft.copy(category = folder.id))
            },
        )
        return
    }
    if (showFolderPicker) {
        FolderPickerDialog(folders, draft.category.ifEmpty { null }, "フォルダを選ぶ", "フォルダなし",
            onDismiss = { showFolderPicker = false },
            onChoose = { folder ->
                showFolderPicker = false
                onChange(draft.copy(category = folder.orEmpty()))
            },
            onCreate = { parent ->
                creatingFolder = true
                newFolderParent = parent
            },
        )
        return
    }

    val deleteLabel = if (draft.isTask) "このタスクを削除" else "この予定を削除"
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirmingDelete = false },
            title = { Text("${deleteLabel}しますか？") },
            text = { Text(errorMessage ?: draft.title) },
            confirmButton = {
                Button(
                    enabled = !busy,
                    onClick = {
                        write("削除できませんでした。もう一度お試しください。") {
                            dao.delete(draft.id)
                        }
                    },
                ) { Text("削除する") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = {
                    errorMessage = null
                    confirmingDelete = false
                }) { Text("戻る") }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (draft.editing) "予定・タスクを編集" else "予定・タスクを登録") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { onChange(draft.copy(title = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    label = { Text(if (draft.isTask) "タスク名" else "名前") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
                OutlinedButton(
                    enabled = !busy,
                    onClick = { showFolderPicker = true },
                    modifier = Modifier.semantics { contentDescription = "タスクのフォルダを変更" },
                ) {
                    Text(folders.breadcrumb(draft.category).ifEmpty { "フォルダを選択" })
                }
                if (draft.isTask) {
                    Text("締切日（任意）", style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                context.showPlannerDatePicker(deadlineDate ?: LocalDate.now()) { picked ->
                                    onChange(draft.copy(deadline = picked.toEpochDay(), day = null, endDay = null))
                                }
                            },
                        ) { Text(deadlineDate?.let(::fullDayLabel) ?: "締切を選択") }
                        if (deadlineDate != null) {
                            TextButton(enabled = !busy, onClick = {
                                onChange(draft.copy(
                                    deadline = null, minute = null, endMinute = null,
                                    remind = false, repeat = RepeatRule.NONE,
                                ))
                            }) { Text("締切を外す") }
                        }
                    }
                    if (deadlineDate != null) {
                        Text("締切時刻（任意）", style = MaterialTheme.typography.labelLarge)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                enabled = !busy,
                                onClick = {
                                    val initial = draft.minute ?: LocalTime.now().let { it.hour * 60 + it.minute }
                                    TimePickerDialog(
                                        context,
                                        { _, hour, minute -> onChange(draft.copy(minute = hour * 60 + minute)) },
                                        initial / 60, initial % 60, true,
                                    ).show()
                                },
                            ) { Text(draft.minute?.let(::timeLabel) ?: "時刻を選択") }
                            if (draft.minute != null) {
                                TextButton(enabled = !busy, onClick = {
                                    onChange(draft.copy(minute = null, remind = false))
                                }) { Text("時刻を消す") }
                            }
                        }
                        if (!draft.editing) {
                            RepeatFields(draft, enabled = !busy, validCount = validCount, onChange = onChange)
                        }
                        draft.minute?.let { minute ->
                            val lastDay = repeatDays(
                                deadlineDate.toEpochDay(), draft.repeat, count?.coerceIn(1, maxOccurrences) ?: 1,
                            ).last()
                            ReminderFields(
                                label = "締切時刻に通知",
                                remind = draft.remind,
                                future = reminderTime(lastDay, minute) > System.currentTimeMillis(),
                                busy = busy,
                                permission = permission,
                                onToggle = { onChange(draft.copy(remind = it)) },
                                onAllowNotifications = onAllowNotifications,
                                onAllowExactAlarm = onAllowExactAlarm,
                            )
                        }
                    }
                } else {
                    Text("予定日（任意）", style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                context.showPlannerDatePicker(date ?: LocalDate.now()) {
                                    val start = it.toEpochDay()
                                    onChange(draft.copy(day = start, endDay = (start + durationDays).takeIf { durationDays > 0 }))
                                }
                            },
                        ) { Text(date?.let(::fullDayLabel) ?: "日付を選択") }
                        if (date != null) {
                            TextButton(enabled = !busy, onClick = {
                                onChange(draft.copy(
                                    day = null, minute = null, endMinute = null, endDay = null,
                                    remind = false, repeat = RepeatRule.NONE,
                                ))
                            }) { Text("日付を外す") }
                        }
                    }
                    if (date != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(enabled = !busy, onClick = {
                                context.showPlannerDatePicker(endDate ?: date, earliest = date) { chosen ->
                                    val newEnd = chosen.toEpochDay().takeIf { chosen.isAfter(date) }
                                    onChange(draft.copy(
                                        endDay = newEnd,
                                        endMinute = draft.endMinute?.takeIf { newEnd != null || it > (draft.minute ?: 1439) },
                                    ))
                                }
                            }) {
                                Text(endDate?.let { "終了日 ${fullDayLabel(it)}" } ?: "終了日を設定")
                            }
                            if (endDate != null) {
                                TextButton(enabled = !busy, onClick = {
                                    onChange(draft.copy(
                                        endDay = null,
                                        endMinute = draft.endMinute?.takeIf { it > (draft.minute ?: 1439) },
                                    ))
                                }) { Text("終了日を外す") }
                            }
                        }
                        Text("時刻（任意）", style = MaterialTheme.typography.labelLarge)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                enabled = !busy,
                                onClick = {
                                    val initial = draft.minute ?: LocalTime.now().let { it.hour * 60 + it.minute }
                                    TimePickerDialog(
                                        context,
                                        { _, hour, minute ->
                                            val start = hour * 60 + minute
                                            onChange(draft.copy(
                                                minute = start,
                                                endMinute = draft.endMinute?.takeIf { endDate != null || it > start },
                                            ))
                                        },
                                        initial / 60, initial % 60, true,
                                    ).show()
                                },
                            ) { Text(draft.minute?.let(::timeLabel) ?: "時刻を選択") }
                            if (draft.minute != null) {
                                TextButton(enabled = !busy, onClick = {
                                    onChange(draft.copy(minute = null, endMinute = null, remind = false))
                                }) {
                                    Text("時刻を消す")
                                }
                            }
                        }
                        if (!draft.editing) {
                            RepeatFields(draft, enabled = !busy, validCount = validCount, onChange = onChange)
                        }
                        draft.minute?.let { minute ->
                            val lastDay = repeatDays(date.toEpochDay(), draft.repeat, count?.coerceIn(1, maxOccurrences) ?: 1).last()
                            ReminderFields(
                                label = "予定時刻に通知",
                                remind = draft.remind,
                                future = reminderTime(lastDay, minute) > System.currentTimeMillis(),
                                busy = busy,
                                permission = permission,
                                onToggle = { onChange(draft.copy(remind = it)) },
                                onAllowNotifications = onAllowNotifications,
                                onAllowExactAlarm = onAllowExactAlarm,
                            )
                        }
                        draft.minute?.takeIf { endDate != null || it < 1439 }?.let { start ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(enabled = !busy, onClick = {
                                    val initial = draft.endMinute ?: (start + 60).coerceAtMost(1439)
                                    TimePickerDialog(context, { _, hour, minute ->
                                        val end = hour * 60 + minute
                                        if (endDate != null || end > start) {
                                            errorMessage = null
                                            onChange(draft.copy(endMinute = end))
                                        } else {
                                            errorMessage = "終了時刻は開始時刻より後にしてください。"
                                        }
                                    }, initial / 60, initial % 60, true).show()
                                }) {
                                    Text(draft.endMinute?.let { "終了 ${timeLabel(it)}" } ?: "終了時刻を設定")
                                }
                                if (draft.endMinute != null) {
                                    TextButton(enabled = !busy, onClick = { onChange(draft.copy(endMinute = null)) }) {
                                        Text("終了を外す")
                                    }
                                }
                            }
                        }
                    }
                    if (deadlineDate != null) {
                        Text("締切（任意）", style = MaterialTheme.typography.labelLarge)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(enabled = !busy, onClick = {
                                context.showPlannerDatePicker(deadlineDate) {
                                    onChange(draft.copy(deadline = it.toEpochDay()))
                                }
                            }) {
                                Text("締切 ${fullDayLabel(deadlineDate)}")
                            }
                            TextButton(enabled = !busy, onClick = { onChange(draft.copy(deadline = null)) }) {
                                Text("締切を外す")
                            }
                        }
                    }
                }
                TextButton(enabled = !busy, onClick = { showNotes = !showNotes }) {
                    Text(if (showNotes) "メモ・場所を閉じる" else "メモ・場所を入力")
                }
                if (showNotes) {
                    OutlinedTextField(draft.location, { onChange(draft.copy(location = it)) },
                        modifier = Modifier.fillMaxWidth(), label = { Text("場所") }, enabled = !busy, singleLine = true)
                    OutlinedTextField(draft.notes, { onChange(draft.copy(notes = it)) },
                        modifier = Modifier.fillMaxWidth(), label = { Text("メモ") }, enabled = !busy, maxLines = 5)
                }
                if (draft.editing) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            errorMessage = null
                            confirmingDelete = true
                        },
                    ) { Text(deleteLabel, color = MaterialTheme.colorScheme.error) }
                }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy && title.isNotEmpty() && validCount, onClick = ::save) { Text("保存") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("キャンセル") } },
    )
}

@Composable
private fun ReminderFields(
    label: String,
    remind: Boolean,
    future: Boolean,
    busy: Boolean,
    permission: ReminderPermission,
    onToggle: (Boolean) -> Unit,
    onAllowNotifications: () -> Unit,
    onAllowExactAlarm: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(
            checked = remind,
            onCheckedChange = onToggle,
            enabled = !busy && (future || remind),
            modifier = Modifier.semantics { contentDescription = "予定時刻に通知" },
        )
    }
    if (!future) {
        Text("通知するには、これからの日時を選んでください。")
    } else if (remind) {
        if (!permission.notifications) {
            TextButton(onClick = onAllowNotifications, enabled = !busy) { Text("通知を許可") }
        }
        if (!permission.exact) {
            Text("時刻どおりに通知するには、アラームの許可が必要です。")
            TextButton(onClick = onAllowExactAlarm, enabled = !busy) {
                Text("アラーム設定を開く")
            }
        }
    }
}

@Composable
private fun RepeatFields(draft: EntryDraft, enabled: Boolean, validCount: Boolean, onChange: (EntryDraft) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Text("繰り返し", style = MaterialTheme.typography.labelLarge)
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled) { Text(draft.repeat.label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            RepeatRule.entries.forEach { rule ->
                DropdownMenuItem(text = { Text(rule.label) }, onClick = {
                    expanded = false
                    onChange(draft.copy(repeat = rule))
                })
            }
        }
    }
    if (draft.repeat != RepeatRule.NONE) {
        OutlinedTextField(
            value = draft.repeatCount,
            onValueChange = { value ->
                if (value.length <= 2 && value.all { it in '0'..'9' }) onChange(draft.copy(repeatCount = value))
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text("回数") },
            supportingText = { Text("初回を含めて2〜$maxOccurrences 回") },
            isError = !validCount,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            singleLine = true,
        )
    }
}
