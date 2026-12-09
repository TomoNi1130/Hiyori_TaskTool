package jp.hiyori.planner

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import java.time.LocalDate

internal class CalendarRangeSelection {
    private val days = mutableMapOf<Long, Rect>()
    private val chips = mutableMapOf<Any, Rect>()
    private var gridBounds = Rect.Zero
    private var gridWeeks: List<List<LocalDate?>> = emptyList()
    private var end by mutableStateOf<Long?>(null)
    var start by mutableStateOf<Long?>(null)
        private set
    var position by mutableStateOf(Offset.Unspecified)
        private set

    fun includes(day: Long): Boolean {
        val first = start ?: return false
        val last = end ?: return false
        return day in minOf(first, last)..maxOf(first, last)
    }

    fun begin(point: Offset, day: Long) {
        position = point
        start = day
        end = day
    }

    fun move(point: Offset) {
        position = point
        dayAt(point)?.let { end = it }
    }

    fun finish(onRange: (Long, Long) -> Unit) {
        val anchor = start ?: return
        val last = end ?: anchor
        onRange(minOf(anchor, last), maxOf(anchor, last))
    }

    fun cancel() {
        start = null
        end = null
        position = Offset.Unspecified
    }

    fun firstDayAt(point: Offset): Long? =
        if (chips.values.any { it.contains(point) }) null else dayAt(point)

    fun showPage(fallback: Long) {
        if (start != null) end = dayAt(position) ?: fallback
    }

    fun setMonthGrid(bounds: Rect, weeks: List<List<LocalDate?>>) {
        gridBounds = bounds
        gridWeeks = weeks
        if (start != null) dayAt(position)?.let { end = it }
    }

    fun clearMonthGrid() {
        gridBounds = Rect.Zero
        gridWeeks = emptyList()
    }

    fun registerDay(day: Long, bounds: Rect) {
        days[day] = bounds
        if (start != null && bounds.contains(position)) end = day
    }

    fun unregisterDay(day: Long) {
        days.remove(day)
    }

    fun registerChip(key: Any, bounds: Rect) {
        chips[key] = bounds
    }

    fun unregisterChip(key: Any) {
        chips.remove(key)
    }

    private fun dayAt(point: Offset): Long? =
        monthGridDayAt(gridBounds, gridWeeks, point)
            ?: days.entries.firstOrNull { it.value.contains(point) }?.key
}

@Composable
internal fun Modifier.calendarRangeDay(selection: CalendarRangeSelection, day: Long, enabled: Boolean): Modifier {
    if (!enabled) return this
    DisposableEffect(selection, day) {
        onDispose { selection.unregisterDay(day) }
    }
    return onGloballyPositioned { selection.registerDay(day, it.boundsInRoot()) }
}

@Composable
internal fun Modifier.calendarRangeChip(selection: CalendarRangeSelection, enabled: Boolean): Modifier {
    if (!enabled) return this
    val key = remember { Any() }
    DisposableEffect(selection) {
        onDispose { selection.unregisterChip(key) }
    }
    return onGloballyPositioned { selection.registerChip(key, it.boundsInRoot()) }
}

@Composable
internal fun Modifier.selectCalendarRange(
    selection: CalendarRangeSelection,
    onRange: (Long, Long) -> Unit,
): Modifier {
    var layout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val callback by rememberUpdatedState(onRange)
    return onGloballyPositioned { layout = it }.pointerInput(selection) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val coordinates = layout?.takeIf { it.isAttached } ?: return@awaitEachGesture
            val point = coordinates.localToRoot(down.position)
            val day = selection.firstDayAt(point) ?: return@awaitEachGesture
            val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            selection.begin(coordinates.localToRoot(hold.position), day)
            try {
                val released = drag(hold.id) { change ->
                    selection.move(coordinates.localToRoot(change.position))
                    change.consume()
                }
                if (released) {
                    currentEvent.changes.forEach { it.consume() }
                    selection.finish(callback)
                }
            } finally {
                selection.cancel()
            }
        }
    }
}
