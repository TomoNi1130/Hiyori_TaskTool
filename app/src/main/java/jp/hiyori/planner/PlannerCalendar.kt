package jp.hiyori.planner

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

internal fun Context.showPlannerDatePicker(
    date: LocalDate, earliest: LocalDate? = null, onDate: (LocalDate) -> Unit,
) {
    DatePickerDialog(
        this, { _, year, month, day -> onDate(LocalDate.of(year, month + 1, day)) },
        date.year, date.monthValue - 1, date.dayOfMonth,
    ).apply {
        if (earliest != null) datePicker.minDate = earliest.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.show()
}

private const val visibleEntriesPerDay = 3
private val dayShape = RoundedCornerShape(8.dp)
private val taskDotShape = RoundedCornerShape(2.dp)
internal val calendarEntryShape = RoundedCornerShape(4.dp)
private val dayGap = 2.dp
private val dayPadding = 2.dp
private val dayEntryPadding = 1.dp
private val dayLineHeight = 14.sp
private val cornerAddClearance = 56.dp
internal const val monthPageCount = 9_999 * 12

internal fun monthPage(month: YearMonth): Int =
    ((month.year.toLong() - 1) * 12 + month.monthValue - 1).coerceIn(0, monthPageCount.toLong() - 1).toInt()

internal fun monthAt(page: Int): YearMonth = YearMonth.of(page / 12 + 1, page % 12 + 1)

internal data class SpanningBarPlacement(
    val entry: PlannerEntry,
    val startCol: Int,
    val endCol: Int,
    val lane: Int,
    val continuesBefore: Boolean,
    val continuesAfter: Boolean,
)

internal data class SingleCellPlacement(
    val entry: PlannerEntry,
    val col: Int,
    val lane: Int,
)

internal data class WeekCalendarLayout(
    val spanningBars: List<SpanningBarPlacement>,
    val singleCells: List<SingleCellPlacement>,
    val overflowCounts: List<Int>,
)

internal fun layoutWeekEntries(
    week: List<LocalDate?>,
    calendarEntries: CalendarEntries,
    availableHeights: List<Dp>,
    entrySlot: Dp,
    overflowSlot: Dp,
    maxVisibleLanes: Int = visibleEntriesPerDay,
): WeekCalendarLayout {
    val activeCols = week.mapIndexedNotNull { index, date -> date?.let { index to it.toEpochDay() } }
    if (activeCols.isEmpty()) {
        return WeekCalendarLayout(emptyList(), emptyList(), List(week.size) { 0 })
    }
    val firstEpoch = activeCols.first().second
    val lastEpoch = activeCols.last().second
    val occupied = Array(week.size) { mutableSetOf<Int>() }
    val rawSpans = mutableListOf<SpanningBarPlacement>()

    val multiDay = calendarEntries.spanningRange(firstEpoch, lastEpoch).sortedWith(
        compareBy<PlannerEntry>(
            { checkNotNull(it.day) },
            { -(checkNotNull(it.lastScheduledDay) - checkNotNull(it.day)) },
            { it.minuteOfDay ?: Int.MAX_VALUE },
            { it.id },
        ),
    )

    multiDay.forEach { entry ->
        val entryStart = checkNotNull(entry.day)
        val entryEnd = checkNotNull(entry.lastScheduledDay)
        val coveredCols = activeCols.filter { (_, epoch) -> epoch in entryStart..entryEnd }.map { it.first }
        if (coveredCols.isEmpty()) return@forEach
        val startCol = coveredCols.first()
        val endCol = coveredCols.last()
        var lane = 0
        while ((startCol..endCol).any { col -> lane in occupied[col] }) {
            lane++
        }
        for (col in startCol..endCol) {
            occupied[col].add(lane)
        }
        rawSpans += SpanningBarPlacement(
            entry = entry,
            startCol = startCol,
            endCol = endCol,
            lane = lane,
            continuesBefore = entryStart < checkNotNull(week[startCol]).toEpochDay(),
            continuesAfter = entryEnd > checkNotNull(week[endCol]).toEpochDay(),
        )
    }

    val rawSingles = mutableListOf<SingleCellPlacement>()
    activeCols.forEach { (col, epoch) ->
        val daily = calendarEntries.singleDayOn(epoch).sortedWith(
            compareBy<PlannerEntry>(
                { it.completed },
                { !it.isTaskEntry },
                { it.minuteOfDay == null },
                { it.minuteOfDay ?: Int.MAX_VALUE },
            ),
        )
        daily.forEach { entry ->
            var lane = 0
            while (lane in occupied[col]) {
                lane++
            }
            occupied[col].add(lane)
            rawSingles += SingleCellPlacement(entry = entry, col = col, lane = lane)
        }
    }

    val visibleLaneLimits = List(week.size) { col ->
        if (week[col] == null) 0 else {
            val lanesInCol = occupied[col]
            if (lanesInCol.isEmpty()) maxVisibleLanes else {
                val maxLane = lanesInCol.max()
                val avail = availableHeights[col]
                if (maxLane + 1 <= maxVisibleLanes && entrySlot * (maxLane + 1) <= avail) {
                    maxLane + 1
                } else if (avail < overflowSlot) {
                    0
                } else {
                    minOf(maxVisibleLanes, ((avail - overflowSlot) / entrySlot).toInt().coerceAtLeast(0))
                }
            }
        }
    }

    val overflowCounts = List(week.size) { col ->
        if (week[col] == null) 0 else occupied[col].count { lane -> lane >= visibleLaneLimits[col] }
    }

    val visibleSpans = buildList {
        rawSpans.forEach { span ->
            var segStart = -1
            for (col in span.startCol..span.endCol) {
                val visible = span.lane < visibleLaneLimits[col]
                if (visible && segStart < 0) {
                    segStart = col
                } else if (!visible && segStart >= 0) {
                    add(
                        span.copy(
                            startCol = segStart,
                            endCol = col - 1,
                            continuesBefore = span.continuesBefore || segStart > span.startCol,
                            continuesAfter = true,
                        ),
                    )
                    segStart = -1
                }
            }
            if (segStart >= 0) {
                add(
                    span.copy(
                        startCol = segStart,
                        endCol = span.endCol,
                        continuesBefore = span.continuesBefore || segStart > span.startCol,
                    ),
                )
            }
        }
    }

    val visibleSingles = rawSingles.filter { it.lane < visibleLaneLimits[it.col] }
    return WeekCalendarLayout(visibleSpans, visibleSingles, overflowCounts)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MonthCalendar(
    pager: PagerState,
    today: LocalDate,
    selected: LocalDate,
    calendarEntries: CalendarEntries,
    folders: FolderTree,
    holidays: Map<Long, String>,
    drag: CalendarDragState,
    addDrag: CalendarAddDrag,
    onDrop: (PlannerEntry, CalendarDestination) -> Unit,
    onDay: (LocalDate) -> Unit,
    onEntry: (PlannerEntry) -> Unit,
    onAdd: (LocalDate) -> Unit,
    onRange: (first: Long, last: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val range = remember { CalendarRangeSelection() }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    val density = LocalDensity.current
    val edge = with(density) { 20.dp.toPx() }
    val point = range.position
    val direction = when {
        range.start == null || point.y < viewport.top || point.y > viewport.bottom -> 0
        point.x <= viewport.left + edge -> -1
        point.x >= viewport.right - edge -> 1
        else -> 0
    }
    LaunchedEffect(range.start, direction) {
        if (direction == 0) return@LaunchedEffect
        while (range.start != null) {
            delay(600)
            val target = pager.currentPage + direction
            if (target !in 0 until pager.pageCount) break
            pager.animateScrollToPage(target, animationSpec = tween(220))
            val month = monthAt(target)
            val fallback = if (direction > 0) month.atDay(1) else month.atEndOfMonth()
            range.showPage(fallback.toEpochDay())
        }
    }
    Column(modifier.fillMaxSize().background(colors.surface)) {
        Row(Modifier.fillMaxWidth().background(colors.background)) {
            dayOfWeekOrder.forEach { weekday ->
                Text(
                    weekday.getDisplayName(TextStyle.NARROW, Locale.JAPAN),
                    Modifier.weight(1f).padding(vertical = 3.dp),
                    color = weekdayColor(weekday),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth()
                .onGloballyPositioned {
                    viewport = it.boundsInRoot()
                    addDrag.setViewport(viewport)
                }
                .selectCalendarRange(range, onRange)
                .semantics { contentDescription = "月間カレンダー" },
        ) {
            val calendarHeight = maxHeight
            val colWidth = maxWidth / 7
            val lineHeight = with(density) { dayLineHeight.toDp() }
            val dateHeight = maxOf(24.dp, with(density) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() } + 2.dp)
            val labelSlot = lineHeight + dayGap
            val entrySlot = lineHeight + dayGap + dayEntryPadding * 2 + 2.dp
            val todayEpoch = today.toEpochDay()
            val canInteract: () -> Boolean = { !pager.isScrollInProgress }
            var preloadAdjacent by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                delay(300)
                preloadAdjacent = true
            }

            HorizontalPager(
                state = pager,
                key = { it },
                modifier = Modifier.fillMaxSize().clipToBounds(),
                beyondViewportPageCount = if (preloadAdjacent) 1 else 0,
                userScrollEnabled = drag.entry == null && range.start == null && !addDrag.active,
            ) { page ->
                val month = remember(page) { monthAt(page) }
                val isSettled by remember(pager, page) { derivedStateOf { page == pager.settledPage } }
                val selectedInMonth = if (selected.year == month.year && selected.monthValue == month.monthValue) {
                    selected
                } else {
                    null
                }
                MonthPage(
                    month = month,
                    today = today,
                    todayEpoch = todayEpoch,
                    selected = selectedInMonth,
                    interactive = isSettled,
                    canInteract = canInteract,
                    calendarHeight = calendarHeight,
                    colWidth = colWidth,
                    dateHeight = dateHeight,
                    labelSlot = labelSlot,
                    entrySlot = entrySlot,
                    calendarEntries = calendarEntries,
                    folders = folders,
                    holidays = holidays,
                    range = range,
                    drag = drag,
                    addDrag = addDrag,
                    onDrop = onDrop,
                    onDay = onDay,
                    onEntry = onEntry,
                    onAdd = onAdd,
                )
            }
        }
    }
}

@Composable
private fun MonthPage(
    month: YearMonth,
    today: LocalDate,
    todayEpoch: Long,
    selected: LocalDate?,
    interactive: Boolean,
    canInteract: () -> Boolean,
    calendarHeight: Dp,
    colWidth: Dp,
    dateHeight: Dp,
    labelSlot: Dp,
    entrySlot: Dp,
    calendarEntries: CalendarEntries,
    folders: FolderTree,
    holidays: Map<Long, String>,
    range: CalendarRangeSelection,
    drag: CalendarDragState,
    addDrag: CalendarAddDrag,
    onDrop: (PlannerEntry, CalendarDestination) -> Unit,
    onDay: (LocalDate) -> Unit,
    onEntry: (PlannerEntry) -> Unit,
    onAdd: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val weeks = remember(month) { monthWeeks(month) }
    if (interactive) {
        DisposableEffect(weeks, drag, range, addDrag) {
            onDispose {
                drag.clearMonthGrid()
                range.clearMonthGrid()
                addDrag.clearMonthGrid()
            }
        }
    }
    val gridModifier = if (interactive) {
        Modifier.onGloballyPositioned { coordinates ->
            val bounds = coordinates.boundsInRoot()
            drag.setMonthGrid(bounds, weeks)
            range.setMonthGrid(bounds, weeks)
            addDrag.setMonthGrid(bounds, weeks)
        }
    } else {
        Modifier.clearAndSetSemantics {}
    }
    val rowHeight = calendarHeight / weeks.size
    val chipHeight = entrySlot - dayGap
    Column(Modifier.fillMaxSize().then(gridModifier)) {
        weeks.forEachIndexed { weekIndex, week ->
            val weekHasHoliday = remember(week, holidays) {
                week.any { it != null && holidays[it.toEpochDay()] != null }
            }
            val baseDetailHeight = rowHeight - dateHeight - dayPadding * 2 - 3.dp
            val reserveHolidayRow = weekHasHoliday && baseDetailHeight >= labelSlot
            val entriesTopOffset = 1.dp + dayPadding + dateHeight + dayGap +
                if (reserveHolidayRow) labelSlot else 0.dp
            val isLastWeek = weekIndex == weeks.lastIndex
            val availableHeights = remember(week.size, isLastWeek, rowHeight, baseDetailHeight, reserveHolidayRow, labelSlot) {
                List(week.size) { column ->
                    val clearance = if (isLastWeek && column == week.lastIndex) {
                        cornerAddClearance.coerceAtMost((rowHeight - 39.dp).coerceAtLeast(0.dp))
                    } else 0.dp
                    (baseDetailHeight - clearance - if (reserveHolidayRow) labelSlot else 0.dp).coerceAtLeast(0.dp)
                }
            }
            val weekLayout = remember(week, calendarEntries, availableHeights, entrySlot, labelSlot) {
                layoutWeekEntries(week, calendarEntries, availableHeights, entrySlot, labelSlot)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                Row(Modifier.fillMaxSize()) {
                    week.forEachIndexed { column, day ->
                        val cellModifier = Modifier.weight(1f).fillMaxHeight().padding(1.dp)
                        if (day == null) {
                            Box(cellModifier)
                        } else {
                            val dayNumber = day.toEpochDay()
                            val holiday = holidays[dayNumber]
                            val isSelected = day == selected
                            val isAddTarget = interactive && addDrag.targetDay == dayNumber
                            val clearance = if (isLastWeek && column == week.lastIndex) {
                                cornerAddClearance.coerceAtMost((rowHeight - 39.dp).coerceAtLeast(0.dp))
                            } else 0.dp
                            val overflowCount = weekLayout.overflowCounts[column]
                            val interactiveModifier = if (interactive) {
                                val hasEntries = calendarEntries.hasEntriesOn(dayNumber)
                                val label = buildString {
                                    append(fullDayLabel(day))
                                    if (day == today) append("、今日")
                                    if (holiday != null) append("、").append(holiday)
                                    if (hasEntries) append("、予定あり")
                                }
                                cellModifier
                                    .calendarAddOutline(isAddTarget, colors.primary, 8.dp)
                                    .combinedClickable(
                                        role = Role.Button,
                                        onClickLabel = "この日の予定を表示",
                                        onClick = { if (canInteract()) onDay(day) },
                                        onDoubleClick = { if (canInteract()) onAdd(day) },
                                    )
                                    .semantics {
                                        contentDescription = label
                                        this.selected = isSelected
                                        if (isAddTarget) stateDescription = "追加先"
                                        customActions = listOf(
                                            CustomAccessibilityAction("この日に登録") {
                                                if (canInteract()) onAdd(day)
                                                true
                                            },
                                        )
                                    }
                            } else {
                                cellModifier
                            }
                            CalendarDayBackground(
                                day = day,
                                today = day == today,
                                selected = isSelected,
                                holiday = if (reserveHolidayRow) holiday else null,
                                dateHeight = dateHeight,
                                clearance = clearance,
                                overflowCount = overflowCount,
                                interactive = interactive,
                                range = range,
                                drag = drag,
                                isAddTarget = isAddTarget,
                                modifier = interactiveModifier,
                            )
                        }
                    }
                }

                weekLayout.spanningBars.forEach { bar ->
                    val spanCols = bar.endCol - bar.startCol + 1
                    val leftInset = if (bar.continuesBefore && bar.startCol == 0) 0.dp else 3.dp
                    val rightInset = if (bar.continuesAfter && bar.endCol == 6) 0.dp else 3.dp
                    val xOffset = colWidth * bar.startCol + leftInset
                    val barWidth = (colWidth * spanCols - leftInset - rightInset).coerceAtLeast(8.dp)
                    val yOffset = entriesTopOffset + entrySlot * bar.lane
                    val entry = bar.entry
                    CalendarEntryChip(
                        entry = entry,
                        todayEpoch = todayEpoch,
                        category = folders.color(entry.category),
                        continuesBefore = bar.continuesBefore,
                        continuesAfter = bar.continuesAfter,
                        enabled = interactive,
                        maxLines = 1,
                        onClick = { if (canInteract()) onEntry(entry) },
                        modifier = Modifier
                            .offset(x = xOffset, y = yOffset)
                            .width(barWidth)
                            .height(chipHeight)
                            .calendarRangeChip(range, interactive)
                            .dragCalendarEntry(
                                entry = entry,
                                drag = drag,
                                enabled = interactive,
                                sourceDay = week[bar.startCol]?.toEpochDay() ?: entry.day,
                                sourceDayAt = { touchOffset, size ->
                                    val widthPx = size.width.coerceAtLeast(1)
                                    val relCol = ((touchOffset.x / widthPx) * spanCols)
                                        .toInt()
                                        .coerceIn(0, spanCols - 1)
                                    week[bar.startCol + relCol]?.toEpochDay() ?: entry.day
                                },
                                onDrop = onDrop,
                            ),
                    )
                }

                weekLayout.singleCells.forEach { single ->
                    val xOffset = colWidth * single.col + 3.dp
                    val chipWidth = (colWidth - 6.dp).coerceAtLeast(8.dp)
                    val yOffset = entriesTopOffset + entrySlot * single.lane
                    val entry = single.entry
                    val sourceDay = week[single.col]?.toEpochDay() ?: entry.primaryDay
                    CalendarEntryChip(
                        entry = entry,
                        todayEpoch = todayEpoch,
                        category = folders.color(entry.category),
                        continuesBefore = false,
                        continuesAfter = false,
                        enabled = interactive,
                        maxLines = 1,
                        onClick = { if (canInteract()) onEntry(entry) },
                        modifier = Modifier
                            .offset(x = xOffset, y = yOffset)
                            .width(chipWidth)
                            .height(chipHeight)
                            .calendarRangeChip(range, interactive)
                            .dragCalendarEntry(
                                entry = entry,
                                drag = drag,
                                enabled = interactive,
                                sourceDay = sourceDay,
                                onDrop = onDrop,
                            ),
                    )
                }
            }
        }
    }
}

internal fun monthEntryCount(available: Dp, entrySlot: Dp, overflowSlot: Dp, total: Int): Int {
    val preferred = minOf(total, visibleEntriesPerDay)
    if (preferred == total && entrySlot * preferred <= available) return preferred
    val slots = ((available - overflowSlot) / entrySlot).toInt().coerceAtLeast(0)
    return minOf(preferred, slots)
}

@Composable
private fun CalendarDayBackground(
    day: LocalDate,
    today: Boolean,
    selected: Boolean,
    holiday: String?,
    dateHeight: Dp,
    clearance: Dp,
    overflowCount: Int,
    interactive: Boolean,
    range: CalendarRangeSelection,
    drag: CalendarDragState,
    isAddTarget: Boolean,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val closed = holiday != null || day.dayOfWeek == DayOfWeek.SUNDAY
    val picking = interactive && range.includes(day.toEpochDay())
    val dayBackground = when {
        (selected || isAddTarget) && !closed -> colors.primary
        selected || isAddTarget -> colors.primaryContainer
        today -> colors.primaryContainer
        else -> Color.Transparent
    }
    val cellBackground = when {
        isAddTarget || picking || (interactive && drag.destination?.day == day.toEpochDay()) -> colors.primaryContainer
        selected -> colors.primaryContainer.copy(alpha = 0.23f)
        else -> colors.surface
    }
    val borderColor = if (selected || picking) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant
    Column(
        modifier
            .background(cellBackground, dayShape)
            .border(0.5.dp, borderColor, dayShape)
            .padding(horizontal = 2.dp, vertical = dayPadding)
            .padding(bottom = clearance),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(dayGap),
    ) {
        val dateModifier = if (dayBackground != Color.Transparent) {
            Modifier.size(dateHeight).background(dayBackground, CircleShape)
        } else {
            Modifier.size(dateHeight)
        }
        Box(dateModifier, contentAlignment = Alignment.Center) {
            Text(
                day.dayOfMonth.toString(),
                color = when {
                    closed -> holidayInk
                    selected || isAddTarget -> colors.onPrimary
                    else -> weekdayColor(day.dayOfWeek)
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected || today) FontWeight.Bold else FontWeight.Medium,
            )
        }
        if (holiday != null) {
            HolidayLabel(holiday, Modifier.fillMaxWidth().padding(horizontal = 2.dp), maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        if (overflowCount > 0) {
            Text(
                "+${overflowCount}件",
                Modifier.fillMaxWidth().padding(horizontal = 2.dp).clearAndSetSemantics {},
                color = colors.primary,
                fontSize = 11.sp,
                lineHeight = dayLineHeight,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun CalendarEntryChip(
    entry: PlannerEntry,
    todayEpoch: Long,
    category: FolderColor?,
    continuesBefore: Boolean,
    continuesAfter: Boolean,
    enabled: Boolean,
    maxLines: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val isTask = entry.isTaskEntry
    val shape = if (!continuesBefore && !continuesAfter) {
        calendarEntryShape
    } else {
        RoundedCornerShape(
            topStart = if (continuesBefore) 0.dp else 4.dp,
            bottomStart = if (continuesBefore) 0.dp else 4.dp,
            topEnd = if (continuesAfter) 0.dp else 4.dp,
            bottomEnd = if (continuesAfter) 0.dp else 4.dp,
        )
    }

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
        val textColor = when {
            entry.completed -> colors.onSurfaceVariant
            overdue -> overdueInk
            category != null -> category.ink
            else -> colors.onPrimaryContainer
        }
        val taskInteraction = if (enabled) {
            Modifier
                .clickable(onClick = onClick)
                .clearAndSetSemantics {
                    testTag = "calendar-entry-${entry.id}"
                    contentDescription = "タスク ${entry.title}"
                    role = Role.Button
                    onClick(label = "詳細を表示") {
                        onClick()
                        true
                    }
                }
        } else {
            Modifier
        }
        Row(
            modifier
                .clip(shape)
                .background(bg)
                .border(if (entry.completed) 1.dp else 1.5.dp, accent, shape)
                .drawBehind {
                    if (!entry.completed) {
                        drawRect(accent, Offset.Zero, Size(3.5.dp.toPx(), size.height))
                    }
                }
                .then(taskInteraction)
                .padding(start = if (entry.completed) 3.dp else 5.dp, end = 2.dp, top = dayEntryPadding, bottom = dayEntryPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(if (entry.completed) colors.outline else accent, taskDotShape),
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = entry.title,
                color = textColor,
                fontSize = 11.sp,
                lineHeight = dayLineHeight,
                fontWeight = if (entry.completed) FontWeight.Medium else FontWeight.Bold,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (entry.completed) TextDecoration.LineThrough else null,
            )
        }
    } else {
        val bg = category?.taskBackground ?: if (entry.completed) colors.surfaceVariant else colors.secondaryContainer
        val textColor = if (entry.completed) colors.onSurfaceVariant else (category?.ink ?: colors.onSurface)
        val displayTitle = buildString {
            if (continuesBefore) append("◀ ")
            append(entry.title)
            if (continuesAfter) append(" ▶")
        }
        val eventInteraction = if (enabled) {
            Modifier
                .clickable(onClick = onClick)
                .clearAndSetSemantics {
                    testTag = "calendar-entry-${entry.id}"
                    contentDescription = entry.title
                    role = Role.Button
                    onClick(label = "詳細を表示") {
                        onClick()
                        true
                    }
                }
        } else {
            Modifier
        }
        Box(
            modifier
                .clip(shape)
                .background(bg)
                .then(eventInteraction)
                .padding(horizontal = 3.dp, vertical = dayEntryPadding),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = displayTitle,
                color = textColor,
                fontSize = 11.sp,
                lineHeight = dayLineHeight,
                fontWeight = if (entry.isMultiDayEvent && !entry.completed) FontWeight.Bold else FontWeight.Medium,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (entry.completed) TextDecoration.LineThrough else null,
            )
        }
    }
}

@Composable
internal fun HolidayLabel(title: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Text(
        title, modifier, color = holidayInk, fontSize = 11.sp, lineHeight = dayLineHeight,
        fontWeight = FontWeight.Medium, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun weekdayColor(day: DayOfWeek): Color = when (day) {
    DayOfWeek.SUNDAY -> holidayInk
    DayOfWeek.SATURDAY -> saturdayInk
    else -> MaterialTheme.colorScheme.onSurface
}
