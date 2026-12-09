package jp.hiyori.planner

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

internal const val hiyoriFileExtension = ".hiyori"
private const val maxHiyoriImportBytes = 16 * 1024 * 1024
private const val maxHiyoriImportItems = 10_000

internal enum class HiyoriDuplicateMode(val label: String) {
    SKIP("重複をスキップ"),
    UPDATE("既存の項目を上書き"),
    ADD_ALL("すべて新規追加"),
}

internal data class HiyoriFolderSpec(
    val path: String,
    val colorKey: String? = null,
    val colorLabel: String? = null,
)

internal data class HiyoriCandidateItem(
    val entry: PlannerEntry,
    val folderPath: String,
    val folderColor: String? = null,
    val folderColorLabel: String? = null,
    val duplicate: Boolean = false,
)

internal data class HiyoriImportPackage(
    val fileName: String,
    val folders: List<HiyoriFolderSpec>,
    val items: List<HiyoriCandidateItem>,
    val skippedCount: Int,
    val warnings: List<String>,
)

internal data class HiyoriImportSummary(
    val addedEvents: Int,
    val addedTasks: Int,
    val updated: Int,
    val skippedDuplicates: Int,
    val createdFolders: Int,
) {
    val totalImported: Int get() = addedEvents + addedTasks + updated
}

internal class HiyoriPackageImporter(
    private val files: ContentResolver,
    private val database: PlannerDatabase,
    private val folderStore: PlannerFolderStore,
) {
    suspend fun readAndAnalyze(uri: Uri): HiyoriImportPackage = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri)
        val raw = checkNotNull(files.openInputStream(uri)).use { it.readBoundedUtf8(maxHiyoriImportBytes) }
        val parsed = parseHiyoriPackage(raw, displayName)
        val existingIds = parsed.items.map { it.entry.id }
            .chunked(500)
            .flatMap { database.planner().existingIds(it) }
            .toSet()
        parsed.copy(
            items = parsed.items.map { it.copy(duplicate = it.entry.id in existingIds) },
        )
    }

    suspend fun importSelected(
        pkg: HiyoriImportPackage,
        selectedIndices: Set<Int>,
        overrideFolderId: String?,
        duplicateMode: HiyoriDuplicateMode,
    ): HiyoriImportSummary = withContext(Dispatchers.IO) {
        val chosen = pkg.items.filterIndexed { index, _ -> index in selectedIndices }
        if (chosen.isEmpty()) return@withContext HiyoriImportSummary(0, 0, 0, 0, 0)

        database.withTransaction {
            val foldersDao = database.folders()
            val plannerDao = database.planner()
            val priorFolderCount = foldersDao.all().size

            if (overrideFolderId != null && overrideFolderId.isNotEmpty() && !foldersDao.exists(overrideFolderId)) {
                throw FolderFailure("インポート先のフォルダが見つかりません。")
            }

            val folderColorSpecs = pkg.folders.associateBy { normalizeFolderPath(it.path) }.toMutableMap()
            chosen.forEach { item ->
                val normPath = normalizeFolderPath(item.folderPath)
                if (normPath.isNotEmpty() && item.folderColor != null && normPath !in folderColorSpecs) {
                    folderColorSpecs[normPath] = HiyoriFolderSpec(item.folderPath, item.folderColor, item.folderColorLabel)
                }
            }

            folderColorSpecs.values.forEach { spec ->
                spec.colorKey?.let(FolderColor::normalizeHex)?.let { hex ->
                    folderStore.saveCustomColor(hex, spec.colorLabel?.takeIf { it.isNotBlank() } ?: spec.path.substringAfterLast('/'))
                }
            }

            val resolvedPaths = mutableMapOf<String, String>()
            if (overrideFolderId == null) {
                pkg.folders.forEach { spec ->
                    val key = normalizeFolderPath(spec.path)
                    if (key.isNotEmpty()) {
                        resolvedPaths[key] = folderStore.ensurePath(spec.path, spec.colorKey)
                    }
                }
            }

            val existingIds = chosen.map { it.entry.id }
                .chunked(500)
                .flatMap { plannerDao.existingIds(it) }
                .toSet()

            var addedEvents = 0
            var addedTasks = 0
            var updated = 0
            var skippedDuplicates = 0
            val toInsert = mutableListOf<PlannerEntry>()
            val toUpsert = mutableListOf<PlannerEntry>()

            chosen.forEach { candidate ->
                val categoryId = when {
                    overrideFolderId != null -> overrideFolderId
                    candidate.folderPath.isBlank() -> ""
                    else -> {
                        val norm = normalizeFolderPath(candidate.folderPath)
                        resolvedPaths.getOrPut(norm) {
                            val spec = folderColorSpecs[norm]
                            folderStore.ensurePath(candidate.folderPath, spec?.colorKey ?: candidate.folderColor)
                        }
                    }
                }
                val baseEntry = candidate.entry.copy(category = categoryId)
                val exists = baseEntry.id in existingIds
                when {
                    exists && duplicateMode == HiyoriDuplicateMode.SKIP -> {
                        skippedDuplicates++
                    }
                    exists && duplicateMode == HiyoriDuplicateMode.UPDATE -> {
                        toUpsert += baseEntry
                        updated++
                    }
                    exists && duplicateMode == HiyoriDuplicateMode.ADD_ALL -> {
                        val copyEntry = baseEntry.copy(id = UUID.randomUUID().toString())
                        toInsert += copyEntry
                        if (copyEntry.isTaskEntry) addedTasks++ else addedEvents++
                    }
                    else -> {
                        toInsert += baseEntry
                        if (baseEntry.isTaskEntry) addedTasks++ else addedEvents++
                    }
                }
            }

            if (toInsert.isNotEmpty()) plannerDao.insertAll(toInsert)
            if (toUpsert.isNotEmpty()) plannerDao.upsertAll(toUpsert)
            val createdFolders = (foldersDao.all().size - priorFolderCount).coerceAtLeast(0)
            HiyoriImportSummary(addedEvents, addedTasks, updated, skippedDuplicates, createdFolders)
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        runCatching {
            files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "import.hiyori"
    }
}

private fun normalizeFolderPath(path: String): String =
    path.split('/').map(String::trim).filter(String::isNotEmpty).joinToString("/") { it.lowercase(Locale.ROOT) }

private fun InputStream.readBoundedUtf8(limit: Int): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        require(output.size() + read <= limit) { "ファイルサイズが大きすぎます。" }
        output.write(buffer, 0, read)
    }
    return output.toByteArray().toString(Charsets.UTF_8).removePrefix("\uFEFF")
}

