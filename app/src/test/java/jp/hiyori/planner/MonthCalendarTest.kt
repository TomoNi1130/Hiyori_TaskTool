package jp.hiyori.planner

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class MonthCalendarTest {
    @Test
    fun addCursorMovesTwoAndAHalfTimesTheFingerDistanceWithinTheGrid() {
        val bounds = Rect(0f, 40f, 400f, 420f)
        val origin = Offset(200f, 400f)
        assertEquals(Offset(150f, 300f), calendarAddPosition(origin, Offset(-20f, -40f), bounds))
        assertEquals(Offset(0f, 40f), calendarAddPosition(origin, Offset(-200f, -500f), bounds))
        assertEquals(Offset(399f, 419f), calendarAddPosition(origin, Offset(200f, 500f), bounds))
    }

    @Test
    fun dayEntriesReserveRoomForTheHiddenCountOnlyWhenNeeded() {
        assertEquals(3, monthEntryCount(54.dp, 18.dp, 16.dp, 3))
        assertEquals(2, monthEntryCount(54.dp, 18.dp, 16.dp, 4))
        assertEquals(0, monthEntryCount(25.dp, 18.dp, 16.dp, 2))
        assertEquals(3, monthEntryCount(100.dp, 18.dp, 16.dp, 6))
    }

    @Test
    fun longPeriodsIncludeBothDatesAndMoveFromTheDraggedDay() {
        val range = PlannerEntry("trip", "合宿", 20_000, 1_200, endMinute = 540, endDay = 30_000)
        val entries = CalendarEntries(listOf(range))
        assertEquals(emptyList<PlannerEntry>(), entries.on(19_999))
        assertEquals(listOf(range), entries.on(20_000))
        assertEquals(listOf(range), entries.on(30_000))
        assertEquals(emptyList<PlannerEntry>(), entries.on(30_001))
        val moved = range.schedule().movedTo(CalendarDestination(20_005, 300, changesTime = true, sourceDay = 20_002))
        assertEquals(range.copy(day = 20_003, endDay = 30_003).schedule(), moved)
    }

    @Test
    fun switchingBetweenEventAndTaskConvertsSelectedDateToDeadlineAndShowsOnCalendar() {
        val selectedDay = LocalDate.of(2026, 12, 15).toEpochDay()
        val eventDraft = EntryDraft(title = "レポート提出", day = selectedDay, minute = 1020)
        val taskDraft = eventDraft.withType(task = true)
        assertTrue(taskDraft.isTask)
        assertNull(taskDraft.day)
        assertEquals(selectedDay, taskDraft.deadline)
        assertEquals("締切 2026年12月15日（火）", taskDraft.quickDateLabel())

        val backToEvent = taskDraft.withType(task = false)
        assertFalse(backToEvent.isTask)
        assertEquals(selectedDay, backToEvent.day)
        assertNull(backToEvent.deadline)

        val savedTask = PlannerEntry(
            id = "task-1",
            title = "レポート提出",
            day = null,
            minuteOfDay = 1020,
            deadline = selectedDay,
            isTask = true,
        )
        val calendar = CalendarEntries(listOf(savedTask))
        assertEquals(listOf(savedTask), calendar.on(selectedDay))
        assertEquals(listOf(savedTask), calendar.singleDayOn(selectedDay))

        val movedTask = savedTask.schedule().movedTo(CalendarDestination(selectedDay + 2))
        assertEquals(selectedDay + 2, movedTask?.deadline)
        assertNull(movedTask?.day)
    }

    @Test
    fun multiDayEventsSpanAcrossColumnsAndTasksStackUnderneath() {
        val sunday = LocalDate.of(2026, 12, 6)
        val week: List<LocalDate?> = (0L..6L).map(sunday::plusDays)
        val tue = sunday.plusDays(2).toEpochDay()
        val thu = sunday.plusDays(4).toEpochDay()
        val wed = sunday.plusDays(3).toEpochDay()
        val nextMon = sunday.plusDays(8).toEpochDay()

        val seminar = PlannerEntry("sem", "集中講義", tue, null, endDay = thu)
        val crossWeek = PlannerEntry("cross", "長期遠征", thu, null, endDay = nextMon)
        val wedTask = PlannerEntry("due", "課題提出", null, null, deadline = wed, isTask = true)

        val layout = layoutWeekEntries(
            week = week,
            calendarEntries = CalendarEntries(listOf(seminar, crossWeek, wedTask)),
            availableHeights = List(7) { 80.dp },
            entrySlot = 18.dp,
            overflowSlot = 16.dp,
        )

        val semBar = layout.spanningBars.single { it.entry.id == "sem" }
        assertEquals(2, semBar.startCol)
        assertEquals(4, semBar.endCol)
        assertEquals(0, semBar.lane)
        assertFalse(semBar.continuesBefore)
        assertFalse(semBar.continuesAfter)

        val crossBar = layout.spanningBars.single { it.entry.id == "cross" }
        assertEquals(4, crossBar.startCol)
        assertEquals(6, crossBar.endCol)
        assertEquals(1, crossBar.lane)
        assertFalse(crossBar.continuesBefore)
        assertTrue(crossBar.continuesAfter)

        val taskCell = layout.singleCells.single { it.entry.id == "due" }
        assertEquals(3, taskCell.col)
        assertEquals(1, taskCell.lane)
        assertEquals(List(7) { 0 }, layout.overflowCounts)
    }

    @Test
    fun expandedPresetsAndCustomHexColorsProduceThemePalettes() {
        assertEquals(16, FolderColor.entries.size)
        assertEquals(FolderColor.BLUE, FolderColor.from("blue"))
        assertEquals(FolderColor.TEAL, FolderColor.from("青緑"))

        val custom = FolderColor.from("#2a9d8f", mapOf("#2A9D8F" to "ゼミ"))
        assertNotNull(custom)
        assertEquals("#2A9D8F", custom!!.key)
        assertEquals("ゼミ", custom.label)
        assertTrue(custom.isCustom)
        assertNull(FolderColor.from("not-a-color"))
        assertNull(FolderColor.normalizeHex("#12345"))
        assertEquals("#E76F51", FolderColor.normalizeHex("e76f51"))
    }

    @Test
    fun sundayStartAndFourFullWeeks() {
        val weeks = monthWeeks(YearMonth.of(2026, 2))
        assertEquals(4, weeks.size)
        assertEquals(LocalDate.of(2026, 2, 1), weeks.first().first())
        assertEquals(LocalDate.of(2026, 2, 28), weeks.last().last())
    }

    @Test
    fun leapDayAndPaddingKeepWeekdayColumns() {
        val weeks = monthWeeks(YearMonth.of(2028, 2))
        assertEquals(5, weeks.size)
        assertEquals(List<LocalDate?>(2) { null }, weeks.first().take(2))
        assertEquals(LocalDate.of(2028, 2, 1), weeks.first()[2])
        assertEquals(LocalDate.of(2028, 2, 29), weeks.last()[2])
        assertNull(weeks.last().last())
        assertEquals(29, weeks.flatten().filterNotNull().size)
    }

    @Test
    fun repeatingUsesCalendarDaysAcrossAMonthBoundary() {
        val start = LocalDate.of(2028, 2, 28)
        assertEquals(
            listOf(start, LocalDate.of(2028, 2, 29), LocalDate.of(2028, 3, 1)),
            repeatDays(start.toEpochDay(), RepeatRule.DAILY, 3).map(LocalDate::ofEpochDay),
        )
        assertEquals(
            listOf(start, LocalDate.of(2028, 3, 6)),
            repeatDays(start.toEpochDay(), RepeatRule.WEEKLY, 2).map(LocalDate::ofEpochDay),
        )
        assertEquals(listOf(start.toEpochDay()), repeatDays(start.toEpochDay(), RepeatRule.NONE, 4))
    }
}
