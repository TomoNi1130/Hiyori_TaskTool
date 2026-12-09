package jp.hiyori.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Entity(tableName = "custom_colors")
data class CustomColor(
    @PrimaryKey val hex: String,
    val label: String,
)

@Dao
interface CustomColorDao {
    @Query("SELECT * FROM custom_colors ORDER BY rowid")
    fun observe(): Flow<List<CustomColor>>

    @Query("SELECT * FROM custom_colors ORDER BY rowid")
    suspend fun all(): List<CustomColor>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(color: CustomColor)

    @Query("DELETE FROM custom_colors WHERE hex = :hex")
    suspend fun delete(hex: String)
}

internal data class FolderColor(
    val key: String,
    val label: String,
    val lightBackground: Color,
    val darkBackground: Color,
    val lightInk: Color,
    val darkInk: Color,
    val lightAccent: Color,
    val darkAccent: Color,
    val isCustom: Boolean = false,
) {
    val taskBackground: Color
        @Composable get() = if (isSystemInDarkTheme()) darkBackground else lightBackground

    val ink: Color
        @Composable get() = if (isSystemInDarkTheme()) darkInk else lightInk

    val accent: Color
        @Composable get() = if (isSystemInDarkTheme()) darkAccent else lightAccent

    companion object {
        val BLUE = FolderColor(
            "blue", "青",
            Color(0xFFE1EFFF), Color(0xFF23374E), Color(0xFF284C79), Color(0xFFBFD9FF),
            Color(0xFF2E6BC6), Color(0xFF7CB3FF),
        )
        val SKY = FolderColor(
            "sky", "水色",
            Color(0xFFDFF4FF), Color(0xFF1E3A4C), Color(0xFF1B5675), Color(0xFFB5E6FF),
            Color(0xFF0E86C4), Color(0xFF67C8FF),
        )
        val CYAN = FolderColor(
            "cyan", "シアン",
            Color(0xFFDDF6F8), Color(0xFF1D3D42), Color(0xFF195B63), Color(0xFFB2ECF2),
            Color(0xFF0E8F9E), Color(0xFF5CD6E3),
        )
        val TEAL = FolderColor(
            "teal", "青緑",
            Color(0xFFDDF3EE), Color(0xFF1E3C37), Color(0xFF1D5A50), Color(0xFFB3E8DC),
            Color(0xFF178573), Color(0xFF62CFB9),
        )
        val GREEN = FolderColor(
            "green", "緑",
            Color(0xFFE1F2E9), Color(0xFF213B31), Color(0xFF285743), Color(0xFFB8E7CC),
            Color(0xFF2A855B), Color(0xFF6FD39E),
        )
        val LIME = FolderColor(
            "lime", "黄緑",
            Color(0xFFEAF5D8), Color(0xFF2D3C1E), Color(0xFF425C1E), Color(0xFFD0EAAB),
            Color(0xFF5D8A1E), Color(0xFFA3D95B),
        )
        val YELLOW = FolderColor(
            "yellow", "黄",
            Color(0xFFFFF6D6), Color(0xFF423919), Color(0xFF6B560F), Color(0xFFFFE596),
            Color(0xFFB58D0A), Color(0xFFF5CE4E),
        )
        val AMBER = FolderColor(
            "amber", "琥珀",
            Color(0xFFFFEED4), Color(0xFF47351B), Color(0xFF734B14), Color(0xFFFFD699),
            Color(0xFFC77812), Color(0xFFFFB85C),
        )
        val ORANGE = FolderColor(
            "orange", "オレンジ",
            Color(0xFFFFEADC), Color(0xFF4D3525), Color(0xFF773F26), Color(0xFFFFC8AA),
            Color(0xFFD45D2A), Color(0xFFFF9D6E),
        )
        val CORAL = FolderColor(
            "coral", "珊瑚",
            Color(0xFFFFE5DF), Color(0xFF4C2D28), Color(0xFF7C352B), Color(0xFFFFC1B8),
            Color(0xFFD94E3B), Color(0xFFFF8E7F),
        )
        val ROSE = FolderColor(
            "rose", "赤",
            Color(0xFFFAE3ED), Color(0xFF492C38), Color(0xFF77314E), Color(0xFFF9BFD8),
            Color(0xFFC83E73), Color(0xFFF783B4),
        )
        val PINK = FolderColor(
            "pink", "ピンク",
            Color(0xFFFDE4F4), Color(0xFF48293E), Color(0xFF752D5F), Color(0xFFFBBEE9),
            Color(0xFFC43C9B), Color(0xFFF584D3),
        )
        val PURPLE = FolderColor(
            "purple", "紫",
            Color(0xFFF0E5FA), Color(0xFF3C2E4F), Color(0xFF553373), Color(0xFFE1C6FA),
            Color(0xFF7E48B5), Color(0xFFC394F7),
        )
        val INDIGO = FolderColor(
            "indigo", "藍",
            Color(0xFFE5E8FC), Color(0xFF282E52), Color(0xFF353F7D), Color(0xFFC5CDFC),
            Color(0xFF4959C2), Color(0xFF93A2FA),
        )
        val BROWN = FolderColor(
            "brown", "茶",
            Color(0xFFF2E8E1), Color(0xFF3F3129), Color(0xFF5E4233), Color(0xFFE3CBBF),
            Color(0xFF8A5D46), Color(0xFFC99E88),
        )
        val SLATE = FolderColor(
            "slate", "グレー",
            Color(0xFFE9ECF0), Color(0xFF2D333B), Color(0xFF3F4954), Color(0xFFCFD6DF),
            Color(0xFF5D6B7A), Color(0xFFA2B0BF),
        )

        val entries: List<FolderColor> = listOf(
            BLUE, SKY, CYAN, TEAL, GREEN, LIME, YELLOW, AMBER,
            ORANGE, CORAL, ROSE, PINK, PURPLE, INDIGO, BROWN, SLATE,
        )

        private val hexPattern = Regex("^#[0-9A-Fa-f]{6}$")

        fun normalizeHex(raw: String): String? {
            val trimmed = raw.trim().let { if (it.startsWith("#")) it else "#$it" }
            return if (hexPattern.matches(trimmed)) trimmed.uppercase(Locale.ROOT) else null
        }

        fun from(key: String?, customLabels: Map<String, String> = emptyMap()): FolderColor? {
            if (key.isNullOrBlank()) return null
            val trimmed = key.trim()
            entries.firstOrNull { it.key.equals(trimmed, ignoreCase = true) || it.label == trimmed }?.let { return it }
            val hex = if (hexPattern.matches(trimmed)) trimmed.uppercase(Locale.ROOT) else return null
            return fromHex(hex, customLabels[hex] ?: hex)
        }

        fun fromHex(hex: String, label: String = hex): FolderColor {
            val clean = hex.removePrefix("#").uppercase(Locale.ROOT)
            val rgb = clean.toInt(16)
            val r = ((rgb shr 16) and 0xFF) / 255f
            val g = ((rgb shr 8) and 0xFF) / 255f
            val b = (rgb and 0xFF) / 255f
            val (h, s, l) = rgbToHsl(r, g, b)
            return if (s < 0.08f) {
                FolderColor(
                    key = "#$clean",
                    label = label,
                    lightBackground = hslToColor(h, s, 0.91f),
                    darkBackground = hslToColor(h, s, 0.22f),
                    lightInk = hslToColor(h, s, 0.25f),
                    darkInk = hslToColor(h, s, 0.86f),
                    lightAccent = hslToColor(h, s, 0.42f),
                    darkAccent = hslToColor(h, s, 0.72f),
                    isCustom = true,
                )
            } else {
                FolderColor(
                    key = "#$clean",
                    label = label,
                    lightBackground = hslToColor(h, s.coerceIn(0.35f, 0.85f), 0.92f),
                    darkBackground = hslToColor(h, s.coerceIn(0.28f, 0.60f), 0.22f),
                    lightInk = hslToColor(h, s.coerceIn(0.45f, 0.85f), 0.28f),
                    darkInk = hslToColor(h, s.coerceIn(0.45f, 0.90f), 0.84f),
                    lightAccent = hslToColor(h, s.coerceIn(0.55f, 0.92f), l.coerceIn(0.36f, 0.52f)),
                    darkAccent = hslToColor(h, s.coerceIn(0.55f, 0.95f), l.coerceIn(0.62f, 0.78f)),
                    isCustom = true,
                )
            }
        }
    }
}

