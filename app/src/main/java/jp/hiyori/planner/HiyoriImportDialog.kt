package jp.hiyori.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun HiyoriImportDialog(
    importer: HiyoriPackageImporter,
    pkg: HiyoriImportPackage,
    folders: FolderTree,
    reminders: PlannerReminders,
    onDismiss: () -> Unit,
    onImported: (HiyoriImportSummary) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var selected by remember(pkg) { mutableStateOf(pkg.items.indices.toSet()) }
    var useFileFolders by remember(pkg) { mutableStateOf(true) }
    var overrideFolder by remember(pkg) { mutableStateOf<String?>(null) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var duplicateMode by remember { mutableStateOf(HiyoriDuplicateMode.SKIP) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    if (showFolderPicker) {
        FolderPickerDialog(
            tree = folders,
            initial = overrideFolder,
            title = "インポート先のフォルダ",
            rootLabel = "フォルダなし",
            onDismiss = { showFolderPicker = false },
            onChoose = { chosen ->
                overrideFolder = chosen
                useFileFolders = false
                showFolderPicker = false
            },
        )
        return
    }

    val eventCount = pkg.items.count { !it.entry.isTaskEntry }
    val taskCount = pkg.items.count { it.entry.isTaskEntry }
    val duplicateCount = pkg.items.count { it.duplicate }
    val colors = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(".hiyori インポート") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${pkg.fileName}（予定 ${eventCount}件・タスク ${taskCount}件）",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                )
                if (duplicateCount > 0) {
                    Text(
                        "登録済みの項目が ${duplicateCount}件 含まれています",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        HiyoriDuplicateMode.entries.forEach { mode ->
                            FilterChip(
                                selected = duplicateMode == mode,
                                onClick = { duplicateMode = mode },
                                label = { Text(mode.label) },
                                enabled = !busy,
                            )
                        }
                    }
                }
                Text("フォルダ割り当て", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = useFileFolders,
                        onClick = { useFileFolders = true },
                        label = { Text("ファイルの指定を使う") },
                        enabled = !busy,
                    )
                    OutlinedButton(
                        onClick = { showFolderPicker = true },
                        enabled = !busy,
                    ) {
                        val targetLabel = folders.breadcrumb(overrideFolder).ifEmpty { "フォルダを指定" }
                        Text(if (!useFileFolders) targetLabel else "一括指定")
                    }
                }
                if (pkg.skippedCount > 0) {
                    Text(
                        "読み込めなかった項目: ${pkg.skippedCount}件（${pkg.warnings.firstOrNull().orEmpty()}）",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "取り込む項目 (${selected.size}/${pkg.items.size})",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            selected = if (selected.size == pkg.items.size) emptySet() else pkg.items.indices.toSet()
                        },
                    ) {
                        Text(if (selected.size == pkg.items.size) "すべて外す" else "すべて選択")
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colors.surfaceVariant.copy(alpha = 0.55f),
                ) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 230.dp)) {
                        itemsIndexed(pkg.items, key = { index, item -> "$index:${item.entry.id}" }) { index, item ->
                            val entry = item.entry
                            val isTask = entry.isTaskEntry
                            val checked = index in selected
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = !busy) {
                                        selected = if (checked) selected - index else selected + index
                                    }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        selected = if (it) selected + index else selected - index
                                    },
                                    enabled = !busy,
                                )
                                Column(Modifier.weight(1f).padding(end = 4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = if (isTask) "タスク" else "予定",
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (isTask) colors.primary else colors.secondaryContainer)
                                                .padding(horizontal = 5.dp, vertical = 1.dp),
                                            color = if (isTask) colors.onPrimary else colors.onSecondaryContainer,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        if (item.duplicate) {
                                            Spacer(Modifier.width(4.dp))
                                            Text("登録済み", fontSize = 10.sp, color = colors.onSurfaceVariant)
                                        }
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            entry.title,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    val timeInfo = entry.minuteOfDay?.let { start ->
                                        " " + timeLabel(start) + (entry.endMinute?.let { "〜${timeLabel(it)}" }.orEmpty())
                                    }.orEmpty()
                                    val folderInfo = if (useFileFolders && item.folderPath.isNotBlank()) {
                                        " ・ ${item.folderPath}"
                                    } else ""
                                    Text(
                                        "${entry.scheduledDateLabel()}$timeInfo$folderInfo",
                                        fontSize = 11.sp,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            HorizontalDivider(color = colors.outlineVariant, thickness = 0.5.dp)
                        }
                    }
                }
                error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("キャンセル") }
        },
        confirmButton = {
            Button(
                enabled = !busy && selected.isNotEmpty(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val chosenIds = pkg.items
                                .filterIndexed { idx, _ -> idx in selected }
                                .map { it.entry.id }
                            var summary = HiyoriImportSummary(0, 0, 0, 0, 0)
                            reminders.update(chosenIds) {
                                summary = importer.importSelected(
                                    pkg = pkg,
                                    selectedIndices = selected,
                                    overrideFolderId = if (useFileFolders) null else overrideFolder.orEmpty(),
                                    duplicateMode = duplicateMode,
                                )
                            }
                            reminders.reschedule()
                            onImported(summary)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (fe: FolderFailure) {
                            error = fe.message
                        } catch (e: Exception) {
                            error = e.message ?: "インポートできませんでした。"
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text("インポート") }
        },
    )
}
