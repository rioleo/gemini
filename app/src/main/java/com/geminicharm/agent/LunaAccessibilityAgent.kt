package com.geminicharm.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * General-purpose Android UI perception & interaction agent.
 * Gives Luna's autonomous orchestrator universal primitives (inspect_screen, click, type,
 * scroll, global navigation) so it can operate ANY app on the device without custom per-app logic.
 *
 * Security:
 * - Opt-in via Android Accessibility Settings (never runs silently without user grant)
 * - Refuses to inspect or interact with password fields (isPassword == true)
 * - Respects Luna's AI Safety Shield & kill-switch
 */
class LunaAccessibilityAgent : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun inspectCurrentScreen(maxNodes: Int = 60): JSONObject {
        val root = rootInActiveWindow
            ?: return JSONObject().put("status", "no_active_window")

        val pkg = root.packageName?.toString().orEmpty()
        val elements = JSONArray()

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || elements.length() >= maxNodes || depth > 14) return
            // Security: never expose password field values
            if (node.isPassword) return

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            val clickable = node.isClickable
            val editable = node.isEditable
            val scrollable = node.isScrollable

            if (text.isNotBlank() || desc.isNotBlank() || clickable || editable) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty && rect.width() > 4 && rect.height() > 4) {
                    val obj = JSONObject()
                    if (text.isNotBlank()) obj.put("text", text.take(120))
                    if (desc.isNotBlank() && desc != text) obj.put("desc", desc.take(100))
                    if (viewId.isNotBlank()) obj.put("id", viewId.take(60))
                    if (clickable) obj.put("clickable", true)
                    if (editable) obj.put("editable", true)
                    if (scrollable) obj.put("scrollable", true)
                    obj.put("cx", rect.centerX())
                    obj.put("cy", rect.centerY())
                    elements.put(obj)
                }
            }

            for (i in 0 until node.childCount) {
                traverse(node.getChild(i), depth + 1)
            }
        }

        traverse(root, 0)
        return JSONObject()
            .put("status", "ok")
            .put("package", pkg)
            .put("element_count", elements.length())
            .put("elements", elements)
    }

    fun clickByTextOrId(query: String): JSONObject {
        val root = rootInActiveWindow
            ?: return JSONObject().put("status", "no_active_window")
        val q = query.trim()
        if (q.isBlank()) return JSONObject().put("status", "error").put("message", "Empty target")

        val target = findNode(root) { n ->
            if (n.isPassword) return@findNode false
            val t = n.text?.toString().orEmpty()
            val d = n.contentDescription?.toString().orEmpty()
            val id = n.viewIdResourceName?.substringAfterLast('/').orEmpty()
            t.equals(q, ignoreCase = true) ||
                d.equals(q, ignoreCase = true) ||
                id.equals(q, ignoreCase = true)
        } ?: findNode(root) { n ->
            if (n.isPassword) return@findNode false
            val t = n.text?.toString().orEmpty()
            val d = n.contentDescription?.toString().orEmpty()
            t.contains(q, ignoreCase = true) || d.contains(q, ignoreCase = true)
        }

        if (target == null) {
            return JSONObject().put("status", "not_found").put("target", q)
        }

        // Walk up to nearest clickable parent if the text node itself isn't clickable
        var clickableNode: AccessibilityNodeInfo? = target
        while (clickableNode != null && !clickableNode.isClickable) {
            clickableNode = clickableNode.parent
        }
        val clicked = if (clickableNode != null) {
            clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } else {
            val r = Rect()
            target.getBoundsInScreen(r)
            tapCoordinates(r.centerX().toFloat(), r.centerY().toFloat())
        }
        return JSONObject().put("status", if (clicked) "clicked" else "failed").put("target", q)
    }

    fun tapCoordinates(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        return dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            null,
            null
        )
    }

    fun typeIntoFocusedOrField(text: String, fieldHint: String = ""): JSONObject {
        val root = rootInActiveWindow
            ?: return JSONObject().put("status", "no_active_window")

        val field = if (fieldHint.isNotBlank()) {
            findNode(root) { n ->
                n.isEditable && !n.isPassword && (
                    n.hintText?.toString()?.contains(fieldHint, ignoreCase = true) == true ||
                        n.text?.toString()?.contains(fieldHint, ignoreCase = true) == true ||
                        n.contentDescription?.toString()?.contains(fieldHint, ignoreCase = true) == true
                    )
            }
        } else null

        val target = field
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable && !it.isPassword }
            ?: findNode(root) { it.isEditable && !it.isPassword }
            ?: return JSONObject().put("status", "no_editable_field")

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return JSONObject().put("status", if (ok) "typed" else "failed").put("length", text.length)
    }

    fun scrollScreen(direction: String): JSONObject {
        val root = rootInActiveWindow
            ?: return JSONObject().put("status", "no_active_window")
        val scrollable = findNode(root) { it.isScrollable }
        val forward = direction.lowercase() in listOf("down", "forward", "next", "right")
        val ok = if (scrollable != null) {
            scrollable.performAction(
                if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            )
        } else {
            val dm = resources.displayMetrics
            val cx = dm.widthPixels * 0.5f
            val y1 = if (forward) dm.heightPixels * 0.72f else dm.heightPixels * 0.30f
            val y2 = if (forward) dm.heightPixels * 0.28f else dm.heightPixels * 0.72f
            val path = Path().apply {
                moveTo(cx, y1)
                lineTo(cx, y2)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
        return JSONObject().put("status", if (ok) "scrolled" else "failed").put("direction", direction)
    }

    fun runGlobalAction(actionName: String): JSONObject {
        val code = when (actionName.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> return JSONObject().put("status", "unknown_action").put("action", actionName)
        }
        val ok = performGlobalAction(code)
        return JSONObject().put("status", if (ok) "ok" else "failed").put("action", actionName)
    }

    private fun findNode(
        node: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val found = findNode(node.getChild(i), predicate)
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile
        var instance: LunaAccessibilityAgent? = null
            private set

        val isConnected: Boolean
            get() = instance != null
    }
}
