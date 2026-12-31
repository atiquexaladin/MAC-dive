package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "scheduled_tasks")
data class ScheduledTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val title: String,
    val hour: Int,
    val minute: Int,
    val repeatMode: String, // DAILY, WEEKDAYS, ONCE
    val actionType: String, // OPEN_APP, REMINDER, FLASHLIGHT, RINGER_MODE, VOICE_COMMAND
    val payload: String,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val formattedTime: String
        get() = "%02d:%02d".format(hour, minute)
}

@Entity(tableName = "command_logs")
data class CommandLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val text: String,
    val isUser: Boolean,
    val isBlocked: Boolean = false,
    val actionLabel: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "protected_apps")
data class ProtectedAppEntity(
    @PrimaryKey val packageName: String,
    val appName: String,
    val category: String, // UPI, BANK, INVEST, AUTH, GOVT
    val isProtected: Boolean = true,
)
