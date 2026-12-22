package com.cartalk.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Optional helper that presses Send in WhatsApp or Telegram, only right after CarTalk itself
 * opened a chat with your dictated message in it. Android only lets it see WhatsApp and Telegram
 * (see res/xml/auto_send_service.xml), and it does nothing unless CarTalk asked it to within the
 * last 15 seconds. It never reads or stores what's on screen beyond finding the Send button.
 */
class AutoSendService : AccessibilityService() {

    companion object {
        private var armedPackages: Set<String> = emptySet()
        private var armedText: String? = null
        private var armedUntil = 0L
        @Volatile private var running = false

        /** Ask the helper to press Send once, for [text] in one of [packages], within 15 seconds. */
        fun arm(packages: Set<String>, text: String) {
            armedPackages = packages
            armedText = text.trim()
            armedUntil = System.currentTimeMillis() + 15_000
        }

        fun disarm() {
            armedPackages = emptySet()
            armedText = null
            armedUntil = 0L
        }

        fun isEnabled(ctx: Context): Boolean {
            val me = ComponentName(ctx, AutoSendService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            return enabled.split(':').any { it.equals(me, ignoreCase = true) } || running
        }

        private val sendWords = Regex(
            """^(send|senden|absenden|enviar|envoyer|invia|verzenden|отправить|gönder|보내기|전송|发送|傳送|送信|kirim|gửi)$""",
            RegexOption.IGNORE_CASE
        )
    }

    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() { running = true }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in armedPackages) return
        if (System.currentTimeMillis() > armedUntil) { disarm(); return }
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return
        val text = armedText ?: return
        // Only press Send if the text box really holds the message CarTalk put there.
        if (!containsText(root, text)) return
        val send = findSend(root, pkg) ?: return
        if (click(send)) {
            disarm()
            Speaker.get(this).say(listOf("Sent." to null), priority = true)
            ActivityLog.add(this, KnownApps.packages[pkg] ?: pkg, "your new message was sent automatically")
            if (Prefs.backToMaps(this)) main.postDelayed({ openMaps() }, 900)
        }
    }

    private fun containsText(root: AccessibilityNodeInfo, text: String): Boolean {
        val probe = text.take(20)
        return root.findAccessibilityNodeInfosByText(probe).any { it.isEditable || it.className?.contains("EditText") == true }
    }

    private fun findSend(root: AccessibilityNodeInfo, pkg: String): AccessibilityNodeInfo? {
        root.findAccessibilityNodeInfosByViewId("$pkg:id/send").firstOrNull { it.isVisibleToUser }?.let { return it }
        return find(root) { n ->
            n.isVisibleToUser && sendWords.matches(n.contentDescription?.toString()?.trim().orEmpty())
        }
    }

    private fun find(node: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (test(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            find(child, test)?.let { return it }
        }
        return null
    }

    private fun click(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            n = n.parent
        }
        return false
    }

    private fun openMaps() {
        val maps = packageManager.getLaunchIntentForPackage("com.google.android.apps.maps") ?: return
        try {
            startActivity(maps.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        } catch (_: Exception) {
        }
    }
}