internal fun parseHiyoriPackage(source: String, fileName: String = "schedule.hiyori"): HiyoriImportPackage {
    val trimmed = source.trim()
    require(trimmed.isNotEmpty()) { "ファイルが空です。" }
    return if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
        parseJsonHiyoriPackage(trimmed, fileName)
    } else {
        parseTabularHiyoriPackage(trimmed, fileName)
    }
}

private fun parseJsonHiyoriPackage(source: String, fileName: String): HiyoriImportPackage {
    val root = SimpleJsonParser(source).parseValue()
    val folderSpecs = mutableListOf<HiyoriFolderSpec>()
    val rawItems: List<*> = when (root) {
        is List<*> -> root
        is Map<*, *> -> {
            val format = (root["format"] as? String)?.trim()
            if (format == "hiyori" && root.containsKey("entries") && !root.containsKey("items")) {
                throw IllegalArgumentException("バックアップファイルは「復元する」から読み込んでください。")
            }
            (root["folders"] as? List<*>)?.forEach { item ->
                val map = item as? Map<*, *> ?: return@forEach
                val path = (map.stringOf("path", "name", "title"))?.trim().orEmpty()
                if (path.isNotEmpty()) {
                    val rawColor = map.stringOf("color", "colorKey")
                    val normalizedColor = rawColor?.let { FolderColor.from(it)?.key }
                    folderSpecs += HiyoriFolderSpec(
                        path = path,
                        colorKey = normalizedColor,
                        colorLabel = map.stringOf("colorName", "colorLabel"),
                    )
                }
            }
            root["items"] as? List<*>
                ?: root["schedules"] as? List<*>
                ?: throw IllegalArgumentException(".hiyori ファイルに items 配列が見つかりません。")
        }
        else -> throw IllegalArgumentException(".hiyori ファイルの形式が正しくありません。")
    }

    val candidates = mutableListOf<HiyoriCandidateItem>()
    val seenIds = mutableSetOf<String>()
    val warnings = mutableListOf<String>()
    var skipped = 0

    rawItems.forEachIndexed { index, element ->
        val obj = element as? Map<*, *>
        if (obj == null) {
            skipped++
            warnings += "${index + 1}件目: オブジェクト形式ではありません"
            return@forEachIndexed
        }
        val parsed = runCatching { parseCandidateMap(obj, index) }.getOrElse { err ->
            skipped++
            warnings += "${index + 1}件目: ${err.message ?: "読み込めない項目です"}"
            null
        }
        parsed?.forEach { candidate ->
            require(candidates.size < maxHiyoriImportItems) { "一度に読み込める件数の上限を超えています。" }
            val uniqueEntry = if (seenIds.add(candidate.entry.id)) {
                candidate.entry
            } else {
                var suffix = 2
                while (!seenIds.add("${candidate.entry.id}#$suffix")) suffix++
                candidate.entry.copy(id = "${candidate.entry.id}#$suffix")
            }
            candidates += candidate.copy(entry = uniqueEntry)
        }
    }

    if (candidates.isEmpty() && skipped > 0) {
        throw IllegalArgumentException(warnings.firstOrNull() ?: "有効な予定・タスクが見つかりませんでした。")
    }
    return HiyoriImportPackage(
        fileName = fileName,
        folders = folderSpecs,
        items = candidates,
        skippedCount = skipped,
        warnings = warnings.take(5),
    )
}

