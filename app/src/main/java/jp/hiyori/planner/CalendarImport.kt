package jp.hiyori.planner

import android.content.ContentResolver
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

private const val maxCalendarBytes = 24 * 1024 * 1024
private const val maxImportEntries = 30_000
private val dateFormat = DateTimeFormatter.BASIC_ISO_DATE
private val dateTimeFormat = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss", Locale.ROOT)
    .withResolverStyle(java.time.format.ResolverStyle.STRICT)

internal data class CalendarSource(val name: String, val events: List<CalendarEvent>)
internal data class CalendarProperty(val parameters: Map<String, String>, val value: String)
internal typealias CalendarEvent = Map<String, List<CalendarProperty>>

internal class CalendarImport(private val files: ContentResolver, private val database: PlannerDatabase) {
    suspend fun read(uri: Uri): List<CalendarSource> = withContext(Dispatchers.IO) {
        checkNotNull(files.openInputStream(uri)).use { readCalendarSources(it, uri.lastPathSegment.orEmpty()) }
    }

    suspend fun preview(
        sources: List<CalendarSource>, start: LocalDate, end: LocalDate,
    ): CalendarImportPreview = withContext(Dispatchers.Default) {
        expandCalendar(sources, start, end, ZoneId.systemDefault()).let { preview ->
            val existing = preview.rows.map(PlannerEntry::id).chunked(500)
                .flatMap { database.planner().existingIds(it) }.toSet()
            preview.copy(rows = preview.rows.filterNot { it.id in existing }, duplicates = preview.duplicates + existing.size)
        }
    }

    suspend fun save(preview: CalendarImportPreview, folder: String): Int = database.withTransaction {
        if (folder.isNotEmpty() && !database.folders().exists(folder)) throw FolderFailure("移行先を選び直してください。")
        database.planner().insertAll(preview.rows.map { it.copy(category = folder) }).count { it != -1L }
    }
}

internal data class CalendarImportPreview(
    val rows: List<PlannerEntry>,
    val duplicates: Int,
    val skipped: Int,
)

internal fun readCalendarSources(input: InputStream, fallback: String): List<CalendarSource> {
    val stream = input.buffered()
    stream.mark(4)
    val zip = stream.read() == 'P'.code && stream.read() == 'K'.code
    stream.reset()
    var bytesLeft = maxCalendarBytes
    if (!zip) return listOf(parseCalendar(stream.readCalendarBytes(bytesLeft), fallback))
    return ZipInputStream(stream).use { archive ->
        buildList {
            var entries = 0
            while (true) {
                val entry = archive.nextEntry ?: break
                require(++entries <= 1024)
                val bytes = archive.readCalendarBytes(bytesLeft)
                bytesLeft -= bytes.size
                if (!entry.isDirectory && entry.name.endsWith(".ics", ignoreCase = true)) {
                    add(parseCalendar(bytes, entry.name.substringAfterLast('/')))
                }
            }
        }.also { require(it.isNotEmpty()) }
    }
}

private fun InputStream.readCalendarBytes(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) return output.toByteArray()
        require(output.size() + count <= limit)
        output.write(buffer, 0, count)
    }
}

private fun parseCalendar(bytes: ByteArray, fallback: String): CalendarSource {
    val text = bytes.toString(Charsets.ISO_8859_1).replace(Regex("\\r?\\n[ \\t]"), "")
        .toByteArray(Charsets.ISO_8859_1).toString(Charsets.UTF_8).removePrefix("\uFEFF")
    val events = mutableListOf<CalendarEvent>()
    val stack = ArrayDeque<String>()
    var fields = mutableMapOf<String, MutableList<CalendarProperty>>()
    var name = fallback.substringAfterLast('/').removeSuffix(".ics").ifBlank { "カレンダー" }
    var seen = false
    text.lineSequence().filter { it.isNotBlank() }.forEach { line ->
        var quoted = false
        val separator = line.indexOfFirst { char ->
            if (char == '"') quoted = !quoted
            char == ':' && !quoted
        }
        if (separator < 0) return@forEach
        val header = line.substring(0, separator).split(';')
        val key = header.first().uppercase(Locale.ROOT)
        val value = line.substring(separator + 1)
        when {
            key == "BEGIN" -> {
                val component = value.uppercase(Locale.ROOT)
                if (stack.isEmpty()) {
                    require(component == "VCALENDAR")
                    seen = true
                }
                stack.addLast(component)
                if (component == "VEVENT") fields = mutableMapOf()
            }
            key == "END" -> {
                val component = stack.removeLast()
                require(component == value.uppercase(Locale.ROOT))
                if (component == "VEVENT") {
                    require(events.size < maxImportEntries)
                    events += fields
                }
            }
            stack.size == 1 && key == "X-WR-CALNAME" -> name = unescapeCalendar(value).ifBlank { name }
            stack.lastOrNull() == "VEVENT" -> {
                val params = header.drop(1).mapNotNull {
                    val index = it.indexOf('=')
                    if (index < 0) null else it.substring(0, index).uppercase(Locale.ROOT) to it.substring(index + 1).trim('"')
                }.toMap()
                fields.getOrPut(key, ::mutableListOf) += CalendarProperty(params, value)
            }
        }
    }
    require(seen && stack.isEmpty())
    return CalendarSource(name, events)
}

