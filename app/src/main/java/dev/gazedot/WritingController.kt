package dev.gazedot

import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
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
    /** Texting-app editor whose panel was just closed; not reopened until focus leaves it or the keyboard hides. */
    private var suppressed: EditorKey? = null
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
        if (pkg == null || pkg == service.packageName || !WritingTarget.keyboardVisible(service)) {
            suppressed = null; removePrompt(); return
        }
        val target = runCatching { WritingTarget.capture(service) }.getOrNull()
            ?: run { suppressed = null; removePrompt(); return }
        val key = target.key
        if (key.packageName != pkg) { target.close(); removePrompt(); return }
        if (MessagingEditors.supportsPackage(pkg)) {
            // Texting apps open automatically; after 닫기 the button lets the user reopen it in the same field.
            if (key == suppressed) { showPrompt(target, key); return }
            removePrompt()
            suppressed = null
            showPanel(target, key)
        } else {
            showPrompt(target, key)
        }
    }

    @Suppress("DEPRECATION")
    private fun foregroundPackage(): String? {
        val active = service.rootInActiveWindow ?: return null
        return try { active.packageName?.toString() } finally { active.recycle() }
    }

    private fun showPrompt(target: WritingTarget, key: EditorKey) {
        if (prompt != null && promptKey == key) { target.close(); return }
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
        } else target.close()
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
     * Reopen for the field the button belongs to. On some phones touching the overlay hides the keyboard,
     * so click the editor again and wait briefly for the keyboard before showing the panel.
     */
    private fun openFromPrompt() {
        val expected = promptKey ?: return
        if (opening != null) return
        val deadline = SystemClock.uptimeMillis() + 2_000
        var lastPoke = 0L
        val check = object : Runnable {
            override fun run() {
                if (closed || opening !== this) return
                val now = SystemClock.uptimeMillis()
                if (!WritingTarget.keyboardVisible(service)) {
                    // The keyboard can hide a moment after the tap; click the editor again at most every 400 ms.
                    if (now - lastPoke >= 400) { lastPoke = now; promptTarget?.reactivate() }
                } else {
                    val target = runCatching { WritingTarget.capture(service) }.getOrNull()
                    if (target != null && target.key == expected) {
                        opening = null; showPanel(target, expected); return
                    }
                    target?.close()
                }
                if (now >= deadline) { opening = null; removePrompt(); return }
                main.postDelayed(this, 75)
            }
        }
        opening = check
        // Let a keyboard that is about to hide from the tap do so before checking.
        main.postDelayed(check, 250)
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
        val panel = NativeWritingPanel(service, target) {
            nativePanel = null; dwell.screenChanged()
            // Texting apps: no auto-reopen for this editor until focus leaves it (the button shows instead).
            if (MessagingEditors.supportsPackage(key.packageName)) suppressed = key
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