private fun parseCandidateMap(obj: Map<*, *>, rowIndex: Int): List<HiyoriCandidateItem> {
    val title = obj.stringOf("title", "name", "summary")?.trim().orEmpty()
    require(title.isNotEmpty()) { "タイトルが空です" }

    val rawType = obj.stringOf("type", "kind")?.trim()?.lowercase(Locale.ROOT)
    val rawDate = obj.stringOf("date", "startDate", "day")?.trim()?.takeIf { it.isNotEmpty() }
    val rawEndDate = obj.stringOf("endDate", "finishDate")?.trim()?.takeIf { it.isNotEmpty() }
    val rawDeadline = obj.stringOf("deadline", "dueDate", "due")?.trim()?.takeIf { it.isNotEmpty() }

    val isTask = when (rawType) {
        "task", "todo", "タスク", "締切", "課題" -> true
        "event", "schedule", "予定", "イベント" -> false
        null, "" -> rawDeadline != null && rawDate == null
        else -> throw IllegalArgumentException("未対応の種別です: $rawType")
    }

    val startMinute = obj.stringOf("startTime", "time")?.takeIf { it.isNotBlank() }?.let(::parseFlexibleTime)
    val endMinute = obj.stringOf("endTime")?.takeIf { it.isNotBlank() }?.let(::parseFlexibleTime)
    val folderPath = obj.stringOf("folder", "category")?.trim().orEmpty()
    val rawColor = obj.stringOf("color", "colorKey")?.trim()?.takeIf { it.isNotEmpty() }
    val normalizedColor = rawColor?.let {
        FolderColor.from(it)?.key ?: throw IllegalArgumentException("未対応の色指定です: $it")
    }
    val colorLabel = obj.stringOf("colorName", "colorLabel")?.trim()
    val location = obj.stringOf("location", "place")?.trim()?.ifEmpty { null }
    val notes = obj.stringOf("notes", "memo", "description")?.trim()?.ifEmpty { null }
    val completed = obj.boolOf("completed", "done") ?: false
    val remindRequested = obj.boolOf("remind", "notify") ?: false
    val uid = obj.stringOf("id", "uid")?.trim()?.takeIf { it.isNotEmpty() }

    val repeatRule = when (obj.stringOf("repeat")?.trim()?.lowercase(Locale.ROOT)) {
        null, "", "none", "繰り返さない" -> RepeatRule.NONE
        "daily", "毎日" -> RepeatRule.DAILY
        "weekly", "毎週" -> RepeatRule.WEEKLY
        else -> throw IllegalArgumentException("未対応の繰り返し指定です")
    }
    val repeatCount = (obj.intOf("repeatCount", "count") ?: 1).let {
        if (repeatRule == RepeatRule.NONE) 1 else it.also { c ->
            require(c in 2..maxOccurrences) { "繰り返し回数は2〜${maxOccurrences}回で指定してください" }
        }
    }

    if (isTask) {
        val baseDeadline = (rawDeadline ?: rawDate)?.let(::parseFlexibleDate)
        val deadlines = if (baseDeadline != null && repeatRule != RepeatRule.NONE) {
            repeatDays(baseDeadline, repeatRule, repeatCount)
        } else {
            listOf(baseDeadline)
        }
        return deadlines.mapIndexed { occIndex, due ->
            val remind = remindRequested && due != null && startMinute != null
            val id = stableImportId(
                uid = uid?.let { if (occIndex == 0) it else "$it-$occIndex" },
                isTask = true,
                title = title,
                day = null,
                endDay = null,
                deadline = due,
                minute = startMinute,
                endMinute = null,
                fallbackIndex = rowIndex * 100 + occIndex,
            )
            HiyoriCandidateItem(
                entry = PlannerEntry(
                    id = id,
                    title = title,
                    day = null,
                    minuteOfDay = if (due != null) startMinute else null,
                    completed = completed,
                    remind = remind,
                    deadline = due,
                    endMinute = null,
                    endDay = null,
                    notes = notes,
                    location = location,
                    isTask = true,
                ),
                folderPath = folderPath,
                folderColor = normalizedColor,
                folderColorLabel = colorLabel,
            )
        }
    } else {
        val baseDay = rawDate?.let(::parseFlexibleDate)
        val parsedEnd = rawEndDate?.let(::parseFlexibleDate)
        if (parsedEnd != null && baseDay == null) {
            throw IllegalArgumentException("終了日を指定する場合は開始日も必要です")
        }
        if (parsedEnd != null && baseDay != null && parsedEnd < baseDay) {
            throw IllegalArgumentException("終了日が開始日より前になっています")
        }
        val durationDays = if (baseDay != null && parsedEnd != null && parsedEnd > baseDay) parsedEnd - baseDay else 0L
        if (endMinute != null && startMinute == null) {
            throw IllegalArgumentException("終了時刻を指定する場合は開始時刻も必要です")
        }
        if (endMinute != null && startMinute != null && durationDays == 0L && endMinute <= startMinute) {
            throw IllegalArgumentException("終了時刻は開始時刻より後にしてください")
        }
        val optDeadline = rawDeadline?.let(::parseFlexibleDate)
        val days = if (baseDay != null && repeatRule != RepeatRule.NONE) {
            repeatDays(baseDay, repeatRule, repeatCount)
        } else {
            listOf(baseDay)
        }
        return days.mapIndexed { occIndex, day ->
            val endDay = day?.plus(durationDays)?.takeIf { durationDays > 0L }
            val remind = remindRequested && day != null && startMinute != null
            val id = stableImportId(
                uid = uid?.let { if (occIndex == 0) it else "$it-$occIndex" },
                isTask = false,
                title = title,
                day = day,
                endDay = endDay,
                deadline = optDeadline,
                minute = startMinute,
                endMinute = endMinute,
                fallbackIndex = rowIndex * 100 + occIndex,
            )
            HiyoriCandidateItem(
                entry = PlannerEntry(
                    id = id,
                    title = title,
                    day = day,
                    minuteOfDay = if (day != null) startMinute else null,
                    completed = completed,
                    remind = remind,
                    deadline = optDeadline,
                    endMinute = if (day != null) endMinute else null,
                    endDay = endDay,
                    notes = notes,
                    location = location,
                    isTask = false,
                ),
                folderPath = folderPath,
                folderColor = normalizedColor,
                folderColorLabel = colorLabel,
            )
        }
    }
}

