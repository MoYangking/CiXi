package com.moyang.e4.reminder

import android.app.AppOpsManager
import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat

private const val OPSTR_FOREGROUND_SERVICE_SPECIAL_USE_COMPAT = "android:foreground_service_special_use"

fun Context.canDrawOverlaysCompat(): Boolean = Settings.canDrawOverlays(this)

fun Context.hasNotificationPermissionCompat(): Boolean {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}

fun Context.canUseSpecialUseForegroundServiceCompat(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE) != PackageManager.PERMISSION_GRANTED) {
        return false
    }
    val appOpsManager = getSystemService(AppOpsManager::class.java) ?: return true
    val mode = runCatching {
        appOpsManager.unsafeCheckOpNoThrow(
            OPSTR_FOREGROUND_SERVICE_SPECIAL_USE_COMPAT,
            Process.myUid(),
            packageName,
        )
    }.getOrNull() ?: return true
    return mode != AppOpsManager.MODE_IGNORED
}

fun Context.isIgnoringBatteryOptimizationsCompat(): Boolean {
    val powerManager = getSystemService(PowerManager::class.java) ?: return false
    return powerManager.isIgnoringBatteryOptimizations(packageName)
}

fun Context.openOverlayPermissionSettings() {
    startActivity(
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

fun Context.openNotificationPermissionSettings() {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    startActivity(intent)
}

fun Context.requestIgnoreBatteryOptimizations() {
    startActivity(
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

fun Context.openBatteryOptimizationSettings() {
    startActivity(
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

fun Context.openAppDetailsSettings() {
    startActivity(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}
