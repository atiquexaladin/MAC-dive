package com.example.automation

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.core.DeviceController
import com.example.data.MacDiveRepository
import com.example.data.local.MacDiveDatabase
import com.example.data.local.ScheduledTaskEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

object TaskAlarmScheduler {
    const val CHANNEL_ID = "macdive_tasks"
    const val EXTRA_TASK_ID = "extra_task_id"

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_tasks),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Alerts and triggers for MACdive scheduled voice tasks."
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun schedule(context: Context, task: ScheduledTaskEntity) {
        if (!task.enabled) {
            cancel(context, task.id)
            return
        }
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = createPendingIntent(context, task.id)
        val triggerAtMillis = computeNextTriggerMillis(task.hour, task.minute, task.repeatMode)

        try {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
        }
    }

    fun cancel(context: Context, taskId: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(createPendingIntent(context, taskId))
    }

    private fun createPendingIntent(context: Context, taskId: Int): PendingIntent {
        val intent = Intent(context, TaskAlarmReceiver::class.java).apply {
            putExtra(EXTRA_TASK_ID, taskId)
        }
        return PendingIntent.getBroadcast(
            context,
            taskId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun computeNextTriggerMillis(hour: Int, minute: Int, repeatMode: String): Long {
        val now = Calendar.getInstance()
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= now.timeInMillis) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        if (repeatMode == "WEEKDAYS") {
            while (cal.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY ||
                cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
            ) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return cal.timeInMillis
    }
}

class TaskAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getIntExtra(TaskAlarmScheduler.EXTRA_TASK_ID, -1)
        if (taskId < 0) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = MacDiveDatabase.getInstance(context)
                val repo = MacDiveRepository(db)
                val task = repo.getTaskById(taskId) ?: return@launch
                if (!task.enabled) return@launch

                TaskAlarmScheduler.ensureNotificationChannel(context)
                val controller = DeviceController(context.applicationContext)

                val resultText = when (task.actionType) {
                    "FLASHLIGHT" -> controller.setTorch(true).getOrElse { "Torch ready — tap to toggle." }
                    "RINGER_MODE" -> controller.setRingerMode(task.payload.ifBlank { "SILENT" })
                        .getOrElse { "Could not change ringer mode." }
                    "OPEN_APP" -> "Scheduled: Open ${task.payload}. Tap notification to launch."
                    "REMINDER" -> task.payload.ifBlank { task.title }
                    else -> "Scheduled task triggered: ${task.payload}"
                }

                val openAppIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra("extra_run_task_action", task.actionType)
                    putExtra("extra_run_task_payload", task.payload)
                }
                val contentIntent = PendingIntent.getActivity(
                    context,
                    task.id,
                    openAppIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )

                val notification = NotificationCompat.Builder(context, TaskAlarmScheduler.CHANNEL_ID)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(task.title)
                    .setContentText(resultText)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(contentIntent)
                    .build()

                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(1000 + task.id, notification)
                repo.addLog("Scheduled task \"${task.title}\" ran: $resultText", isUser = false, actionLabel = "TASK")

                if (task.repeatMode == "ONCE") {
                    repo.setTaskEnabled(task.id, false)
                } else {
                    TaskAlarmScheduler.schedule(context, task)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MacDiveRepository(MacDiveDatabase.getInstance(context))
                repo.getEnabledTasks().forEach { task ->
                    TaskAlarmScheduler.schedule(context, task)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
