package com.vnchflex.vietkeyboard.ime

import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider

/**
 * v1.6 Accessibility: expose every key on the single-canvas keyboard as a virtual accessibility node.
 * Supports TalkBack, EXPLORE_BY_TOUCH, ACTION_CLICK / ACTION_LONG_CLICK / ACTION_FOCUS / ACTION_CLEAR_FOCUS,
 * and proper bounds + roleDescription + contentDescription per key.
 *
 * NOTE: runtime must be verified on a real device with TalkBack (not verifiable in CI/local unit tests).
 */
class KeyboardAccessibilityNodeProvider(
    private val host: KeyboardCanvasView
) : AccessibilityNodeProvider() {

    companion object {
        const val HOST_VIEW_ID = View.NO_ID
        private const val VIRTUAL_KEY_BASE = 1_000_000
        private const val UNDEFINED_ITEM_ID = -1
    }

    private var focusedVirtualId = UNDEFINED_ITEM_ID

    override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
        return when (virtualViewId) {
            HOST_VIEW_ID -> createHostNodeInfo()
            else -> createKeyNodeInfo(virtualViewId - VIRTUAL_KEY_BASE)
        }
    }

    override fun findAccessibilityNodeInfosByText(text: String?, virtualViewId: Int): List<AccessibilityNodeInfo> {
        val q = text?.trim().orEmpty()
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<AccessibilityNodeInfo>()
        val n = host.accessibilityKeyCount()
        for (i in 0 until n) {
            val k = host.accessibilityKeyAt(i) ?: continue
            val label = keyLabel(k)
            if (label.contains(q, ignoreCase = true)) {
                createKeyNodeInfo(i)?.let { out.add(it) }
            }
        }
        return out
    }

    override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
        if (virtualViewId == HOST_VIEW_ID) {
            return when (action) {
                AccessibilityNodeInfo.ACTION_FOCUS -> true
                else -> false
            }
        }
        val idx = virtualViewId - VIRTUAL_KEY_BASE
        val key = host.accessibilityKeyAt(idx) ?: return false
        return when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> {
                sendKeyActionEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED, keyLabel(key))
                host.accessibilityPerformKey(key, isLongPress = false)
                true
            }
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> {
                sendKeyActionEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED, keyLabel(key))
                host.accessibilityPerformKey(key, isLongPress = true)
                true
            }
            AccessibilityNodeInfo.ACTION_FOCUS -> {
                focusedVirtualId = virtualViewId
                sendKeyActionEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_FOCUSED, keyLabel(key))
                true
            }
            AccessibilityNodeInfo.ACTION_CLEAR_FOCUS -> {
                if (focusedVirtualId == virtualViewId) focusedVirtualId = UNDEFINED_ITEM_ID
                true
            }
            else -> false
        }
    }

    private fun createHostNodeInfo(): AccessibilityNodeInfo {
        val info = AccessibilityNodeInfo.obtain(host, HOST_VIEW_ID)
        info.className = "android.inputmethodservice.InputMethodService"
        info.contentDescription = host.contentDescription ?: "Bàn phím"
        info.isEnabled = true
        info.isFocusable = true
        info.isFocused = false
        info.isScreenReaderFocusable = true
        info.packageName = host.context.packageName
        val locHost = IntArray(2)
        host.getLocationOnScreen(locHost)
        info.setBoundsInScreen(Rect(locHost[0], locHost[1], locHost[0] + host.width, locHost[1] + host.height))
        // EXPLORE_BY_TOUCH: expose virtual children
        for (i in 0 until host.accessibilityKeyCount()) {
            info.addChild(host, VIRTUAL_KEY_BASE + i)
        }
        // accessibility actions on host
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_FOCUS)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
        return info
    }

    private fun createKeyNodeInfo(index: Int): AccessibilityNodeInfo? {
        val key = host.accessibilityKeyAt(index) ?: return null
        val virtualId = VIRTUAL_KEY_BASE + index
        val info = AccessibilityNodeInfo.obtain(host, virtualId)
        info.className = "android.widget.Button"
        info.contentDescription = keyLabel(key)
        info.text = keyLabel(key)
        info.isEnabled = true
        info.isClickable = true
        info.isLongClickable = true
        info.isFocusable = true
        info.isFocused = (focusedVirtualId == virtualId)
        info.isScreenReaderFocusable = true
        info.isVisibleToUser = true
        info.packageName = host.context.packageName

        // bounds in screen
        val rect = key.hitRect
        val loc = IntArray(2)
        host.getLocationOnScreen(loc)
        val screen = Rect(
            (loc[0] + rect.left).toInt(),
            (loc[1] + rect.top).toInt(),
            (loc[0] + rect.right).toInt(),
            (loc[1] + rect.bottom).toInt()
        )
        info.setBoundsInScreen(screen)
        // bounds in parent
        info.setBoundsInParent(Rect(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt()))

        // Accessibility actions (custom + standard)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_FOCUS)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_FOCUS)
        // keyboard-specific custom actions
        when (key.role) {
            KeyboardCanvasView.KeyRole.CHAR -> {
                info.addAction(
                    AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_LONG_CLICK,
                        "Xem ký tự phụ"
                    )
                )
            }
            KeyboardCanvasView.KeyRole.SPACE -> {
                info.addAction(
                    AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_LONG_CLICK,
                        "Chuyển bộ gõ"
                    )
                )
            }
            else -> {}
        }
        return info
    }

    private fun sendKeyActionEvent(virtualId: Int, eventType: Int, label: String) {
        val event = AccessibilityEvent.obtain(eventType)
        event.className = "android.widget.Button"
        event.packageName = host.context.packageName
        event.contentDescription = label
        event.text.add(label)
        // host sends the event through the framework
        host.post {
            host.parent?.requestSendAccessibilityEvent(host, event)
        }
    }

    private fun keyLabel(key: KeyboardCanvasView.KeySpec): String {
        return when (key.role) {
            KeyboardCanvasView.KeyRole.SHIFT -> "Shift"
            KeyboardCanvasView.KeyRole.BACKSPACE -> "Xóa"
            KeyboardCanvasView.KeyRole.ENTER -> "Enter"
            KeyboardCanvasView.KeyRole.SPACE -> key.primaryLabel.ifBlank { "Space" }
            KeyboardCanvasView.KeyRole.SWITCH_LANG -> "Chuyển ngôn ngữ"
            KeyboardCanvasView.KeyRole.MODE_SYMBOLS1 -> "Ký hiệu"
            KeyboardCanvasView.KeyRole.MODE_SYMBOLS2 -> "Ký hiệu 2"
            KeyboardCanvasView.KeyRole.MODE_LETTERS -> "Chữ"
            KeyboardCanvasView.KeyRole.COMMA -> ","
            KeyboardCanvasView.KeyRole.DOT -> key.primaryLabel
            else -> key.primaryLabel
        }
    }

    private fun roleFor(key: KeyboardCanvasView.KeySpec): String {
        return when (key.role) {
            KeyboardCanvasView.KeyRole.SHIFT -> "Shift"
            KeyboardCanvasView.KeyRole.BACKSPACE -> "Xóa"
            KeyboardCanvasView.KeyRole.ENTER -> "Enter"
            KeyboardCanvasView.KeyRole.SPACE -> "Phím cách"
            KeyboardCanvasView.KeyRole.SWITCH_LANG -> "Chuyển ngôn ngữ"
            KeyboardCanvasView.KeyRole.MODE_SYMBOLS1,
            KeyboardCanvasView.KeyRole.MODE_SYMBOLS2,
            KeyboardCanvasView.KeyRole.MODE_LETTERS -> "Chế độ"
            else -> "Phím"
        }
    }
}
