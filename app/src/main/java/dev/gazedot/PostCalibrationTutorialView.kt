package dev.gazedot

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.Size
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Calibration success → dwell click → edge-bar scrolling → completion. */
@SuppressLint("ViewConstructor")
internal class PostCalibrationTutorialView(
    context: Context,
    private val displayWidth: Int,
    private val displayHeight: Int,
    private val onRecalibrate: () -> Unit,
    private val onFinished: (completed: Boolean) -> Unit,
    startAtClickPractice: Boolean = false,
) : FrameLayout(context) {
    private enum class Step { CALIBRATED, BUTTON, SCROLL, FINISHED }
    private var step = Step.CALIBRATED
    private var closed = false
    private var lastFrameAt=0L
    private val ink = Color.rgb(17, 18, 70)
    private val font = resources.getFont(R.font.geologica)
    private val exitButton = Button(context).apply {
        text="튜토리얼 건너뛰기"
        isAllCaps = false
        setTextColor(ink)
        typeface = font
        fontVariationSettings = "'wght' 500"
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        val density = resources.displayMetrics.density
        textSize = 14f
        setPadding((12 * density).toInt(), (6 * density).toInt(),
            (12 * density).toInt(), (6 * density).toInt())
        background = GradientDrawable().apply {
            setColor(Color.rgb(221, 221, 224))
            cornerRadius = 18 * density
        }
        elevation = 0f
        setOnClickListener { close(); onFinished(step == Step.FINISHED) }
    }
    private val dwell = TutorialDwell()
    private val exitDwell = TutorialDwell()
    private val retryGesture = EyeGestureDetector()
    private val scrolling = ScrollController(useBars=true)
    private var practice = ScrollPractice()
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }
    private val logo = label("NoTouch", 800, Gravity.START)
    private var target: GazeButton? = null
    private var scrollPanel: ScrollView? = null
    private var horizontalPanel: HorizontalScrollView? = null
    private val scrollBadges = mutableMapOf<ScrollDirection, TextView>()
    private var animation: ValueAnimator? = null
    private var contentLayoutSize: Size? = null
    private val advance = Runnable {
        if (!closed && step == Step.CALIBRATED && TrackerState.running) showStep(Step.BUTTON)
    }
    private val freshnessCheck = object : Runnable {
        override fun run() {
            if (closed) return
            dwell.expire(SystemClock.uptimeMillis())
            exitDwell.expire(SystemClock.uptimeMillis())
            TrackerState.localDwellProgress = maxOf(dwell.progress, exitDwell.progress)
            target?.setProgress(dwell.progress)
            postDelayed(this, 50)
        }
    }

    init {
        scrolling.setBottomBand(BottomScrollBand.forDisplay(
            displayHeight, DisplaySpace.navigationBarBottomInset(context), resources.displayMetrics.density))
        setBackgroundColor(Color.WHITE)
        addView(logo, LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        addView(column, LayoutParams(-1, -2, Gravity.CENTER))
        setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        showStep(if (startAtClickPractice) Step.BUTTON else Step.CALIBRATED)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
        if (!closed && step == Step.CALIBRATED) postDelayed(advance, CALIBRATION_COMPLETE_DELAY_MS)
    }

    override fun onDetachedFromWindow() { close(); super.onDetachedFromWindow() }

    fun close() {
        closed = true
        removeCallbacks(advance); removeCallbacks(freshnessCheck)
        animation?.cancel(); animation = null
        dwell.reset(); exitDwell.reset(); retryGesture.reset(); scrolling.reset()
        TrackerState.localDwellProgress = 0f
        TrackerState.localScrollMode = false
        TrackerState.localBarDirection=null;TrackerState.localBarProgress=0f
        target?.setProgress(0f)
    }

    fun onFrame(sample: GazeSample?, eye: EyeState) {
        if (closed) return
        val now = SystemClock.uptimeMillis()
        if (sample == null || now - sample.timestampMs !in 0..500 || !TrackerState.running || !TrackerState.controls) {
            dwell.reset(); exitDwell.reset(); retryGesture.reset(); scrolling.reset()
            animation?.cancel(); animation = null
            TrackerState.localDwellProgress = 0f
            TrackerState.localScrollMode = false
        TrackerState.localBarDirection=null;TrackerState.localBarProgress=0f
            target?.setProgress(0f)
            return
        }
        if(sample.timestampMs<=lastFrameAt)return
        lastFrameAt=sample.timestampMs
        // The app handles its tutorial locally: accessibility gestures are disabled here.
        // Check the existing exit button in every step, including the completion screen.
        val gaze = sample.toScreenGaze()
        val exitLocation = IntArray(2)
        exitButton.getLocationOnScreen(exitLocation)
        val exitVisible = Rect()
        val overExit = eye == EyeState.OPEN && gaze != null && gaze.fresh(now) &&
            exitButton.isShown && exitButton.isEnabled && exitButton.getLocalVisibleRect(exitVisible) &&
            exitVisible.contains((gaze.x * displayWidth - exitLocation[0]).toInt(),
                (gaze.y * displayHeight - exitLocation[1]).toInt()) &&
            TutorialButtonBounds(exitLocation[0], exitLocation[1], exitButton.width, exitButton.height)
                .contains(gaze, displayWidth, displayHeight, rounded = false)
        val exitSelected = exitDwell.update(overExit, sample.timestampMs, now)
        if (overExit) {
            dwell.reset(); retryGesture.reset(); scrolling.reset()
            target?.setProgress(0f)
            animation?.cancel(); animation = null
            TrackerState.localDwellProgress = exitDwell.progress
            TrackerState.localScrollMode = false
            TrackerState.localBarDirection = null; TrackerState.localBarProgress = 0f
            if (exitSelected) exitButton.performClick()
            return
        }
        TrackerState.localDwellProgress = dwell.progress
        if (step !in listOf(Step.BUTTON, Step.SCROLL)) return
        if (step == Step.SCROLL) {
            if (eye != EyeState.OPEN || sample.point == null) { animation?.cancel(); animation = null }
            val result = scrolling.update(sample.timestampMs, now, eye, sample.point)
            TrackerState.localScrollMode = scrolling.enabled
            TrackerState.localBarDirection=scrolling.bars.direction;TrackerState.localBarProgress=scrolling.bars.progress
            if (result.modeChanged == false) { animation?.cancel(); animation = null }
            result.direction?.let(::animateScroll)
            return
        }
        if (retryGesture.update(sample.timestampMs, eye) == EyeGesture.DOUBLE_BLINK) {
            dwell.reset(); TrackerState.localDwellProgress = 0f
            onRecalibrate()
            return
        }
        val button = target ?: return
        val location = IntArray(2)
        button.getLocationOnScreen(location)
        val visible = Rect()
        val inside = eye == EyeState.OPEN && gaze != null && gaze.fresh(now) && button.isShown &&
            button.getLocalVisibleRect(visible) &&
            visible.contains((gaze.x * displayWidth - location[0]).toInt(),
                (gaze.y * displayHeight - location[1]).toInt()) &&
            TutorialButtonBounds(location[0], location[1], button.width, button.height)
                .contains(gaze, displayWidth, displayHeight, rounded = false)
        val selected = dwell.update(inside, sample.timestampMs, now)
        TrackerState.localDwellProgress = dwell.progress
        button.setProgress(dwell.progress)
        if (selected) showStep(Step.SCROLL)
    }

    private fun animateScroll(direction: ScrollDirection) {
        val panel = scrollPanel ?: return
        val horizontal = horizontalPanel ?: return
        if (animation != null) return
        val isHorizontal = direction.dx != 0
        val start = if (isHorizontal) horizontal.scrollX else panel.scrollY
        val distance = ((if (isHorizontal) displayWidth else displayHeight) * ScrollSettings.DISTANCE_FRACTION).toInt().coerceAtLeast(1)
        val maximum = if (isHorizontal) (horizontal.getChildAt(0).width - horizontal.width).coerceAtLeast(0)
            else (panel.getChildAt(0).height - panel.height).coerceAtLeast(0)
        val end = (start + (if (isHorizontal) direction.dx else direction.dy) * distance).coerceIn(0, maximum)
        if (end == start) return
        val animator = ValueAnimator.ofInt(start, end).apply {
            duration = ScrollSettings.DURATION_MS
            interpolator = LinearInterpolator()
            addUpdateListener {
                val beforeX = horizontal.scrollX
                val beforeY = panel.scrollY
                if (isHorizontal) horizontal.scrollTo(it.animatedValue as Int, 0)
                else panel.scrollTo(0, it.animatedValue as Int)
                practice.moved(horizontal.scrollX - beforeX, panel.scrollY - beforeY)
                updateScrollBadges()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animator: Animator) {
                    animation = null
                    if (!closed && step == Step.SCROLL && practice.allDirections) {
                        showStep(Step.FINISHED)
                    }
                }
            })
        }
        animation = animator
        animator.start()
    }

    private fun tutorialProgress(scrollingStep: Boolean) = LinearLayout(context).apply {
        tag = "tutorial-progress"
        orientation = LinearLayout.HORIZONTAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = if (scrollingStep) "튜토리얼 2단계 중 2단계: 스크롤 연습"
            else "튜토리얼 2단계 중 1단계: 선택 연습"
        repeat(2) { index ->
            val color = when {
                index == (if (scrollingStep) 1 else 0) -> Color.rgb(6, 108, 236)
                scrollingStep -> Color.rgb(155, 199, 251)
                else -> Color.rgb(232, 235, 241)
            }
            val segment = View(context).apply {
                background = GradientDrawable().apply { setColor(color) }
            }
            addView(segment, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
    }

    private fun scrollBadge(direction: ScrollDirection): TextView = label("", 700).apply {
        textSize = 15f
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        background = GradientDrawable().apply { cornerRadius = 12 * resources.displayMetrics.density }
        // Display-only: looking at the completion indicator must not trigger an action.
        isClickable = false
        scrollBadges[direction] = this
    }

    private fun updateScrollBadges() {
        for ((direction, badge) in scrollBadges) {
            val (name, complete) = when (direction) {
                ScrollDirection.UP -> "위쪽" to practice.up
                ScrollDirection.DOWN -> "아래쪽" to practice.down
                ScrollDirection.LEFT -> "왼쪽" to practice.left
                ScrollDirection.RIGHT -> "오른쪽" to practice.right
            }
            val arrow = when (direction) {
                ScrollDirection.UP -> "↑"
                ScrollDirection.DOWN -> "↓"
                ScrollDirection.LEFT -> "←"
                ScrollDirection.RIGHT -> "→"
            }
            val message = "${if (complete) "✓" else arrow} $name"
            if (badge.text.toString() == message) continue
            badge.text = message
            badge.contentDescription = "$name ${if (complete) "완료" else "대기"}"
            badge.setTextColor(if (complete) Color.WHITE else Color.rgb(98, 107, 128))
            (badge.background as GradientDrawable).setColor(
                if (complete) Color.rgb(22, 131, 71) else Color.rgb(232, 235, 241)
            )
        }
    }

    private fun label(value: String, weight: Int = 700, alignment: Int = Gravity.CENTER) = TextView(context).apply {
        text = value; setTextColor(ink); gravity = alignment
        typeface = font; fontVariationSettings = "'wght' $weight"
        includeFontPadding = true
        if (android.os.Build.VERSION.SDK_INT >= 28) isFallbackLineSpacing = true
        setLineSpacing(0f, 1.1f)
        val verticalPadding = (2 * resources.displayMetrics.density).toInt()
        setPadding(0, verticalPadding, 0, verticalPadding)
    }

    private fun showStep(next: Step) {
        step = next
        lastFrameAt=0L
        exitButton.text=if(next==Step.FINISHED) "메인으로 돌아가기" else "튜토리얼 건너뛰기"
        val primary = next == Step.FINISHED
        exitButton.setTextColor(if (primary) Color.WHITE else ink)
        exitButton.fontVariationSettings = if (primary) "'wght' 600" else "'wght' 500"
        exitButton.background = GradientDrawable().apply {
            setColor(if (primary) Color.rgb(6, 108, 236) else Color.rgb(221, 221, 224))
            cornerRadius = (if (primary) 26 else 18) * resources.displayMetrics.density
        }
        (exitButton.parent as? ViewGroup)?.removeView(exitButton)
        removeCallbacks(advance); removeCallbacks(freshnessCheck)
        animation?.cancel(); animation = null
        dwell.reset(); exitDwell.reset(); retryGesture.reset(); scrolling.reset()
        TrackerState.localDwellProgress = 0f
        TrackerState.localScrollMode = false
        TrackerState.localBarDirection=null;TrackerState.localBarProgress=0f
        target = null; scrollPanel = null; horizontalPanel = null
        scrollBadges.clear()
        contentLayoutSize = null
        column.removeAllViews()
        if (next != Step.FINISHED) {
            addView(exitButton, LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        }
        if (next == Step.BUTTON || next == Step.SCROLL) {
            column.addView(tutorialProgress(next == Step.SCROLL), LinearLayout.LayoutParams(128, 6))
        }
        fun text(value: String, size: Int, weight: Int = 700): TextView {
            return label(value, weight).apply {
                tag = size
                // Give the first measure the real font size, before onSizeChanged rescales it.
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            }.also {
                column.addView(it, LinearLayout.LayoutParams(-1, -2))
            }
        }
        when (next) {
            Step.CALIBRATED -> text("시선 보정이\n완료되었습니다!", 28).apply { minLines = 2 }
            Step.BUTTON -> {
                text("이제 시선으로 화면을 조작해\n볼까요?", 23)
                text("아래 버튼을 바라보고 잠시 시선을\n유지해 보세요.", 23)
                text("버튼이 선택될 때까지 계속 바라봐 주세요.", 23)
                text("잘 맞지 않으면 양눈을 빠르게 두 번\n깜빡여 다시 보정해 주세요.", 15, 500)
                target = GazeButton(context).also {
                    column.addView(it, LinearLayout.LayoutParams(BUTTON_WIDTH, BUTTON_HEIGHT))
                }
            }
            Step.SCROLL -> {
                practice = ScrollPractice()
                text("이제 시선으로 화면을 스크롤해 볼까요?", 23)
                text("화면의 위·아래·왼쪽·오른쪽 가장자리를 바라보세요. 바의 진행 표시가 차면 스크롤됩니다.", 18)
                text("네 방향으로 한 번씩 움직이면 완료됩니다. 멈추려면 화면 가운데를 바라보세요.", 16, 500)
                val frame = FrameLayout(context).apply { tag = "scroll-demo"; setBackgroundColor(Color.rgb(245, 247, 251)) }
                val practiceWidth = (displayWidth * 1.8).toInt()
                val practiceHeight = maxOf(practiceWidth, (displayHeight * .6).toInt())
                val panel = ScrollView(context).apply {
                    isFillViewport = true
                    minimumWidth = practiceWidth
                }
                val horizontal = HorizontalScrollView(context).apply { isFillViewport = true }
                val practiceLogo = ImageView(context).apply {
                    setImageResource(R.drawable.notouch_logo)
                    contentDescription = "NoTouch 눈 로고"
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    val sidePadding = displayWidth / 4
                    setPadding(sidePadding, 0, sidePadding, 0)
                }
                panel.addView(practiceLogo, LayoutParams(practiceWidth, practiceHeight))
                horizontal.addView(panel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
                frame.addView(horizontal, LayoutParams(-1, -1))
                column.addView(frame, LinearLayout.LayoutParams(-1, 190))
                val badges = LinearLayout(context).apply {
                    tag = "scroll-badges"
                    orientation = LinearLayout.HORIZONTAL
                    ScrollDirection.entries.forEach { direction ->
                        addView(scrollBadge(direction), LinearLayout.LayoutParams(0, -2, 1f))
                    }
                }
                column.addView(badges, LinearLayout.LayoutParams(-1, -2))
                scrollPanel = panel
                horizontalPanel = horizontal
                // Start centered so the user can practice all four directions immediately.
                horizontal.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(
                        view: View, left: Int, top: Int, right: Int, bottom: Int,
                        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
                    ) {
                        if (view.width == 0 || panel.height == 0) return
                        view.removeOnLayoutChangeListener(this)
                        if (!closed && scrollPanel === panel) {
                            panel.scrollTo(0, (practiceLogo.height - panel.height).coerceAtLeast(0) / 2)
                            horizontal.scrollTo((panel.width - horizontal.width).coerceAtLeast(0) / 2, 0)
                        }
                    }
                })
                updateScrollBadges()
            }
            Step.FINISHED -> {
                text("튜토리얼이\n완료되었습니다!", 28)
                text("NoTouch의 기본 사용법을\n모두 익혔습니다.", 23)
                text("이제 직접 사용해 봅시다", 23)
                column.addView(exitButton, LinearLayout.LayoutParams(-2, -2))
            }
        }
        post(freshnessCheck)
        if (isAttachedToWindow) announceForAccessibility(when (next) {
            Step.CALIBRATED -> "시선 보정이 완료되었습니다!"
            Step.BUTTON -> "버튼을 1초 동안 바라보세요. 잘 맞지 않으면 양눈을 두 번 깜빡여 다시 보정합니다."
            Step.SCROLL -> "화면 가장자리를 바라보면 스크롤됩니다. 위·아래·왼쪽·오른쪽을 한 번씩 연습하면 완료됩니다."
            Step.FINISHED -> "튜토리얼이 완료되었습니다!"
        })
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dwell.reset(); exitDwell.reset(); TrackerState.localDwellProgress = 0f
        target?.setProgress(0f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val availableHeight = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
        val previousSize = contentLayoutSize
        if (availableWidth > 0 && availableHeight > 0 &&
            (previousSize == null || previousSize.width != availableWidth || previousSize.height != availableHeight)
        ) {
            updateLayout(availableWidth, availableHeight)
            contentLayoutSize = Size(availableWidth, availableHeight)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun updateLayout(availableWidth: Int, availableHeight: Int) {
        val scale = minOf(availableWidth / 390f, availableHeight / 870f)
        fun px(value: Int) = (value * scale).toInt()
        logo.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24 * scale)
        (logo.layoutParams as LayoutParams).apply { leftMargin = px(24); topMargin = px(24) }
            .also { logo.layoutParams = it }
        if (step == Step.FINISHED) {
            (exitButton.layoutParams as LinearLayout.LayoutParams).apply {
                width = px(220)
                height = px(52)
                gravity = Gravity.CENTER_HORIZONTAL
            }.also { exitButton.layoutParams = it }
        } else {
            (exitButton.layoutParams as LayoutParams).apply {
                topMargin = px(24)
                marginEnd = px(24)
            }.also { exitButton.layoutParams = it }
        }
        val sideSpace = if (step == Step.SCROLL) 40 else if (step == Step.CALIBRATED || step == Step.FINISHED) 48 else 80
        column.layoutParams = LayoutParams(availableWidth - px(sideSpace), -2, Gravity.CENTER)
        column.translationY = if (step == Step.CALIBRATED) -availableHeight * .04f else 0f
        exitButton.setTextSize(TypedValue.COMPLEX_UNIT_PX, (if (step == Step.FINISHED) 16 else 14) * scale)
        val horizontalPadding = px(if (step == Step.FINISHED) 16 else 12)
        val verticalPadding = px(if (step == Step.FINISHED) 8 else 6)
        exitButton.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
        (exitButton.background as? GradientDrawable)?.cornerRadius = px(if (step == Step.FINISHED) 26 else 18).toFloat()
        for (i in 0 until column.childCount) {
            val child = column.getChildAt(i)
            val params = child.layoutParams as LinearLayout.LayoutParams
            params.topMargin = px(when {
                i == 0 -> 0
                column.getChildAt(i - 1).tag == "tutorial-progress" -> 16
                child === exitButton -> 18
                step == Step.SCROLL -> 16
                child is GazeButton -> 36
                step == Step.FINISHED && i == 1 -> 24
                else -> 30
            })
            if (child is TextView && child !== exitButton) child.setTextSize(TypedValue.COMPLEX_UNIT_PX, (child.tag as Int) * scale)
            if (child is GazeButton) { params.width = px(BUTTON_WIDTH); params.height = px(BUTTON_HEIGHT) }
            if (child.tag == "scroll-demo") params.height = px(190)
            if (child.tag == "tutorial-progress" || child.tag == "scroll-badges") {
                val row = child as LinearLayout
                if (child.tag == "tutorial-progress") {
                    params.width = px(128)
                    params.height = px(6).coerceAtLeast(1)
                }
                for (index in 0 until row.childCount) {
                    val item = row.getChildAt(index)
                    if (index < row.childCount - 1) {
                        val itemParams = item.layoutParams as LinearLayout.LayoutParams
                        itemParams.marginEnd = px(6)
                        item.layoutParams = itemParams
                    }
                    if (child.tag == "tutorial-progress") {
                        (item.background as GradientDrawable).cornerRadius = 3 * scale
                    }
                }
            }
            child.layoutParams = params
        }
        for (badge in scrollBadges.values) {
            badge.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15 * scale)
            badge.setPadding(px(4), px(10), px(4), px(10))
            (badge.background as GradientDrawable).cornerRadius = 12 * scale
        }
    }

    private class GazeButton(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val outline = Path()
        private val outlineBounds = RectF()
        private val measure = PathMeasure()
        private val segment = Path()
        private var progress = 0f
        private val font = resources.getFont(R.font.geologica)
        init {
            contentDescription = "여기를 바라보세요. 연속 1초 응시하면 선택됩니다."
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        fun setProgress(value: Float) {
            progress = value
            invalidate()
        }
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val inset = h * .09f
            val radius = h / 2f - inset
            outlineBounds.set(inset, inset, w - inset, h - inset)
            outline.reset()
            outline.addRoundRect(outlineBounds, radius, radius, Path.Direction.CW)
            measure.setPath(outline, true)
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val radius = height / 2f
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(6, 108, 236)
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
            paint.color = Color.WHITE
            paint.typeface = font
            paint.isFakeBoldText = true
            paint.textSize = height * .32f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("여기를 바라보세요", width / 2f,
                height / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
            if (progress > 0f) {
                segment.reset()
                measure.getSegment(0f, measure.length * progress, segment, true)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = height * .055f
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawPath(segment, paint)
            }
        }
    }

    companion object {
        const val BUTTON_WIDTH = 214
        const val BUTTON_HEIGHT = 54
        const val CALIBRATION_COMPLETE_DELAY_MS = 3_000L
    }
}