private fun parseTabularHiyoriPackage(source: String, fileName: String): HiyoriImportPackage {
    val rawLines = source.lines().map { it.trimEnd('\r') }
        .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
    require(rawLines.isNotEmpty()) { ".hiyori ファイルにデータがありません。" }

    val delimiter = if (rawLines.first().contains('\t')) '\t' else ','
    val rows = rawLines.map { splitDelimitedRow(it, delimiter) }
    val firstRow = rows.first().map { it.trim().lowercase(Locale.ROOT) }
    val hasHeader = firstRow.any {
        it in setOf("type", "種別", "title", "タイトル", "名前", "date", "日付", "deadline", "締切")
    }
    require(hasHeader || rows.first().size >= 2) {
        ".hiyori ファイルの形式を認識できませんでした。JSON またはヘッダー付きCSV/TSVで作成してください。"
    }

    val headers = if (hasHeader) firstRow else listOf(
        "type", "title", "date", "enddate", "starttime", "endtime", "folder", "color", "location", "notes",
    )
    val dataRows = if (hasHeader) rows.drop(1) else rows
    val candidates = mutableListOf<HiyoriCandidateItem>()
    val seenIds = mutableSetOf<String>()
    val warnings = mutableListOf<String>()
    var skipped = 0

    dataRows.forEachIndexed { index, cols ->
        val map = mutableMapOf<String, Any?>()
        headers.forEachIndexed { colIndex, header ->
            val value = cols.getOrNull(colIndex)?.trim().orEmpty()
            if (value.isEmpty()) return@forEachIndexed
            when (header) {
                "type", "kind", "種別" -> map["type"] = value
                "title", "name", "タイトル", "名前", "件名" -> map["title"] = value
                "date", "startdate", "日付", "予定日", "開始日" -> map["date"] = value
                "enddate", "終了日" -> map["endDate"] = value
                "deadline", "duedate", "due", "締切", "締切日" -> map["deadline"] = value
                "time", "starttime", "時刻", "開始時刻" -> map["startTime"] = value
                "endtime", "終了時刻" -> map["endTime"] = value
                "folder", "category", "フォルダ", "カテゴリ" -> map["folder"] = value
                "color", "色" -> map["color"] = value
                "location", "場所" -> map["location"] = value
                "notes", "memo", "メモ", "備考" -> map["notes"] = value
                "remind", "通知" -> map["remind"] = value.lowercase(Locale.ROOT) in setOf("true", "1", "yes", "on", "あり")
            }
        }
        val parsed = runCatching { parseCandidateMap(map, index) }.getOrElse { err ->
            skipped++
            warnings += "${index + 1}行目: ${err.message ?: "読み込めない行です"}"
            null
        }
        parsed?.forEach { item ->
            val unique = if (seenIds.add(item.entry.id)) item.entry else item.entry.copy(id = "${item.entry.id}#${index}")
            candidates += item.copy(entry = unique)
        }
    }

    if (candidates.isEmpty() && skipped > 0) {
        throw IllegalArgumentException(warnings.firstOrNull() ?: "有効な予定・タスクが見つかりませんでした。")
    }
    return HiyoriImportPackage(
        fileName = fileName,
        folders = emptyList(),
        items = candidates,
        skippedCount = skipped,
        warnings = warnings.take(5),
    )
}

