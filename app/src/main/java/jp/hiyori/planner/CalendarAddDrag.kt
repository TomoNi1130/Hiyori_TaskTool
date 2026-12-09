package jp.hiyori.planner

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.roundToInt

private const val addDragGain = 2.5f

internal fun calendarAddPosition(origin: Offset, movement: Offset, viewport: Rect): Offset {
    val projected = origin + movement * addDragGain
    return Offset(
        projected.x.coerceIn(viewport.left, (viewport.right - 1f).coerceAtLeast(viewport.left)),
        projected.y.coerceIn(viewport.top, (viewport.bottom - 1f).coerceAtLeast(viewport.top)),
    )
}

internal class CalendarAddDrag {
    private data class Region(val day: Long, val bounds: Rect, val wholeColumn: Boolean)
    private val regions = mutableMapOf<Any, Region>()
    private var monthGridBounds = Rect.Zero
    private var monthGridWeeks: List<List<LocalDate?>> = emptyList()
    private var viewport = Rect.Zero

    var position by mutableStateOf<Offset?>(null)
        private set
    val active by derivedStateOf { position != null }
    var targetDay by mutableStateOf<Long?>(null)
        private set

    fun setViewport(bounds: Rect) {
        viewport = bounds
        updateTarget()
    }

    fun setMonthGrid(bounds: Rect, weeks: List<List<LocalDate?>>) {
        monthGridBounds = bounds
        monthGridWeeks = weeks
        updateTarget()
    }

    fun clearMonthGrid() {
        monthGridBounds = Rect.Zero
        monthGridWeeks = emptyList()
        updateTarget()
    }

    fun register(key: Any, day: Long, bounds: Rect, wholeColumn: Boolean) {
        regions[key] = Region(day, bounds, wholeColumn)
        updateTarget()
    }

    fun unregister(key: Any) {
        regions.remove(key)
        updateTarget()
    }

    fun move(origin: Offset, movement: Offset) {
        if (viewport.isEmpty) return
        position = calendarAddPosition(origin, movement, viewport)
        updateTarget()
    }

    fun cancel() {
        position = null
        targetDay = null
    }

    private fun updateTarget() {
        val point = position ?: return
        if (!viewport.contains(point)) {
            targetDay = null
            return
        }
        targetDay = monthGridDayAt(monthGridBounds, monthGridWeeks, point)
            ?: regions.values.firstOrNull { region ->
                if (region.wholeColumn) point.x >= region.bounds.left && point.x < region.bounds.right
                else region.bounds.contains(point)
            }?.day
    }
}

@Composable
internal fun Modifier.calendarAddTarget(
    state: CalendarAddDrag,
    day: Long,
    enabled: Boolean = true,
    wholeColumn: Boolean = false,
): Modifier {
    if (!enabled) return this
    val key = remember { Any() }
    DisposableEffect(state, key, day, wholeColumn) {
        onDispose { state.unregister(key) }
    }
    return onGloballyPositioned {
        state.register(key, day, it.boundsInRoot(), wholeColumn)
    }
}

@Composable
internal fun Modifier.dragCalendarAdd(
    state: CalendarAddDrag,
    enabled: Boolean,
    canStart: () -> Boolean = { true },
    onPick: (Long) -> Unit,
): Modifier {
    if (!enabled) return this
    val pick by rememberUpdatedState(onPick)
    val allowed by rememberUpdatedState(canStart)
    var origin by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { origin = it.boundsInRoot().center }
        .graphicsLayer { alpha = if (state.active) 0f else 1f }
        .pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (!allowed()) return@awaitEachGesture
                val buttonCenter = origin
                val start = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    ?: return@awaitEachGesture
                state.move(buttonCenter, start.position - down.position)
                try {
                    val released = drag(start.id) { change ->
                        state.move(buttonCenter, change.position - down.position)
                        change.consume()
                    }
                    if (released) {
                        currentEvent.changes.forEach { it.consume() }
                        state.targetDay?.let(pick)
                    }
                } finally {
                    state.cancel()
                }
            }
        }
}

internal fun Modifier.calendarAddOutline(active: Boolean, color: Color, radius: Dp): Modifier =
    if (!active) this else drawWithContent {
        drawContent()
        listOf(6.dp to 0.28f, 3.dp to 0.50f, 1.5.dp to 1f).forEach { (line, opacity) ->
            val stroke = line.toPx()
            val inset = stroke / 2
            if (size.width > stroke && size.height > stroke) {
                drawRoundRect(
                    color.copy(alpha = opacity),
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(radius.toPx()),
                    style = Stroke(stroke),
                )
            }
        }
    }

@Composable
internal fun CalendarAddCursor(state: CalendarAddDrag, modifier: Modifier = Modifier) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val colors = MaterialTheme.colorScheme
    val diameter = 22.dp
    Box(modifier.onGloballyPositioned { origin = it.localToRoot(Offset.Zero) }) {
        if (!state.active) return@Box
        Surface(
            modifier = Modifier.offset {
                val point = (state.position ?: origin) - origin
                val radius = diameter.toPx() / 2
                IntOffset((point.x - radius).roundToInt(), (point.y - radius).roundToInt())
            }.size(diameter).testTag("calendar-add-cursor"),
            shape = CircleShape,
            color = colors.primary,
            contentColor = colors.onPrimary,
            shadowElevation = 6.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(15.dp))
            }
        }
    }
}
