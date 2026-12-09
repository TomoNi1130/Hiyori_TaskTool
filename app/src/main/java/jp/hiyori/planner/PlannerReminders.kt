package jp.hiyori.planner

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

private const val reminderAction = "jp.hiyori.planner.REMIND"
private const val scheduledTime = "scheduledTime"
private const val reminderChannel = "planner_reminders"
private const val notificationId = 1

internal fun reminderTime(day: Long, minute: Int, zone: ZoneId = ZoneId.systemDefault()): Long =
    LocalDate.ofEpochDay(day).atStartOfDay().plusMinutes(minute.toLong())
        .atZone(zone).toInstant().toEpochMilli()

internal class PlannerReminders(private val context: Context, private val dao: PlannerDao) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val lock = Mutex()
    @Volatile
    private var channelReady = false

    private fun ensureChannel() {
        if (channelReady) return
        synchronized(this) {
            if (channelReady) return
            notifications.createNotificationChannel(
                NotificationChannel(reminderChannel, "予定のリマインダー", NotificationManager.IMPORTANCE_DEFAULT),
            )
            channelReady = true
        }
    }

    fun canNotify(): Boolean {
        ensureChannel()
        return notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannel(reminderChannel)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun canScheduleExactly(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    suspend fun update(ids: List<String>, operation: suspend () -> Unit) = withContext(NonCancellable) {
        lock.withLock {
            operation()
            ids.forEach { id ->
                cancel(id)
                notifications.cancel(id, notificationId)
                dao.find(id)?.let(::schedule)
            }
        }
        DeadlineWidget.requestRefresh(context)
    }

    suspend fun reschedule() = withContext(Dispatchers.IO) {
        lock.withLock {
            ensureChannel()
            dao.pendingReminders().forEach { entry ->
                val dueAt = entry.dueAt()
                if (dueAt != null && dueAt > System.currentTimeMillis()) {
                    schedule(entry)
                }
            }
        }
    }

    suspend fun deliver(id: String, expectedTime: Long) = lock.withLock {
        val entry = dao.find(id) ?: return@withLock
        if (entry.dueAt() != expectedTime || expectedTime > System.currentTimeMillis() || !canNotify()) {
            return@withLock
        }
        val openApp = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val targetDay = checkNotNull(entry.primaryDay)
        val notification = Notification.Builder(context, reminderChannel)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle(entry.title)
            .setContentText("${dayLabel(LocalDate.ofEpochDay(targetDay))} ${timeLabel(checkNotNull(entry.minuteOfDay))}")
            .setContentIntent(openApp)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build()
        notifications.notify(id, notificationId, notification)
        dao.markReminderSent(id)
    }

    private fun PlannerEntry.dueAt(): Long? {
        val targetDay = primaryDay ?: return null
        return minuteOfDay?.takeIf { remind && !completed && !reminderSent }
            ?.let { reminderTime(targetDay, it) }
    }

    private fun alarmIntent(id: String) = Intent(context, ReminderReceiver::class.java)
        .setAction(reminderAction)
        .setData(Uri.Builder().scheme("hiyori").authority("reminder").appendPath(id).build())

    private fun cancel(id: String) {
        val intent = PendingIntent.getBroadcast(
            context, 0, alarmIntent(id), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        alarms.cancel(intent)
        intent.cancel()
    }

    private fun schedule(entry: PlannerEntry) {
        val dueAt = entry.dueAt() ?: return
        if (dueAt <= System.currentTimeMillis() || !canNotify()) return
        val intent = PendingIntent.getBroadcast(
            context, 0, alarmIntent(entry.id).putExtra(scheduledTime, dueAt),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (canScheduleExactly()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt, intent)
                return
            } catch (_: SecurityException) {
                // Exact-alarm access can change between checking it and scheduling the alarm.
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt, intent)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val reminders = (context.applicationContext as PlannerApplication).reminders
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == reminderAction) {
                    intent.data?.lastPathSegment?.let { id ->
                        reminders.deliver(id, intent.getLongExtra(scheduledTime, Long.MIN_VALUE))
                    }
                } else {
                    reminders.reschedule()
                    DeadlineWidget.requestRefresh(context)
                }
            } catch (error: Exception) {
                Log.e("PlannerReminders", "Unable to process reminder", error)
            } finally {
                pending.finish()
            }
        }
    }
}
