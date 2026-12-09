package jp.hiyori.planner

import android.content.ContentResolver
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.time.LocalDate

private const val backupVersion = 6
private const val maxBackupBytes = 16 * 1024 * 1024

internal class PlannerBackup(private val files: ContentResolver, private val database: PlannerDatabase) {
    suspend fun export(uri: Uri): BackupCount = withContext(Dispatchers.IO) {
        val snapshot = database.withTransaction {
            PlannerBackupData(
                database.planner().observeAll().first(),
                database.folders().all(),
                database.customColors().all(),
            )
        }
        val bytes = encodeBackup(snapshot).toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxBackupBytes)
        checkNotNull(files.openOutputStream(uri, "wt")).use { it.write(bytes) }
        BackupCount(snapshot.entries.size, snapshot.folders.size)
    }

    suspend fun restore(uri: Uri): BackupCount = withContext(Dispatchers.IO) {
        val data = checkNotNull(files.openInputStream(uri)).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                require(output.size() + read <= maxBackupBytes)
                output.write(buffer, 0, read)
            }
            output.toByteArray().toString(Charsets.UTF_8)
        }
        val snapshot = decodeBackup(data)
        database.withTransaction {
            val colorsDao = database.customColors()
            snapshot.customColors.forEach { colorsDao.upsert(it) }
            val folders = database.folders()
            val existing = folders.all().toMutableList()
            val priorFolderCount = existing.size
            val folderIds = mutableMapOf<String, String>()
            snapshot.folders.forEach { incoming ->
                val parent = incoming.parentId?.let(folderIds::getValue)
                val same = existing.firstOrNull { it.id == incoming.id } ?: existing.firstOrNull {
                    it.parentId == parent && it.title.equals(incoming.title, ignoreCase = true)
                }
                val folder = same ?: incoming.copy(parentId = parent).also {
                    folders.insert(it)
                    existing += it
                }
                folderIds[incoming.id] = folder.id
            }
            val entries = snapshot.entries.map { entry ->
                if (entry.category.isEmpty()) entry else entry.copy(category = folderIds.getValue(entry.category))
            }
            BackupCount(database.planner().insertAll(entries).count { it != -1L }, existing.size - priorFolderCount)
        }
    }
}

internal data class PlannerBackupData(
    val entries: List<PlannerEntry>,
    val folders: List<PlannerFolder>,
    val customColors: List<CustomColor> = emptyList(),
)

internal data class BackupCount(val tasks: Int, val folders: Int)

internal fun encodeBackup(snapshot: PlannerBackupData): String {
    val rows = JSONArray()
    snapshot.entries.forEach { entry ->
        rows.put(
            JSONObject()
                .put("id", entry.id)
                .put("title", entry.title)
                .put("day", entry.day ?: JSONObject.NULL)
                .put("minute", entry.minuteOfDay ?: JSONObject.NULL)
                .put("completed", entry.completed)
                .put("remind", entry.remind)
                .put("reminderSent", entry.reminderSent)
                .put("deadline", entry.deadline ?: JSONObject.NULL)
                .put("category", entry.category)
                .put("endMinute", entry.endMinute ?: JSONObject.NULL)
                .put("endDay", entry.endDay ?: JSONObject.NULL)
                .put("notes", entry.notes ?: JSONObject.NULL)
                .put("location", entry.location ?: JSONObject.NULL)
                .put("isTask", entry.isTask),
        )
    }
    val folders = JSONArray()
    snapshot.folders.forEach { folder ->
        folders.put(
            JSONObject()
                .put("id", folder.id)
                .put("title", folder.title)
                .put("parent", folder.parentId ?: JSONObject.NULL)
                .put("color", folder.colorKey ?: JSONObject.NULL),
        )
    }
    val customColors = JSONArray()
    snapshot.customColors.forEach { color ->
        customColors.put(JSONObject().put("hex", color.hex).put("label", color.label))
    }
    return JSONObject()
        .put("format", "hiyori")
        .put("version", backupVersion)
        .put("entries", rows)
        .put("folders", folders)
        .put("customColors", customColors)
        .toString()
}

