package com.example.island

import android.app.Notification
import android.app.PendingIntent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        val e = n.extras
        val t = e.getCharSequence(Notification.EXTRA_TITLE) ?: ""
        val x = e.getCharSequence(Notification.EXTRA_TEXT) ?: ""

        if (n.category == Notification.CATEGORY_CALL) {
            val acts = n.actions
            if (acts != null && acts.size >= 2) {
                var ans: PendingIntent? = null
                var dec: PendingIntent? = null
                for (a in acts) {
                    val s = a.title.toString().lowercase()
                    if (s.contains("answer") || s.contains("accept")) ans = a.actionIntent
                    else if (s.contains("decline") || s.contains("reject") || s.contains("dismiss")) dec = a.actionIntent
                }
                if (ans == null) ans = acts[acts.size - 1].actionIntent
                if (dec == null) dec = acts[0].actionIntent
                IslandService.instance?.showCall(t.toString().ifEmpty { "Unknown" }, ans, dec)
            }
            return
        }

        if (sbn.isOngoing) return
        if (t.isEmpty() && x.isEmpty()) return
        IslandService.instance?.showNotif("🔔 $t\n$x")
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.notification.category == Notification.CATEGORY_CALL) IslandService.instance?.endCall()
    }
}