private fun unescapeCalendar(value: String): String = Regex("\\\\([nN,;\\\\])").replace(value) { match ->
    when (val value = match.groupValues[1]) {
        "n", "N" -> "\n"
        else -> value
    }
}

private fun CalendarEvent.prop(name: String): CalendarProperty? = get(name)?.firstOrNull()
private fun CalendarEvent.uid(): String? = prop("UID")?.value?.takeIf(String::isNotBlank)
private fun CalendarEvent.cancelled(): Boolean = prop("STATUS")?.value.equals("CANCELLED", true)

private data class EventTime(val local: LocalDateTime, val zone: ZoneId?, val allDay: Boolean) {
    fun key(): String = if (allDay) local.toLocalDate().toString()
        else zone?.let { local.atZone(it).toInstant().toString() } ?: local.toString()

    fun on(date: LocalDate): EventTime = copy(local = date.atTime(local.toLocalTime()))
    fun atDevice(zone: ZoneId): LocalDateTime =
        if (this.zone == null) local else local.atZone(this.zone).withZoneSameInstant(zone).toLocalDateTime()
}

private fun CalendarProperty.time(raw: String = value, fallback: ZoneId? = null): EventTime {
    if (raw.length == 8) return EventTime(LocalDate.parse(raw, dateFormat).atStartOfDay(), null, true)
    val utc = raw.endsWith("Z")
    val zone = if (utc) ZoneOffset.UTC else parameters["TZID"]?.let(ZoneId::of) ?: fallback
    return EventTime(LocalDateTime.parse(raw.removeSuffix("Z"), dateTimeFormat), zone, false)
}

private data class EventLength(val days: Long, val time: Duration?)

private fun CalendarEvent.length(start: EventTime): EventLength {
    val end = prop("DTEND")?.time(fallback = start.zone)
    require(end == null || end.allDay == start.allDay)
    val duration = prop("DURATION")?.value?.let { raw ->
        if (raw.endsWith("W")) Duration.ofDays(raw.removePrefix("P").removeSuffix("W").toLong() * 7)
        else Duration.parse(raw)
    }
    require(duration == null || !duration.isNegative)
    if (start.allDay) {
        require(duration == null || duration.seconds % 86_400 == 0L)
        val days = end?.let { ChronoUnit.DAYS.between(start.local, it.local) } ?: duration?.toDays() ?: 1L
        require(days >= 1)
        return EventLength(days, null)
    }
    val minutes = end?.let {
        if (it.zone != null && start.zone != null) Duration.between(start.local.atZone(start.zone), it.local.atZone(it.zone))
        else Duration.between(start.local, it.local)
    } ?: duration
    require(minutes == null || !minutes.isNegative)
    return EventLength(0, minutes)
}

private fun makeEntry(
    uid: String, instance: String?, event: CalendarEvent, start: EventTime, length: EventLength, zone: ZoneId,
    master: CalendarEvent = event,
): PlannerEntry {
    val first = start.atDevice(zone)
    val last = if (start.allDay) first.plusDays(length.days - 1)
    else length.time?.let {
        if (start.zone != null) start.local.atZone(start.zone).plus(it).withZoneSameInstant(zone).toLocalDateTime()
        else first.plus(it)
    }
    val day = first.toLocalDate().toEpochDay()
    val minute = if (start.allDay) null else first.hour * 60 + first.minute
    val endDay = last?.toLocalDate()?.toEpochDay()?.takeIf { it > day }
    val endMinute = last?.let { it.hour * 60 + it.minute }
        ?.takeIf { minute != null && (endDay != null || it > minute) }
    fun text(name: String) = (event.prop(name) ?: master.prop(name))?.value?.let(::unescapeCalendar)?.takeIf(String::isNotBlank)
    return PlannerEntry(
        id = "calendar-" + UUID.nameUUIDFromBytes((uid + "\u0000" + instance.orEmpty()).toByteArray()),
        title = text("SUMMARY") ?: "無題の予定",
        day = day, minuteOfDay = minute, endDay = endDay, endMinute = endMinute,
        notes = text("DESCRIPTION"), location = text("LOCATION"),
    )
}

