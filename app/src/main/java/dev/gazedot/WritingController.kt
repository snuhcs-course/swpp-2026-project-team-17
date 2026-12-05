package dev.gazedot

import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button

/**
 * Writing assistance for any focused text field while the keyboard is up.
 * Texting apps open the panel automatically; every other app shows an "AI 텍스팅 열기" button
 * (touch or gaze dwell). Writing always stays in the app's own editor and keyboard.
 */
internal class WritingController(private val service: ControlAccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private val manager = service.getSystemService(WindowManager::class.java)
    private val dwell = WritingDwell()
    private var nativePanel: NativeWritingPanel? = null
    private var prompt: Button? = null
    private var promptKey: EditorKey? = null
    /** The editor the button belongs to, kept so the keyboard can be brought back if a tap hid it. */
    private var promptTarget: WritingTarget? = null
    private var opening: Runnable? = null
    private var closed = false
    /** App where the user chose 닫기; its "AI 텍스팅 열기" button stays top-right until the user leaves the app. */
    private var closedPackage: String? = null
    /** Chat inputs already focused automatically, so hiding the keyboard does not make it pop up again. */
    private var autoFocused: EditorKey? = null
    private val observer: () -> Unit = { onGaze() }
    private val heartbeat = object : Runnable {
        override fun run() {
            if (closed) return
            dwell.expire(SystemClock.uptimeMillis())
            refresh()
            main.postDelayed(this, 250)
        }
    }

    private data class EditorKey(val packageName: String, val windowId: Int, val nodeKey: Int)
    private val WritingTarget.key get() = expected.run { EditorKey(packageName, windowId, nodeKey) }

    init { TrackerState.observe(observer); main.post(heartbeat) }
    private fun dp(n: Int) = RecoveryUi.dp(service, n)

    fun onEvent(event: AccessibilityEvent?) {
        if (closed || event == null) return
        nativePanel?.let { it.onEvent(event); return }
        if (event.packageName?.toString() != service.packageName) main.post { refresh() }
    }

    private fun refresh() {
        if (nativePanel != null || closed || opening != null) return
        if (TrackerState.collecting || TrackerState.helpVisible || TrackerState.recoveryOpening) {
            removePrompt(); return
        }
        val pkg = foregroundPackage()
        if (pkg == null || pkg == service.packageName) { removePrompt(); return }
        if (closedPackage != null && closedPackage != pkg) closedPackage = null
        // After 닫기 the reopen button stays, whatever the keyboard or input field is doing.
        if (closedPackage == pkg) { showPrompt(null, EditorKey(pkg, -1, 0)); return }
        if (!WritingTarget.keyboardVisible(service)) {
            if (MessagingEditors.supportsPackage(pkg)) openChatInput(pkg) else removePrompt()
            return
        }
        val target = runCatching { WritingTarget.capture(service) }.getOrNull()
            ?: run { removePrompt(); return }
        val key = target.key
        if (key.packageName != pkg) { target.close(); removePrompt(); return }
        if (MessagingEditors.supportsPackage(pkg)) {
            // Texting apps open automatically.
            removePrompt()
            showPanel(target, key)
        } else {
            showPrompt(target, key)
        }
    }

    /**
     * Entering a chat room: focus its input once so the keyboard and the panel open without a touch.
     * If the keyboard is hidden again afterwards, show the reopen button instead of forcing it back.
     */
    @Suppress("DEPRECATION")
    private fun openChatInput(pkg: String) {
        val root = service.rootInActiveWindow ?: run { removePrompt(); return }
        try {
            val editor = MessagingEditors.findEditor(root) ?: run { removePrompt(); return }
            try {
                val key = EditorKey(pkg, editor.windowId, editor.hashCode())
                if (key != autoFocused) {
                    autoFocused = key
                    removePrompt()
                    editor.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    editor.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    showPrompt(null, EditorKey(pkg, -1, 0))
                }
            } finally { editor.recycle() }
        } finally { root.recycle() }
    }

    @Suppress("DEPRECATION")
    private fun foregroundPackage(): String? {
        val active = service.rootInActiveWindow ?: return null
        return try { active.packageName?.toString() } finally { active.recycle() }
    }

    /** [target] is null for the app-wide reopen button; pressing it finds the chat input itself. */
    private fun showPrompt(target: WritingTarget?, key: EditorKey) {
        if (prompt != null && promptKey == key) { target?.close(); return }
        removePrompt()
        val entry = RecoveryUi.button(service, "AI 텍스팅 열기") {
            dwell.selected("entry")
            TrackerState.cancelActions?.invoke()
            openFromPrompt()
        }.apply { textSize = 16f }
        entry.foreground = WritingFeedback(service.resources.displayMetrics.density)
        val params = WindowManager.LayoutParams(-2, -2,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12); y = dp(72)
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(android.view.WindowInsets.Type.systemBars())
                setFitInsetsIgnoringVisibility(true)
            }
        }
        if (runCatching { manager.addView(entry, params) }.isSuccess) {
            prompt = entry; promptKey = key; promptTarget = target
            dwell.screenChanged(); TrackerState.raiseGazeOverlay?.invoke()
        } else target?.close()
    }

    private fun removePrompt() {
        opening?.let { main.removeCallbacks(it) }; opening = null
        promptTarget?.close(); promptTarget = null
        prompt?.let { if (it.isAttachedToWindow) runCatching { manager.removeView(it) } }
        if (prompt != null) dwell.screenChanged()
        prompt = null; promptKey = null
        if (nativePanel == null) { TrackerState.writingOwnsInput = false; TrackerState.localDwellProgress = 0f }
    }

    /**
     * Reopen for the field the button belongs to (or, for the app-wide button, the app's chat input).
     * On some phones touching the overlay hides the keyboard, so click the editor again and wait briefly
     * for the keyboard before showing the panel.
     */
    private fun openFromPrompt() {
        val expected = promptKey ?: return
        if (opening != null) return
        val anyEditor = expected.windowId == -1
        if (anyEditor) closedPackage = null
        val deadline = SystemClock.uptimeMillis() + 2_000
        var lastPoke = 0L
        val check = object : Runnable {
            override fun run() {
                if (closed || opening !== this) return
                val now = SystemClock.uptimeMillis()
                if (!WritingTarget.keyboardVisible(service)) {
                    // The keyboard can hide a moment after the tap; click the editor again at most every 400 ms.
                    if (now - lastPoke >= 400) { lastPoke = now; if (anyEditor) focusChatInput() else promptTarget?.reactivate() }
                } else {
                    val target = runCatching { WritingTarget.capture(service) }.getOrNull()
                    if (target != null && (target.key == expected || anyEditor && target.key.packageName == expected.packageName)) {
                        opening = null; showPanel(target, target.key); return
                    }
                    target?.close()
                    if (anyEditor && now - lastPoke >= 400) { lastPoke = now; focusChatInput() }
                }
                if (now >= deadline) { opening = null; removePrompt(); return }
                main.postDelayed(this, 75)
            }
        }
        opening = check
        // Let a keyboard that is about to hide from the tap do so before checking.
        main.postDelayed(check, 250)
    }

    @Suppress("DEPRECATION")
    private fun focusChatInput() {
        val root = service.rootInActiveWindow ?: return
        try {
            val editor = MessagingEditors.findEditor(root) ?: return
            try {
                editor.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                editor.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } finally { editor.recycle() }
        } finally { root.recycle() }
    }

    private fun onGaze() {
        if (closed || nativePanel != null) return
        val entry = prompt ?: return
        val now = SystemClock.uptimeMillis()
        val gaze = TrackerState.gaze
        val valid = TrackerState.running && TrackerState.controls && !TrackerState.collecting &&
            !TrackerState.speaking && !TrackerState.helpVisible && !TrackerState.recoveryOpening &&
            TrackerState.fault == null && !TrackerState.signalPending && gaze?.fresh(now) == true
        val display = DisplaySpace.bounds(service)
        val bounds = Rect()
        val location = IntArray(2)
        entry.getLocationOnScreen(location)
        val visible = entry.getLocalVisibleRect(bounds)
        bounds.offset(location[0], location[1])
        val inside = valid && visible &&
            bounds.contains((gaze!!.x * display.width()).toInt(), (gaze.y * display.height()).toInt())
        TrackerState.writingOwnsInput = inside
        if (dwell.update(if (inside) "entry" else null, valid, gaze?.uptimeMillis ?: 0, now)) entry.performClick()
        (entry.foreground as? WritingFeedback)?.update(inside, dwell.progress)
        if (inside) TrackerState.localDwellProgress = dwell.progress
    }

    private fun showPanel(target: WritingTarget, key: EditorKey) {
        removePrompt()
        autoFocused = key
        val panel = NativeWritingPanel(service, target) { byUser ->
            nativePanel = null; dwell.screenChanged()
            // After 닫기 the "AI 텍스팅 열기" button stays top-right in this app until the user leaves it.
            if (byUser) closedPackage = key.packageName
            main.post { refresh() }
        }
        nativePanel = panel
        panel.show()
    }

    fun hide() {
        nativePanel?.close(); nativePanel = null
        removePrompt(); dwell.screenChanged()
        TrackerState.writingOwnsInput = false; TrackerState.localDwellProgress = 0f
    }

    fun close() {
        closed = true; hide()
        main.removeCallbacksAndMessages(null); TrackerState.unobserve(observer)
    }
}
