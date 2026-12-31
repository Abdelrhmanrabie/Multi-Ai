package com.multiai.browser.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.multiai.browser.MainActivity
import com.multiai.browser.R

/**
 * r215: tells the user that a reply finished in a tab they are not looking at.
 *
 * The trigger lives in the view model: a tab's measured chat length grew and then stopped changing for a
 * few seconds while that tab was not the active one. This object only turns that into a notification, so
 * nothing here decides when a reply is done.
 *
 * One notification per tab, replaced in place: a fan-out of five tabs must not leave five separate
 * entries for the same kind of event.
 */
object ReplyNotifier {

    const val CHANNEL_ID = "reply_finished"
    const val EXTRA_TAB_ID = "com.multiai.browser.EXTRA_NOTIFICATION_TAB_ID"
    private const val CHANNEL_NAME = "Finished replies"
    private const val NOTIFICATION_ID_BASE = 4200

    /** Android 13 and later require the runtime permission; before that posting is always allowed. */
    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "A tab finished answering while you were looking at another one."
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun notifyReplyFinished(context: Context, tabId: String, tabLabel: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val open = PendingIntent.getActivity(
            context,
            tabId.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_TAB_ID, tabId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Reply ready")
            .setContentText("$tabLabel finished answering")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        manager.notify(NOTIFICATION_ID_BASE + tabId.hashCode(), notification)
    }
}
