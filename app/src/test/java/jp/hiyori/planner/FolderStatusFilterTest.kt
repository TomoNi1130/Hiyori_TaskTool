package jp.hiyori.planner

import org.junit.Assert.assertEquals
import org.junit.Test

class FolderStatusFilterTest {
    private val workFolder = PlannerFolder("work", "仕事", null, "green")
    private val tree = FolderTree(listOf(workFolder))
    private val entries = listOf(
        PlannerEntry("open-task", "未完了タスク", day = null, minuteOfDay = null, completed = false, deadline = 20_000L, category = "work", isTask = true),
        PlannerEntry("done-task", "完了タスク", day = null, minuteOfDay = null, completed = true, deadline = 20_001L, category = "work", isTask = true),
        PlannerEntry("open-event", "未完了予定", day = 20_002L, minuteOfDay = null, completed = false, category = "work", isTask = false),
        PlannerEntry("done-event", "完了予定", day = 20_003L, minuteOfDay = null, completed = true, category = "work", isTask = false),
    )

    @Test
    fun openFilterShowsOnlyIncompleteTasksAndEvents() {
        val visible = entries.filter(FolderStatusFilter.OPEN::matches)
        val taskIds = folderRows(tree, visible, "work")
            .filterIsInstance<FolderRow.Task>()
            .map { it.entry.id }
        assertEquals(listOf("open-task", "open-event"), taskIds)
    }

    @Test
    fun completedFilterShowsOnlyCompletedTasksAndEvents() {
        val visible = entries.filter(FolderStatusFilter.COMPLETED::matches)
        val taskIds = folderRows(tree, visible, "work")
            .filterIsInstance<FolderRow.Task>()
            .map { it.entry.id }
        assertEquals(listOf("done-task", "done-event"), taskIds)
    }

    @Test
    fun allFilterShowsBothIncompleteAndCompletedEntries() {
        val visible = entries.filter(FolderStatusFilter.ALL::matches)
        val taskIds = folderRows(tree, visible, "work")
            .filterIsInstance<FolderRow.Task>()
            .map { it.entry.id }
        assertEquals(listOf("open-task", "open-event", "done-task", "done-event"), taskIds)
    }
}
