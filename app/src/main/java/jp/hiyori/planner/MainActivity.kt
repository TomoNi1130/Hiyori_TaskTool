package jp.hiyori.planner

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

private const val undoNoticeMillis = 1_000L

private data class UndoNotice(override val message: String) : SnackbarVisuals {
    override val actionLabel = "元に戻す"
    override val withDismissAction = true
    override val duration = SnackbarDuration.Indefinite
}

internal val plannerAddClearance = 72.dp

class MainActivity : ComponentActivity() {
    private val plannerApp get() = application as PlannerApplication
    private var permission by mutableStateOf(ReminderPermission())
    private var widgetOpen by mutableStateOf<WidgetOpen?>(null)
    private var externalHiyoriUri by mutableStateOf<Uri?>(null)
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshReminderSettings()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        val transparent = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(transparent, transparent),
            navigationBarStyle = SystemBarStyle.auto(transparent, android.graphics.Color.BLACK),
        )
        setContent {
            val holidays by produceState<Map<Long, String>>(emptyMap()) {
                value = withContext(Dispatchers.IO) { plannerApp.holidays }
            }
            PlannerTheme {
                PlannerScreen(
                    database = plannerApp.database,
                    folderStore = plannerApp.folderStore,
                    reminders = plannerApp.reminders,
                    permission = permission,
                    onAllowNotifications = ::allowNotifications,
                    onAllowExactAlarm = ::allowExactAlarm,
                    holidays = holidays,
                    widgetOpen = widgetOpen,
                    onWidgetOpened = { widgetOpen = null },
                    externalHiyoriUri = externalHiyoriUri,
                    onExternalHiyoriHandled = { externalHiyoriUri = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent) {
        if (intent.action == openDeadlinesAction) {
            widgetOpen = WidgetOpen(intent.getStringExtra(widgetEntryId))
        } else if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            externalHiyoriUri = intent.data
        }
    }

    override fun onResume() {
        super.onResume()
        refreshReminderSettings(delayMillis = 400L)
    }

    private fun refreshReminderSettings(delayMillis: Long = 0L) {
        lifecycleScope.launch {
            if (delayMillis > 0L) delay(delayMillis)
            val reminders = plannerApp.reminders
            permission = withContext(Dispatchers.IO) {
                ReminderPermission(reminders.canNotify(), reminders.canScheduleExactly())
            }
            try {
                reminders.reschedule()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("PlannerReminders", "Unable to schedule reminders", error)
            }
        }
    }

    private fun allowNotifications() {
        val preferences = getPreferences(MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!preferences.getBoolean("requestedNotifications", false) ||
                shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
        ) {
            preferences.edit().putBoolean("requestedNotifications", true).apply()
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun allowExactAlarm() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", packageName, null)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Androidの設定で「アラームとリマインダー」を許可してください。", Toast.LENGTH_LONG).show()
        }
    }
}

internal data class ReminderPermission(val notifications: Boolean = false, val exact: Boolean = false)

private data class PlannerLoad(
    val entries: List<PlannerEntry>? = null,
    val calendarEntries: CalendarEntries = CalendarEntries(emptyList()),
    val failed: Boolean = false,
)
private data class WidgetOpen(val entryId: String?)
private enum class PlannerSection { CALENDAR, LIST, FOLDERS }

