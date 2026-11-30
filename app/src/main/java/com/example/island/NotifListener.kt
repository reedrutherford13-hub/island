package com.example.island

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val e = sbn.notification.extras
        val t = e.getCharSequence(Notification.EXTRA_TITLE) ?: ""
        val x = e.getCharSequence(Notification.EXTRA_TEXT) ?: ""
        if (t.isEmpty() && x.isEmpty()) return
        IslandService.instance?.showNotif("🔔 $t\n$x")
    }
}
