package jp.hiyori.planner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HiyoriPackageImportTest {
    @Test
    fun parsesJsonPackageWithEventsTasksMultiDayFoldersAndCustomColors() {
        val source = """
            {
              "format": "hiyori-import",
              "version": 1,
              "folders": [
                { "path": "大学/情報工学", "color": "#2a9d8f", "colorName": "情報" }
              ],
              "items": [
                {
                  "type": "event",
                  "title": "アルゴリズム講義",
                  "date": "2026-12-10",
                  "startTime": "10:30",
                  "endTime": "12:00",
                  "folder": "大学/情報工学",
                  "location": "201教室",
                  "notes": "PC持参",
                  "remind": true
                },
                {
                  "type": "event",
                  "title": "集中ゼミ",
                  "date": "2026-12-15",
                  "endDate": "2026-12-17",
                  "folder": "大学/情報工学"
                },
                {
                  "type": "task",
                  "title": "最終レポート提出",
                  "deadline": "2026-12-20",
                  "time": "17:00",
                  "folder": "大学/情報工学",
                  "color": "#e76f51",
                  "remind": true
                }
              ]
            }
        """.trimIndent()

        val pkg = parseHiyoriPackage(source, "semester.hiyori")
        assertEquals("semester.hiyori", pkg.fileName)
        assertEquals(0, pkg.skippedCount)
        assertEquals(1, pkg.folders.size)
        assertEquals("#2A9D8F", pkg.folders.single().colorKey)
        assertEquals(3, pkg.items.size)

        val lecture = pkg.items[0].entry
        assertFalse(lecture.isTask)
        assertEquals(LocalDate.of(2026, 12, 10).toEpochDay(), lecture.day)
        assertEquals(630, lecture.minuteOfDay)
        assertEquals(720, lecture.endMinute)
        assertEquals("201教室", lecture.location)
        assertEquals("PC持参", lecture.notes)
        assertTrue(lecture.remind)

        val seminar = pkg.items[1].entry
        assertFalse(seminar.isTask)
        assertEquals(LocalDate.of(2026, 12, 15).toEpochDay(), seminar.day)
        assertEquals(LocalDate.of(2026, 12, 17).toEpochDay(), seminar.endDay)
        assertTrue(seminar.isMultiDayEvent)

        val report = pkg.items[2]
        assertTrue(report.entry.isTask)
        assertNull(report.entry.day)
        assertEquals(LocalDate.of(2026, 12, 20).toEpochDay(), report.entry.deadline)
        assertEquals(1020, report.entry.minuteOfDay)
        assertEquals("#E76F51", report.folderColor)

        // Stable IDs for duplicate detection on re-import
        val reparsed = parseHiyoriPackage(source, "semester.hiyori")
        assertEquals(pkg.items.map { it.entry.id }, reparsed.items.map { it.entry.id })
    }

    @Test
    fun parsesCsvTabularHiyoriAndInfersTaskFromDeadline() {
        val csv = """
            # 画像から抽出したスケジュール
            種別,タイトル,日付,終了日,締切,開始時刻,終了時刻,フォルダ,色,メモ
            予定,バイト,2026/12/12,,,18:00,22:00,仕事,緑,シフト確定
            タスク,数学プリント,,,,16:30,,学校/数学,#457B9D,p.24-28
            ,期末課題,,,2026-12-25,,,学校/情報,,PDF提出
        """.trimIndent()

        val pkg = parseHiyoriPackage(csv, "shift.hiyori")
        assertEquals(0, pkg.skippedCount)
        assertEquals(3, pkg.items.size)

        val work = pkg.items[0]
        assertFalse(work.entry.isTask)
        assertEquals("green", work.folderColor)
        assertEquals(1080, work.entry.minuteOfDay)
        assertEquals(1320, work.entry.endMinute)

        val math = pkg.items[1]
        assertTrue(math.entry.isTask)
        assertNull(math.entry.deadline)
        assertNull(math.entry.minuteOfDay)
        assertEquals("#457B9D", math.folderColor)

        val finalTask = pkg.items[2]
        assertTrue(finalTask.entry.isTask)
        assertEquals(LocalDate.of(2026, 12, 25).toEpochDay(), finalTask.entry.deadline)
    }

    @Test
    fun skipsInvalidItemsWhileKeepingValidOnesAndRejectsFullBackupJson() {
        val partial = """
            [
              { "type": "event", "title": "正常な予定", "date": "2026-12-08" },
              { "type": "event", "title": "日付逆転", "date": "2026-12-10", "endDate": "2026-12-09" },
              { "type": "task", "title": "" }
            ]
        """.trimIndent()

        val pkg = parseHiyoriPackage(partial)
        assertEquals(1, pkg.items.size)
        assertEquals("正常な予定", pkg.items.single().entry.title)
        assertEquals(2, pkg.skippedCount)

        val backupJson = """{"format":"hiyori","version":6,"entries":[],"folders":[]}"""
        assertTrue(runCatching { parseHiyoriPackage(backupJson) }.isFailure)
    }
}
