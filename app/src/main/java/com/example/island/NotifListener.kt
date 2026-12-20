package com.example.island

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

// watches for new text messages so Jarvis can offer to read them and reply.
// Message text is only ever read aloud, never followed as a command.
class NotifListener : NotificationListenerService() {
    companion object {
        @Volatile var instance: NotifListener? = null
        @Volatile var lastReply: Notification.Action? = null
        @Volatile var lastReplyAt = 0L
        private var lastSig = ""
        private var lastSigAt = 0L

        private val messageApps = setOf(
            "com.samsung.android.messaging", "com.google.android.apps.messaging", "com.android.mms",
            "com.textra", "org.thoughtcrime.securesms", "com.whatsapp", "com.facebook.orca", "org.telegram.messenger"
        )
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            handle(sbn)
        } catch (e: Exception) {
        }
    }

    private fun handle(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        // texts and chat apps only (not every app that labels itself a message)
        val isMsg = sbn.packageName in messageApps
        if (!isMsg || sbn.isOngoing) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val e = n.extras
        var from = (e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: e.getCharSequence(Notification.EXTRA_TITLE) ?: "").toString().trim()
        var body = (e.getCharSequence(Notification.EXTRA_TEXT) ?: "").toString().trim()
        // newer apps keep the real messages in a list
        val msgs = e.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (msgs != null && msgs.isNotEmpty()) {
            val last = msgs[msgs.size - 1] as? android.os.Bundle
            val t = last?.getCharSequence("text")?.toString()
            val s = last?.getCharSequence("sender")?.toString()
            if (!t.isNullOrBlank()) body = t
            if (!s.isNullOrBlank() && from.isBlank()) from = s
        }
        if (from.isBlank() || body.isBlank()) return
        // updates of the same message come through again; skip them
        val sig = sbn.packageName + "|" + from + "|" + body
        val now = System.currentTimeMillis()
        if (sig == lastSig && now - lastSigAt < 60000L) return
        lastSig = sig
        lastSigAt = now
        // remember how to reply to this exact message (never to an older one)
        var reply: Notification.Action? = null
        val acts = n.actions
        if (acts != null) {
            for (a in acts) {
                val ri = a.remoteInputs
                if (ri != null && ri.any { it.allowFreeFormInput }) {
                    reply = a
                    break
                }
            }
        }
        lastReply = reply
        lastReplyAt = now
        Proactive.onNewText(this, from, body, sbn.packageName)
    }
}
