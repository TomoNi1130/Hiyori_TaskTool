package jp.hiyori.planner

import android.app.Application
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Entity(tableName = "entries", indices = [Index("day"), Index("deadline")])
data class PlannerEntry(
    @PrimaryKey val id: String,
    val title: String,
    val day: Long?,
    val minuteOfDay: Int?,
    val completed: Boolean = false,
    @ColumnInfo(defaultValue = "0") val remind: Boolean = false,
    @ColumnInfo(defaultValue = "0") val reminderSent: Boolean = false,
    val deadline: Long? = null,
    @ColumnInfo(defaultValue = "''") val category: String = "",
    val endMinute: Int? = null,
    val endDay: Long? = null,
    val notes: String? = null,
    val location: String? = null,
    @ColumnInfo(defaultValue = "0") val isTask: Boolean = false,
)

@Dao
interface PlannerDao {
    @Query("""
        SELECT * FROM entries
        ORDER BY COALESCE(day, deadline) IS NULL, COALESCE(day, deadline), minuteOfDay IS NULL, minuteOfDay, rowid
    """)
    fun observeAll(): Flow<List<PlannerEntry>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: PlannerEntry): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entries: List<PlannerEntry>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<PlannerEntry>)

    @Query("""
        UPDATE entries
        SET title = :title, day = :day, minuteOfDay = :minute, remind = :remind,
            deadline = :deadline, category = :category, endMinute = :endMinute, endDay = :endDay,
            notes = :notes, location = :location, isTask = :isTask,
            reminderSent = CASE
                WHEN day IS :day AND deadline IS :deadline AND isTask = :isTask
                    AND minuteOfDay IS :minute AND remind = :remind THEN reminderSent
                ELSE 0
            END
        WHERE id = :id
    """)
    suspend fun edit(
        id: String, title: String, day: Long?, minute: Int?, remind: Boolean = false,
        deadline: Long? = null, category: String = "", endMinute: Int? = null, endDay: Long? = null,
        notes: String? = null, location: String? = null, isTask: Boolean = false,
    ): Int

    @Query("""
        UPDATE entries
        SET day = :day, minuteOfDay = :minute, endMinute = :end, endDay = :endDay,
            deadline = :deadline, remind = :remind, reminderSent = :sent
        WHERE id = :id AND day IS :oldDay AND minuteOfDay IS :oldMinute AND endMinute IS :oldEnd
            AND endDay IS :oldEndDay AND deadline IS :oldDeadline
            AND remind = :oldRemind AND reminderSent = :oldSent
    """)
    suspend fun moveSchedule(
        id: String, day: Long?, minute: Int?, end: Int?, endDay: Long?, deadline: Long?, remind: Boolean, sent: Boolean,
        oldDay: Long?, oldMinute: Int?, oldEnd: Int?, oldEndDay: Long?, oldDeadline: Long?, oldRemind: Boolean, oldSent: Boolean,
    ): Int

    @Query("""
        SELECT * FROM entries WHERE completed = 0 AND deadline IS NOT NULL
        ORDER BY deadline, id LIMIT :limit
    """)
    suspend fun upcomingDeadlines(limit: Int): List<PlannerEntry>

    @Query("UPDATE entries SET completed = NOT completed WHERE id = :id")
    suspend fun toggleCompletion(id: String)

    @Query("UPDATE entries SET completed = :completed WHERE id = :id AND completed = :expected")
    suspend fun setCompletion(id: String, expected: Boolean, completed: Boolean): Int

    @Query("DELETE FROM entries WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("SELECT id FROM entries WHERE id IN (:ids)")
    suspend fun existingIds(ids: List<String>): List<String>

    @Query("SELECT * FROM entries WHERE id = :id")
    suspend fun find(id: String): PlannerEntry?

    @Query("SELECT * FROM entries WHERE remind = 1 AND completed = 0 AND reminderSent = 0")
    suspend fun pendingReminders(): List<PlannerEntry>

    @Query("UPDATE entries SET reminderSent = 1 WHERE id = :id")
    suspend fun markReminderSent(id: String)
}