internal suspend fun expandCalendar(
    sources: List<CalendarSource>, start: LocalDate, end: LocalDate, zone: ZoneId,
): CalendarImportPreview {
    require(!end.isBefore(start) && ChronoUnit.YEARS.between(start, end) < 11)
    val firstDay = start.toEpochDay()
    val lastDay = end.toEpochDay()
    val imported = linkedMapOf<String, PlannerEntry>()
    var skipped = 0
    var duplicates = 0
    for (source in sources) {
        val (identified, unknown) = source.events.partition { it.uid() != null }
        skipped += unknown.size
        for ((uid, group) in identified.groupBy { checkNotNull(it.uid()) }) {
            coroutineContext.ensureActive()
            try {
                for (entry in expandSeries(uid, group, start, end, zone)) {
                    if (entry.day!! > lastDay || checkNotNull(entry.lastScheduledDay) < firstDay) continue
                    if (imported.putIfAbsent(entry.id, entry) != null) duplicates++
                    require(imported.size <= maxImportEntries)
                }
            } catch (error: IllegalArgumentException) {
                if (imported.size > maxImportEntries) throw error
                skipped += group.size
            } catch (_: java.time.DateTimeException) {
                skipped += group.size
            } catch (_: ArithmeticException) {
                skipped += group.size
            }
        }
    }
    return CalendarImportPreview(imported.values.toList(), duplicates, skipped)
}

private fun expandSeries(
    uid: String, group: List<CalendarEvent>, start: LocalDate, end: LocalDate, zone: ZoneId,
): List<PlannerEntry> {
    fun latest(events: List<CalendarEvent>) = events.maxWithOrNull(compareBy(
        { it.prop("SEQUENCE")?.value?.toIntOrNull() ?: 0 },
        { it.prop("LAST-MODIFIED")?.value ?: it.prop("DTSTAMP")?.value.orEmpty() },
    ))
    val masters = group.filter { it.prop("RECURRENCE-ID") == null }
    val master = latest(masters) ?: emptyMap()
    if (master.cancelled()) return emptyList()
    val first = master.prop("DTSTART")?.time()
    require(masters.isEmpty() || first != null)
    val duration = first?.let { master.length(it) }
    require(master["RRULE"].orEmpty().size <= 1 && master["EXRULE"].isNullOrEmpty())
    val rule = master.prop("RRULE")
    val additions = master["RDATE"].orEmpty()
    val exclusions = master["EXDATE"].orEmpty()
    val exceptions = group.filter { it.prop("RECURRENCE-ID") != null }
        .groupBy { event ->
            val original = checkNotNull(event.prop("RECURRENCE-ID"))
            require("RANGE" !in original.parameters)
            original.time(fallback = first?.zone).key()
        }.mapValues { (_, candidates) -> checkNotNull(latest(candidates)) }
    if (first != null && rule == null && additions.isEmpty() && exclusions.isEmpty() && exceptions.isEmpty()) {
        return listOf(makeEntry(uid, null, master, first, checkNotNull(duration), zone))
    }
    val excluded = exclusions.flatMap { property -> property.value.split(',').map { property.time(it, first?.zone).key() } }.toSet()
    return buildList {
        if (first != null && duration != null) {
            val earliest = start.minusDays((duration.days + (duration.time?.toDays() ?: 0L)).coerceAtMost(366_000) + 2)
            val starts = if (rule == null) sequenceOf(first) else recurrence(first, rule.value, earliest, end.plusDays(2))
            val extra = additions.asSequence().flatMap { property -> property.value.split(',').asSequence()
                .map { property.time(it, first.zone) } }
            for (slot in (starts + extra).distinctBy(EventTime::key)) {
                val key = slot.key()
                if (key !in exceptions && key !in excluded) add(makeEntry(uid, key, master, slot, duration, zone))
                require(size <= maxImportEntries)
            }
        }
        exceptions.forEach { (key, event) ->
            if (!event.cancelled()) {
                val actual = requireNotNull(event.prop("DTSTART")).time(fallback = first?.zone)
                val length = if (event.prop("DTEND") != null || event.prop("DURATION") != null) event.length(actual)
                    else duration ?: event.length(actual)
                add(makeEntry(uid, key, event, actual, length, zone, master))
            }
        }
    }
}

