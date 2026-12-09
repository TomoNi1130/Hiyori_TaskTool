package jp.hiyori.planner

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PlannerDatabaseTest {
    @Test
    fun ordersAndPersistsEditsAcrossDatabaseReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}.db"
        try {
            withDatabase(context, name) { db ->
                val dao = db.planner()
                dao.insert(PlannerEntry("task", "書類を出す", 20_797, null))
                dao.insert(PlannerEntry("late", "歯医者", 20_797, 900))
                dao.insert(PlannerEntry("early", "朝の予定", 20_797, 0))
                dao.insert(PlannerEntry("other", "前日の予定", 20_796, 720))
                assertEquals(-1L, dao.insert(PlannerEntry("task", "書類を出す", 20_797, null)))
                assertEquals(listOf("other", "early", "late", "task"), dao.observeAll().first().map { it.id })
                dao.toggleCompletion("task")
                assertEquals(1, dao.edit("task", "書類を郵送", 20_798, 660))
                assertEquals(1, dao.delete("other"))
            }
            withDatabase(context, name) { db ->
                val dao = db.planner()
                val saved = dao.observeAll().first()
                assertEquals(listOf("early", "late", "task"), saved.map { it.id })
                assertEquals(PlannerEntry("task", "書類を郵送", 20_798, 660, true), saved.last())
                assertTrue(saved.last().completed)
                dao.toggleCompletion("task")
                assertFalse(dao.observeAll().first().last().completed)
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun onlyAChangeToReminderOrTimeResetsTheDeliveryState() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}.db"
        try {
            withDatabase(context, name) { db ->
                val dao = db.planner()
                dao.insert(PlannerEntry("task", "歯医者", 20_797, 900, remind = true))
                assertEquals(listOf("task"), dao.pendingReminders().map { it.id })
                dao.markReminderSent("task")
                dao.edit("task", "通院", 20_797, 900, remind = true)
                assertTrue(dao.pendingReminders().isEmpty())
                dao.edit("task", "通院", 20_797, 930, remind = true)
                assertEquals(930, dao.pendingReminders().single().minuteOfDay)
                dao.toggleCompletion("task")
                assertTrue(dao.pendingReminders().isEmpty())
                dao.toggleCompletion("task")
                assertEquals(1, dao.pendingReminders().size)
                dao.delete("task")
                assertTrue(dao.pendingReminders().isEmpty())
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun backupRestoresMissingEntriesWithoutReplacingExistingData() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}.db"
        val file = File.createTempFile("hiyori-backup-", ".json", context.cacheDir)
        try {
            withDatabase(context, name) { db ->
                val dao = db.planner()
                val timed = PlannerEntry("first", "歯医者", 20_797, 900, remind = true)
                val task = PlannerEntry(
                    "second", "泊まりの予定", 20_798, 1_200, completed = true, endMinute = 540, endDay = 20_801,
                )
                dao.insertAll(listOf(timed, task))
                val backup = PlannerBackup(context.contentResolver, db)
                val uri = Uri.fromFile(file)
                assertEquals(BackupCount(2, initialFolders.size), backup.export(uri))
                assertEquals(listOf(timed, task), decodeBackup(file.readText()).entries)
                dao.edit("first", "変更後の予定", 20_797, 930)
                dao.delete("second")
                assertEquals(BackupCount(1, 0), backup.restore(uri))
                assertEquals(BackupCount(0, 0), backup.restore(uri))
                val restored = dao.observeAll().first()
                assertEquals(listOf(timed.copy(title = "変更後の予定", minuteOfDay = 930, remind = false), task), restored)
                file.writeText(encodeBackup(PlannerBackupData(listOf(timed, task.copy(minuteOfDay = 1440)), emptyList())))
                assertTrue(runCatching { backup.restore(uri) }.isFailure)
                assertEquals(restored, dao.observeAll().first())
            }
        } finally {
            file.delete()
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun deadlineOrderHolidayCoverageAndLegacyBackups() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}.db"
        try {
            withDatabase(context, name) { db ->
                val dao = db.planner()
                val soon = PlannerEntry("soon", "今日が締切", null, null, deadline = 20_797, category = "work")
                val overdue = PlannerEntry("over", "前日に締切", 20_798, 900, deadline = 20_796, endMinute = 960)
                dao.insertAll(listOf(soon, overdue, overdue.copy(id = "done", completed = true)))
                assertEquals(listOf(overdue, soon), dao.upcomingDeadlines(7))
                val snapshot = PlannerBackupData(listOf(soon, overdue), initialFolders)
                assertEquals(snapshot, decodeBackup(encodeBackup(snapshot)))
                val legacy = """{"format":"hiyori","version":1,"entries":[{"id":"v2","title":"引き継ぎ","day":20797,
                    "minute":900,"completed":true,"remind":true,"reminderSent":true}]}"""
                assertEquals(PlannerEntry("v2", "引き継ぎ", 20_797, 900, true, true, true), decodeBackup(legacy).entries.single())
            }
            val holidays = (context.applicationContext as PlannerApplication).holidays
            assertEquals("振替休日", holidays[java.time.LocalDate.of(2027, 3, 22).toEpochDay()])
            assertEquals("国民の休日", holidays[java.time.LocalDate.of(2026, 9, 22).toEpochDay()])
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun hierarchySurvivesBackupAndCannotCreateCyclesOrDeleteTasks() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}.db"
        val file = File.createTempFile("hiyori-folders-", ".json", context.cacheDir)
        try {
            withDatabase(context, name) { db ->
                val store = PlannerFolderStore(db)
                val assignments = store.save(null, "課題", "school", null)
                val math = store.save(null, "数学", assignments.id, null)
                val classwork = PlannerEntry("math-page", "問題集", null, null, deadline = 20_999, category = math.id)
                store.placeTask(math.id) { db.planner().insert(classwork) }
                val tree = FolderTree(db.folders().all())
                assertEquals("学校 / 課題 / 数学", tree.breadcrumb(math.id))
                assertEquals(FolderColor.BLUE, tree.color(math.id))
                assertTrue(runCatching { store.save(assignments.id, "課題", math.id, null) }.exceptionOrNull() is FolderFailure)
                assertTrue(runCatching { store.delete(math.id) }.exceptionOrNull() is FolderFailure)
                assertTrue(runCatching { store.save(null, "数学", assignments.id, null) }.exceptionOrNull() is FolderFailure)
                val backup = PlannerBackup(context.contentResolver, db)
                val uri = Uri.fromFile(file)
                assertEquals(BackupCount(1, initialFolders.size + 2), backup.export(uri))
                db.planner().delete(classwork.id)
                store.delete(math.id)
                store.delete(assignments.id)
                assertEquals(BackupCount(1, 2), backup.restore(uri))
                assertEquals(classwork, db.planner().find(classwork.id))
                assertEquals("学校 / 課題 / 数学", FolderTree(db.folders().all()).breadcrumb(math.id))
            }
        } finally {
            file.delete()
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun calendarImportPreservesEditsAndMetadataOnReimport() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}.db"
        val file = File.createTempFile("hiyori-calendar-", ".ics", context.cacheDir)
        try {
            file.writeText("""
                BEGIN:VCALENDAR
                X-WR-CALNAME:移行
                BEGIN:VEVENT
                UID:import-test@example
                DTSTART;VALUE=DATE:20261206
                DTEND;VALUE=DATE:20261209
                SUMMARY:移行した予定
                DESCRIPTION:持参するもの
                LOCATION:東京
                END:VEVENT
                END:VCALENDAR
            """.trimIndent())
            withDatabase(context, name) { db ->
                val dao = db.planner()
                val import = CalendarImport(context.contentResolver, db)
                val src = import.read(Uri.fromFile(file))
                val start = java.time.LocalDate.of(2026, 12, 1)
                val preview = import.preview(src, start, start.withDayOfMonth(31))
                val item = preview.rows.single()
                assertEquals(1, import.save(preview, "school"))
                assertEquals(0, import.save(preview, "school"))
                assertEquals("東京", dao.find(item.id)?.location)
                assertEquals("持参するもの", dao.find(item.id)?.notes)
                dao.edit(item.id, "修正済み", item.day, item.minuteOfDay, category = "school",
                    endDay = item.endDay, notes = item.notes, location = item.location)
                val duplicate = import.preview(src, start, start.withDayOfMonth(31))
                assertEquals(1, duplicate.duplicates)
                assertTrue(duplicate.rows.isEmpty())
                assertEquals("修正済み", dao.find(item.id)?.title)
                val snapshot = PlannerBackupData(dao.observeAll().first(), initialFolders)
                assertEquals(snapshot, decodeBackup(encodeBackup(snapshot)))
            }
        } finally {
            file.delete()
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun customColorsAndHiyoriPackageImportPersistWithDuplicateControls() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}.db"
        val hiyoriFile = File.createTempFile("schedule-", ".hiyori", context.cacheDir)
        try {
            hiyoriFile.writeText("""
                {
                  "format": "hiyori-import",
                  "folders": [
                    { "path": "大学/ゼミ", "color": "#2a9d8f", "colorName": "ゼミ色" }
                  ],
                  "items": [
                    { "uid": "ev-1", "type": "event", "title": "発表会", "date": "2026-12-18", "endDate": "2026-12-19", "folder": "大学/ゼミ" },
                    { "uid": "tk-1", "type": "task", "title": "スライド提出", "deadline": "2026-12-17", "folder": "大学/ゼミ" }
                  ]
                }
            """.trimIndent())
            withDatabase(context, name) { db ->
                val store = PlannerFolderStore(db)
                val importer = HiyoriPackageImporter(context.contentResolver, db, store)
                val pkg = importer.readAndAnalyze(Uri.fromFile(hiyoriFile))
                assertEquals(2, pkg.items.size)
                assertTrue(pkg.items.none { it.duplicate })

                val firstSummary = importer.importSelected(pkg, pkg.items.indices.toSet(), null, HiyoriDuplicateMode.SKIP)
                assertEquals(1, firstSummary.addedEvents)
                assertEquals(1, firstSummary.addedTasks)
                assertEquals(2, firstSummary.createdFolders)
                assertEquals(listOf(CustomColor("#2A9D8F", "ゼミ色")), db.customColors().all())

                val reanalyzed = importer.readAndAnalyze(Uri.fromFile(hiyoriFile))
                assertTrue(reanalyzed.items.all { it.duplicate })
                val skippedSummary = importer.importSelected(reanalyzed, reanalyzed.items.indices.toSet(), null, HiyoriDuplicateMode.SKIP)
                assertEquals(0, skippedSummary.totalImported)
                assertEquals(2, skippedSummary.skippedDuplicates)
            }
        } finally {
            hiyoriFile.delete()
            context.deleteDatabase(name)
        }
        Unit
    }

    private suspend fun withDatabase(
        context: Context,
        name: String,
        useDatabase: suspend (PlannerDatabase) -> Unit,
    ) {
        val database = Room.databaseBuilder(context, PlannerDatabase::class.java, name)
            .addCallback(PlannerDatabase.seedOnCreate).build()
        try {
            useDatabase(database)
        } finally {
            database.close()
        }
    }
}
