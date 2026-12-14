package com.example.dailyplanner.feature.reminders.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.dailyplanner.MainActivity
import com.example.dailyplanner.R
import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.safeZoneId
import java.net.URLEncoder
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

object NotificationHelper {
    const val CHANNEL_ID = "planner_reminders"
    const val EXTRA_PLANNER_ID = "extra_planner_id"
    const val EXTRA_REMINDER_ID = "extra_reminder_id"

    const val ACTION_REMINDER_ALARM = "com.example.dailyplanner.action.REMINDER_ALARM"
    const val ACTION_MARK_COMPLETED = "com.example.dailyplanner.action.MARK_COMPLETED"
    const val ACTION_DISMISS = "com.example.dailyplanner.action.DISMISS"

    fun ensureNotificationChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notification_channel_description)
            enableVibration(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    fun hasPostNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun isChannelDisabledByUser(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return true
        val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return false
        return channel.importance == NotificationManager.IMPORTANCE_NONE
    }

    fun notificationIdFor(reminderId: String): Int {
        return reminderId.hashCode().let { if (it == 0) 1 else it }
    }

    /**
     * Builds a reminder-specific URI string so JVM tests and [buildActionUri] share identical action identities.
     */
    internal fun buildActionUriString(reminderId: String, actionType: String): String {
        val encodedId = URLEncoder.encode(reminderId, Charsets.UTF_8.name())
        return "dailyplanner://reminder/$encodedId/$actionType"
    }

    /**
     * Builds a reminder-specific URI identity so Android PendingIntent matching never confuses or sticks across reminders.
     */
    internal fun buildActionUri(reminderId: String, actionType: String): Uri {
        return buildActionUriString(reminderId, actionType).toUri()
    }

    fun cancelNotification(context: Context, reminderId: String) {
        val notifId = notificationIdFor(reminderId)
        NotificationManagerCompat.from(context).cancel(notifId)

        // Cancel obsolete action PendingIntents so stale reminder extras never remain active.
        val flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        listOf(
            Intent(context, ReminderAlarmReceiver::class.java).apply {
                action = ACTION_MARK_COMPLETED
                data = buildActionUri(reminderId, "complete")
            } to (notifId * 31 + 2),
            Intent(context, ReminderAlarmReceiver::class.java).apply {
                action = ACTION_DISMISS
                data = buildActionUri(reminderId, "dismiss")
            } to (notifId * 31 + 3)
        ).forEach { (intent, reqCode) ->
            PendingIntent.getBroadcast(context, reqCode, intent, flags)?.cancel()
        }
        listOf(1, 4).forEach { reqOffset ->
            val openIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = buildActionUri(reminderId, "open/$reqOffset")
            }
            PendingIntent.getActivity(context, notifId * 31 + reqOffset, openIntent, flags)?.cancel()
        }
    }

    fun showReminderNotification(context: Context, reminder: Reminder) {
        ensureNotificationChannel(context)
        if (!hasPostNotificationPermission(context) || isChannelDisabledByUser(context)) {
            return
        }

        val notifId = notificationIdFor(reminder.id)
        val openPendingIntent = buildContentPendingIntent(context, reminder, reqOffset = 1)

        val zone = safeZoneId(reminder.timeZoneId)
        val zoned = Instant.ofEpochMilli(reminder.scheduledAt).atZone(zone)
        val timeFmt = DateTimeFormatter.ofPattern("EEE, d MMM • h:mm a", Locale.getDefault())
        val scheduledContext = zoned.format(timeFmt)

        val bodyText = buildString {
            if (!reminder.description.isNullOrBlank()) {
                append(reminder.description.trim())
                append(" • ")
            }
            append(scheduledContext)
        }

        val publicNotification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.notification_private_placeholder))
            .build()

        val completeIntent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ACTION_MARK_COMPLETED
            data = buildActionUri(reminder.id, "complete")
            putExtra(EXTRA_REMINDER_ID, reminder.id)
        }
        val completePendingIntent = PendingIntent.getBroadcast(
            context,
            notifId * 31 + 2,
            completeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ACTION_DISMISS
            data = buildActionUri(reminder.id, "dismiss")
            putExtra(EXTRA_REMINDER_ID, reminder.id)
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            context,
            notifId * 31 + 3,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(reminder.title)
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setSubText(context.getString(R.string.app_name))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicNotification)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent)
            .addAction(
                0,
                if (!reminder.plannerId.isNullOrBlank()) {
                    context.getString(R.string.notification_action_open_planner)
                } else {
                    context.getString(R.string.notification_action_view)
                },
                buildContentPendingIntent(context, reminder, reqOffset = 4)
            )
            .addAction(
                0,
                context.getString(R.string.notification_action_complete),
                completePendingIntent
            )
            .addAction(
                0,
                context.getString(R.string.notification_action_dismiss),
                dismissPendingIntent
            )

        try {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS revoked concurrently.
        }
    }

    private fun buildContentPendingIntent(
        context: Context,
        reminder: Reminder,
        reqOffset: Int
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = buildActionUri(reminder.id, "open/$reqOffset")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_REMINDER_ID, reminder.id)
            if (!reminder.plannerId.isNullOrBlank()) {
                putExtra(EXTRA_PLANNER_ID, reminder.plannerId)
            }
        }
        return PendingIntent.getActivity(
            context,
            notificationIdFor(reminder.id) * 31 + reqOffset,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