internal fun decodeBackup(source: String): PlannerBackupData {
    val stream = JSONTokener(source)
    val root = stream.nextValue() as? JSONObject ?: error("Invalid backup object")
    val version = root.wholeNumber("version")
    require(root.get("format") == "hiyori" && version in 1..backupVersion.toLong())
    require(stream.nextClean() == '\u0000')
    val folders = if (version >= 3) readFolders(root.getJSONArray("folders")) else initialFolders
    val customColors = if (version >= 6 && root.has("customColors")) {
        readCustomColors(root.getJSONArray("customColors"))
    } else emptyList()
    val folderIds = folders.mapTo(mutableSetOf(), PlannerFolder::id)
    val rows = root.getJSONArray("entries")
    val ids = mutableSetOf<String>()
    val entries = List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        val id = row.get("id") as? String ?: error("Invalid entry id")
        val title = row.get("title") as? String ?: error("Invalid entry title")
        require(id.isNotBlank() && ids.add(id) && title.isNotBlank())
        val day = row.optionalDay("day")
        require(version > 1 || day != null)
        val minute = row.optionalMinute("minute")
        val remind = row.get("remind") as Boolean
        val reminderSent = row.get("reminderSent") as Boolean
        val deadline = if (version >= 2) row.optionalDay("deadline") else null
        val isTask = if (version >= 6 && row.has("isTask")) row.get("isTask") as Boolean else false
        require(day != null || (isTask && deadline != null) || minute == null)
        require(minute != null || !remind)
        require(remind || !reminderSent)
        val category = if (version >= 2) row.get("category") as String else ""
        require(category.isEmpty() || category in folderIds)
        val end = if (version >= 2) row.optionalMinute("endMinute") else null
        val endDay = if (version >= 4) row.optionalDay("endDay") else null
        require(!isTask || (endDay == null && end == null))
        require(endDay == null || day != null && endDay > day)
        require(end == null || minute != null && (endDay != null || end > minute))
        val notes = if (version >= 5) row.optionalText("notes") else null
        val location = if (version >= 5) row.optionalText("location") else null
        PlannerEntry(
            id = id,
            title = title,
            day = day,
            minuteOfDay = minute,
            completed = row.get("completed") as Boolean,
            remind = remind,
            reminderSent = reminderSent,
            deadline = deadline,
            category = category,
            endMinute = end,
            endDay = endDay,
            notes = notes,
            location = location,
            isTask = isTask,
        )
    }
    val importedFolders = if (version >= 3) folders else {
        val referenced = entries.mapTo(mutableSetOf(), PlannerEntry::category)
        folders.filter { it.id in referenced }
    }
    return PlannerBackupData(entries, importedFolders, customColors)
}

private fun readCustomColors(rows: JSONArray): List<CustomColor> {
    val seen = mutableSetOf<String>()
    return List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        val hex = FolderColor.normalizeHex(row.get("hex") as String) ?: error("Invalid custom color hex")
        val label = (row.get("label") as String).trim().ifEmpty { hex }
        require(seen.add(hex))
        CustomColor(hex, label)
    }
}

private fun readFolders(rows: JSONArray): List<PlannerFolder> {
    val ids = mutableSetOf<String>()
    val folders = List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        val id = row.get("id") as String
        val title = (row.get("title") as String).trim()
        val parent = row.get("parent").takeUnless { it == JSONObject.NULL } as String?
        val color = row.get("color").takeUnless { it == JSONObject.NULL } as String?
        require(id.isNotBlank() && ids.add(id) && title.isNotEmpty())
        val normalizedColor = color?.let { FolderColor.from(it)?.key ?: error("Invalid folder color") }
        PlannerFolder(id, title, parent, normalizedColor)
    }
    val children = folders.groupBy(PlannerFolder::parentId)
    val ordered = children[null].orEmpty().toMutableList()
    var index = 0
    while (index < ordered.size) ordered.addAll(children[ordered[index++].id].orEmpty())
    require(ordered.size == folders.size)
    return ordered
}

private fun JSONObject.optionalDay(key: String): Long? =
    if (get(key) == JSONObject.NULL) null else wholeNumber(key).also(LocalDate::ofEpochDay)

private fun JSONObject.optionalMinute(key: String): Int? =
    if (get(key) == JSONObject.NULL) null else wholeNumber(key).also { require(it in 0..1439) }.toInt()

private fun JSONObject.wholeNumber(key: String): Long = when (val value = get(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> error("Expected a whole number")
}

private fun JSONObject.optionalText(key: String): String? =
    get(key).takeUnless { it == JSONObject.NULL }?.let { it as String }
