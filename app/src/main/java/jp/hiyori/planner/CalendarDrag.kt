package jp.hiyori.planner

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.roundToInt

internal data class CalendarDestination(
    val day: Long,
    val minute: Int? = null,
    val changesTime: Boolean = false,
    val sourceDay: Long? = null,
)

internal data class EntrySchedule(
    val day: Long?,
    val minute: Int?,
    val end: Int?,
    val endDay: Long?,
    val remind: Boolean,
    val sent: Boolean,
    val deadline: Long? = null,
    val isTask: Boolean = false,
) {
    fun movedTo(target: CalendarDestination): EntrySchedule? {
        if (isTask || (day == null && deadline != null)) {
            val currentDue = deadline ?: day
            if (!target.changesTime) {
                return if (currentDue == target.day) this else copy(day = null, deadline = target.day, sent = false)
            }
            val start = target.minute
            if (currentDue == target.day && start == minute) return this
            return copy(day = null, deadline = target.day, minute = start, end = null, endDay = null, remind = remind && start != null, sent = false)
        }
        if (day != null && endDay != null) {
            val shift = target.day - (target.sourceDay ?: day)
            if (shift == 0L) return this
            val newDay = day + shift
            val newEndDay = endDay + shift
            if (newDay < LocalDate.MIN.toEpochDay() || newEndDay > LocalDate.MAX.toEpochDay()) return null
            return copy(day = newDay, endDay = newEndDay, sent = false)
        }
        if (!target.changesTime) {
            return if (day == target.day) this else copy(day = target.day, sent = false)
        }
        val start = target.minute
        if (day == target.day && start == minute) return this
        val newEnd = if (start != null && minute != null && end != null) start + (end - minute) else null
        if (newEnd != null && newEnd > 1439) return null
        return EntrySchedule(target.day, start, newEnd, null, remind && start != null, false, deadline, isTask)
    }
}

internal fun PlannerEntry.schedule() =
    EntrySchedule(day, minuteOfDay, endMinute, endDay, remind, reminderSent, deadline, isTask)

internal suspend fun PlannerDao.replaceSchedule(id: String, expected: EntrySchedule, new: EntrySchedule): Boolean =
    moveSchedule(
        id, new.day, new.minute, new.end, new.endDay, new.deadline, new.remind, new.sent,
        expected.day, expected.minute, expected.end, expected.endDay, expected.deadline, expected.remind, expected.sent,
    ) == 1

internal data class DropRegion(
    val bounds: Rect,
    val destination: CalendarDestination,
    val timeTop: Float = 0f,
    val pixelsPerMinute: Float = 0f,
) {
    fun at(position: Offset, minuteOffset: Float): CalendarDestination {
        if (pixelsPerMinute <= 0f) return destination
        val minute = (((position.y - timeTop) / pixelsPerMinute - minuteOffset) / 15f)
            .roundToInt().coerceIn(0, 95) * 15
        return destination.copy(minute = minute)
    }
}

internal fun monthGridDayAt(bounds: Rect, weeks: List<List<LocalDate?>>, point: Offset): Long? {
    if (weeks.isEmpty() || bounds.width <= 0f || bounds.height <= 0f || !bounds.contains(point)) return null
    val col = (((point.x - bounds.left) / bounds.width) * 7f).toInt().coerceIn(0, 6)
    val row = (((point.y - bounds.top) / bounds.height) * weeks.size).toInt().coerceIn(0, weeks.lastIndex)
    return weeks[row][col]?.toEpochDay()
}

internal class CalendarDragState {
    private val regions = mutableMapOf<Any, DropRegion>()
    private var monthGridBounds = Rect.Zero
    private var monthGridWeeks: List<List<LocalDate?>> = emptyList()
    var entry by mutableStateOf<PlannerEntry?>(null)
        private set
    var position by mutableStateOf(Offset.Zero)
        private set
    var destination by mutableStateOf<CalendarDestination?>(null)
        private set
    private var minuteOffset = 0f
    private var moved = false

    fun setMonthGrid(bounds: Rect, weeks: List<List<LocalDate?>>) {
        monthGridBounds = bounds
        monthGridWeeks = weeks
        if (entry != null && moved) destination = hit()
    }

    fun clearMonthGrid() {
        monthGridBounds = Rect.Zero
        monthGridWeeks = emptyList()
    }

