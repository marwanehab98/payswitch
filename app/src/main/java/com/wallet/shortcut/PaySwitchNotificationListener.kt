package com.wallet.shortcut

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.TrackedAppsPreferences
import com.wallet.shortcut.parser.HeuristicTransactionParser

/**
 * Lightweight, event-driven background NotificationListenerService.
 * Performs an O(1) package check first and only queues raw notifications from tracked apps
 * into SQLite — never runs AI inference in the background.
 */
class PaySwitchNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        // Sweep any notifications currently sitting in the shade so reboot/update gaps don't miss purchases
        val current = runCatching { activeNotifications }.getOrNull() ?: return
        for (sbn in current) {
            processNotification(this, sbn)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        processNotification(this, sbn)
    }

    companion object {
        fun requestRebindIfEnabled(context: Context) {
            if (!TrackedAppsPreferences.isNotificationAccessEnabled(context)) return
            runCatching {
                requestRebind(
                    ComponentName(context.applicationContext, PaySwitchNotificationListener::class.java)
                )
            }
        }

        internal fun processNotification(
            context: Context,
            sbn: StatusBarNotification,
            db: PaySwitchDatabase = PaySwitchDatabase.getInstance(context)
        ): Boolean {
            val pkg = sbn.packageName ?: return false
            if (pkg == context.packageName) return false

            val trackedPackages = TrackedAppsPreferences.getTrackedPackages(context)
            if (pkg !in trackedPackages) return false

            val notification = sbn.notification ?: return false
            val flags = notification.flags
            if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return false
            if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return false

            val extras = notification.extras ?: return false
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
            val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
            val body = bigText.ifBlank { text }

            if (!HeuristicTransactionParser.shouldQueueNotification(title, body)) {
                return false
            }

            val appLabel = resolveAppLabel(context, pkg)
            val insertedId = db.enqueueRawNotification(
                packageName = pkg,
                appLabel = appLabel,
                title = title,
                body = body,
                postedAtMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
            return insertedId != -1L
        }

        private fun resolveAppLabel(context: Context, packageName: String): String {
            return runCatching {
                val pm = context.packageManager
                val appInfo = pm.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0)
                )
                pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
            }.getOrDefault(packageName)
        }
    }
}