@Database(
    entities = [PlannerEntry::class, PlannerFolder::class, CustomColor::class],
    version = 7,
    exportSchema = true,
)
abstract class PlannerDatabase : RoomDatabase() {
    abstract fun planner(): PlannerDao
    abstract fun folders(): FolderDao
    abstract fun customColors(): CustomColorDao

    companion object {
        val migrateFromV1 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN remind INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE entries ADD COLUMN reminderSent INTEGER NOT NULL DEFAULT 0")
            }
        }
        val migrateFromV2 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE entries_v3 (
                        id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, day INTEGER,
                        minuteOfDay INTEGER, completed INTEGER NOT NULL,
                        remind INTEGER NOT NULL DEFAULT 0, reminderSent INTEGER NOT NULL DEFAULT 0,
                        deadline INTEGER, category TEXT NOT NULL DEFAULT '', endMinute INTEGER
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO entries_v3 (id, title, day, minuteOfDay, completed, remind, reminderSent)
                    SELECT id, title, day, minuteOfDay, completed, remind, reminderSent FROM entries ORDER BY rowid
                """.trimIndent())
                db.execSQL("DROP TABLE entries")
                db.execSQL("ALTER TABLE entries_v3 RENAME TO entries")
                db.execSQL("CREATE INDEX index_entries_day ON entries(day)")
                db.execSQL("CREATE INDEX index_entries_deadline ON entries(deadline)")
            }
        }
        val migrateFromV3 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE folders (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, parentId TEXT, colorKey TEXT)")
                db.execSQL("CREATE INDEX index_folders_parentId ON folders(parentId)")
                seedFolders(db)
            }
        }
        val migrateFromV4 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN endDay INTEGER")
            }
        }
        val migrateFromV5 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN notes TEXT")
                db.execSQL("ALTER TABLE entries ADD COLUMN location TEXT")
            }
        }
        val migrateFromV6 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN isTask INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE entries SET isTask = 1 WHERE day IS NULL AND deadline IS NOT NULL")
                db.execSQL("CREATE TABLE IF NOT EXISTS custom_colors (hex TEXT NOT NULL PRIMARY KEY, label TEXT NOT NULL)")
            }
        }
        val seedOnCreate = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) = seedFolders(db)
        }

        private fun seedFolders(db: SupportSQLiteDatabase) {
            initialFolders.forEach { folder ->
                db.execSQL("INSERT INTO folders (id, title, parentId, colorKey) VALUES (?, ?, NULL, ?)",
                    arrayOf(folder.id, folder.title, folder.colorKey))
            }
        }
    }
}

class PlannerApplication : Application() {
    val database by lazy {
        Room.databaseBuilder(this, PlannerDatabase::class.java, "hiyori.db")
            .addMigrations(
                PlannerDatabase.migrateFromV1, PlannerDatabase.migrateFromV2,
                PlannerDatabase.migrateFromV3, PlannerDatabase.migrateFromV4,
                PlannerDatabase.migrateFromV5, PlannerDatabase.migrateFromV6,
            )
            .addCallback(PlannerDatabase.seedOnCreate)
            .build()
    }

    internal val reminders by lazy {
        PlannerReminders(this, database.planner())
    }
    internal val folderStore by lazy { PlannerFolderStore(database) }

    internal val holidays by lazy {
        assets.open("japan-holidays.csv").bufferedReader().useLines { lines ->
            buildMap(1100) {
                lines.forEach { line ->
                    val comma = line.indexOf(',')
                    if (comma > 0) {
                        put(LocalDate.parse(line.substring(0, comma)).toEpochDay(), line.substring(comma + 1))
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Thread { holidays }.start()
    }
}

private fun japaneseWeekday(dayOfWeek: DayOfWeek): String = when (dayOfWeek) {
    DayOfWeek.MONDAY -> "月"
    DayOfWeek.TUESDAY -> "火"
    DayOfWeek.WEDNESDAY -> "水"
    DayOfWeek.THURSDAY -> "木"
    DayOfWeek.FRIDAY -> "金"
    DayOfWeek.SATURDAY -> "土"
    DayOfWeek.SUNDAY -> "日"
}

internal val dayOfWeekOrder = listOf(DayOfWeek.SUNDAY) + DayOfWeek.entries.dropLast(1)

internal fun monthWeeks(month: YearMonth): List<List<LocalDate?>> {
    val first = month.atDay(1)
    val cells = List(first.dayOfWeek.value % 7) { null } +
        (1..month.lengthOfMonth()).map(month::atDay)
    return cells.chunked(7).map { week -> week + List(7 - week.size) { null } }
}

internal fun dayLabel(date: LocalDate): String =
    "${date.monthValue}月${date.dayOfMonth}日（${japaneseWeekday(date.dayOfWeek)}）"

internal fun fullDayLabel(date: LocalDate): String =
    "${date.year}年${date.monthValue}月${date.dayOfMonth}日（${japaneseWeekday(date.dayOfWeek)}）"

internal fun timeLabel(minute: Int): String {
    val hour = minute / 60
    val min = minute % 60
    return "${if (hour < 10) "0" else ""}$hour:${if (min < 10) "0" else ""}$min"
}

internal fun deadlineLabel(day: Long, today: Long): String = when {
    day < today -> "期限切れ ${dayLabel(LocalDate.ofEpochDay(day))}"
    day == today -> "今日が締切"
    else -> "締切 ${dayLabel(LocalDate.ofEpochDay(day))}"
}

internal enum class RepeatRule(val label: String, val intervalDays: Int) {
    NONE("繰り返さない", 0),
    DAILY("毎日", 1),
    WEEKLY("毎週", 7),
}

internal const val maxOccurrences = 52

internal fun repeatDays(firstDay: Long, rule: RepeatRule, count: Int): List<Long> =
    if (rule == RepeatRule.NONE) listOf(firstDay)
    else (0 until count).map { firstDay + it * rule.intervalDays }

internal val PlannerEntry.isTaskEntry: Boolean
    get() = isTask || (day == null && deadline != null)

internal val PlannerEntry.primaryDay: Long?
    get() = if (isTaskEntry) deadline ?: day else day

internal val PlannerEntry.lastScheduledDay: Long?
    get() = endDay?.let { if (endMinute == 0) it - 1 else it } ?: day

internal val PlannerEntry.isMultiDayEvent: Boolean
    get() = !isTaskEntry && day != null && endDay != null && checkNotNull(lastScheduledDay) > day

internal class CalendarEntries(entries: List<PlannerEntry>) {
    private val tasksByDay = entries
        .filter { it.isTaskEntry && (it.deadline ?: it.day) != null }
        .groupBy { checkNotNull(it.deadline ?: it.day) }
    private val singleDays = entries
        .filter { !it.isTaskEntry && it.day != null && !it.isMultiDayEvent }
        .groupBy { checkNotNull(it.day) }
    val multiDayPeriods: List<PlannerEntry> = entries
        .filter { it.isMultiDayEvent }

    fun on(day: Long): List<PlannerEntry> =
        multiDayPeriods.filter { day >= checkNotNull(it.day) && day <= checkNotNull(it.lastScheduledDay) } +
            tasksByDay[day].orEmpty() +
            singleDays[day].orEmpty()

    fun hasEntriesOn(day: Long): Boolean =
        tasksByDay.containsKey(day) ||
            singleDays.containsKey(day) ||
            multiDayPeriods.any { day >= checkNotNull(it.day) && day <= checkNotNull(it.lastScheduledDay) }

    fun singleDayOn(day: Long): List<PlannerEntry> =
        tasksByDay[day].orEmpty() + singleDays[day].orEmpty()

    fun spanningRange(firstDay: Long, lastDay: Long): List<PlannerEntry> =
        multiDayPeriods.filter {
            checkNotNull(it.day) <= lastDay && checkNotNull(it.lastScheduledDay) >= firstDay
        }
}

internal fun PlannerEntry.scheduledDateLabel(): String {
    if (isTaskEntry) {
        val due = (deadline ?: day)?.let(LocalDate::ofEpochDay) ?: return "締切なし"
        return "締切 ${fullDayLabel(due)}"
    }
    val start = day?.let(LocalDate::ofEpochDay) ?: return "日付未定"
    val finish = lastScheduledDay?.takeIf { it > day }?.let(LocalDate::ofEpochDay) ?: return fullDayLabel(start)
    return "${fullDayLabel(start)} 〜 ${fullDayLabel(finish)}"
}