private fun recurrence(first: EventTime, rule: String, from: LocalDate, through: LocalDate): Sequence<EventTime> = sequence {
    val fields = rule.uppercase(Locale.ROOT).split(';').associate {
        val pair = it.split('=', limit = 2)
        require(pair.size == 2)
        pair[0] to pair[1]
    }
    require(fields.keys.all { it in setOf("FREQ", "INTERVAL", "COUNT", "UNTIL", "BYDAY", "BYMONTHDAY", "BYMONTH", "WKST") })
    val freq = fields["FREQ"] ?: throw IllegalArgumentException("Missing frequency")
    require(freq in setOf("DAILY", "WEEKLY", "MONTHLY", "YEARLY"))
    val interval = fields["INTERVAL"]?.toLong() ?: 1L
    val count = fields["COUNT"]?.toInt()
    require(interval > 0 && (count == null || count > 0))
    val until = fields["UNTIL"]?.let { CalendarProperty(emptyMap(), it).time(fallback = first.zone) }
    val names = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    fun weekday(value: String): DayOfWeek = DayOfWeek.of(names.indexOf(value) + 1)
    val weekStart = fields["WKST"]?.let(::weekday) ?: DayOfWeek.MONDAY
    val days = fields["BYDAY"]?.split(',')?.map { weekday(it.takeLast(2)) to it.dropLast(2).ifEmpty { "0" }.toInt() }.orEmpty()
    val dates = fields["BYMONTHDAY"]?.split(',')?.map(String::toInt).orEmpty()
    val months = fields["BYMONTH"]?.split(',')?.map(String::toInt).orEmpty()
    require(months.all { it in 1..12 } && dates.all { it in -31..31 && it != 0 })
    require(days.all { (_, ordinal) -> ordinal in -5..5 && (ordinal == 0 || freq == "MONTHLY" || (freq == "YEARLY" && months.isNotEmpty())) })
    val initial = first.local.toLocalDate()
    val firstWeek = initial.minusDays(((initial.dayOfWeek.value - weekStart.value + 7) % 7).toLong())
    var date = if (count != null) initial else maxOf(initial, from)
    require(ChronoUnit.DAYS.between(date, through) <= 146_400)
    var emitted = 0
    while (!date.isAfter(through) && (count == null || emitted < count)) {
        val daysSince = ChronoUnit.DAYS.between(initial, date)
        val matchesFrequency = when (freq) {
            "DAILY" -> daysSince % interval == 0L
            "WEEKLY" -> ChronoUnit.WEEKS.between(firstWeek, date) % interval == 0L &&
                (days.isNotEmpty() || date.dayOfWeek == initial.dayOfWeek)
            "MONTHLY" -> ChronoUnit.MONTHS.between(initial.withDayOfMonth(1), date.withDayOfMonth(1)) % interval == 0L &&
                (days.isNotEmpty() || dates.isNotEmpty() || date.dayOfMonth == initial.dayOfMonth)
            else -> (date.year - initial.year) % interval == 0L &&
                (months.isNotEmpty() || dates.isNotEmpty() || days.isNotEmpty() || date.month == initial.month) &&
                (days.isNotEmpty() || dates.isNotEmpty() || date.dayOfMonth == initial.dayOfMonth)
        }
        val matchesDay = days.isEmpty() || days.any { (weekday, ordinal) ->
            date.dayOfWeek == weekday && (ordinal == 0 ||
                (ordinal > 0 && ordinal == (date.dayOfMonth - 1) / 7 + 1) ||
                (ordinal < 0 && ordinal == -(date.lengthOfMonth() - date.dayOfMonth) / 7 - 1))
        }
        val matchesDate = dates.isEmpty() || date.dayOfMonth in dates ||
            date.dayOfMonth - date.lengthOfMonth() - 1 in dates
        val occurrence = first.on(date)
        if (until != null) {
            val expired = if (until.allDay) date.isAfter(until.local.toLocalDate())
            else if (until.zone != null && occurrence.zone != null)
                occurrence.local.atZone(occurrence.zone).toInstant().isAfter(until.local.atZone(until.zone).toInstant())
            else occurrence.local.isAfter(until.local)
            if (expired) break
        }
        if (date == initial || matchesFrequency && matchesDay && matchesDate && (months.isEmpty() || date.monthValue in months)) {
            emitted++
            if (!date.isBefore(from)) yield(occurrence)
        }
        date = date.plusDays(1)
    }
}
