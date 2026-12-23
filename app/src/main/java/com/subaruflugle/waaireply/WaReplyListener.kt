package com.subaruflugle.waaireply

import android.app.Notification
import android.app.RemoteInput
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
 *
 * Every WhatsApp notification leaves a row in the log, including the ones that were
 * skipped and why, so a silent app can be diagnosed from the log screen.
 */
class WaReplyListener : NotificationListenerService() {

    private data class Target(
        val key: String,
        val tag: String?,
        val id: Int,
        val packageName: String,
        val shortcut: String?,
        val chat: String,
        val postedAt: Long,
        val captured: Notification.Action,
        val contentIntent: android.app.PendingIntent?
    )

    private data class Delivery(val status: String, val detail: String)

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

    override fun onListenerConnected() {
        connected = true
        instance = this
        Prefs.markListener(this, true)
        ReplyLog(this).use { it.add("", "", "", "", STATUS_CONNECTED) }
    }

    override fun onListenerDisconnected() {
        connected = false
        if (instance === this) instance = null
        Prefs.markListener(this, false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            val posted = sbn ?: return
            Prefs.countNotification(this, whatsapp = posted.packageName in PACKAGES)
            Prefs.markEvent(this)
            handle(posted)
        } catch (t: Throwable) {
            Log.w(TAG, "notification handling failed", t)
            ReplyLog(this).use { it.add("", "", "", "", STATUS_ERROR + " " + (t.message ?: "")) }
        }
    }

    private fun handle(sbn: StatusBarNotification) {
        if (sbn.packageName !in PACKAGES) return
        val notification = sbn.notification ?: return
        val log = ReplyLog(this)

        if (!Prefs.running(this)) {
            log.use { it.add("", "", "", "", if (Prefs.setupDone(this)) STATUS_OFF else STATUS_NO_SETUP) }
            return
        }
        if (!Prefs.signedIn(this)) {
            log.use { it.add("", "", "", "", STATUS_NO_LOGIN) }
            return
        }
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
            log.use { it.add("", "", "", "", STATUS_GROUP_SUMMARY) }
            return
        }
        val incoming = readMessage(notification)
        if (incoming == null) {
            log.use { it.add("", "", "", "", STATUS_NO_TEXT) }
            return
        }
        if (incoming.fromSelf) {
            log.use { it.add(incoming.chat, incoming.sender, incoming.text, "", STATUS_SELF) }
            return
        }
        if (incoming.isGroup && !Prefs.groups(this)) {
            log.use { it.add(incoming.chat, incoming.sender, incoming.text, "", STATUS_GROUP_OFF) }
            return
        }
        val action = findReplyAction(notification)
        if (action == null) {
            log.use { it.add(incoming.chat, incoming.sender, incoming.text, "", STATUS_NO_ACTION) }
            return
        }
        val chatKey = (notification.shortcutId ?: incoming.chat) + "|" + sbn.packageName
        // The message's own time, not the notification's post time: WhatsApp re-posts the
        // same notification on every update, and that must never answer one message twice.
        val stamp = if (incoming.time > 0) incoming.time else sbn.postTime
        val messageKey = chatKey + "|" + incoming.text.hashCode() + "|" + stamp
        if (Prefs.seen(this, messageKey)) {
            log.use { it.add(incoming.chat, incoming.sender, incoming.text, "", STATUS_DUPLICATE) }
            return
        }
        Prefs.markSeen(this, messageKey)
        log.close()

        val target = Target(
            key = sbn.key,
            tag = sbn.tag,
            id = sbn.id,
            packageName = sbn.packageName,
            shortcut = notification.shortcutId,
            chat = incoming.chat,
            postedAt = sbn.postTime,
            captured = action,
            contentIntent = notification.contentIntent
        )

        val sender = incoming.sender
        val chat = incoming.chat
        val text = incoming.text
        val hasText = incoming.hasText
        val isGroup = incoming.isGroup
        val gap = Prefs.gapSeconds(this) * 1000L