    fun register(key: Any, region: DropRegion) {
        regions[key] = region
        if (entry != null && moved) destination = hit()
    }

    fun unregister(key: Any) {
        regions.remove(key)
    }

    fun start(entry: PlannerEntry, point: Offset, offset: Float) {
        this.entry = entry
        position = point
        minuteOffset = offset
        moved = false
    }

    fun move(point: Offset) {
        position = point
        moved = true
        destination = hit()
    }

    fun finish(onDrop: (PlannerEntry, CalendarDestination) -> Unit) {
        val source = entry
        val target = if (moved) hit() else null
        cancel()
        if (source != null && target != null) onDrop(source, target)
    }

    fun cancel() {
        entry = null
        destination = null
        moved = false
    }

    private fun hit(): CalendarDestination? =
        monthGridDayAt(monthGridBounds, monthGridWeeks, position)?.let(::CalendarDestination)
            ?: regions.values.firstOrNull { it.bounds.contains(position) }?.at(position, minuteOffset)
}

@Composable
internal fun Modifier.calendarDropTarget(
    drag: CalendarDragState,
    destination: CalendarDestination,
    enabled: Boolean = true,
    pixelsPerMinute: Float = 0f,
): Modifier {
    if (!enabled) return this
    val key = remember { Any() }
    DisposableEffect(drag, key, destination) {
        onDispose { drag.unregister(key) }
    }
    return onGloballyPositioned { coordinates ->
        drag.register(
            key, DropRegion(coordinates.boundsInRoot(), destination, coordinates.localToRoot(Offset.Zero).y, pixelsPerMinute),
        )
    }
}

@Composable
internal fun Modifier.dragCalendarEntry(
    entry: PlannerEntry,
    drag: CalendarDragState,
    enabled: Boolean = true,
    pixelsPerMinute: Float = 0f,
    sourceDay: Long? = entry.primaryDay,
    sourceDayAt: ((Offset, IntSize) -> Long?)? = null,
    onDrop: (PlannerEntry, CalendarDestination) -> Unit,
): Modifier {
    if (!enabled) return this
    val currentEntry by rememberUpdatedState(entry)
    val currentSourceDayAt by rememberUpdatedState(sourceDayAt)
    val drop by rememberUpdatedState(onDrop)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var activeSourceDay by remember { mutableStateOf(sourceDay) }
    return onGloballyPositioned { coordinates = it }.pointerInput(entry.id, drag, pixelsPerMinute, sourceDay) {
        detectDragGesturesAfterLongPress(
            onDragStart = { point ->
                val coord = coordinates?.takeIf { it.isAttached }
                val origin = coord?.localToRoot(point)
                if (origin != null) {
                    activeSourceDay = currentSourceDayAt?.invoke(point, coord.size) ?: sourceDay
                    drag.start(currentEntry, origin, if (pixelsPerMinute > 0) point.y / pixelsPerMinute else 0f)
                }
            },
            onDragEnd = { drag.finish { source, target -> drop(source, target.copy(sourceDay = activeSourceDay)) } },
            onDragCancel = drag::cancel,
        ) { change, _ ->
            val point = coordinates?.takeIf { it.isAttached }?.localToRoot(change.position)
            if (point != null && drag.entry != null) {
                change.consume()
                drag.move(point)
            }
        }
    }
}

@Composable
internal fun CalendarDragPreview(drag: CalendarDragState, modifier: Modifier = Modifier) {
    val entry = drag.entry ?: return
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.onGloballyPositioned { origin = it.localToRoot(Offset.Zero) }) {
        val maxX = (maxWidth - 148.dp).coerceAtLeast(0.dp)
        val maxY = (maxHeight - 44.dp).coerceAtLeast(0.dp)
        Surface(
            modifier = Modifier.offset {
                IntOffset(
                    (drag.position.x - origin.x + 8.dp.toPx()).roundToInt().coerceIn(0, maxX.roundToPx()),
                    (drag.position.y - origin.y - 40.dp.toPx()).roundToInt().coerceIn(0, maxY.roundToPx()),
                )
            }.widthIn(max = 148.dp),
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = RoundedCornerShape(10.dp),
            shadowElevation = 6.dp,
        ) {
            Text(entry.title, Modifier.padding(horizontal = 8.dp, vertical = 5.dp), maxLines = 2,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
        }
    }
}