private enum class ListFilter(val label: String) {
    ALL("すべて"),
    DEADLINE("締切順"),
    TASKS("タスク"),
    OPEN("未完了"),
    LATE("予定日を過ぎた"),
    UNDATED("日付未定"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun PlannerScreen(
    database: PlannerDatabase,
    folderStore: PlannerFolderStore,
    reminders: PlannerReminders,
    permission: ReminderPermission,
    onAllowNotifications: () -> Unit,
    onAllowExactAlarm: () -> Unit,
    holidays: Map<Long, String>,
    widgetOpen: WidgetOpen?,
    onWidgetOpened: () -> Unit,
    externalHiyoriUri: Uri?,
    onExternalHiyoriHandled: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val today = LocalDate.now()
    val dao = database.planner()
    var section by rememberSaveable { mutableStateOf(PlannerSection.CALENDAR) }
    var visitedSections by remember { mutableStateOf(setOf(section)) }
    if (section !in visitedSections) visitedSections = visitedSections + section
    val calendarTab = section == PlannerSection.CALENDAR
    var activeFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var folderStatusFilter by rememberSaveable { mutableStateOf(FolderStatusFilter.OPEN) }
    val folderEntries by folderStore.flow.collectAsState(initial = emptyList())
    val customColors by folderStore.customColorsFlow.collectAsState(initial = emptyList())
    val folders = remember(folderEntries, customColors) { FolderTree(folderEntries, customColors) }
    var weekly by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(ListFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedEpochDay by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    var rescheduleId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable(stateSaver = EntryDraft.saver) { mutableStateOf<EntryDraft?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val selectedDay = LocalDate.ofEpochDay(selectedEpochDay)
    val pager = rememberPagerState(initialPage = monthPage(YearMonth.from(selectedDay))) { monthPageCount }
    val canGoPrev by remember(pager) { derivedStateOf { pager.currentPage > 0 } }
    val canGoNext by remember(pager) { derivedStateOf { pager.currentPage < pager.pageCount - 1 } }
    LaunchedEffect(pager, weekly) {
        if (weekly) return@LaunchedEffect
        snapshotFlow { pager.settledPage to pager.isScrollInProgress }.collect { (page, moving) ->
            if (!moving) {
                val day = LocalDate.ofEpochDay(selectedEpochDay)
                val month = monthAt(page)
                if (YearMonth.from(day) != month) {
                    selectedEpochDay = month.atDay(day.dayOfMonth.coerceAtMost(month.lengthOfMonth())).toEpochDay()
                }
            }
        }
    }
    val load by produceState(PlannerLoad(), dao, revision) {
        value = PlannerLoad()
        try {
            dao.observeAll().collect { list ->
                val calendar = withContext(Dispatchers.Default) { CalendarEntries(list) }
                value = PlannerLoad(entries = list, calendarEntries = calendar)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            value = PlannerLoad(failed = true)
        }
    }
    val entries = load.entries
    val calendarEntries = load.calendarEntries
    val listEntries = remember(section, entries, filter, query, today) {
        if (section != PlannerSection.LIST) return@remember emptyList()
        val search = query.trim()
        val todayEpoch = today.toEpochDay()
        val rows = entries.orEmpty().filter { entry ->
            entry.title.contains(search, ignoreCase = true) && when (filter) {
                ListFilter.ALL -> true
                ListFilter.TASKS -> entry.isTaskEntry
                ListFilter.OPEN -> !entry.completed
                ListFilter.LATE -> !entry.completed &&
                    ((entry.lastScheduledDay ?: entry.deadline)?.let { it < todayEpoch } == true)
                ListFilter.UNDATED -> entry.primaryDay == null
                ListFilter.DEADLINE -> !entry.completed && entry.deadline != null
            }
        }
        if (filter == ListFilter.DEADLINE) rows.sortedWith(compareBy({ it.deadline }, { it.id })) else rows
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val widgets = remember(context) { AppWidgetManager.getInstance(context) }
    val drag = remember { CalendarDragState() }
    val addDrag = remember { CalendarAddDrag() }
    var showShortcuts by rememberSaveable { mutableStateOf(false) }
    val backup = remember(context, database) { PlannerBackup(context.contentResolver, database) }
    val calendarImport = remember(context, database) { CalendarImport(context.contentResolver, database) }
    val hiyoriImporter = remember(context, database, folderStore) {
        HiyoriPackageImporter(context.contentResolver, database, folderStore)
    }
    var importedSources by remember { mutableStateOf<List<CalendarSource>?>(null) }
    var importedHiyoriPackage by remember { mutableStateOf<HiyoriImportPackage?>(null) }
    var showBackup by rememberSaveable { mutableStateOf(false) }
    var showAgenda by rememberSaveable { mutableStateOf(false) }
    var backupRunning by remember { mutableStateOf(false) }

    fun runBackup(failure: String, action: suspend () -> String?) {
        if (backupRunning) return
        backupRunning = true
        scope.launch {
            val message = try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("PlannerBackup", failure, error)
                error.message?.takeIf { it.isNotBlank() && error is IllegalArgumentException } ?: failure
            } finally {
                backupRunning = false
            }
            if (message != null) snackbar.showSnackbar(message)
        }
    }

    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let {
            runBackup("バックアップを書き出せませんでした。") {
                val saved = backup.export(it)
                "予定・タスク${saved.tasks}件とフォルダ${saved.folders}件を書き出しました。"
            }
        }
    }
    val restoreBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runBackup("復元できませんでした。日和のバックアップファイルを選んでください。") {
                val restored = backup.restore(it)
                reminders.reschedule()
                DeadlineWidget.requestRefresh(context)
                if (restored == BackupCount(0, 0)) "新しく復元する予定やフォルダはありませんでした。"
                else "予定・タスク${restored.tasks}件とフォルダ${restored.folders}件を復元しました。"
            }
        }
    }
    val openCalendarFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runBackup("ZIPまたはICSファイルを読み込めませんでした。") {
                importedSources = calendarImport.read(it)
                "読み込むカレンダーと期間を選べます。"
            }
        }
    }
    val openHiyoriFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runBackup(".hiyori ファイルを読み込めませんでした。") {
                importedHiyoriPackage = hiyoriImporter.readAndAnalyze(it)
                null
            }
        }
    }

    LaunchedEffect(externalHiyoriUri) {
        val uri = externalHiyoriUri ?: return@LaunchedEffect
        onExternalHiyoriHandled()
        runBackup(".hiyori ファイルを読み込めませんでした。") {
            importedHiyoriPackage = hiyoriImporter.readAndAnalyze(uri)
            null
        }
    }

    val listScroll = rememberLazyListState()

    fun jumpToDay(day: LocalDate) {
        if (weekly) {
            selectedEpochDay = day.toEpochDay()
            return
        }
        val page = monthPage(YearMonth.from(day))
        scope.launch {
            if (pager.settledPage != page || pager.isScrollInProgress) {
                pager.animateScrollToPage(page, animationSpec = tween(260, easing = FastOutSlowInEasing))
            }
            selectedEpochDay = day.toEpochDay()
        }
    }

    fun moveMonth(offset: Int) {
        if (weekly) {
            selectedEpochDay = selectedDay.plusWeeks(offset.toLong()).toEpochDay()
            return
        }
        val page = pager.targetPage + offset
        if (page in 0 until pager.pageCount) {
            scope.launch {
                pager.animateScrollToPage(page, animationSpec = tween(260, easing = FastOutSlowInEasing))
            }
        }
    }

    fun switchCalendarView() {
        drag.cancel()
        addDrag.cancel()
        if (weekly) pager.requestScrollToPage(monthPage(YearMonth.from(selectedDay)))
        weekly = !weekly
    }

    fun addOnDay(day: Long) {
        selectedEpochDay = day
        showAgenda = false
        draft = EntryDraft(day = day)
    }

    fun open(entry: PlannerEntry) {
        val asTask = entry.isTaskEntry
        draft = EntryDraft(
            id = entry.id,
            title = entry.title,
            day = if (asTask) null else entry.day,
            minute = entry.minuteOfDay,
            editing = true,
            remind = entry.remind,
            deadline = if (asTask) entry.deadline ?: entry.day else entry.deadline,
            category = entry.category,
            endMinute = if (asTask) null else entry.endMinute,
            endDay = if (asTask) null else entry.endDay,
            notes = entry.notes.orEmpty(),
            location = entry.location.orEmpty(),
            isTask = asTask,
        )
    }

    LaunchedEffect(widgetOpen, entries) {
        if (widgetOpen != null && entries != null) {
            section = PlannerSection.LIST
            detailId = null
            rescheduleId = null
            showAgenda = false
            filter = ListFilter.DEADLINE
            query = ""
            listScroll.scrollToItem(0)
            entries.firstOrNull { it.id == widgetOpen.entryId }?.let(::open)
            onWidgetOpened()
        }
    }

    fun drop(entry: PlannerEntry, destination: CalendarDestination) {
        val original = entry.schedule()
        val updated = original.movedTo(destination)
        if (updated == original) return
        scope.launch {
            if (updated == null) {
                snackbar.showSnackbar(
                    if (entry.endDay == null) "終了時刻が翌日になるため移動できません。" else "指定の日付に移動できません。",
                )
                return@launch
            }
            try {
                reminders.update(listOf(entry.id)) {
                    check(dao.replaceSchedule(entry.id, original, updated))
                }
                snackbar.currentSnackbarData?.dismiss()
                val noticeText = if (entry.isTaskEntry) {
                    val dueDay = LocalDate.ofEpochDay(checkNotNull(updated.deadline ?: updated.day))
                    val timePart = updated.minute?.let { " ${timeLabel(it)}" }.orEmpty()
                    "締切を${dayLabel(dueDay)}${timePart}に変更しました。"
                } else {
                    val firstDay = LocalDate.ofEpochDay(checkNotNull(updated.day))
                    val label = updated.endDay?.let { "${dayLabel(firstDay)}〜${dayLabel(LocalDate.ofEpochDay(it))}" }
                        ?: dayLabel(firstDay) + (updated.minute?.let { " ${timeLabel(it)}" } ?: "")
                    "${label}に移動しました。"
                }
                val result = snackbar.showSnackbar(UndoNotice(noticeText))
                if (result == SnackbarResult.ActionPerformed) {
                    reminders.update(listOf(entry.id)) {
                        check(dao.replaceSchedule(entry.id, updated, original))
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                snackbar.showSnackbar("日時を変更できませんでした。")
            }
        }
    }

    fun completeBySwipe(entry: PlannerEntry) {
        val next = !entry.completed
        scope.launch {
            try {
                var changed = false
                reminders.update(listOf(entry.id)) {
                    changed = dao.setCompletion(entry.id, expected = entry.completed, completed = next) == 1
                }
                if (!changed) return@launch
                snackbar.currentSnackbarData?.dismiss()
                val notice = UndoNotice(if (next) "完了にしました。" else "未完了に戻しました。")
                if (snackbar.showSnackbar(notice) == SnackbarResult.ActionPerformed) {
                    reminders.update(listOf(entry.id)) {
                        dao.setCompletion(entry.id, expected = next, completed = entry.completed)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                snackbar.showSnackbar("完了状態を更新できませんでした。")
            }
        }
    }

    fun toggle(entry: PlannerEntry) {
        scope.launch {
            try {
                reminders.update(listOf(entry.id)) { dao.toggleCompletion(entry.id) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                snackbar.showSnackbar("完了状態を更新できませんでした。")
            }
        }
    }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    if (calendarTab) {
                        CalendarTopBarTitle(
                            weekly = weekly,
                            selectedDay = selectedDay,
                            pager = pager,
                            onClick = { context.showPlannerDatePicker(selectedDay, onDate = ::jumpToDay) },
                        )
                    } else if (section == PlannerSection.FOLDERS) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "フォルダ",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FolderStatusFilter.entries.forEach { mode ->
                                    FilterChip(
                                        selected = folderStatusFilter == mode,
                                        onClick = { folderStatusFilter = mode },
                                        label = { Text(mode.label, maxLines = 1, softWrap = false) },
                                        modifier = Modifier.testTag("folder-status-${mode.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                    } else {
                        Text("予定リスト", fontWeight = FontWeight.Bold)
                    }
                },
                navigationIcon = {
                    if (calendarTab) {
                        IconButton(onClick = { moveMonth(-1) }, enabled = weekly || canGoPrev) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = if (weekly) "前の週" else "前の月")
                        }
                    }
                },
                actions = {
                    if (calendarTab) {
                        IconButton(onClick = { moveMonth(1) }, enabled = weekly || canGoNext) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = if (weekly) "次の週" else "次の月")
                        }
                        TextButton(onClick = { jumpToDay(today) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("今日")
                        }
                        IconButton(onClick = ::switchCalendarView, modifier = Modifier.semantics {
                            contentDescription = if (weekly) "月表示" else "週表示"
                        }) { Text(if (weekly) "月" else "週", color = colors.primary, fontWeight = FontWeight.Bold) }
                    }
                    IconButton(onClick = { showBackup = true }, enabled = !backupRunning && entries != null) {
                        if (backupRunning) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.MoreVert, contentDescription = "バックアップ")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
        bottomBar = {
            PlannerBottomBar(
                section,
                onTab = {
                    section = it
                    drag.cancel()
                    addDrag.cancel()
                },
                onShortcuts = { showShortcuts = true },
            )
        },
        floatingActionButton = {
            if (entries != null) {
                val placement = if (calendarTab && !weekly) Modifier.offset(x = 10.dp, y = 8.dp) else Modifier
                SmallFloatingActionButton(
                    onClick = {
                        if (calendarTab) {
                            if (weekly || !pager.isScrollInProgress) addOnDay(selectedEpochDay)
                        } else {
                            val folder = if (section == PlannerSection.FOLDERS) folders[activeFolder]?.id.orEmpty() else ""
                            val startAsTask = section == PlannerSection.LIST &&
                                (filter == ListFilter.TASKS || filter == ListFilter.DEADLINE)
                            draft = EntryDraft(day = null, category = folder, isTask = startAsTask)
                        }
                    },
                    modifier = placement.size(48.dp).dragCalendarAdd(
                        addDrag,
                        enabled = calendarTab,
                        canStart = { weekly || !pager.isScrollInProgress },
                        onPick = ::addOnDay,
                    ),
                    shape = CircleShape,
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "登録")
                }
            }
        },
        snackbarHost = {
            val current = snackbar.currentSnackbarData
            val accessibility = LocalAccessibilityManager.current
            LaunchedEffect(current, accessibility) {
                if (current?.visuals is UndoNotice) {
                    val timeout = accessibility?.calculateRecommendedTimeoutMillis(
                        undoNoticeMillis, containsText = true, containsControls = true,
                    ) ?: undoNoticeMillis
                    delay(timeout)
                    current.dismiss()
                }
            }
            SnackbarHost(snackbar)
        },
    ) { inset ->
        if (entries == null) {
            Box(Modifier.fillMaxSize().padding(inset), contentAlignment = Alignment.Center) {
                if (load.failed) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("予定を読み込めませんでした。")
                        TextButton(onClick = { revision++ }) { Text("再試行") }
                    }
                } else {
                    CircularProgressIndicator(Modifier.semantics { contentDescription = "読み込み中" })
                }
            }
        } else {
            Box(Modifier.fillMaxSize().padding(inset)) {
                if (PlannerSection.CALENDAR in visitedSections) {
                    KeepAliveTab(visible = calendarTab, modifier = Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize()) {
                            val openDay: (LocalDate) -> Unit = { day ->
                                if (draft == null) {
                                    selectedEpochDay = day.toEpochDay()
                                    showAgenda = true
                                }
                            }
                            if (weekly) {
                                WeekCalendar(
                                    selectedDay, today, calendarEntries, holidays, folders, drag, addDrag, openDay,
                                    { detailId = it.id }, ::drop,
                                )
                            } else {
                                MonthCalendar(
                                    pager = pager, today = today, selected = selectedDay, calendarEntries = calendarEntries,
                                    holidays = holidays, folders = folders, drag = drag, addDrag = addDrag, onDrop = ::drop, onDay = openDay,
                                    onEntry = { detailId = it.id },
                                    onAdd = { day -> addOnDay(day.toEpochDay()) },
                                    onRange = { first, last ->
                                        showAgenda = false
                                        val lastDate = LocalDate.ofEpochDay(last)
                                        selectedEpochDay = if (YearMonth.from(lastDate) == monthAt(pager.currentPage)) last else first
                                        draft = EntryDraft(day = first, endDay = last.takeUnless { it == first })
                                    },
                                )
                            }
                            CalendarDragPreview(drag, Modifier.matchParentSize())
                            CalendarAddCursor(addDrag, Modifier.matchParentSize())
                        }
                    }
                }
                if (PlannerSection.FOLDERS in visitedSections) {
                    KeepAliveTab(visible = section == PlannerSection.FOLDERS, modifier = Modifier.fillMaxSize()) {
                        FolderScreen(
                            folders, folderStore, entries, folders[activeFolder]?.id,
                            statusFilter = folderStatusFilter,
                            onSelect = { activeFolder = it }, onEdit = ::open, onToggle = ::toggle,
                            onMessage = { message -> scope.launch { snackbar.showSnackbar(message) } },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (PlannerSection.LIST in visitedSections) {
                    KeepAliveTab(visible = section == PlannerSection.LIST, modifier = Modifier.fillMaxSize()) {
                        Column(Modifier.fillMaxSize()) {
                            OutlinedTextField(
                                value = query, onValueChange = { query = it }, label = { Text("予定・タスクを検索") },
                                singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                trailingIcon = {
                                    if (query.isNotEmpty()) {
                                        IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "検索をクリア") }
                                    }
                                },
                            )
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ListFilter.entries.forEach { mode ->
                                    FilterChip(selected = filter == mode, onClick = {
                                        filter = mode
                                        scope.launch { listScroll.scrollToItem(0) }
                                    }, label = { Text(mode.label) })
                                }
                            }
                            if (filter == ListFilter.DEADLINE && widgets.isRequestPinAppWidgetSupported) {
                                TextButton(
                                    onClick = { widgets.requestPinAppWidget(ComponentName(context, DeadlineWidget::class.java), null, null) },
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                ) { Text("ウィジェットを追加") }
                            }
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                state = listScroll,
                                contentPadding = PaddingValues(bottom = plannerAddClearance),
                            ) {
                                if (listEntries.isEmpty()) {
                                    item { EmptyState(if (entries.isEmpty()) "登録された予定はありません" else "該当する予定はありません") }
                                } else if (filter == ListFilter.DEADLINE) {
                                    items(listEntries, key = { it.id }) { entry ->
                                        SwipeableTaskRow(entry, { completeBySwipe(entry) }, { rescheduleId = entry.id }) {
                                            EntryRow(entry, folders, onEdit = { open(entry) }, onToggle = { toggle(entry) }, showDeadline = true)
                                        }
                                    }
                                } else {
                                    listEntries.groupBy(PlannerEntry::primaryDay).forEach { (day, daily) ->
                                        stickyHeader(key = "day-$day") {
                                            Surface(color = colors.surfaceVariant) {
                                                if (day == null) {
                                                    Text("日付未定", Modifier.fillMaxWidth().padding(14.dp), fontWeight = FontWeight.Bold)
                                                } else {
                                                    DayHeading(LocalDate.ofEpochDay(day), daily.size, today)
                                                }
                                            }
                                        }
                                        items(daily, key = { it.id }) { entry ->
                                            SwipeableTaskRow(entry, { completeBySwipe(entry) }, { rescheduleId = entry.id }) {
                                                EntryRow(entry, folders, onEdit = { open(entry) }, onToggle = { toggle(entry) })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (calendarTab && showAgenda && draft == null && detailId == null && entries != null) {
        DayAgenda(
            day = selectedDay,
            today = today,
            entries = calendarEntries.on(selectedEpochDay),
            folders = folders,
            holiday = holidays[selectedEpochDay],
            onDismiss = { showAgenda = false },
            onAdd = { draft = EntryDraft(day = selectedEpochDay) },
            onEdit = ::open,
            onToggle = ::toggle,
        )
    }

    if (showShortcuts) {
        CalendarShortcuts(
            weekly = weekly,
            onDismiss = { showShortcuts = false },
            onToday = {
                showShortcuts = false
                section = PlannerSection.CALENDAR
                jumpToDay(today)
            },
            onSwitchView = {
                showShortcuts = false
                section = PlannerSection.CALENDAR
                switchCalendarView()
            },
            onDeadlines = {
                showShortcuts = false
                section = PlannerSection.LIST
                filter = ListFilter.DEADLINE
                query = ""
                scope.launch { listScroll.scrollToItem(0) }
            },
            onImportHiyori = {
                showShortcuts = false
                openHiyoriFile.launch(arrayOf("*/*"))
            },
        )
    }

    if (showBackup) {
        AlertDialog(
            onDismissRequest = { showBackup = false },
            title = { Text("バックアップ・インポート") },
            text = {
                Column {
                    Text("予定やタスクを保存したり、外部ファイルから日和に追加したりできます。")
                    TextButton(onClick = {
                        showBackup = false
                        openHiyoriFile.launch(arrayOf("*/*"))
                    }) { Text(".hiyori ファイルをインポート") }
                    TextButton(onClick = {
                        showBackup = false
                        openCalendarFile.launch(arrayOf("*/*"))
                    }) { Text("Googleカレンダーから読み込む") }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showBackup = false
                    exportBackup.launch("日和-$today.json")
                }) { Text("書き出す") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showBackup = false
                    restoreBackup.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
                }) { Text("復元する") }
            },
        )
    }

    importedHiyoriPackage?.let { pkg ->
        HiyoriImportDialog(
            importer = hiyoriImporter,
            pkg = pkg,
            folders = folders,
            reminders = reminders,
            onDismiss = { importedHiyoriPackage = null },
            onImported = { summary ->
                importedHiyoriPackage = null
                DeadlineWidget.requestRefresh(context)
                scope.launch {
                    val msg = buildString {
                        append("インポート完了: 予定 ${summary.addedEvents}件、タスク ${summary.addedTasks}件")
                        if (summary.updated > 0) append("、更新 ${summary.updated}件")
                        if (summary.skippedDuplicates > 0) append("、重複スキップ ${summary.skippedDuplicates}件")
                    }
                    snackbar.showSnackbar(msg)
                }
            },
        )
    }

    importedSources?.let { sources ->
        CalendarImportDialog(
            importer = calendarImport, sources = sources, folders = folders,
            onDismiss = { importedSources = null },
            onSaved = { added, duplicates, skipped ->
                importedSources = null
                scope.launch {
                    snackbar.showSnackbar("追加 ${added}件、重複 ${duplicates}件、読み込めなかった予定 ${skipped}件")
                }
            },
        )
    }

    entries?.firstOrNull { it.id == rescheduleId }?.let { entry ->
        ListDateSheet(entry, today, onDismiss = { rescheduleId = null }) { date ->
            rescheduleId = null
            drop(entry, CalendarDestination(date.toEpochDay()))
        }
    }

    entries?.firstOrNull { it.id == detailId }?.let { entry ->
        EntryDetails(
            entry, folders, today, { detailId = null },
            onEdit = {
                detailId = null
                open(entry)
            },
        )
    }

    draft?.let { current ->
        EntryEditor(
            draft = current,
            onChange = { draft = it },
            onDismiss = { draft = null },
            dao = dao,
            folders = folders,
            folderStore = folderStore,
            reminders = reminders,
            permission = permission,
            onAllowNotifications = onAllowNotifications,
            onAllowExactAlarm = onAllowExactAlarm,
        )
    }
}

@Composable
private fun KeepAliveTab(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        content = content,
        modifier = if (visible) modifier else Modifier.clearAndSetSemantics {},
    ) { measurables, constraints ->
        if (!visible) {
            layout(0, 0) {}
        } else {
            val placeables = measurables.map { it.measure(constraints) }
            val width = placeables.maxOfOrNull { it.width } ?: constraints.minWidth
            val height = placeables.maxOfOrNull { it.height } ?: constraints.minHeight
            layout(width, height) {
                placeables.forEach { it.placeRelative(0, 0) }
            }
        }
    }
}

@Composable
private fun CalendarTopBarTitle(
    weekly: Boolean,
    selectedDay: LocalDate,
    pager: PagerState,
    onClick: () -> Unit,
) {
    val label = if (weekly) {
        val start = weekStart(selectedDay)
        val end = start.plusDays(6)
        "${start.monthValue}/${start.dayOfMonth}〜${end.monthValue}/${end.dayOfMonth}"
    } else {
        val visibleMonth = monthAt(pager.currentPage)
        "${visibleMonth.year}年 ${visibleMonth.monthValue}月"
    }
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun PlannerBottomBar(section: PlannerSection, onTab: (PlannerSection) -> Unit, onShortcuts: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface) {
        Column {
            HorizontalDivider(color = colors.outlineVariant)
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlannerTab("カレンダー", Icons.Filled.DateRange, section == PlannerSection.CALENDAR, Modifier.weight(1.35f)) {
                    onTab(PlannerSection.CALENDAR)
                }
                PlannerTab("リスト", Icons.AutoMirrored.Filled.List, section == PlannerSection.LIST, Modifier.weight(1f)) {
                    onTab(PlannerSection.LIST)
                }
                PlannerTab("フォルダ", null, section == PlannerSection.FOLDERS, Modifier.weight(1f)) {
                    onTab(PlannerSection.FOLDERS)
                }
                IconButton(onClick = onShortcuts, modifier = Modifier.height(44.dp)) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "よく使う操作", modifier = Modifier.rotate(90f))
                }
            }
        }
    }
}

@Composable
private fun PlannerTab(
    label: String, icon: ImageVector?, active: Boolean, modifier: Modifier, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (active) colors.primaryContainer else colors.surface,
        contentColor = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier,
    ) {
        BoxWithConstraints(Modifier.selectable(selected = active, role = Role.Tab, onClick = onClick)) {
            val showIcon = maxWidth >= 95.dp && icon != null
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showIcon) Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarShortcuts(
    weekly: Boolean,
    onDismiss: () -> Unit,
    onToday: () -> Unit,
    onSwitchView: () -> Unit,
    onDeadlines: () -> Unit,
    onImportHiyori: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            Text("よく使う操作", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onToday, modifier = Modifier.fillMaxWidth()) { Text("今日へ") }
            TextButton(onClick = onSwitchView, modifier = Modifier.fillMaxWidth()) { Text(if (weekly) "月表示に切り替え" else "週表示に切り替え") }
            TextButton(onClick = onDeadlines, modifier = Modifier.fillMaxWidth()) { Text("締切順を見る") }
            TextButton(onClick = onImportHiyori, modifier = Modifier.fillMaxWidth()) { Text(".hiyori ファイルをインポート") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayAgenda(
    day: LocalDate,
    today: LocalDate,
    entries: List<PlannerEntry>,
    folders: FolderTree,
    holiday: String?,
    onDismiss: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (PlannerEntry) -> Unit,
    onToggle: (PlannerEntry) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DayHeading(day, entries.size, today, Modifier.weight(1f))
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "その日の予定を閉じる")
            }
        }
        holiday?.let { HolidayLabel(it, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) }
        if (entries.isEmpty()) {
            EmptyState("この日の予定・タスクはありません")
        } else {
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(entries, key = { it.id }) { entry ->
                    EntryRow(entry, folders, onEdit = { onEdit(entry) }, onToggle = { onToggle(entry) })
                }
            }
        }
        TextButton(onClick = onAdd, modifier = Modifier.padding(start = 12.dp, bottom = 8.dp)) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("この日に登録", Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun DayHeading(day: LocalDate, count: Int, today: LocalDate, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 9.dp, horizontal = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val date = if (day.year == today.year) dayLabel(day) else fullDayLabel(day)
        Text(date, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("${count}件", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EmptyState(message: String) {
    Text(
        message, Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 12.dp),
        textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EntryRow(
    entry: PlannerEntry, folders: FolderTree, onEdit: () -> Unit, onToggle: () -> Unit, showDeadline: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val category = folders.color(entry.category)
    val isTask = entry.isTaskEntry
    val todayEpoch = LocalDate.now().toEpochDay()
    val due = entry.deadline ?: (entry.day.takeIf { isTask })
    val overdue = isTask && !entry.completed && due != null && due < todayEpoch
    val accent = when {
        entry.completed -> colors.outline
        overdue -> overdueInk
        else -> category?.accent ?: colors.primary
    }
    Surface(
        modifier = Modifier.fillMaxWidth().drawBehind {
            if (isTask && !entry.completed) {
                drawRect(accent, Offset.Zero, Size(4.dp.toPx(), size.height))
            }
        },
        color = category?.taskBackground ?: colors.surface,
    ) {
        Column {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = entry.completed,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier.padding(start = 4.dp).semantics {
                        contentDescription = "${entry.title}の完了"
                    },
                )
                Row(
                    Modifier.weight(1f).clickable(onClickLabel = "編集", onClick = onEdit)
                        .padding(start = 2.dp, top = 8.dp, end = 14.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isTask) {
                                Text(
                                    "タスク",
                                    Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (entry.completed) colors.surfaceVariant else accent)
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                    color = if (entry.completed) colors.onSurfaceVariant else Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                entry.title,
                                color = if (entry.completed) colors.onSurfaceVariant else colors.onSurface,
                                fontWeight = if (isTask && !entry.completed) FontWeight.Bold else FontWeight.Medium,
                                textDecoration = if (entry.completed) TextDecoration.LineThrough else null,
                            )
                        }
                        val folder = folders.breadcrumb(entry.category)
                        if (folder.isNotEmpty()) {
                            Text(folder, color = colors.onSurfaceVariant, fontSize = 12.sp)
                        }
                        if (entry.endDay != null && !isTask) {
                            Text(entry.scheduledDateLabel(), color = colors.onSurfaceVariant, fontSize = 12.sp)
                        }
                        if ((showDeadline || isTask) && due != null) {
                            Text(
                                deadlineLabel(due, todayEpoch),
                                color = if (due < todayEpoch && !entry.completed) overdueInk else colors.primary,
                                fontSize = 13.sp,
                                fontWeight = if (isTask && !entry.completed) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                    entry.minuteOfDay?.takeUnless { showDeadline || entry.endDay != null }?.let {
                        val time = timeLabel(it) + (entry.endMinute?.let { end -> "〜${timeLabel(end)}" } ?: "")
                        Text(time, color = colors.primary, style = MaterialTheme.typography.labelLarge)
                    }
                    if (entry.remind && !entry.completed && !entry.reminderSent) {
                        Icon(
                            painterResource(R.drawable.ic_reminder), contentDescription = "リマインダーあり",
                            modifier = Modifier.size(18.dp), tint = colors.primary,
                        )
                    }
                }
            }
            HorizontalDivider(Modifier.padding(start = 52.dp), color = colors.outlineVariant, thickness = 0.5.dp)
        }
    }
}

@Composable
private fun EntryDetails(
    entry: PlannerEntry,
    folders: FolderTree,
    today: LocalDate,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
) {
    val isTask = entry.isTaskEntry
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (isTask) "種別 タスク" else "種別 予定",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(entry.scheduledDateLabel())
                entry.minuteOfDay?.let { start ->
                    if (isTask) {
                        Text("締切時刻 ${timeLabel(start)}")
                    } else if (entry.endDay != null) {
                        Text("開始時刻 ${timeLabel(start)}")
                        entry.endMinute?.let { Text("終了時刻 ${timeLabel(it)}") }
                    } else {
                        val end = entry.endMinute?.let { " 〜 ${timeLabel(it)}" }.orEmpty()
                        Text("時刻 ${timeLabel(start)}$end")
                    }
                }
                if (!isTask) {
                    entry.deadline?.let { Text(deadlineLabel(it, today.toEpochDay())) }
                }
                folders.breadcrumb(entry.category).takeIf { it.isNotEmpty() }?.let { Text(it) }
                Text(if (entry.completed) "完了済み" else "未完了")
                if (entry.remind) Text(if (isTask) "締切時刻に通知" else "開始時刻に通知")
                entry.location?.let { Text("場所 $it") }
                entry.notes?.let { Text(it) }
            }
        },
        confirmButton = { TextButton(onClick = onEdit) { Text("編集") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}
