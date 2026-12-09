package jp.hiyori.planner

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "folders", indices = [Index("parentId")])
data class PlannerFolder(
    @PrimaryKey val id: String,
    val title: String,
    val parentId: String?,
    val colorKey: String?,
)

internal val initialFolders = listOf(
    PlannerFolder("school", "学校", null, "blue"),
    PlannerFolder("work", "仕事", null, "green"),
    PlannerFolder("life", "生活", null, "orange"),
    PlannerFolder("other", "その他", null, "purple"),
)

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY rowid")
    fun observe(): Flow<List<PlannerFolder>>

    @Query("SELECT * FROM folders ORDER BY rowid")
    suspend fun all(): List<PlannerFolder>

    @Query("SELECT EXISTS(SELECT 1 FROM folders WHERE id = :id)")
    suspend fun exists(id: String): Boolean

    @Insert
    suspend fun insert(folder: PlannerFolder)

    @Update
    suspend fun update(folder: PlannerFolder)

    @Query("""
        DELETE FROM folders WHERE id = :id
        AND NOT EXISTS (SELECT 1 FROM folders WHERE parentId = :id)
        AND NOT EXISTS (SELECT 1 FROM entries WHERE category = :id)
    """)
    suspend fun deleteEmpty(id: String): Int
}

internal class FolderTree(
    val folders: List<PlannerFolder>,
    val customColors: List<CustomColor> = emptyList(),
) {
    private val byId = folders.associateBy(PlannerFolder::id)
    private val byParent = folders.groupBy(PlannerFolder::parentId)
    private val customLabels = customColors.associate { it.hex to it.label }

    operator fun get(id: String?): PlannerFolder? = byId[id]
    fun children(parent: String?): List<PlannerFolder> = byParent[parent].orEmpty()

    fun depthFirst(excluded: String? = null): List<Pair<PlannerFolder, Int>> = buildList {
        val pending = ArrayDeque<Pair<PlannerFolder, Int>>()
        children(null).asReversed().forEach { pending.addLast(it to 0) }
        while (pending.isNotEmpty()) {
            val (folder, depth) = pending.removeLast()
            if (folder.id == excluded) continue
            add(folder to depth)
            children(folder.id).asReversed().forEach { pending.addLast(it to depth + 1) }
        }
    }

    fun path(id: String?): List<PlannerFolder> {
        val reversed = mutableListOf<PlannerFolder>()
        val seen = mutableSetOf<String>()
        var folder = get(id)
        while (folder != null && seen.add(folder.id)) {
            reversed.add(folder)
            folder = get(folder.parentId)
        }
        return reversed.asReversed()
    }

    fun breadcrumb(id: String?): String = path(id).joinToString(" / ", transform = PlannerFolder::title)
    fun color(id: String?): FolderColor? =
        path(id).asReversed().firstNotNullOfOrNull { FolderColor.from(it.colorKey, customLabels) }
}

internal class FolderFailure(message: String) : IllegalArgumentException(message)

internal class PlannerFolderStore(private val database: PlannerDatabase) {
    private val dao = database.folders()
    private val colorsDao = database.customColors()
    val flow = dao.observe()
    val customColorsFlow = colorsDao.observe()

    suspend fun save(id: String?, title: String, parentId: String?, colorKey: String?): PlannerFolder =
        database.withTransaction {
            val tree = FolderTree(dao.all())
            val name = title.trim()
            if (name.isEmpty()) throw FolderFailure("フォルダ名を入力してください。")
            if (parentId != null && tree[parentId] == null) throw FolderFailure("移動先のフォルダが見つかりません。")
            if (id != null && tree[id] == null) throw FolderFailure("フォルダが見つかりません。")
            if (id != null && tree.path(parentId).any { it.id == id }) {
                throw FolderFailure("自分自身や配下のフォルダには移動できません。")
            }
            if (tree.children(parentId).any { it.id != id && it.title.equals(name, ignoreCase = true) }) {
                throw FolderFailure("同じ場所に同じ名前のフォルダがあります。")
            }
            val normalizedColor = colorKey?.takeIf { it.isNotBlank() }?.let {
                FolderColor.from(it)?.key ?: throw FolderFailure("無効な色指定です。")
            }
            val folder = PlannerFolder(id ?: UUID.randomUUID().toString(), name, parentId, normalizedColor)
            if (id == null) dao.insert(folder) else dao.update(folder)
            folder
        }

    suspend fun saveCustomColor(hex: String, label: String): CustomColor {
        val normalized = FolderColor.normalizeHex(hex) ?: throw FolderFailure("カラーコードは #RRGGBB 形式で入力してください。")
        val saved = CustomColor(normalized, label.trim().ifEmpty { normalized })
        colorsDao.upsert(saved)
        return saved
    }

    suspend fun deleteCustomColor(hex: String) {
        FolderColor.normalizeHex(hex)?.let { colorsDao.delete(it) }
    }

    suspend fun ensurePath(path: String, colorKey: String? = null): String = database.withTransaction {
        val segments = path.split('/').map(String::trim).filter(String::isNotEmpty)
        if (segments.isEmpty()) return@withTransaction ""
        var currentAll = dao.all()
        var parentId: String? = null
        val normalizedColor = colorKey?.let { FolderColor.from(it)?.key }
        segments.forEachIndexed { index, segment ->
            val leafColor = if (index == segments.lastIndex) normalizedColor else null
            val existing = currentAll.firstOrNull {
                it.parentId == parentId && it.title.equals(segment, ignoreCase = true)
            }
            if (existing != null) {
                if (leafColor != null && existing.colorKey == null) {
                    val updated = existing.copy(colorKey = leafColor)
                    dao.update(updated)
                    currentAll = currentAll.map { if (it.id == existing.id) updated else it }
                }
                parentId = existing.id
            } else {
                val created = PlannerFolder(UUID.randomUUID().toString(), segment, parentId, leafColor)
                dao.insert(created)
                currentAll = currentAll + created
                parentId = created.id
            }
        }
        parentId.orEmpty()
    }

    suspend fun delete(id: String) {
        if (dao.deleteEmpty(id) == 0) throw FolderFailure("タスクやサブフォルダを移動すると削除できます。")
    }

    suspend fun <T> placeTask(folderId: String, write: suspend () -> T): T = database.withTransaction {
        if (folderId.isNotEmpty() && !dao.exists(folderId)) {
            throw FolderFailure("フォルダが見つかりません。選び直してください。")
        }
        write()
    }
}
