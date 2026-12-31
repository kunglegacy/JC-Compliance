package com.example

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

/**
 * Listens for `Intent.ACTION_MY_PACKAGE_REPLACED` immediately after an in-place
 * APK update completes, attempts to relaunch the app directly, and always posts
 * a high-priority fallback notification for Android 10+ background restrictions.
 */
class PackageReplacedReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL_ID = "jc_compliance_app_updates"
        const val CHANNEL_NAME = "App Updates"
        private const val NOTIFICATION_ID = 9501

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        CHANNEL_NAME,
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Alerts when an in-place app update finishes installing"
                        enableVibration(true)
                        setShowBadge(true)
                    }
                    mgr.createNotificationChannel(channel)
                }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val launchIntent = context.packageManager
            .getLaunchIntentForPackage(context.packageName)
            ?.apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                )
            } ?: return

        // Always post a high-priority fallback notification for Android 10+ background limits
        runCatching {
            ensureChannel(context)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                launchIntent,
                flags
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(context.applicationInfo.icon)
                .setContentTitle("App Updated — Tap to launch")
                .setContentText("JC-BEST Compliance has been updated to the latest version.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.notify(NOTIFICATION_ID, notification)
        }

        // Attempt direct foreground relaunch
        runCatching {
            context.startActivity(launchIntent)
        }
    }
}
