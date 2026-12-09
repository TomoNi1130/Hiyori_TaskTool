package jp.hiyori.planner

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CalendarImportTest {
    private val zone = ZoneId.of("Asia/Tokyo")

    @Test
    fun readsAZipAndHandlesAllDayRangesAndTimeZones() = runBlocking {
        val second = """
            BEGIN:VCALENDAR
            X-WR-CALNAME:仕事
            BEGIN:VEVENT
            UID:meeting@example
            DTSTART:20261206T160000Z
            DTEND:20261206T170000Z
            SUMMARY:会議
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            listOf("Takeout/Calendar/school.ics" to allDayCalendar, "job.ics" to second).forEach { (file, content) ->
                zip.putNextEntry(ZipEntry(file))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        val sources = readCalendarSources(ByteArrayInputStream(output.toByteArray()), "Takeout.zip")
        assertEquals(listOf("学校", "仕事"), sources.map { it.name })
        val preview = expandCalendar(sources, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), zone)
        assertEquals(0, preview.skipped)
        val trip = preview.rows.single { it.title == "旅行" }
        assertEquals(LocalDate.of(2026, 12, 4).toEpochDay(), trip.day)
        assertEquals(LocalDate.of(2026, 12, 6).toEpochDay(), trip.endDay)
        assertEquals("東京, 日本", trip.location)
        assertEquals("1行目\n2行目", trip.notes)
        val meeting = preview.rows.single { it.title == "会議" }
        assertEquals(LocalDate.of(2026, 12, 7).toEpochDay(), meeting.day)
        assertEquals(60, meeting.minuteOfDay)
        assertEquals(120, meeting.endMinute)
        val overlap = expandCalendar(sources.take(1), LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 6), zone)
        assertEquals(trip, overlap.rows.single())
    }

    @Test
    fun expandsRecurrencesWithDeletedAndMovedInstances() = runBlocking {
        val source = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:series@example
            DTSTART;TZID=Asia/Tokyo:20261201T130000
            DTEND;TZID=Asia/Tokyo:20261201T140000
            RRULE:FREQ=WEEKLY;COUNT=4;BYDAY=TU
            EXDATE;TZID=Asia/Tokyo:20261208T130000
            SUMMARY:講義
            END:VEVENT
            BEGIN:VEVENT
            UID:series@example
            RECURRENCE-ID;TZID=Asia/Tokyo:20261215T130000
            DTSTART;TZID=Asia/Tokyo:20261217T160000
            SUMMARY:講義の振替
            END:VEVENT
            BEGIN:VEVENT
            UID:series@example
            RECURRENCE-ID;TZID=Asia/Tokyo:20261222T130000
            STATUS:CANCELLED
            END:VEVENT
            BEGIN:VEVENT
            UID:unsupported@example
            DTSTART:20261201T090000Z
            RRULE:FREQ=MONTHLY;BYSETPOS=-1;BYDAY=MO
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val sources = readCalendarSources(source.byteInputStream(), "schedule.ics")
        val first = LocalDate.of(2026, 12, 1)
        val preview = expandCalendar(sources + sources, first, first.withDayOfMonth(31), zone)
        assertEquals(2, preview.rows.size)
        assertEquals(2, preview.duplicates)
        assertEquals(2, preview.skipped)
        val moved = preview.rows.single { it.title == "講義の振替" }
        assertEquals(first.withDayOfMonth(17).toEpochDay(), moved.day)
        assertEquals(960, moved.minuteOfDay)
        assertEquals(1020, moved.endMinute)
        val again = expandCalendar(sources, first, first.withDayOfMonth(31), zone)
        assertEquals(preview.rows.map { it.id }, again.rows.map { it.id })
    }

    @Test
    fun anEventEndingAtMidnightDoesNotOccupyTheNextDay() = runBlocking {
        val source = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:midnight@example
            DTSTART;TZID=Asia/Tokyo:20261206T230000
            DTEND;TZID=Asia/Tokyo:20261207T000000
            SUMMARY:深夜の予定
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val sources = readCalendarSources(source.byteInputStream(), "midnight.ics")
        val first = LocalDate.of(2026, 12, 6)
        val next = first.plusDays(1)
        val rows = expandCalendar(sources, first, next, zone).rows
        assertEquals(0, rows.single().endMinute)
        assertEquals(rows, CalendarEntries(rows).on(first.toEpochDay()))
        assertTrue(CalendarEntries(rows).on(next.toEpochDay()).isEmpty())
        assertTrue(expandCalendar(sources, next, next, zone).rows.isEmpty())
    }

    @Test
    fun rejectsFilesThatAreNotCalendars() {
        assertTrue(runCatching { readCalendarSources("{}".byteInputStream(), "backup.json") }.isFailure)
    }
}

private val allDayCalendar = """
    BEGIN:VCALENDAR
    X-WR-CALNAME:学校
    BEGIN:VEVENT
    UID:trip@example
    DTSTART;VALUE=DATE:20261204
    DTEND;VALUE=DATE:20261207
    SUMMARY:旅
     行
    LOCATION:東京\, 日本
    DESCRIPTION:1行目\n2行目
    END:VEVENT
    END:VCALENDAR
""".trimIndent()