internal fun rgbToHsl(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val l = (max + min) / 2f
    if (max == min) return Triple(0f, 0f, l)
    val d = max - min
    val s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
    val h = when (max) {
        r -> ((g - b) / d + if (g < b) 6f else 0f) * 60f
        g -> ((b - r) / d + 2f) * 60f
        else -> ((r - g) / d + 4f) * 60f
    }
    return Triple(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

internal fun hslToColor(h: Float, s: Float, l: Float): Color {
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = l - c / 2f
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
    )
}

internal fun hslToHex(h: Float, s: Float, l: Float): String {
    val color = hslToColor(h, s, l)
    val r = (color.red * 255f).roundToInt().coerceIn(0, 255)
    val g = (color.green * 255f).roundToInt().coerceIn(0, 255)
    val b = (color.blue * 255f).roundToInt().coerceIn(0, 255)
    return String.format(Locale.ROOT, "#%02X%02X%02X", r, g, b)
}

@Composable
internal fun CustomColorDialog(
    initialHex: String? = null,
    initialLabel: String = "",
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onSave: (hex: String, label: String) -> Unit,
) {
    val startHex = remember(initialHex) {
        initialHex?.let(FolderColor::normalizeHex) ?: "#2A9D8F"
    }
    val initialHsl = remember(startHex) {
        val rgb = startHex.removePrefix("#").toInt(16)
        rgbToHsl(
            ((rgb shr 16) and 0xFF) / 255f,
            ((rgb shr 8) and 0xFF) / 255f,
            (rgb and 0xFF) / 255f,
        )
    }
    var hue by rememberSaveable(startHex) { mutableFloatStateOf(initialHsl.first) }
    var saturation by rememberSaveable(startHex) { mutableFloatStateOf(initialHsl.second.coerceAtLeast(0.2f)) }
    var lightness by rememberSaveable(startHex) { mutableFloatStateOf(initialHsl.third.coerceIn(0.25f, 0.75f)) }
    var hexInput by rememberSaveable(startHex) { mutableStateOf(startHex) }
    var label by rememberSaveable(startHex) { mutableStateOf(initialLabel) }

    val currentHex = FolderColor.normalizeHex(hexInput) ?: hslToHex(hue, saturation, lightness)
    val preview = remember(currentHex, label) {
        FolderColor.fromHex(currentHex, label.trim().ifEmpty { currentHex })
    }

    fun syncFromSliders(h: Float = hue, s: Float = saturation, l: Float = lightness) {
        hue = h
        saturation = s
        lightness = l
        hexInput = hslToHex(h, s, l)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("カスタムカラーを作成") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(preview.taskBackground)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text("予定の表示例", color = preview.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(preview.accent.copy(alpha = if (isSystemInDarkTheme()) 0.28f else 0.16f))
                            .border(1.5.dp, preview.accent, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(8.dp).background(preview.accent, RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(5.dp))
                        Text("タスク例", color = preview.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedTextField(
                    value = label,
                    onValueChange = { if (it.length <= 16) label = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("色の名前（任意）") },
                    placeholder = { Text("例: ゼミ、サークル") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { raw ->
                        if (raw.length <= 7) {
                            hexInput = raw
                            FolderColor.normalizeHex(raw)?.let { valid ->
                                val rgb = valid.removePrefix("#").toInt(16)
                                val (h, s, l) = rgbToHsl(
                                    ((rgb shr 16) and 0xFF) / 255f,
                                    ((rgb shr 8) and 0xFF) / 255f,
                                    (rgb and 0xFF) / 255f,
                                )
                                hue = h
                                saturation = s
                                lightness = l
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("カラーコード (#RRGGBB)") },
                    isError = FolderColor.normalizeHex(hexInput) == null,
                    singleLine = true,
                    trailingIcon = {
                        Box(
                            Modifier.padding(end = 8.dp).size(22.dp)
                                .background(preview.accent, CircleShape)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                )
                Text("色相", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = hue,
                    onValueChange = { syncFromSliders(h = it) },
                    valueRange = 0f..360f,
                    modifier = Modifier.height(28.dp),
                    colors = SliderDefaults.colors(thumbColor = preview.accent, activeTrackColor = preview.accent),
                )
                Text("鮮やかさ", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = saturation,
                    onValueChange = { syncFromSliders(s = it) },
                    valueRange = 0f..1f,
                    modifier = Modifier.height(28.dp),
                    colors = SliderDefaults.colors(thumbColor = preview.accent, activeTrackColor = preview.accent),
                )
                Text("明るさ", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = lightness,
                    onValueChange = { syncFromSliders(l = it) },
                    valueRange = 0.2f..0.8f,
                    modifier = Modifier.height(28.dp),
                    colors = SliderDefaults.colors(thumbColor = preview.accent, activeTrackColor = preview.accent),
                )
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("この保存済みカラーを削除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } },
        confirmButton = {
            Button(
                enabled = FolderColor.normalizeHex(currentHex) != null,
                onClick = { onSave(currentHex, label.trim().ifEmpty { currentHex }) },
            ) { Text("この色を使う") }
        },
    )
}