private fun splitDelimitedRow(line: String, delimiter: Char): List<String> {
    val result = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
        val ch = line[i]
        when {
            ch == '"' -> {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                    current.append('"')
                    i++
                } else {
                    inQuotes = !inQuotes
                }
            }
            ch == delimiter && !inQuotes -> {
                result += current.toString()
                current.clear()
            }
            else -> current.append(ch)
        }
        i++
    }
    result += current.toString()
    return result
}

internal fun parseFlexibleDate(raw: String): Long {
    val normalized = raw.trim().replace('/', '-').replace('.', '-')
    val parts = normalized.split('-')
    require(parts.size == 3) { "日付は YYYY-MM-DD 形式で指定してください: $raw" }
    val year = parts[0].toIntOrNull() ?: throw IllegalArgumentException("不正な年です: $raw")
    val month = parts[1].toIntOrNull() ?: throw IllegalArgumentException("不正な月です: $raw")
    val day = parts[2].toIntOrNull() ?: throw IllegalArgumentException("不正な日です: $raw")
    return LocalDate.of(year, month, day).toEpochDay()
}

internal fun parseFlexibleTime(raw: String): Int {
    val parts = raw.trim().split(':')
    require(parts.size in 2..3) { "時刻は HH:mm 形式で指定してください: $raw" }
    val hour = parts[0].toIntOrNull() ?: throw IllegalArgumentException("不正な時です: $raw")
    val minute = parts[1].toIntOrNull() ?: throw IllegalArgumentException("不正な分です: $raw")
    require(hour in 0..23 && minute in 0..59) { "時刻の範囲が不正です: $raw" }
    return hour * 60 + minute
}

