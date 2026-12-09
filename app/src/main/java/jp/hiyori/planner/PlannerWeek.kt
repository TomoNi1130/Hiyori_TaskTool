package jp.hiyori.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

internal fun weekStart(day: LocalDate): LocalDate = day.minusDays((day.dayOfWeek.value % 7).toLong())

private val hourHeight = 52.dp
private val gutter = 37.dp
private val weekAllDayHeight = 72.dp

@Composable
internal fun WeekCalendar(
    selected: LocalDate,
    today: LocalDate,
    calendarEntries: CalendarEntries,
    holidays: Map<Long, String>,
    folders: FolderTree,
    drag: CalendarDragState,
    addDrag: CalendarAddDrag,
    onDay: (LocalDate) -> Unit,
    onEntry: (PlannerEntry) -> Unit,
    onDrop: (PlannerEntry, CalendarDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val first = weekStart(selected)
    val days = remember(first) { (0L..6L).map(first::plusDays) }
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val hourPixels = with(density) { hourHeight.toPx() }
    val minutePixels = hourPixels / 60f
    val scroll = rememberScrollState(initial = (hourPixels * 8).toInt())
    var viewport by remember { mutableStateOf(Rect.Zero) }
    val todayEpoch = today.toEpochDay()

    LaunchedEffect(drag.entry, scroll, hourPixels) {
        if (drag.entry == null) return@LaunchedEffect
        while (drag.entry != null) {
            withFrameNanos { }
            val point = drag.position
            if (!viewport.contains(point)) continue
            val zone = hourPixels / 2
            when {
                point.y - viewport.top < zone -> scroll.scrollBy(-hourPixels / 8)
                viewport.bottom - point.y < zone -> scroll.scrollBy(hourPixels / 8)
            }
        }
    }

    val headerEntries = remember(calendarEntries, days) {
        val firstEpoch = days.first().toEpochDay()
        val lastEpoch = days.last().toEpochDay()
        val relevant = buildSet {
            addAll(calendarEntries.spanningRange(firstEpoch, lastEpoch))
            days.forEach { d ->
                calendarEntries.singleDayOn(d.toEpochDay())
                    .filter { it.minuteOfDay == null }
                    .let(::addAll)
            }
        }.toList()
        CalendarEntries(relevant)
    }

    val entrySlot = 20.dp
    val overflowSlot = 14.dp
    val allDayLayout = remember(days, headerEntries) {
        layoutWeekEntries(
            week = days,
            calendarEntries = headerEntries,
            availableHeights = List(7) { weekAllDayHeight - 4.dp },
            entrySlot = entrySlot,
            overflowSlot = overflowSlot,
            maxVisibleLanes = 3,
        )
    }

    Column(
        modifier.fillMaxSize().background(colors.surface)
            .onGloballyPositioned { addDrag.setViewport(it.boundsInRoot()) },
    ) {
        Row(Modifier.fillMaxWidth().background(colors.background)) {
            Spacer(Modifier.width(gutter))
            days.forEach { date ->
                val holiday = holidays[date.toEpochDay()]
                val closed = holiday != null || date.dayOfWeek == DayOfWeek.SUNDAY
                val isAddTarget = addDrag.targetDay == date.toEpochDay()
                Column(
                    Modifier.weight(1f).heightIn(min = 62.dp)
                        .background(if (date == selected || isAddTarget) colors.primaryContainer else colors.background)
                        .calendarAddTarget(addDrag, date.toEpochDay(), wholeColumn = true)
                        .calendarAddOutline(isAddTarget, colors.primary, 8.dp)
                        .clickable { onDay(date) }
                        .semantics {
                            contentDescription = fullDayLabel(date) + (holiday?.let { "、$it" } ?: "")
                            if (isAddTarget) stateDescription = "追加先"
                        }.padding(horizontal = 2.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.JAPAN),
                        color = if (closed) holidayInk else colors.onSurface,
                        fontSize = 12.sp,
                    )
                    Text(
                        date.dayOfMonth.toString(),
                        color = if (closed) holidayInk else if (date == today) colors.primary else colors.onSurface,
                        fontWeight = FontWeight.Bold,
                    )
                    holiday?.let { HolidayLabel(it, Modifier.fillMaxWidth()) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(weekAllDayHeight).background(colors.background)) {
            Text(
                "終日\n締切",
                Modifier.width(gutter).padding(top = 6.dp),
                fontSize = 10.sp,
                lineHeight = 12.sp,
                textAlign = TextAlign.Center,
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                val colWidth = maxWidth / 7
                val chipHeight = entrySlot - 2.dp
                Row(Modifier.fillMaxSize()) {
                    days.forEachIndexed { col, date ->
                        val day = date.toEpochDay()
                        val overflow = allDayLayout.overflowCounts[col]
                        Column(
                            Modifier.weight(1f).fillMaxHeight()
                                .calendarDropTarget(drag, CalendarDestination(day, changesTime = true))
                                .background(
                                    if (drag.destination?.day == day && drag.destination?.changesTime == true &&
                                        drag.destination?.minute == null
                                    ) colors.primaryContainer else colors.background,
                                ).padding(2.dp),
                        ) {
                            Spacer(Modifier.weight(1f))
                            if (overflow > 0) {
                                Text(
                                    "+${overflow}件",
                                    Modifier.clickable { onDay(date) },
                                    color = colors.primary,
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                )
                            }
                        }
                    }
                }
                allDayLayout.spanningBars.forEach { bar ->
                    val spanCols = bar.endCol - bar.startCol + 1
                    val leftInset = if (bar.continuesBefore && bar.startCol == 0) 0.dp else 2.dp
                    val rightInset = if (bar.continuesAfter && bar.endCol == 6) 0.dp else 2.dp
                    val xOffset = colWidth * bar.startCol + leftInset
                    val barWidth = (colWidth * spanCols - leftInset - rightInset).coerceAtLeast(8.dp)
                    val yOffset = 2.dp + entrySlot * bar.lane
                    val entry = bar.entry
                    CalendarEntryChip(
                        entry = entry,
                        todayEpoch = todayEpoch,
                        category = folders.color(entry.category),
                        continuesBefore = bar.continuesBefore,
                        continuesAfter = bar.continuesAfter,
                        enabled = true,
                        maxLines = 1,
                        onClick = { onEntry(entry) },
                        modifier = Modifier
                            .offset(x = xOffset, y = yOffset)
                            .width(barWidth)
                            .height(chipHeight)
                            .dragCalendarEntry(
                                entry = entry,
                                drag = drag,
                                sourceDay = days[bar.startCol].toEpochDay(),
                                sourceDayAt = { touchOffset, size ->
                                    val widthPx = size.width.coerceAtLeast(1)
                                    val relCol = ((touchOffset.x / widthPx) * spanCols).toInt().coerceIn(0, spanCols - 1)
                                    days[bar.startCol + relCol].toEpochDay()
                                },
                                onDrop = onDrop,
                            ),
                    )
                }
                allDayLayout.singleCells.forEach { single ->
                    val xOffset = colWidth * single.col + 2.dp
                    val chipWidth = (colWidth - 4.dp).coerceAtLeast(8.dp)
                    val yOffset = 2.dp + entrySlot * single.lane
                    val entry = single.entry
                    CalendarEntryChip(
                        entry = entry,
                        todayEpoch = todayEpoch,
                        category = folders.color(entry.category),
                        continuesBefore = false,
                        continuesAfter = false,
                        enabled = true,
                        maxLines = 1,
                        onClick = { onEntry(entry) },
                        modifier = Modifier
                            .offset(x = xOffset, y = yOffset)
                            .width(chipWidth)
                            .height(chipHeight)
                            .dragCalendarEntry(
                                entry = entry,
                                drag = drag,
                                sourceDay = days[single.col].toEpochDay(),
                                onDrop = onDrop,
                            ),
                    )
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onGloballyPositioned { viewport = it.boundsInRoot() }) {
            Row(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = plannerAddClearance)) {
                Column(Modifier.width(gutter)) {
                    repeat(24) { hour ->
                        Text(
                            timeLabel(hour * 60), Modifier.fillMaxWidth().height(hourHeight).padding(top = 2.dp),
                            color = colors.onSurfaceVariant, fontSize = 10.sp, textAlign = TextAlign.Center,
                        )
                    }
                }
                days.forEach { date ->
                    val day = date.toEpochDay()
                    val timed = calendarEntries.singleDayOn(day).filter { it.minuteOfDay != null }
                    val border = colors.outlineVariant
                    val isAddTarget = addDrag.targetDay == day
                    BoxWithConstraints(
                        Modifier.weight(1f).height(hourHeight * 24).clipToBounds()
                            .background(if (isAddTarget) colors.primaryContainer.copy(alpha = 0.35f) else colors.surface)
                            .calendarDropTarget(drag, CalendarDestination(day, changesTime = true),
                                pixelsPerMinute = minutePixels)
                            .drawBehind {
                                drawLine(border, Offset(size.width, 0f), Offset(size.width, size.height), 1f)
                                repeat(24) { hour ->
                                    drawLine(border, Offset(0f, hour * hourPixels), Offset(size.width, hour * hourPixels), 1f)
                                }
                            },
                    ) {
                        val target = drag.destination
                        if (target?.day == day && target.minute != null) {
                            Spacer(Modifier.offset(y = hourHeight * (target.minute / 60f)).fillMaxWidth()
                                .height(3.dp).background(colors.primary))
                        }
                        val lanes = remember(timed) { assignWeekLanes(timed) }
                        lanes.forEach { placement ->
                            val entry = placement.entry
                            val start = checkNotNull(entry.minuteOfDay)
                            val laneWidth = maxWidth / placement.lanes
                            WeekTimedEntry(
                                entry = entry,
                                todayEpoch = todayEpoch,
                                drag = drag,
                                onDrop = onDrop,
                                onEntry = onEntry,
                                modifier = Modifier
                                    .offset(x = laneWidth * placement.lane, y = hourHeight * (start / 60f))
                                    .width(laneWidth)
                                    .height(hourHeight * ((placement.end - start) / 60f))
                                    .padding(horizontal = 1.dp, vertical = 1.dp),
                                folders = folders,
                                day = day,
                                minutesPixels = minutePixels,
                                lines = 3,
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class WeekPlacement(val entry: PlannerEntry, val end: Int, val lane: Int, val lanes: Int)

private fun assignWeekLanes(entries: List<PlannerEntry>): List<WeekPlacement> {
    val sorted = entries.sortedBy { it.minuteOfDay ?: 0 }
    val output = mutableListOf<WeekPlacement>()
    val group = mutableListOf<WeekPlacement>()
    val laneEnds = mutableListOf<Int>()
    fun finishGroup() {
        group.forEach { output += it.copy(lanes = laneEnds.size) }
        group.clear()
        laneEnds.clear()
    }
    sorted.forEach { entry ->
        val start = checkNotNull(entry.minuteOfDay)
        if (laneEnds.isNotEmpty() && laneEnds.all { it <= start }) finishGroup()
        val end = maxOf(entry.endMinute ?: start + 30, start + 25).coerceAtMost(1440)
        val reusable = laneEnds.indexOfFirst { it <= start }
        val lane = if (reusable >= 0) reusable.also { laneEnds[it] = end } else laneEnds.size.also { laneEnds.add(end) }
        group += WeekPlacement(entry, end, lane, 0)
    }
    finishGroup()
    return output
}

@Composable
private fun WeekTimedEntry(
    entry: PlannerEntry,
    todayEpoch: Long,
    drag: CalendarDragState,
    onDrop: (PlannerEntry, CalendarDestination) -> Unit,
    onEntry: (PlannerEntry) -> Unit,
    modifier: Modifier,
    folders: FolderTree,
    day: Long,
    minutesPixels: Float = 0f,
    lines: Int,
) {
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val category = folders.color(entry.category)
    val isTask = entry.isTaskEntry
    if (isTask) {
        val due = entry.deadline ?: entry.day
        val overdue = !entry.completed && due != null && due < todayEpoch
        val accent = when {
            entry.completed -> colors.outline
            overdue -> overdueInk
            else -> category?.accent ?: colors.primary
        }
        val bg = when {
            entry.completed -> colors.surfaceVariant
            overdue -> overdueInk.copy(alpha = if (dark) 0.26f else 0.14f)
            category != null -> category.taskBackground
            else -> colors.primaryContainer
        }
        Text(
            text = "■ ${entry.title}",
            modifier = modifier
                .clip(calendarEntryShape)
                .background(bg)
                .border(1.5.dp, accent, calendarEntryShape)
                .drawBehind {
                    if (!entry.completed) {
                        drawRect(accent, Offset.Zero, Size(3.5.dp.toPx(), size.height))
                    }
                }
                .dragCalendarEntry(entry, drag, pixelsPerMinute = minutesPixels, sourceDay = day, onDrop = onDrop)
                .clickable(onClickLabel = "詳細を表示") { onEntry(entry) }
                .padding(start = 5.dp, end = 2.dp, top = 1.dp, bottom = 1.dp),
            color = if (entry.completed) colors.onSurfaceVariant else if (overdue) overdueInk else (category?.ink ?: colors.onSurface),
            fontSize = 11.sp,
            lineHeight = 13.sp,
            fontWeight = FontWeight.Bold,
            overflow = TextOverflow.Ellipsis,
            maxLines = lines,
            textDecoration = if (entry.completed) TextDecoration.LineThrough else null,
        )
    } else {
        Text(
            entry.title,
            modifier
                .clip(calendarEntryShape)
                .background(category?.taskBackground ?: if (entry.completed) colors.surfaceVariant else colors.secondaryContainer)
                .dragCalendarEntry(entry, drag, pixelsPerMinute = minutesPixels, sourceDay = day, onDrop = onDrop)
                .clickable(onClickLabel = "詳細を表示") { onEntry(entry) }
                .padding(horizontal = 2.dp, vertical = 1.dp),
            color = if (entry.completed) colors.onSurfaceVariant else (category?.ink ?: colors.onSurface),
            fontSize = 11.sp,
            lineHeight = 13.sp,
            overflow = TextOverflow.Ellipsis,
            maxLines = lines,
            textDecoration = if (entry.completed) TextDecoration.LineThrough else null,
        )
    }
}