        // The answer is prepared in parallel with every other message; only the WhatsApp
        // interaction is queued, so a burst of messages all get answered and each chat keeps
        // its own order.
        ReplyPipeline.submit(
            scope = scope,
            chatKey = chatKey,
            gapMillis = gap,
            prepare = {
                // A picture the contact sent rides along, so the model can look at it and
                // send back an edited version when that is what was asked for.
                val photo = IncomingImage.photo(this@WaReplyListener, notification)
                AiClient.reply(this@WaReplyListener, chatKey, sender, text, isGroup, hasText, photo)
            },
            send = { outcome -> deliverOutcome(target, chat, sender, text, outcome) }
        )
    }

    /** Sends a prepared answer and writes its row in the log. */
    private fun deliverOutcome(
        target: Target,
        chat: String,
        sender: String,
        text: String,
        outcome: AiClient.Outcome
    ) {
        val rowLog = ReplyLog(this)
        try {
            when (outcome) {
                is AiClient.Outcome.Ok -> {
                    val result = deliver(target, outcome.reply)
                    rowLog.add(chat, sender, text, outcome.reply, result.status, result.detail)
                    if (result.status == STATUS_SENT || result.status == STATUS_ATTEMPTED) Prefs.markReply(this@WaReplyListener)
                }
                is AiClient.Outcome.NeedLogin -> {
                    // Never answer as him without an account: leave the message alone.
                    rowLog.add(chat, sender, text, "", STATUS_NO_LOGIN)
                }
                is AiClient.Outcome.Fail -> {
                    val result = deliver(target, FALLBACK)
                    rowLog.add(
                        chat, sender, text, FALLBACK,
                        if (result.status == STATUS_SENT || result.status == STATUS_ATTEMPTED) STATUS_FALLBACK
                        else result.status + " " + outcome.reason,
                        result.detail
                    )
                    if (result.status == STATUS_SENT || result.status == STATUS_ATTEMPTED) Prefs.markReply(this@WaReplyListener)
                }
            }
        } finally {
            rowLog.close()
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

    /**
     * Finds the notification that is live right now for this exact key (falling back to
     * tag + id) and returns its own reply action. Returns null when that notification is
     * gone, so a reply is never sent through a PendingIntent from another chat.
     */
    private fun liveReplyAction(target: Target): Notification.Action? {
        val same = liveNotification(target) ?: return null
        val notification = same.notification ?: return null
        val shortcut = notification.shortcutId
        if (target.shortcut != null && shortcut != null && shortcut != target.shortcut) return null
        return findReplyAction(notification)
    }

    /**
     * The canonical RemoteInput reply: the action's own PendingIntent, the exact resultKey
     * from action.remoteInputs, results attached with RemoteInput.addResultsToIntent, and
     * send(context, 0, intent). Returns false only when the system refuses the send.
     */
    private fun sendReply(action: Notification.Action, text: String): Boolean {
        val inputs = action.remoteInputs?.filterNotNull()?.toTypedArray()
        if (inputs == null || inputs.isEmpty()) return false
        val intent = Intent()
        val results = Bundle()
        for (input in inputs) {
            if (input.allowFreeFormInput) results.putCharSequence(input.resultKey, text)
        }
        if (results.isEmpty) return false
        // addResultsToIntent stores the RemoteInput payload in ClipData. Do not replace it:
        // WhatsApp needs that payload on its PendingIntent to receive the actual reply text.
        RemoteInput.addResultsToIntent(inputs, intent, results)
        return try {
            action.actionIntent.send(this, 0, intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "reply send failed", t)
            false
        }
    }

    private fun liveNotification(target: Target): StatusBarNotification? {
        val live = try {
            activeNotifications
        } catch (t: Throwable) {
            null
        } ?: return null
        return live.firstOrNull { it.key == target.key }
            ?: live.firstOrNull { it.tag == target.tag && it.id == target.id && it.packageName == target.packageName }
    }

    /**
     * WhatsApp shows the newest message of a chat in its notification. If our reply shows up
     * there within a few seconds, it really was accepted; otherwise we cannot claim delivery.
     */
    private fun confirmed(target: Target, text: String, tries: Int = 4): Boolean {
        val wanted = text.trim()
        repeat(tries) {
            Thread.sleep(700)
            val notification = liveNotification(target)?.notification ?: return false
            val style = try {
                NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            } catch (t: Throwable) {
                null
            }
            val messages = style?.messages ?: return@repeat
            if (messages.any { it.text?.toString()?.trim() == wanted }) return true
        }
        return false
    }

    private fun detailOf(
        target: Target,
        liveAtSend: Boolean,
        sincePostMs: Long,
        confirmed: Boolean,
        fresh: Boolean,
        retried: Boolean = false
    ): String {
        val ms = if (sincePostMs < 0) "?" else sincePostMs.toString()
        return "بعد " + ms + "ms من الإشعار، الإشعار موجود=" + (if (liveAtSend) "أيوه" else "لأ") +
            "، tag=" + (target.tag ?: "-") + "، id=" + target.id +
            "، shortcut=" + (target.shortcut ?: "-") +
            "، الأكشن=" + (if (fresh) "جديد من الإشعار الحالي" else "محفوظ") +
            (if (retried) "، اتعادت المحاولة" else "") +
            "، الرد ظهر في الإشعار=" + (if (confirmed) "أيوه" else "لأ")
    }

    /** Returns the status to store for this reply, plus what happened on the way. */
    private fun deliver(target: Target, text: String): Delivery {
        var live = liveReplyAction(target)
        if (live == null) {
            return Delivery(STATUS_STALE, detailOf(target, false, -1, false, true))
        }
        var started = System.currentTimeMillis()
        var sincePost = if (target.postedAt > 0) started - target.postedAt else -1
        var accepted = sendReply(live, text)
        if (!accepted) {
            // The system refused it, so nothing went out. The action may have been replaced by
            // a notification update in the meantime: fetch it again and try once more.
            live = liveReplyAction(target)
            if (live != null) {
                started = System.currentTimeMillis()
                sincePost = if (target.postedAt > 0) started - target.postedAt else -1
                accepted = sendReply(live, text)
            }
        }

        if (accepted) {
            // One accepted send is the answer: it is already on its way, so nothing waits on it
            // and it is never sent again. The quick look below only records whether it showed
            // up in the notification; it changes nothing about the send.
            val landed = confirmed(target, text, CONFIRM_TRIES_FOR_LOG)
            return Delivery(
                if (landed) STATUS_SENT else STATUS_ATTEMPTED,
                detailOf(target, true, sincePost, landed, true)
            )
        }

        val notificationDetail = detailOf(target, live != null, sincePost, false, true, retried = true)

        // Nothing was accepted through the notification, so the chat route is the first
        // attempt here, not a repeat of one that went out.
        if (Prefs.chatFallback(this)) {
            val service = ReplyAccessibilityService.current()
            if (service == null || !ReplyAccessibilityService.isEnabled(this)) {
                return Delivery(STATUS_NO_ACCESSIBILITY, notificationDetail)
            }
            val ok = service.sendThroughChat(target.packageName, target.contentIntent, text)
            return Delivery(
                if (ok) STATUS_CHAT_SENT else STATUS_CHAT_FAILED,
                notificationDetail + "، الشات=" + (if (ok) "اتبعت" else "فشل")
            )
        }

        return Delivery(STATUS_SEND_FAILED, notificationDetail)
    }

    /**
     * Diagnostic: replies to the newest WhatsApp notification right now, with no AI in the
     * way, and reports whether it landed. Separates "the route is refused" from "too slow".
     */
    fun instantProbe(): String {
        val live = try {
            activeNotifications
        } catch (t: Throwable) {
            null
        } ?: return "الخدمة مش متصلة بنظام الإشعارات"
        var newest: StatusBarNotification? = null
        for (sbn in live) {
            if (sbn.packageName !in PACKAGES) continue
            val notification = sbn.notification ?: continue
            if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            if (findReplyAction(notification) == null) continue
            if (newest == null || sbn.postTime > newest!!.postTime) newest = sbn
        }
        val sbn = newest ?: return "مفيش إشعار واتساب دلوقتي فيه زرار رد"
        val notification = sbn.notification ?: return "الإشعار مش مقروء"
        val action = findReplyAction(notification) ?: return "الإشعار مفيهوش زرار رد"
        val incoming = readMessage(notification)
        val target = Target(
            key = sbn.key,
            tag = sbn.tag,
            id = sbn.id,
            packageName = sbn.packageName,
            shortcut = notification.shortcutId,
            chat = incoming?.chat ?: "",
            postedAt = sbn.postTime,
            captured = action,
            contentIntent = notification.contentIntent
        )
        val probeText = "اختبار فوري"
        val started = System.currentTimeMillis()
        val accepted = sendReply(action, probeText)
        val sincePost = if (sbn.postTime > 0) started - sbn.postTime else -1
        val confirmedNow = accepted && confirmed(target, probeText)
        val detail = detailOf(target, true, sincePost, confirmedNow, true)
        val rowLog = ReplyLog(this)
        try {
            rowLog.add(
                target.chat,
                incoming?.sender ?: "",
                incoming?.text ?: "",
                probeText,
                if (!accepted) STATUS_SEND_FAILED else if (confirmedNow) STATUS_SENT else STATUS_ATTEMPTED,
                detail
            )
        } finally {
            rowLog.close()
        }
        return if (!accepted) {
            "النظام رفض الإرسال: " + detail
        } else if (confirmedNow) {
            "الرد الفوري وصل: " + detail
        } else {
            "الرد الفوري اتبعت بس مش ظاهر في الإشعار: " + detail
        }
    }

    companion object {
        private const val TAG = "WaReply"
        private const val CONFIRM_TRIES_FOR_LOG = 2
        /** Last resort when no answer could be had: a plain line, never an emoji. */
        private const val FALLBACK = "لحظة، هرجع لك بعد شوية."

        @Volatile
        var connected = false
            private set

        @Volatile
        private var instance: WaReplyListener? = null

        fun current(): WaReplyListener? = instance

        val PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")

        const val STATUS_CONNECTED = "diag_connected"
        const val STATUS_NO_SETUP = "skip_no_setup"
        const val STATUS_OFF = "skip_off"
        const val STATUS_GROUP_SUMMARY = "skip_group_summary"
        const val STATUS_NO_TEXT = "skip_no_text"
        const val STATUS_SELF = "skip_self"
        const val STATUS_GROUP_OFF = "skip_group_off"
        const val STATUS_NO_ACTION = "skip_no_action"
        const val STATUS_DUPLICATE = "skip_duplicate"
        const val STATUS_NO_LOGIN = "skip_no_login"
        const val STATUS_SENT = "sent"
        const val STATUS_FALLBACK = "fallback"
        const val STATUS_SEND_FAILED = "send_failed"
        const val STATUS_STALE = "skip_stale"
        const val STATUS_ATTEMPTED = "attempted"
        const val STATUS_CHAT_SENT = "chat_sent"
        const val STATUS_CHAT_FAILED = "chat_failed"
        const val STATUS_NO_ACCESSIBILITY = "no_accessibility"
        const val STATUS_ERROR = "error"
    }
}
