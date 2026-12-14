/**
 * Inspects Android battery-optimization and background-data restrictions and safely launches Settings screens.
 * Keeps OS-level capability checks and Intent guards out of Compose screens and ViewModels.
 */
package com.example.dailyplanner.feature.reminders.notification

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Provides safe checks for Android battery optimization, Data Saver background restrictions, and Settings Intents.
 * Why: centralizes API-level guards and Intent fallbacks so unavailable OEM Settings pages never crash the app.
 * How: queries [PowerManager] and [ConnectivityManager] directly from system state and wraps `startActivity` safely.
 */
object DeviceRestrictionHelper {

    private const val PREFS_NAME = "permission_ui_prefs"
    private const val KEY_BATTERY_WARNING_DISMISSED = "battery_warning_dismissed"

    /**
     * Checks whether the app is exempted from standard Android Doze/App Standby battery optimizations.
     * Note: `isIgnoringBatteryOptimizations` does not detect manufacturer-specific background killers.
     */
    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return true
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
    }

    /**
     * Returns true when Android Data Saver is active and background network access is restricted for this app.
     * Note: background data restriction delays background sync only; it is not the same as having no internet.
     */
    fun isBackgroundDataRestricted(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return runCatching {
            cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        }.getOrDefault(false)
    }

    fun isBatteryWarningDismissed(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BATTERY_WARNING_DISMISSED, false)
    }

    fun dismissBatteryWarning(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BATTERY_WARNING_DISMISSED, true)
            .apply()
    }

    fun openAppNotificationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!launchSafely(context, intent)) {
            openAppDetailsSettings(context)
        }
    }

    fun openChannelSettings(context: Context) {
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, NotificationHelper.CHANNEL_ID)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!launchSafely(context, intent)) {
            openAppNotificationSettings(context)
        }
    }

    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchSafely(context, intent)) return
        }
        openAppDetailsSettings(context)
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!launchSafely(context, intent)) {
            openAppDetailsSettings(context)
        }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, intent)
    }

    // Opens Settings in a new task and ignores missing OEM screens instead of crashing.
    private fun launchSafely(context: Context, intent: Intent): Boolean {
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
