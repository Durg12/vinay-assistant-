package com.vinay.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

// HINT: यह सर्विस फोन लॉक करने, होम पर जाने, स्क्रीन पढ़ने और YouTube पर गाना चलाने का काम करती है
class VinayAccessibilityService : AccessibilityService() {

    companion object {
        var instance: VinayAccessibilityService? = null
        var autoPlayNextYouTube = false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (autoPlayNextYouTube && event?.packageName == "com.google.android.youtube") {
            val root = rootInActiveWindow ?: return
            val nodes = root.findAccessibilityNodeInfosByViewId("com.google.android.youtube:id/results")
            if (nodes.isNotEmpty() && nodes[0].childCount > 0) {
                nodes[0].getChild(0)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                autoPlayNextYouTube = false
            }
        }
    }

    override fun onInterrupt() {}

    fun lockPhoneNow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }
    }

    fun goHomeSafely() {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    fun searchAndPlayYouTube(songName: String) {
        autoPlayNextYouTube = true
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(songName)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    fun readCurrentScreenText(): String {
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        collectText(root, sb)
        return sb.toString().trim()
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null || sb.length > 600) return
        val txt = node.text?.toString()?.trim()
        if (!txt.isNullOrEmpty()) {
            sb.append(txt).append(". ")
        }
        for (i in 0 until node.childCount) {
            collectText(node.getChild(i), sb)
        }
    }
}