private fun stableImportId(
    uid: String?,
    isTask: Boolean,
    title: String,
    day: Long?,
    endDay: Long?,
    deadline: Long?,
    minute: Int?,
    endMinute: Int?,
    fallbackIndex: Int,
): String {
    if (uid != null) return "hiyori-uid:$uid"
    val hasAnchor = day != null || deadline != null
    val key = if (hasAnchor) {
        "v1|$isTask|$title|${day ?: ""}|${endDay ?: ""}|${deadline ?: ""}|${minute ?: ""}|${endMinute ?: ""}"
    } else {
        "v1|$isTask|$title|undated|$fallbackIndex"
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
    val hex = digest.take(12).joinToString("") { "%02x".format(it) }
    return "hiyori:$hex"
}

private fun Map<*, *>.stringOf(vararg keys: String): String? {
    for (key in keys) {
        val value = this[key] ?: continue
        when (value) {
            is String -> return value
            is Number -> return value.toString()
        }
    }
    return null
}

private fun Map<*, *>.boolOf(vararg keys: String): Boolean? {
    for (key in keys) {
        val value = this[key] ?: continue
        when (value) {
            is Boolean -> return value
            is String -> when (value.trim().lowercase(Locale.ROOT)) {
                "true", "1", "yes" -> return true
                "false", "0", "no" -> return false
            }
        }
    }
    return null
}

private fun Map<*, *>.intOf(vararg keys: String): Int? {
    for (key in keys) {
        val value = this[key] ?: continue
        when (value) {
            is Number -> return value.toInt()
            is String -> value.trim().toIntOrNull()?.let { return it }
        }
    }
    return null
}

private class SimpleJsonParser(private val text: String) {
    private var pos = 0

    fun parseValue(): Any? {
        skipWhitespace()
        require(pos < text.length) { "JSONが途中で終了しています。" }
        val result = when (text[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't', 'f' -> parseBoolean()
            'n' -> parseNull()
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("不正なJSON文字です: ${text[pos]}")
        }
        skipWhitespace()
        return result
    }

    private fun parseObject(): Map<String, Any?> {
        pos++ // '{'
        skipWhitespace()
        val map = LinkedHashMap<String, Any?>()
        if (pos < text.length && text[pos] == '}') {
            pos++
            return map
        }
        while (true) {
            skipWhitespace()
            require(pos < text.length && text[pos] == '"') { "JSONオブジェクトのキーが不正です。" }
            val key = parseString()
            skipWhitespace()
            require(pos < text.length && text[pos] == ':') { "JSONの ':' が見つかりません。" }
            pos++
            map[key] = parseValue()
            skipWhitespace()
            require(pos < text.length) { "JSONオブジェクトが閉じられていません。" }
            when (text[pos]) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return map
                }
                else -> throw IllegalArgumentException("JSONオブジェクトの区切りが不正です。")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        pos++ // '['
        skipWhitespace()
        val list = mutableListOf<Any?>()
        if (pos < text.length && text[pos] == ']') {
            pos++
            return list
        }
        while (true) {
            list += parseValue()
            skipWhitespace()
            require(pos < text.length) { "JSON配列が閉じられていません。" }
            when (text[pos]) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return list
                }
                else -> throw IllegalArgumentException("JSON配列の区切りが不正です。")
            }
        }
    }

    private fun parseString(): String {
        pos++ // '"'
        val sb = StringBuilder()
        while (pos < text.length) {
            val ch = text[pos++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    require(pos < text.length) { "エスケープ文字が不正です。" }
                    when (val esc = text[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            require(pos + 4 <= text.length) { "Unicodeエスケープが不正です。" }
                            val code = text.substring(pos, pos + 4).toInt(16)
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("未対応のエスケープ文字です: \\$esc")
                    }
                }
                else -> sb.append(ch)
            }
        }
        throw IllegalArgumentException("文字列が閉じられていません。")
    }

    private fun parseBoolean(): Boolean = when {
        text.startsWith("true", pos) -> {
            pos += 4
            true
        }
        text.startsWith("false", pos) -> {
            pos += 5
            false
        }
        else -> throw IllegalArgumentException("不正な真偽値です。")
    }

    private fun parseNull(): Any? {
        require(text.startsWith("null", pos)) { "不正なnull値です。" }
        pos += 4
        return null
    }

    private fun parseNumber(): Number {
        val start = pos
        if (text[pos] == '-') pos++
        while (pos < text.length && text[pos] in '0'..'9') pos++
        var isFloat = false
        if (pos < text.length && text[pos] == '.') {
            isFloat = true
            pos++
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
            isFloat = true
            pos++
            if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        val raw = text.substring(start, pos)
        return if (isFloat) raw.toDouble() else raw.toLong()
    }

    private fun skipWhitespace() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }
}
