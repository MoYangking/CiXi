package com.moyang.e4

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moyang.e4.reminder.canDrawOverlaysCompat
import com.moyang.e4.reminder.canUseSpecialUseForegroundServiceCompat
import com.moyang.e4.reminder.openAppDetailsSettings
import com.moyang.e4.reminder.openBatteryOptimizationSettings
import com.moyang.e4.reminder.openNotificationPermissionSettings
import com.moyang.e4.reminder.openOverlayPermissionSettings
import com.moyang.e4.reminder.requestIgnoreBatteryOptimizations
import com.moyang.e4.ui.LearningViewModel
import com.moyang.e4.ui.CiXiAppScreen
import com.moyang.e4.ui.theme.CiXiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CiXiTheme {
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current
                val container = context.appContainer()
                val viewModel: LearningViewModel = viewModel(
                    factory = LearningViewModel.factory(
                        learningRepository = container.learningRepository,
                        settingsRepository = container.settingsRepository,
                        reminderController = container.reminderController,
                    )
                )
                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    viewModel.refreshKeepAliveStatus(ensureService = true)
                    if (granted && context.canDrawOverlaysCompat()) {
                        if (!context.canUseSpecialUseForegroundServiceCompat()) {
                            viewModel.showMessage("系统可能限制特殊用途前台服务；如果提醒不稳定，再去应用详情页检查限制")
                        }
                        viewModel.setReminderEnabled(true)
                    } else if (!granted) {
                        viewModel.showMessage("没有通知权限时，提醒服务无法稳定工作")
                    }
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                            viewModel.refreshKeepAliveStatus(ensureService = true)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                CiXiAppScreen(
                    viewModel = viewModel,
                    onRequestOverlayPermission = { context.openOverlayPermissionSettings() },
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            if (!context.canUseSpecialUseForegroundServiceCompat()) {
                                viewModel.showMessage("系统可能限制特殊用途前台服务；如果提醒不稳定，再去应用详情页检查限制")
                            }
                            viewModel.setReminderEnabled(true)
                        }
                    },
                    onOpenOverlaySettings = { context.openOverlayPermissionSettings() },
                    onOpenNotificationSettings = { context.openNotificationPermissionSettings() },
                    onOpenAppDetailsSettings = { context.openAppDetailsSettings() },
                    onRequestIgnoreBatteryOptimizations = { context.requestIgnoreBatteryOptimizations() },
                    onOpenBatteryOptimizationSettings = { context.openBatteryOptimizationSettings() },
                )
            }
        }
    }
}
