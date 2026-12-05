package dev.gazedot

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Large-key keyboard drawn exactly over the system keyboard while the texting panel is open.
 * It owns no selection logic: buttons come from [makeButton] (the panel's dwell/feedback buttons)
 * and every key press goes to [onKey].
 */
internal class BigKeyboard(
    private val service: ControlAccessibilityService,
    private val makeButton: (key: String, label: String, parent: LinearLayout, action: () -> Unit) -> Button,
    private val forget: (prefix: String) -> Unit,
    private val onKey: (BigKey) -> Unit,
) {
    private val manager = service.getSystemService(WindowManager::class.java)
    private val tabs = row()
    private val grid = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(service).apply { addView(grid); isVerticalScrollBarEnabled = true }
    private val bottom = row()
    private val pageButtons = linkedMapOf<String, Button>()
    private val up: Button
    private val down: Button
    private var page = BigKeyLayout.pages.keys.first()
    private var keyHeight = dp(64)
    private var bounds = Rect()
    private var windowOffsetY = 0
    val root = LinearLayout(service).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(4), dp(6), dp(4))
        setBackgroundColor(Color.rgb(246, 248, 252))
        visibility = View.INVISIBLE
    }

    init {
        BigKeyLayout.pages.keys.forEach { name ->
            pageButtons[name] = makeButton("bigkey:tab:$name", name, tabs) { selectPage(name) }
        }
        up = makeButton("bigkey:up", "▲", tabs) { scrollPage(-1) }
        down = makeButton("bigkey:down", "▼", tabs) { scrollPage(1) }
        makeButton("bigkey:space", BigKey.Space.label, bottom) { onKey(BigKey.Space) }
            .also { (it.layoutParams as LinearLayout.LayoutParams).weight = 2f }
        makeButton("bigkey:backspace", BigKey.Backspace.label, bottom) { onKey(BigKey.Backspace) }
        root.addView(tabs)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bottom)
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> updateArrows() }
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateArrows() }
        selectPage(page)
    }

    private fun dp(n: Int) = RecoveryUi.dp(service, n)
    private fun row() = LinearLayout(service).apply { gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false }
    private val rowHeight get() = keyHeight + dp(6)

    fun attach(): Boolean {
        val params = WindowManager.LayoutParams(1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            if (android.os.Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        return runCatching { manager.addView(root, params) }.isSuccess
    }

    fun detach() { if (root.isAttachedToWindow) runCatching { manager.removeView(root) } }

    /** Cover the system keyboard exactly so its small keys cannot be hit by mistake. */
    fun place(keyboard: Rect) {
        if (!root.isAttachedToWindow) return
        if (keyboard != bounds) {
            bounds = Rect(keyboard)
            // Keys as tall as possible: three rows if each can still be at least 64dp, otherwise two.
            val available = keyboard.height() - dp(64) * 2 - dp(8)
            val rows = if (available / 3 - dp(6) >= dp(64)) 3 else 2
            keyHeight = (available / rows - dp(6)).coerceAtLeast(dp(56))
            fill()
        }
        val params = root.layoutParams as WindowManager.LayoutParams
        val y = keyboard.top - windowOffsetY
        if (params.x != keyboard.left || params.y != y || params.width != keyboard.width() || params.height != keyboard.height()) {
            params.x = keyboard.left; params.y = y; params.width = keyboard.width(); params.height = keyboard.height()
            root.visibility = View.INVISIBLE
            manager.updateViewLayout(root, params); return
        }
        val actual = IntArray(2)
        root.getLocationOnScreen(actual)
        if (root.height == keyboard.height() && actual[1] != keyboard.top) {
            windowOffsetY += actual[1] - keyboard.top
            params.y = keyboard.top - windowOffsetY
            root.visibility = View.INVISIBLE
            manager.updateViewLayout(root, params); return
        }
        root.visibility = if (root.height == keyboard.height() && actual[1] == keyboard.top) View.VISIBLE else View.INVISIBLE
    }

    private fun selectPage(name: String) {
        page = name
        pageButtons.forEach { (key, button) -> button.setTextColor(if (key == name) RecoveryUi.blue else RecoveryUi.ink) }
        fill()
    }

    private fun fill() {
        grid.removeAllViews(); forget("bigkey:key:")
        BigKeyLayout.pages.getValue(page).chunked(BigKeyLayout.COLUMNS).forEachIndexed { rowIndex, keys ->
            val line = row()
            keys.forEachIndexed { column, key ->
                makeButton("bigkey:key:$page:${rowIndex * BigKeyLayout.COLUMNS + column}", key.label, line) { onKey(key) }.apply {
                    textSize = 26f
                    layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { height = keyHeight }
                }
            }
            // Keep the last row's keys the same width as the others.
            repeat(BigKeyLayout.COLUMNS - keys.size) { line.addView(View(service), LinearLayout.LayoutParams(0, keyHeight, 1f)) }
            grid.addView(line)
        }
        scroll.scrollTo(0, 0)
        root.post { updateArrows() }
    }

    private fun scrollPage(direction: Int) {
        val visibleRows = (scroll.height / rowHeight).coerceAtLeast(1)
        scroll.smoothScrollBy(0, direction * visibleRows * rowHeight)
        root.postDelayed({ updateArrows() }, 300)
    }

    private fun updateArrows() {
        up.isEnabled = scroll.canScrollVertically(-1)
        down.isEnabled = scroll.canScrollVertically(1)
        up.alpha = if (up.isEnabled) 1f else 0.35f
        down.alpha = if (down.isEnabled) 1f else 0.35f
    }

    /** Key buttons whose enabled state the panel controls (arrows manage their own). */
    fun isInputKey(key: String) = key.startsWith("bigkey:") && key != "bigkey:up" && key != "bigkey:down"
}
