package com.moyang.e4

import com.moyang.e4.data.LearningRepository
import com.moyang.e4.data.SettingsRepository
import com.moyang.e4.reminder.ReminderController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** Runs one-time application initialization without hiding side effects in the DI container. */
class AppStartup(
    private val settingsRepository: SettingsRepository,
    private val reminderController: ReminderController,
    private val learningRepository: LearningRepository,
    private val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        reminderController.ensureNotificationChannel()
        applicationScope.launch {
            settingsRepository.ensureInitialized()
            reminderController.ensureRunningIfEnabled()
            learningRepository.ensureSeeded()
        }
    }
}
