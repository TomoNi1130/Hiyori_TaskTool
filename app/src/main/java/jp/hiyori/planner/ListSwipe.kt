package jp.hiyori.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeableTaskRow(
    entry: PlannerEntry,
    onComplete: () -> Unit,
    onReschedule: () -> Unit,
    content: @Composable () -> Unit,
) {
    val complete by rememberUpdatedState(onComplete)
    val reschedule by rememberUpdatedState(onReschedule)
    val completionLabel = if (entry.completed) "未完了に戻す" else "完了にする"
    val rescheduleLabel = if (entry.isTaskEntry) "締切を変更" else "予定日を変更"
    val state = rememberSwipeToDismissBoxState(
        positionalThreshold = { it * 0.35f },
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> complete()
                SwipeToDismissBoxValue.EndToStart -> reschedule()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            value == SwipeToDismissBoxValue.Settled
        },
    )
    val colors = MaterialTheme.colorScheme
    SwipeToDismissBox(
        state = state,
        modifier = Modifier.testTag("swipe-task-${entry.id}").semantics {
            customActions = listOf(
                CustomAccessibilityAction(completionLabel) {
                    complete()
                    true
                },
                CustomAccessibilityAction(rescheduleLabel) {
                    reschedule()
                    true
                },
            )
        },
        backgroundContent = {
            val isCompletion = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Box(
                Modifier.fillMaxSize().clearAndSetSemantics {}.background(if (isCompletion) colors.primaryContainer else colors.secondaryContainer)
                    .padding(horizontal = 16.dp),
                contentAlignment = if (isCompletion) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Text(
                    if (isCompletion) completionLabel else rescheduleLabel,
                    color = if (isCompletion) colors.onPrimaryContainer else colors.onSecondaryContainer,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
    ) { content() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListDateSheet(entry: PlannerEntry, today: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val label = if (entry.isTaskEntry) "締切を変更" else "予定日を変更"
    val baseDate = entry.primaryDay?.let(LocalDate::ofEpochDay) ?: today
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.titleLarge)
            Text(entry.title, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { onPick(today) }) { Text("今日にする") }
            TextButton(onClick = { onPick(today.plusDays(1)) }) { Text("明日にする") }
            TextButton(onClick = {
                context.showPlannerDatePicker(baseDate, onDate = onPick)
            }) { Text("ほかの日を選ぶ") }
        }
    }
}
