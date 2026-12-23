package com.subaruflugle.waaireply

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log

/**
 * Fallback send path: opens the chat from the notification, types into WhatsApp's own
 * message field, taps send, then goes back so the interruption is as short as possible.
 * Only used when the notification reply route could not be confirmed.
 */
class ReplyAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    /**
     * Blocking: call from a worker thread. Returns true when the send button was tapped.
     *
     * This is the one part that is queued: the answers themselves are prepared in parallel,
     * but two of them must never drive WhatsApp's screens at the same time.
     */
    fun sendThroughChat(packageName: String, contentIntent: PendingIntent?, text: String): Boolean =
        synchronized(CHAT_LOCK) { sendThroughChatNow(packageName, contentIntent, text) }

    private fun sendThroughChatNow(packageName: String, contentIntent: PendingIntent?, text: String): Boolean {
        if (!openChat(packageName, contentIntent)) return false

        val field = waitFor(packageName, FIELD_IDS, 6000) ?: return finish(packageName, false)
        // If the reply is already in the chat, it went out before and must not be typed again.
        if (chatShowsText(packageName, text)) return finish(packageName, true)
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return finish(packageName, false)
        }

        val send = waitFor(packageName, SEND_IDS, 4000) ?: return finish(packageName, false)
        val clicked = clickSelfOrParent(send)
        Thread.sleep(600)
        return finish(packageName, clicked)
    }

    /** True when a message bubble in the chat that is open right now already says this. */
    private fun chatShowsText(packageName: String, text: String): Boolean {
        val wanted = text.trim()
        if (wanted.isEmpty()) return false
        val root = rootInActiveWindow ?: return false
        if (root.packageName != packageName) return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val node = queue.removeFirst()
            visited++
            val id = node.viewIdResourceName.orEmpty()
            val value = node.text?.toString()?.trim().orEmpty()
            if (value == wanted && (id.endsWith("message_text") || id.endsWith("conversation_text"))) {
                return true
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    private fun openChat(packageName: String, contentIntent: PendingIntent?): Boolean {
        val context = applicationContext
        return try {
            if (contentIntent != null) {
                contentIntent.send()
            } else {
                val launch = context.packageManager.getLaunchIntentForPackage(packageName)
                launch?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                if (launch != null) context.startActivity(launch) else return false
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "could not open the chat", t)
            false
        }
    }

    private fun finish(packageName: String, ok: Boolean): Boolean {
        try {
            // chat -> chat list, and if WhatsApp is still in front, back to whatever was before
            performGlobalAction(GLOBAL_ACTION_BACK)
            Thread.sleep(250)
            val root = rootInActiveWindow
            if (root != null && root.packageName == packageName) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "could not go back", t)
        }
        return ok
    }

    private fun clickSelfOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 4) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = current.parent
            depth++
        }
        return false
    }

    private fun waitFor(packageName: String, ids: List<String>, timeoutMs: Long): AccessibilityNodeInfo? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val root = rootInActiveWindow
            if (root != null && root.packageName == packageName) {
                for (id in ids) {
                    val found = root.findAccessibilityNodeInfosByViewId(id)
                    if (!found.isNullOrEmpty()) {
                        val node = found[0]
                        if (node.isVisibleToUser) return node
                    }
                }
                val edit = firstEditable(root)
                if (edit != null) return edit
            }
            Thread.sleep(250)
        }
        return null
    }

    private fun firstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 400) {
            val node = queue.removeFirst()
            visited++
            if (node.isEditable) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    companion object {
        private const val TAG = "WaReplyA11y"

        private val FIELD_IDS = listOf(
            "com.whatsapp:id/entry",
            "com.whatsapp.w4b:id/entry"
        )
        private val SEND_IDS = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp.w4b:id/send"
        )

        private val CHAT_LOCK = Any()

        @Volatile
        private var instance: ReplyAccessibilityService? = null

        fun current(): ReplyAccessibilityService? = instance

        fun isEnabled(context: Context): Boolean = try {
            val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val expected = ComponentName(context, ReplyAccessibilityService::class.java)
            manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val info = it.resolveInfo?.serviceInfo ?: return@any false
                info.packageName == expected.packageName && info.name == expected.className
            }
        } catch (t: Throwable) {
            false
        }
    }
}
