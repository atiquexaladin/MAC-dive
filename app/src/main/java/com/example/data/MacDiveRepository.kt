package com.example.data

import com.example.data.local.CommandLogEntity
import com.example.data.local.MacDiveDatabase
import com.example.data.local.ProtectedAppEntity
import com.example.data.local.ScheduledTaskEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class MacDiveRepository(
    private val database: MacDiveDatabase,
) {
    private val taskDao = database.taskDao()
    private val logDao = database.logDao()
    private val protectedAppDao = database.protectedAppDao()

    val tasks: Flow<List<ScheduledTaskEntity>> = taskDao.observeAll()
    val logs: Flow<List<CommandLogEntity>> = logDao.observeAll()
    val protectedApps: Flow<List<ProtectedAppEntity>> = protectedAppDao.observeAll()

    suspend fun ensureSeeded() {
        if (protectedAppDao.count() == 0) {
            protectedAppDao.insertAll(defaultProtectedApps)
        }
        val existingLogs = logDao.observeAll().first()
        if (existingLogs.isEmpty()) {
            logDao.insert(
                CommandLogEntity(
                    text = "Tap the mic and tell me what to do — open apps, torch, timers, alarms, calls, settings, or daily scheduled tasks.",
                    isUser = false,
                )
            )
        }
        val existingTasks = taskDao.observeAll().first()
        if (existingTasks.isEmpty()) {
            taskDao.insert(
                ScheduledTaskEntity(
                    title = "Morning YouTube",
                    hour = 7,
                    minute = 0,
                    repeatMode = "DAILY",
                    actionType = "OPEN_APP",
                    payload = "YouTube",
                    enabled = false,
                )
            )
            taskDao.insert(
                ScheduledTaskEntity(
                    title = "Night Silent",
                    hour = 22,
                    minute = 30,
                    repeatMode = "WEEKDAYS",
                    actionType = "RINGER_MODE",
                    payload = "SILENT",
                    enabled = false,
                )
            )
        }
    }

    suspend fun addTask(task: ScheduledTaskEntity): Int = taskDao.insert(task).toInt()

    suspend fun updateTask(task: ScheduledTaskEntity) = taskDao.update(task)

    suspend fun setTaskEnabled(id: Int, enabled: Boolean) = taskDao.setEnabled(id, enabled)

    suspend fun deleteTask(id: Int) = taskDao.deleteById(id)

    suspend fun getTaskById(id: Int): ScheduledTaskEntity? = taskDao.getById(id)

    suspend fun getEnabledTasks(): List<ScheduledTaskEntity> = taskDao.getEnabledTasks()

    suspend fun addLog(text: String, isUser: Boolean, isBlocked: Boolean = false, actionLabel: String? = null) {
        logDao.insert(
            CommandLogEntity(
                text = text,
                isUser = isUser,
                isBlocked = isBlocked,
                actionLabel = actionLabel,
            )
        )
    }

    suspend fun clearLogs() {
        logDao.clearAll()
        logDao.insert(
            CommandLogEntity(
                text = "Command log cleared. Ready for your next voice command.",
                isUser = false,
            )
        )
    }

    suspend fun setAppProtected(packageName: String, isProtected: Boolean) {
        protectedAppDao.setProtected(packageName, isProtected)
    }

    suspend fun getProtectedPackageSet(): Set<String> {
        return protectedAppDao.getProtectedList().map { it.packageName }.toSet()
    }

    companion object {
        val defaultProtectedApps = listOf(
            ProtectedAppEntity("com.phonepe.app", "PhonePe", "UPI", true),
            ProtectedAppEntity("com.google.android.apps.nbu.paisa.user", "Google Pay", "UPI", true),
            ProtectedAppEntity("net.one97.paytm", "Paytm", "UPI", true),
            ProtectedAppEntity("in.org.npci.upiapp", "BHIM", "UPI", true),
            ProtectedAppEntity("in.amazon.mShop.android.shopping", "Amazon Pay", "UPI", true),
            ProtectedAppEntity("com.sbi.lotusintouch", "YONO SBI", "BANK", true),
            ProtectedAppEntity("com.snapwork.hdfc", "HDFC Bank", "BANK", true),
            ProtectedAppEntity("com.csam.icici.bank.imobile", "iMobile ICICI", "BANK", true),
            ProtectedAppEntity("com.kotak.bank.neo", "Kotak 811", "BANK", true),
            ProtectedAppEntity("com.axis.mobile", "Axis Mobile", "BANK", true),
            ProtectedAppEntity("com.nextbillion.groww", "Groww", "INVEST", true),
            ProtectedAppEntity("com.zerodha.kite3", "Zerodha Kite", "INVEST", true),
            ProtectedAppEntity("com.google.android.apps.authenticator2", "Google Auth", "AUTH", true),
            ProtectedAppEntity("com.digilocker.android", "DigiLocker", "GOVT", true),
        )
    }
}
