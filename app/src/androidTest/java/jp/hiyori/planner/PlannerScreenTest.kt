package jp.hiyori.planner

import android.content.res.Configuration
import android.text.format.DateFormat
import android.view.View
import android.widget.DatePicker
import android.widget.TimePicker
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PlannerScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun createsEditsCompletesAndDeletesInBothViews() {
        val unique = UUID.randomUUID().toString().take(5)
        val title = "書類を出す $unique"
        val edited = "書類を郵送 $unique"

        openRegistration()
        compose.onNodeWithText("決定").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput(title)
        compose.onNodeWithText("決定").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("リスト").performClick()
        awaitText(title)
        compose.onNodeWithContentDescription("${title}の完了").assertIsOff().performClick()
        compose.onNodeWithText("カレンダー").performClick()
        openDay(LocalDate.now())
        compose.onNodeWithContentDescription("${title}の完了").assertIsOn()

        compose.onNodeWithText(title).performClick()
        val input = compose.onNode(hasSetTextAction())
        input.performTextClearance()
        input.performTextInput(edited)
        compose.onNodeWithText("保存").performClick()
        awaitText(edited)

        compose.activityRule.scenario.recreate()
        awaitText(edited)
        compose.onNodeWithContentDescription("${edited}の完了").assertIsOn()
        compose.onNodeWithText(edited).performClick()
        compose.onNodeWithText("この予定を削除").performScrollTo().performClick()
        compose.onNodeWithText("戻る").performClick()
        compose.onNodeWithText("この予定を削除").performScrollTo().performClick()
        compose.onNodeWithText("削除する").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(edited).fetchSemanticsNodes().isEmpty() }
        closeAgenda()
        compose.onNodeWithText("リスト").performClick()
        compose.onNodeWithText(edited).assertDoesNotExist()
    }

    @Test
    fun entersATimeAndMovesAnEntryToADifferentDate() {
        val title = "歯医者 ${UUID.randomUUID().toString().take(5)}"
        val today = LocalDate.now()
        val target = today.plusDays(1)

        openRegistration()
        compose.onNode(hasSetTextAction()).performTextInput(title)
        compose.onNodeWithText("詳細").performClick()
        awaitText("時刻を選択")
        compose.onNodeWithText("時刻を選択").performClick()
        changePicker(TimePicker::class.java) {
            hour = 15
            minute = 30
        }
        compose.onNodeWithText("保存").performClick()
        openDay(today)
        awaitText(title)
        awaitText("15:30")

        compose.onNodeWithText(title).performClick()
        compose.onNodeWithText(fullDayLabel(today)).performClick()
        changePicker(DatePicker::class.java) {
            updateDate(target.year, target.monthValue - 1, target.dayOfMonth)
        }
        compose.onNodeWithText("時刻を消す").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty() }
        closeAgenda()
        if (YearMonth.from(today) != YearMonth.from(target)) {
            compose.onNodeWithContentDescription("次の月").performClick()
        }
        openDay(target)
        awaitText(title)
        compose.onNodeWithText("15:30").assertDoesNotExist()

        compose.onNodeWithText(title).performClick()
        compose.onNodeWithText("この予定を削除").performScrollTo().performClick()
        compose.onNodeWithText("削除する").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun savesAndDisablesAReminder() {
        val title = "通知の確認 ${UUID.randomUUID().toString().take(5)}"
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        openRegistration()
        compose.onNode(hasSetTextAction()).performTextInput(title)
        compose.onNodeWithText("詳細").performClick()
        compose.onNodeWithText(fullDayLabel(today)).performClick()
        changePicker(DatePicker::class.java) {
            updateDate(tomorrow.year, tomorrow.monthValue - 1, tomorrow.dayOfMonth)
        }
        awaitText("時刻を選択")
        compose.onNodeWithText("時刻を選択").performClick()
        changePicker(TimePicker::class.java) {
            hour = 15
            minute = 0
        }
        compose.onNodeWithContentDescription("予定時刻に通知").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("リスト").performClick()
        awaitText(title)
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithContentDescription("予定時刻に通知").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithContentDescription("予定時刻に通知").performScrollTo().assertIsOff()
        compose.onNodeWithText("この予定を削除").performScrollTo().performClick()
        compose.onNodeWithText("削除する").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun swipesToNextMonthAndRegistersTwoWeeklyEntries() {
        val title = "週次予定 ${UUID.randomUUID().toString().take(5)}"
        val next = YearMonth.now().plusMonths(1)
        val first = next.atDay(1)

        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("月間カレンダー")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("月間カレンダー").performTouchInput { swipeLeft() }
        awaitText("${next.year}年 ${next.monthValue}月")
        compose.onNodeWithContentDescription(fullDayLabel(first), substring = true).performTouchInput {
            doubleClick(Offset(center.x, 12f))
        }
        awaitText("予定・タスクを登録")
        awaitText(fullDayLabel(first))
        compose.onNode(hasSetTextAction()).performTextInput(title)
        compose.onNodeWithText("詳細").performClick()
        compose.onNodeWithText("繰り返さない").performScrollTo().performClick()
        compose.onNodeWithText("毎週").performClick()
        val count = compose.onNode(hasSetTextAction() and androidx.compose.ui.test.hasText("回数"))
        count.performScrollTo().performTextClearance()
        count.performTextInput("2")
        compose.onNodeWithText("保存").performClick()
        openDay(first)
        awaitText(title)
        removeEntry(title)
        closeAgenda()

        openDay(first.plusWeeks(1))
        awaitText(title)
        removeEntry(title)
    }

    @Test
    fun monthButtonsSlideInOppositeDirections() {
        val current = YearMonth.now()
        val next = current.plusMonths(1)

        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("月間カレンダー")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithContentDescription("次の月").performClick()
            compose.mainClock.advanceTimeBy(144)
            val enteringFromRight = xOf(wednesday(next))
            compose.mainClock.advanceTimeBy(300)
            assertTrue(enteringFromRight > xOf(wednesday(next)) + 1f)

            compose.onNodeWithContentDescription("前の月").performClick()
            compose.mainClock.advanceTimeBy(144)
            val enteringFromLeft = xOf(wednesday(current))
            compose.mainClock.advanceTimeBy(300)
            assertTrue(enteringFromLeft < xOf(wednesday(current)) - 1f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun calendarMovesWithTheFingerBeforeReleaseAndReturnsAfterAShortDrag() {
        val day = wednesday(YearMonth.now())
        val grid = compose.onNodeWithContentDescription("月間カレンダー")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("月間カレンダー")).fetchSemanticsNodes().isNotEmpty()
        }
        val startX = xOf(day)
        val pageWidth = grid.fetchSemanticsNode().size.width
        grid.performTouchInput {
            down(center)
            moveBy(Offset(-pageWidth * 0.16f, 0f), delayMillis = 150)
        }
        val firstDragX = xOf(day)
        assertTrue(startX - firstDragX > pageWidth * 0.10f)

        grid.performTouchInput {
            moveBy(Offset(-pageWidth * 0.14f, 0f), delayMillis = 150)
        }
        val secondDragX = xOf(day)
        assertTrue(firstDragX - secondDragX > pageWidth * 0.10f)

        grid.performTouchInput {
            advanceEventTime(300)
            up()
        }
        compose.waitForIdle()
        assertTrue(kotlin.math.abs(xOf(day) - startX) < 1f)
    }

    @Test
    fun addButtonDragHighlightsTheDistantDayAndOpensRegistration() {
        val month = YearMonth.now()
        val target = month.atDay(2)
        awaitText("${month.year}年 ${month.monthValue}月")
        val button = compose.onNodeWithContentDescription("登録")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("登録")).fetchSemanticsNodes().isNotEmpty()
        }
        val buttonBounds = button.fetchSemanticsNode().boundsInRoot
        val targetLabel = hasContentDescription(fullDayLabel(target), substring = true)
        val targetBounds = compose.onNode(targetLabel).fetchSemanticsNode().boundsInRoot
        val thumbTravel = (targetBounds.center - buttonBounds.center) / 2.5f
        button.performTouchInput {
            down(center)
            moveBy(thumbTravel)
        }
        val highlighted = targetLabel and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "追加先")
        compose.onNode(highlighted).assertIsDisplayed()
        val cursor = compose.onNodeWithTag("calendar-add-cursor")
        cursor.assertIsDisplayed()
        assertTrue(cursor.fetchSemanticsNode().boundsInRoot.width < buttonBounds.width)
        button.performTouchInput { up() }
        awaitText("予定・タスクを登録")
        awaitText(fullDayLabel(target))
    }

    @Test
    fun bottomShortcutsJumpToTodaySwitchViewsAndOpenDeadlines() {
        val today = LocalDate.now()
        val current = YearMonth.from(today)
        awaitText("${current.year}年 ${current.monthValue}月")
        val shortcuts = compose.onNodeWithContentDescription("よく使う操作")
        val next = current.plusMonths(1)
        compose.onNodeWithContentDescription("次の月").performClick()
        awaitText("${next.year}年 ${next.monthValue}月")
        shortcuts.performClick()
        compose.onNodeWithText("今日へ").performClick()
        awaitText("${current.year}年 ${current.monthValue}月")

        shortcuts.performClick()
        compose.onNodeWithText("週表示に切り替え").performClick()
        compose.onNodeWithContentDescription("月表示").assertIsDisplayed()

        val day = weekStart(today).plusDays(2)
        val targetLabel = hasContentDescription(fullDayLabel(day), substring = true)
        val targetBounds = compose.onNode(targetLabel).fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithContentDescription("登録")
        val buttonBounds = button.fetchSemanticsNode().boundsInRoot
        button.performTouchInput {
            down(center)
            moveBy(Offset((targetBounds.center.x - buttonBounds.center.x) / 2.5f, -height.toFloat()))
            up()
        }
        awaitText(fullDayLabel(day))
        compose.onNodeWithContentDescription("登録を閉じる").performClick()

        shortcuts.performClick()
        compose.onNodeWithText("締切順を見る").performClick()
        compose.onNodeWithText("締切順").assertIsSelected()
    }

    @Test
    fun crowdedSixWeekMonthShowsTheLastDayAndDoesNotScrollVertically() {
        val initialMonth = YearMonth.now()
        val sixWeekMonth = generateSequence(initialMonth) { it.plusMonths(1) }
            .first { monthWeeks(it).size == 6 }
        val first = sixWeekMonth.atDay(1)
        val last = sixWeekMonth.atEndOfMonth()
        val titles = List(6) { "締切前に資料をもう一度確認する ${UUID.randomUUID()}" }
        val entries = titles.map { title ->
            PlannerEntry(UUID.randomUUID().toString(), title, first.toEpochDay(), null)
        }
        val dao = application().database.planner()
        runBlocking { entries.forEach { dao.insert(it) } }
        try {
            awaitText("${initialMonth.year}年 ${initialMonth.monthValue}月")
            compose.onNodeWithText("${initialMonth.year}年 ${initialMonth.monthValue}月").performClick()
            changePicker(DatePicker::class.java) {
                updateDate(first.year, first.monthValue - 1, first.dayOfMonth)
            }
            awaitText("${first.year}年 ${first.monthValue}月")
            val month = compose.onNodeWithContentDescription("月間カレンダー")
            val firstDay = compose.onNodeWithContentDescription(fullDayLabel(first), substring = true)
            val lastDay = compose.onNodeWithContentDescription(fullDayLabel(last), substring = true)
            firstDay.assertIsDisplayed()
            lastDay.assertIsDisplayed()
            val bottom = lastDay.fetchSemanticsNode().boundsInRoot.bottom
            month.performTouchInput { swipeUp() }
            firstDay.assertIsDisplayed()
            lastDay.assertIsDisplayed()
            assertEquals(bottom, lastDay.fetchSemanticsNode().boundsInRoot.bottom, 0.5f)

            openDay(first)
            awaitText(titles.first())
        } finally {
            runBlocking { entries.forEach { dao.delete(it.id) } }
        }
    }

    @Test
    fun swipesAcrossDatesToCreateOneEntryAndTapsTheLastDayToViewDetails() {
        val month = YearMonth.now()
        val first = month.atDay(12)
        val last = month.atDay(14)
        val title = "合宿 ${UUID.randomUUID().toString().take(5)}"
        val dao = application().database.planner()
        val firstDay = compose.onNodeWithContentDescription(fullDayLabel(first), substring = true)
        val lastDay = compose.onNodeWithContentDescription(fullDayLabel(last), substring = true)
        awaitText("${month.year}年 ${month.monthValue}月")

        val origin = firstDay.fetchSemanticsNode().boundsInRoot
        val target = lastDay.fetchSemanticsNode().boundsInRoot
        firstDay.performTouchInput {
            down(Offset(center.x, 12f))
            advanceEventTime(650)
            moveBy(Offset(target.center.x - origin.center.x, target.top - origin.top))
            up()
        }
        awaitText("予定・タスクを登録")
        compose.onNodeWithText(EntryDraft(day = first.toEpochDay(), endDay = last.toEpochDay()).quickDateLabel())
            .performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput(title)
        compose.onNodeWithText("決定").performClick()
        compose.onNodeWithText("保存").performClick()
        try {
            compose.waitUntil(5_000) { runBlocking { dao.observeAll().first().any { it.title == title } } }
            val entry = runBlocking { dao.observeAll().first().single { it.title == title } }
            assertEquals(first.toEpochDay(), entry.day)
            assertEquals(last.toEpochDay(), entry.endDay)
            val bar = compose.onNodeWithTag("calendar-entry-${entry.id}", useUnmergedTree = true)
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasTestTag("calendar-entry-${entry.id}"), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val barBounds = bar.fetchSemanticsNode().boundsInRoot
            val dayCellWidth = firstDay.fetchSemanticsNode().boundsInRoot.width
            assertTrue(barBounds.width > dayCellWidth * 2f)
            val lastCenterX = lastDay.fetchSemanticsNode().boundsInRoot.center.x - barBounds.left
            bar.performTouchInput { click(Offset(lastCenterX, center.y)) }
            awaitText(entry.scheduledDateLabel())
            compose.onNodeWithText("編集").performClick()
            awaitText("予定・タスクを編集")
        } finally {
            val ids = runBlocking { dao.observeAll().first().filter { it.title == title }.map { it.id } }
            runBlocking { ids.forEach { dao.delete(it) } }
        }
    }

    @Test
    fun holdingAtTheEdgeContinuesRangeSelectionInTheNextMonth() {
        val month = YearMonth.now()
        val source = month.atDay(15)
        val next = month.plusMonths(1)
        val last = next.atDay(3)
        awaitText("${month.year}年 ${month.monthValue}月")
        val monthGrid = compose.onNodeWithContentDescription("月間カレンダー")
        val grid = monthGrid.fetchSemanticsNode().boundsInRoot
        val sourceBounds = compose.onNodeWithContentDescription(fullDayLabel(source), substring = true)
            .fetchSemanticsNode().boundsInRoot
        val start = Offset(sourceBounds.center.x - grid.left, sourceBounds.top + 12f - grid.top)
        monthGrid.performTouchInput {
            down(start)
            advanceEventTime(650)
            moveTo(Offset(width - 8f, start.y))
        }
        awaitText("${next.year}年 ${next.monthValue}月")
        val target = compose.onNodeWithContentDescription(fullDayLabel(last), substring = true)
            .fetchSemanticsNode().boundsInRoot
        monthGrid.performTouchInput {
            moveTo(target.center - Offset(grid.left, grid.top))
            up()
        }
        awaitText("予定・タスクを登録")
        compose.onNodeWithText(EntryDraft(day = source.toEpochDay(), endDay = last.toEpochDay()).quickDateLabel())
            .performScrollTo().assertIsDisplayed()
    }

    @Test
    fun endDatePickerCreatesARangeAcrossMonths() {
        val month = YearMonth.now()
        val first = month.atEndOfMonth()
        val last = first.plusDays(2)
        val title = "連泊 ${UUID.randomUUID().toString().take(5)}"
        val dao = application().database.planner()
        awaitText("${month.year}年 ${month.monthValue}月")
        compose.onNodeWithText("${month.year}年 ${month.monthValue}月").performClick()
        changePicker(DatePicker::class.java) { updateDate(first.year, first.monthValue - 1, first.dayOfMonth) }
        openRegistration()
        compose.onNodeWithText("詳細").performClick()
        compose.onNodeWithText("終了日を設定").performScrollTo().performClick()
        changePicker(DatePicker::class.java) { updateDate(last.year, last.monthValue - 1, last.dayOfMonth) }
        compose.onNode(hasSetTextAction()).performTextInput(title)
        compose.onNodeWithText("保存").performClick()
        try {
            compose.waitUntil(5_000) { runBlocking { dao.observeAll().first().any { it.title == title } } }
            val entry = runBlocking { dao.observeAll().first().single { it.title == title } }
            assertEquals(first.toEpochDay(), entry.day)
            assertEquals(last.toEpochDay(), entry.endDay)
            compose.onNodeWithContentDescription("次の月").performClick()
            awaitText("${last.year}年 ${last.monthValue}月")
            openDay(last)
            awaitText(title)
        } finally {
            val ids = runBlocking { dao.observeAll().first().filter { it.title == title }.map { it.id } }
            runBlocking { ids.forEach { dao.delete(it) } }
        }
    }

    @Test
    fun dragsToAnotherDayAndUndoesTheMoveWithoutChangingTheDeadline() {
        val day = LocalDate.now()
        val next = if (day.dayOfMonth < day.lengthOfMonth()) day.plusDays(1) else day.minusDays(1)
        val entry = PlannerEntry(UUID.randomUUID().toString(), "月表示の移動", day.toEpochDay(), 0,
            deadline = day.plusWeeks(1).toEpochDay(), category = "school")
        val dao = application().database.planner()
        runBlocking { dao.insert(entry) }
        try {
            val source = compose.onNodeWithTag("calendar-entry-${entry.id}", useUnmergedTree = true)
            compose.waitUntil(5_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasTestTag("calendar-entry-${entry.id}"), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val from = source.fetchSemanticsNode()
            val target = compose.onNodeWithContentDescription(fullDayLabel(next), substring = true).fetchSemanticsNode()
            val to = target.positionInRoot + Offset(target.size.width / 2f, target.size.height / 2f)
            source.performTouchInput {
                val globalStart = from.positionInRoot + center
                down(center)
                advanceEventTime(650)
                moveBy(to - globalStart)
                up()
            }
            awaitText("元に戻す")
            val moved = runBlocking { dao.find(entry.id) }
            assertEquals(next.toEpochDay(), moved?.day)
            assertEquals(entry.minuteOfDay, moved?.minuteOfDay)
            assertEquals(entry.deadline, moved?.deadline)
            compose.onNodeWithText("元に戻す").performClick()
            compose.waitUntil(5_000) { runBlocking { dao.find(entry.id)?.day } == entry.day }
        } finally {
            runBlocking { dao.delete(entry.id) }
        }
    }

    @Test
    fun weekDragMovesTheTimeAndKeepsTheDuration() {
        val day = LocalDate.now()
        val entry = PlannerEntry(UUID.randomUUID().toString(), "週表示の移動", day.toEpochDay(), 540,
            deadline = day.plusDays(4).toEpochDay(), endMinute = 600)
        val dao = application().database.planner()
        runBlocking { dao.insert(entry) }
        try {
            compose.onNodeWithContentDescription("週表示").performClick()
            awaitText(entry.title)
            val source = compose.onNodeWithText(entry.title)
            source.performTouchInput {
                down(center)
                advanceEventTime(650)
                moveBy(Offset(0f, height.toFloat() + 4f))
                up()
            }
            awaitText("元に戻す")
            val moved = runBlocking { dao.find(entry.id) }
            assertEquals(600, moved?.minuteOfDay)
            assertEquals(660, moved?.endMinute)
            assertEquals(entry.deadline, moved?.deadline)
            compose.mainClock.autoAdvance = false
            try {
                compose.mainClock.advanceTimeBy(450)
                compose.onNodeWithText("元に戻す").assertIsDisplayed()
                compose.mainClock.advanceTimeBy(900)
                compose.onNodeWithText("元に戻す").assertDoesNotExist()
            } finally {
                compose.mainClock.autoAdvance = true
            }
            assertEquals(600, runBlocking { dao.find(entry.id)?.minuteOfDay })
        } finally {
            runBlocking { dao.delete(entry.id) }
        }
    }

    @Test
    fun quickRegistrationReplacesNameWithCategoriesAndSavesTheChosenSubfolder() {
        val app = application()
        val dao = app.database.planner()
        val suffix = UUID.randomUUID().toString().take(5)
        val folder = runBlocking { app.folderStore.save(null, "数学 $suffix", "school", null) }
        val title = "演習 $suffix"
        try {
            openRegistration()
            val category = compose.onNodeWithTag("quick-category")
            category.assertDoesNotExist()
            compose.onNode(hasSetTextAction()).performTextInput(title)
            category.assertDoesNotExist()
            compose.onNode(hasSetTextAction()).performImeAction()
            compose.onNode(hasSetTextAction()).assertDoesNotExist()
            category.assertIsDisplayed()
            compose.onNodeWithTag("quick-categories").performScrollToNode(hasText(folder.title))
            compose.onNodeWithText(folder.title).performClick()
            compose.onNodeWithText("学校 / ${folder.title}").assertIsDisplayed()
            compose.onNodeWithTag("quick-categories").assertDoesNotExist()
            compose.onNodeWithText("名前を編集").performClick()
            compose.onNode(hasSetTextAction() and hasText(title)).assertIsDisplayed()
            compose.onNodeWithText("決定").performClick()
            compose.onNodeWithText("保存").performClick()

            compose.waitUntil(5_000) { runBlocking { dao.observeAll().first().any { it.title == title } } }
            val entry = runBlocking { dao.observeAll().first().single { it.title == title } }
            assertEquals(folder.id, entry.category)
            compose.onNodeWithText("リスト").performClick()
            compose.onNode(hasSetTextAction()).performTextInput(title)
            closeSoftKeyboard()
            val row = compose.onNodeWithTag("swipe-task-${entry.id}").assertIsDisplayed()
            val pixels = row.captureToImage().toPixelMap()
            val dark = compose.activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            assertEquals(
                if (dark) Color(0xFF23374E) else Color(0xFFE1EFFF),
                pixels[pixels.width - 8, pixels.height / 2],
            )
        } finally {
            runBlocking {
                dao.observeAll().first().filter { it.title == title }.forEach { dao.delete(it.id) }
                app.folderStore.delete(folder.id)
            }
        }
    }

    @Test
    fun quickRegistrationUsesTomorrowAndCanSelectARangeInOnePicker() {
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val first = tomorrow.withDayOfMonth(12)
        val last = first.plusDays(2)
        val title = "期間のクイック登録 ${UUID.randomUUID().toString().take(5)}"
        val dao = application().database.planner()
        openRegistration()
        compose.onNodeWithText("時刻を選択").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput(title)
        compose.onNodeWithText("決定").performClick()
        compose.onNodeWithText("明日").performClick()
        awaitText(fullDayLabel(tomorrow))
        compose.onNodeWithContentDescription("日付・期間を選ぶ").performClick()
        awaitText("日付・期間を選ぶ")
        val locale = compose.activity.resources.configuration.locales[0]
        val formatter = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "yMMMMEEEEd"), locale)
        compose.onNodeWithText(first.format(formatter), substring = true).performClick()
        compose.onNodeWithText(last.format(formatter), substring = true).performClick()
        compose.onNodeWithText("決定").performClick()
        awaitText(EntryDraft(day = first.toEpochDay(), endDay = last.toEpochDay()).quickDateLabel())
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("保存").assertIsDisplayed().performClick()
        try {
            compose.waitUntil(5_000) { runBlocking { dao.observeAll().first().any { it.title == title } } }
            val entry = runBlocking { dao.observeAll().first().single { it.title == title } }
            assertEquals(first.toEpochDay(), entry.day)
            assertEquals(last.toEpochDay(), entry.endDay)
        } finally {
            runBlocking { dao.observeAll().first().filter { it.title == title }.forEach { dao.delete(it.id) } }
        }
    }

    @Test
    fun listSwipesCompleteAndRescheduleWithUndoAndKeepTheDeadline() {
        val today = LocalDate.now().toEpochDay()
        val title = "スワイプ確認 ${UUID.randomUUID().toString().take(5)}"
        val entry = PlannerEntry(UUID.randomUUID().toString(), title, today, 600, deadline = today + 5, endDay = today + 2)
        val dao = application().database.planner()
        runBlocking { dao.insert(entry) }
        try {
            compose.onNodeWithText("リスト").performClick()
            compose.onNode(hasSetTextAction()).performTextInput(title)
            closeSoftKeyboard()
            awaitText(title)
            val row = compose.onNodeWithTag("swipe-task-${entry.id}")
            row.performTouchInput { swipeRight() }
            awaitText("完了にしました。")
            assertTrue(runBlocking { dao.find(entry.id)!!.completed })
            compose.onNodeWithText("元に戻す").performClick()
            compose.waitUntil(5_000) { runBlocking { dao.find(entry.id)?.completed } == false }

            row.performTouchInput { swipeLeft() }
            awaitText("予定日を変更")
            compose.onNodeWithText("明日にする").performClick()
            awaitText("元に戻す")
            val moved = runBlocking { dao.find(entry.id) }
            assertEquals(entry.copy(day = today + 1, endDay = today + 3), moved)
            compose.onNodeWithText("元に戻す").performClick()
            compose.waitUntil(5_000) { runBlocking { dao.find(entry.id) } == entry }
        } finally {
            runBlocking { dao.delete(entry.id) }
        }
    }

    @Test
    fun listsAnUndatedTaskInSearchAndDeadlineOrder() {
        val title = "日付未定の提出 ${UUID.randomUUID().toString().take(5)}"
        val entry = PlannerEntry(UUID.randomUUID().toString(), title, null, null, deadline = LocalDate.now().toEpochDay())
        val dao = application().database.planner()
        runBlocking { dao.insert(entry) }
        try {
            compose.onNodeWithText("リスト").performClick()
            compose.onNodeWithText("締切順").performScrollTo().performClick()
            compose.onNode(hasSetTextAction()).performTextInput(title)
            awaitText(title)
            awaitText("今日が締切")
        } finally {
            runBlocking { dao.delete(entry.id) }
        }
    }

    private fun application() =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlannerApplication

    @Test
    fun parentShowsSubjectTasksAndDeadlinesAndCreatesAFolderWhileAddingATask() {
        val app = application()
        val store = app.folderStore
        val dao = app.database.planner()
        val suffix = UUID.randomUUID().toString().take(5)
        val block = "学校の課題 $suffix"
        val mathName = "数学 $suffix"
        val japaneseName = "国語 $suffix"
        val one = "問題集 $suffix"
        val two = "作文 $suffix"
        val newFolder = "科学 $suffix"
        val newTitle = "実験ノート $suffix"
        val today = LocalDate.now().toEpochDay()
        val (root, math, japanese) = runBlocking {
            val root = store.save(null, block, null, "blue")
            val math = store.save(null, mathName, root.id, null)
            val japanese = store.save(null, japaneseName, root.id, "green")
            dao.insertAll(listOf(
                PlannerEntry("one-$suffix", one, null, null, deadline = today - 1, category = math.id),
                PlannerEntry("two-$suffix", two, null, null, deadline = today, category = japanese.id),
            ))
            Triple(root, math, japanese)
        }
        try {
            compose.onNodeWithText("フォルダ").performClick()
            compose.onNodeWithTag("folder-browser-list").performScrollToNode(hasText(block))
            compose.onNodeWithText(block).performClick()
            awaitText(mathName)
            awaitText(one)
            awaitText(japaneseName)
            awaitText(two)
            awaitText("期限切れ")
            awaitText("今日")
            compose.onNodeWithContentDescription("${mathName}を折りたたむ").assertDoesNotExist()
            compose.onNodeWithContentDescription("${mathName}を展開").assertDoesNotExist()

            openRegistration()
            compose.onNode(hasSetTextAction()).performTextInput(newTitle)
            compose.onNodeWithText("詳細").performClick()
            compose.onNodeWithContentDescription("タスクのフォルダを変更").performScrollTo().performClick()
            compose.onNodeWithText("配下にフォルダを作る").performClick()
            compose.onNode(hasSetTextAction()).performTextInput(newFolder)
            compose.onNodeWithText("保存").performClick()
            awaitText("$block / $newFolder")
            compose.onNodeWithText("保存").performClick()
            awaitText(newFolder)
            awaitText(newTitle)
        } finally {
            runBlocking {
                dao.delete("one-$suffix")
                dao.delete("two-$suffix")
                dao.observeAll().first().firstOrNull { it.title == newTitle }?.let { dao.delete(it.id) }
                app.database.folders().all().firstOrNull { it.parentId == root.id && it.title == newFolder }
                    ?.let { store.delete(it.id) }
                store.delete(math.id)
                store.delete(japanese.id)
                store.delete(root.id)
            }
        }
    }

    private fun wednesday(month: YearMonth) =
        (1..7).map(month::atDay).first { it.dayOfWeek == DayOfWeek.WEDNESDAY }

    private fun xOf(day: LocalDate) = compose.onNodeWithContentDescription(fullDayLabel(day), substring = true)
        .fetchSemanticsNode().positionInRoot.x

    private fun openDay(day: LocalDate) {
        compose.onNodeWithContentDescription(fullDayLabel(day), substring = true).performTouchInput { click(Offset(center.x, 12f)) }
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("その日の予定を閉じる")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun closeAgenda() {
        compose.onNodeWithContentDescription("その日の予定を閉じる").performClick()
    }

    private fun removeEntry(title: String) {
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithText("この予定を削除").performScrollTo().performClick()
        compose.onNodeWithText("削除する").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty() }
    }

    private fun <T : View> changePicker(type: Class<T>, update: T.() -> Unit) {
        onView(isAssignableFrom(type)).perform(object : ViewAction {
            override fun getConstraints() = isAssignableFrom(type)
            override fun getDescription() = "Set ${type.simpleName} value"
            override fun perform(uiController: UiController, view: View) {
                type.cast(view)!!.update()
            }
        })
        onView(withId(android.R.id.button1)).perform(click())
    }

    private fun awaitText(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openRegistration() {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("登録")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("登録").assertDoesNotExist()
        compose.onNodeWithContentDescription("登録").performClick()
        awaitText("予定・タスクを登録")
    }
}
