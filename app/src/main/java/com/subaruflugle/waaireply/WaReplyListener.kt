package com.subaruflugle.waaireply

import android.app.Notification
import android.app.RemoteInput
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Reads WhatsApp notifications only, asks the AI for a reply and sends it back
 * through the notification's own reply action. No WhatsApp API is used anywhere.
 */
class WaReplyListener : NotificationListenerService() {

    private data class Incoming(
        val sender: String,
        val chat: String,
        val text: String,
        val hasText: Boolean,
        val time: Long,
        val isGroup: Boolean,
        val fromSelf: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            handle(sbn ?: return)
        } catch (t: Throwable) {
            Log.w(TAG, "notification handling failed", t)
        }
    }

    private fun handle(sbn: StatusBarNotification) {
        if (sbn.packageName !in PACKAGES) return
        if (!Prefs.running(this)) return
        val notification = sbn.notification ?: return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val action = findReplyAction(notification) ?: return
        val incoming = readMessage(notification) ?: return
        if (incoming.fromSelf) return
        if (incoming.isGroup && !Prefs.groups(this)) return

        val chatKey = (notification.shortcutId ?: incoming.chat) + "|" + sbn.packageName
        val messageKey = chatKey + "|" + incoming.text.hashCode() + "|" + (incoming.time / 60000L)
        if (Prefs.seen(this, messageKey)) return
        if (Prefs.chatCoolingDown(this, chatKey)) return
        if (Prefs.repliesLastHour(this) >= Prefs.maxPerHour(this)) return

        Prefs.markSeen(this, messageKey)
        Prefs.markChat(this, chatKey)

        val sender = incoming.sender
        val chat = incoming.chat
        val text = incoming.text
        val hasText = incoming.hasText
        val isGroup = incoming.isGroup

        scope.launch {
            val outcome = AiClient.reply(this@WaReplyListener, chatKey, sender, text, isGroup, hasText)
            val log = ReplyLog(this@WaReplyListener)
            try {
                when (outcome) {
                    is AiClient.Outcome.Ok -> {
                        val sent = sendReply(action, outcome.reply)
                        log.add(chat, sender, text, outcome.reply, if (sent) "sent" else "failed")
                        if (sent) Prefs.markReply(this@WaReplyListener)
                    }
                    is AiClient.Outcome.Fail -> {
                        // Never leave a message unanswered: fall back to a short emoji line.
                        val sent = sendReply(action, FALLBACK)
                        log.add(chat, sender, text, FALLBACK, if (sent) "fallback" else "error: " + outcome.reason)
                        if (sent) Prefs.markReply(this@WaReplyListener)
                    }
                }
            } finally {
                log.close()
            }
        }
    }

    private fun readMessage(notification: Notification): Incoming? {
        val extras = notification.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        var text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (text.isBlank()) {
            text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        }
        var sender = title
        var time = notification.`when`
        var isGroup = extras.getBoolean("android.isGroupConversation", false)
        var fromSelf = false

        val style = try {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        } catch (t: Throwable) {
            null
        }
        if (style != null) {
            val selfName = style.user?.name?.toString()
            val messages = style.messages
            val last = messages.lastOrNull()
            if (last != null) {
                val personName = last.person?.name?.toString()?.trim()
                if (!personName.isNullOrBlank()) {
                    sender = personName
                    if (!selfName.isNullOrBlank() && personName == selfName) fromSelf = true
                }
                val styleText = last.text?.toString()?.trim().orEmpty()
                if (styleText.isNotBlank()) text = styleText
                if (last.timestamp > 0) time = last.timestamp
            }
        }

        // Group notifications arrive as "Sender: text"; split the sender out.
        if (isGroup) {
            val idx = text.indexOf(": ")
            if (idx in 1..40 && !text.substring(0, idx).contains("\n")) {
                val maybeSender = text.substring(0, idx).trim()
                if (sender.isBlank() || sender == title) sender = maybeSender
                text = text.substring(idx + 2).trim()
            }
        }

        if (title.isBlank() && sender.isBlank()) return null
        return Incoming(
            sender = sender.ifBlank { title },
            chat = title.ifBlank { sender },
            text = text,
            hasText = text.isNotBlank(),
            time = time,
            isGroup = isGroup,
            fromSelf = fromSelf
        )
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            if (action == null) continue
            val inputs = action.remoteInputs ?: continue
            if (inputs.any { it != null && it.allowFreeFormInput }) return action
        }
        return null
    }

    private fun sendReply(action: Notification.Action, text: String): Boolean {
        val inputs = action.remoteInputs?.filterNotNull()?.toTypedArray() ?: return false
        val input = inputs.firstOrNull { it.allowFreeFormInput } ?: return false
        val intent = Intent()
        val results = Bundle()
        results.putCharSequence(input.resultKey, text)
        RemoteInput.addResultsToIntent(inputs, intent, results)
        intent.clipData = ClipData.newPlainText("reply", text)
        return try {
            action.actionIntent.send(this, 0, intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "reply send failed", t)
            false
        }
    }

    companion object {
        private const val TAG = "WaReply"
        private const val FALLBACK = "👍"
        val PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
    }
}
