package com.moyang.e4

import android.Manifest
import android.os.Bundle
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moyang.e4.ui.theme.英语记单词Theme
import com.moyang.e4.reminder.canDrawOverlaysCompat
import com.moyang.e4.reminder.hasNotificationPermissionCompat
import com.moyang.e4.reminder.openNotificationPermissionSettings
import com.moyang.e4.reminder.openOverlayPermissionSettings
import com.moyang.e4.ui.AppViewModel
import com.moyang.e4.ui.WordMemoryAppScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            英语记单词Theme {
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current
                val viewModel: AppViewModel = viewModel(
                    factory = AppViewModel.factory(context.appContainer())
                )
                var overlayGranted by remember { mutableStateOf(context.canDrawOverlaysCompat()) }
                var notificationGranted by remember { mutableStateOf(context.hasNotificationPermissionCompat()) }
                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    notificationGranted = context.hasNotificationPermissionCompat()
                    if (granted && overlayGranted) {
                        viewModel.setReminderEnabled(true)
                    } else if (!granted) {
                        viewModel.showMessage("没有通知权限时，提醒服务无法稳定工作")
                    }
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                            overlayGranted = context.canDrawOverlaysCompat()
                            notificationGranted = context.hasNotificationPermissionCompat()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                WordMemoryAppScreen(
                    viewModel = viewModel,
                    overlayGranted = overlayGranted,
                    notificationGranted = notificationGranted,
                    onRequestOverlayPermission = { context.openOverlayPermissionSettings() },
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.setReminderEnabled(true)
                        }
                    },
                    onOpenOverlaySettings = { context.openOverlayPermissionSettings() },
                    onOpenNotificationSettings = { context.openNotificationPermissionSettings() },
                )
            }
        }
    }
}
