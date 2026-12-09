package jp.hiyori.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
internal fun CalendarImportDialog(
    importer: CalendarImport,
    sources: List<CalendarSource>,
    folders: FolderTree,
    onDismiss: () -> Unit,
    onSaved: (added: Int, duplicates: Int, skipped: Int) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }
    var start by remember { mutableStateOf(today.minusYears(2)) }
    var end by remember { mutableStateOf(today.plusYears(2)) }
    var selected by remember(sources) { mutableStateOf(sources.indices.toSet()) }
    var folder by remember { mutableStateOf<String?>(null) }
    var chooseFolder by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<CalendarImportPreview?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    if (chooseFolder) {
        FolderPickerDialog(folders, folder, "移行先フォルダ", "フォルダなし",
            onDismiss = { chooseFolder = false },
            onChoose = { folder = it; chooseFolder = false },
        )
        return
    }
    val result = preview
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (result == null) "Googleカレンダーの移行" else "取り込み内容を確認") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (result == null) {
                    Text("読み込むカレンダー")
                    sources.forEachIndexed { index, source ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(index in selected, {
                                selected = if (it) selected + index else selected - index
                            }, enabled = !busy)
                            Text(source.name)
                        }
                    }
                    Text("取り込む期間")
                    OutlinedButton(enabled = !busy, onClick = {
                        context.showPlannerDatePicker(start) {
                            start = it
                            if (end.isBefore(it)) end = it
                        }
                    }) { Text("開始日 ${fullDayLabel(start)}") }
                    OutlinedButton(enabled = !busy, onClick = {
                        context.showPlannerDatePicker(end, earliest = start) { end = it }
                    }) { Text("終了日 ${fullDayLabel(end)}") }
                    OutlinedButton(enabled = !busy, onClick = { chooseFolder = true }) {
                        Text("移行先 ${folders.breadcrumb(folder).ifEmpty { "フォルダなし" }}")
                    }
                } else {
                    Text("追加 ${result.rows.size}件")
                    Text("重複・登録済み ${result.duplicates}件")
                    Text("読み込めなかった予定 ${result.skipped}件")
                    if (result.skipped > 0) Text("未対応の繰り返し規則、タイムゾーン、または不正な日時が含まれています。")
                    if (result.rows.isEmpty()) Text("この条件で追加できる予定はありません。")
                    result.rows.sortedBy { it.day }.take(5).forEach {
                        Text("${it.title}　${it.scheduledDateLabel()}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (busy) Text("処理しています…")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = !busy, onClick = onDismiss) { Text("閉じる") }
                if (result != null) TextButton(enabled = !busy, onClick = { preview = null; error = null }) { Text("戻る") }
                Button(
                    enabled = !busy && if (result == null) selected.isNotEmpty() && !end.isBefore(start) &&
                        java.time.temporal.ChronoUnit.YEARS.between(start, end) < 11 else result.rows.isNotEmpty(),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                if (result == null) preview = importer.preview(sources.filterIndexed { index, _ -> index in selected }, start, end)
                                else {
                                    val added = importer.save(result, folder.orEmpty())
                                    onSaved(added, result.duplicates + result.rows.size - added, result.skipped)
                                }
                            } catch (exception: CancellationException) {
                                throw exception
                            } catch (exception: FolderFailure) {
                                error = exception.message
                            } catch (_: Exception) {
                                error = "処理できませんでした。移行する期間やファイルを確認してください。"
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(if (result == null) "確認する" else "取り込む") }
            }
        },
        confirmButton = {},
    )
}
