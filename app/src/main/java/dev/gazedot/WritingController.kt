package dev.gazedot

import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/**
 * Opens the writing panel automatically while a supported message editor is focused with the keyboard up.
 * Writing always stays in the messaging app's own editor and keyboard.
 */
internal class WritingController(private val service: ControlAccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private var nativePanel: NativeWritingPanel? = null
    private var closed = false
    /** Editor whose panel was just closed; not reopened until focus leaves it or the keyboard hides. */
    private var suppressed: EditorKey? = null
    private val heartbeat = object : Runnable {
        override fun run() {
            if (closed) return
            refresh()
            main.postDelayed(this, 250)
        }
    }

    private data class EditorKey(val packageName: String, val windowId: Int, val nodeKey: Int)

    init { main.post(heartbeat) }

    fun onEvent(event: AccessibilityEvent?) {
        if (closed || event == null) return
        nativePanel?.let { it.onEvent(event); return }
        if (event.packageName?.toString() != service.packageName) main.post { refresh() }
    }

    private fun refresh() {
        if (nativePanel != null || closed) return
        if (TrackerState.collecting || TrackerState.helpVisible || TrackerState.recoveryOpening) return
        val pkg = foregroundPackage()
        if (pkg == null || !MessagingEditors.supportsPackage(pkg) || !WritingTarget.keyboardVisible(service)) {
            suppressed = null; return
        }
        val target = runCatching { WritingTarget.capture(service) }.getOrNull()
            ?: run { suppressed = null; return }
        val key = target.expected.run { EditorKey(packageName, windowId, nodeKey) }
        if (key.packageName != pkg || key == suppressed) { target.close(); return }
        suppressed = null
        showPanel(target, key)
    }

    @Suppress("DEPRECATION")
    private fun foregroundPackage(): String? {
        val active = service.rootInActiveWindow ?: return null
        return try { active.packageName?.toString() } finally { active.recycle() }
    }

    private fun showPanel(target: WritingTarget, key: EditorKey) {
        val panel = NativeWritingPanel(service, target) {
            nativePanel = null
            // Closed by 닫기, lack of space or a screen change: stay closed for this editor until focus leaves it.
            suppressed = key
        }
        nativePanel = panel
        panel.show()
    }

    fun hide() {
        nativePanel?.close(); nativePanel = null
        TrackerState.writingOwnsInput = false; TrackerState.localDwellProgress = 0f
    }

    fun close() {
        closed = true; hide()
        main.removeCallbacksAndMessages(null)
    }
}
