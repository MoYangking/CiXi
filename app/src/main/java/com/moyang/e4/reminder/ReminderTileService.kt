package com.moyang.e4.reminder

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.moyang.e4.R
import com.moyang.e4.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val TILE_RECOVERY_THROTTLE_MS = 3_000L

class ReminderTileService : TileService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        observeTileState()
        requestReminderRecovery()
    }

    override fun onStopListening() {
        stateJob?.cancel()
        stateJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        requestReminderRecovery(force = true)
    }

    override fun onDestroy() {
        stateJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeTileState() {
        if (stateJob != null) return
        stateJob = serviceScope.launch {
            combine(
                applicationContext.appContainer().settingsRepository.settings,
                ReminderService.isRunning,
            ) { settings, serviceRunning ->
                settings.reminderEnabled to serviceRunning
            }.collectLatest { (reminderEnabled, serviceRunning) ->
                updateTile(reminderEnabled, serviceRunning)
            }
        }
    }

    private fun requestReminderRecovery(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastTileRecoveryAt < TILE_RECOVERY_THROTTLE_MS) return
        lastTileRecoveryAt = now
        serviceScope.launch {
            applicationContext.appContainer().reminderController.ensureRunningIfEnabled()
        }
    }

    private fun updateTile(
        reminderEnabled: Boolean,
        serviceRunning: Boolean,
    ) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.reminder_tile_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !reminderEnabled -> getString(R.string.reminder_tile_disabled)
                serviceRunning -> getString(R.string.reminder_tile_active)
                else -> getString(R.string.reminder_tile_inactive)
            }
        }
        tile.state = when {
            reminderEnabled && serviceRunning -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }

    companion object {
        @Volatile
        private var lastTileRecoveryAt = 0L

        fun requestListening(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, ReminderTileService::class.java),
                )
            }
        }
    }
}
