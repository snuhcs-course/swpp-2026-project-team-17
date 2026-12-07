package dev.gazedot

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.math.abs

/**
 * Navigation/recovery regressions for the production edge-bar path (useBars = true).
 * Display sizes below are synthetic geometry fixtures, not measured device insets.
 */
class NavigationRecoveryTest {
    private data class Display(val w: Int, val h: Int, val status: Int, val nav: Int, val density: Float)
    private val displays = listOf(
        Display(1080, 2340, 81, 135, 2.8125f),
        Display(1080, 2400, 72, 144, 3f),
        Display(720, 1280, 48, 96, 2f),
        Display(1440, 3088, 110, 168, 3.5f),
        Display(1600, 2560, 60, 120, 2f),
    )
    private fun bottom(d: Display) = BottomScrollBand.forDisplay(d.h, d.nav, d.density)
    private fun top(d: Display) = TopScrollBand.forDisplay(d.h, d.status, d.density)
    private fun regions(d: Display, threeButtons: Boolean = true) = NavigationRegions(d.w, d.h, d.nav, threeButtons,
        bottom(d), d.status, top(d), AppsRegion.forDisplay(d.w, d.h, bottom(d), d.density))
    private fun engine(d: Display) = InteractionEngine(useBars = true).also {
        it.setBottomScrollBand(bottom(d)); it.bars.setTopBand(top(d))
    }

    @Before @After fun clean() {
        TrackerState.cancelActions = null
        TrackerState.contextChanged = null
        TrackerState.listener = null
        TrackerState.trackingStopped()
        TrackerState.fault = null
        TrackerState.speaking = false
        TrackerState.precisionTraining = false
        TrackerState.writingOwnsInput = false
        TrackerState.interactionAllowed = false
    }

    // --- Region geometry ---------------------------------------------------------------

    @Test fun statusStripAndContentScrollUpBandNeverOverlap() {
        for (d in displays) {
            val r = regions(d)
            val band = top(d)
            assertEquals("strip = status bar for $d", d.status, r.notificationStripBottom)
            assertTrue("band below status bar for $d", band.startFraction * d.h >= d.status + 1)
            assertTrue(band.endFraction > band.startFraction)
            for (y in 0 until d.status step 4) for (x in listOf(0.0, d.w * .5, d.w.toDouble())) {
                assertEquals(NavigationRegions.Kind.NOTIFICATIONS, r.target(x, y.toDouble())!!.kind)
            }
            // The content band is not a system target, and the strip never scrolls content.
            assertNull(r.target(d.w * .5, band.centerPx.toDouble()))
            val bar = EdgeScrollBar().also { it.setTopBand(band) }
            for (t in 1000L..2500L step 100) assertNull(bar.update(t, t, EyeState.OPEN, .5 to (d.status - 1.0) / d.h))
            assertFalse(bar.ownsInput)
            val scrollBar = EdgeScrollBar().also { it.setTopBand(band) }
            var direction: ScrollDirection? = null
            for (t in 1000L..1800L step 100) direction = scrollBar.update(t, t, EyeState.OPEN, .5 to band.centerPx.toDouble() / d.h) ?: direction
            assertEquals(ScrollDirection.UP, direction)
        }
    }

    @Test fun bottomNavigationScrollAndAppsRegionsStaySeparate() {
        for (d in displays) {
            val r = regions(d)
            val down = bottom(d)
            val apps = r.appsRegion!!
            assertTrue("apps above bottom band for $d", apps.bottom < down.startFraction * d.h)
            assertTrue("apps below top band for $d", apps.top > top(d).endFraction * d.h)
            assertTrue(apps.left > d.w * .06 && apps.right < d.w * .94)
            assertEquals(1, r.target(d.w * .5, d.h - d.nav / 2.0)!!.column)
            assertEquals(NavigationRegions.Kind.BUTTON, r.target(d.w * .5, d.h - d.nav / 2.0)!!.kind)
            assertNull(r.target(d.w * .5, down.centerPx.toDouble()))
            // Gesture navigation: no button targets, but the status bar still opens notifications.
            val gesture = regions(d, threeButtons = false)
            assertNull(gesture.target(d.w * .5, d.h - d.nav / 2.0))
            assertEquals(NavigationRegions.Kind.NOTIFICATIONS, gesture.target(d.w * .5, 0.0)!!.kind)
        }
    }

    @Test fun missingStatusInsetOffersNoNotificationTarget() {
        val d = displays[1]
        val r = NavigationRegions(d.w, d.h, d.nav, true, bottom(d), 0, TopScrollBand.forDisplay(d.h, 0, d.density))
        assertEquals(0, r.notificationStripBottom)
        assertNull(r.target(d.w * .5, 0.0))
        // The legacy default constructor (used by older tests) is unchanged.
        assertNull(NavigationRegions(d.w, d.h, d.nav, true, bottom(d)).target(d.w * .5, 0.0))
    }

    // --- Routing and one-shot selection ---------------------------------------------

    @Test fun eachRegionRoutesToItsOwnRequest() {
        val r = regions(displays[0])
        val d = displays[0]
        assertEquals(ControlRequest.NOTIFICATIONS, routeSelection(r.target(d.w * .5, 10.0), null))
        assertEquals(ControlRequest.NOTIFICATIONS, routeSelection(r.target(d.w * .5, 10.0), ControlRequest.BACK))
        val button = r.target(d.w * .5, d.h - 10.0)
        assertEquals(ControlRequest.HOME, routeSelection(button, ControlRequest.HOME))
        // Without an observed System UI row, the existing fallback taps the button cell.
        assertEquals(ControlRequest.CLICK, routeSelection(button, null))
        val apps = r.appsRegion!!
        assertEquals(ControlRequest.APP_DRAWER, routeSelection(r.target(apps.centerX, apps.centerY, appsAvailable = true), null))
        assertEquals(ControlRequest.CLICK, routeSelection(null, null))
    }

    @Test fun sustainedGazeOnNotificationTargetRequestsOnceEvenAcrossWindowChanges() {
        val d = displays[0]
        val r = regions(d)
        val e = engine(d)
        val y = 20.0
        fun frame(t: Long, py: Double = y) = e.update(t, EyeState.OPEN, .5 to py / d.h,
            targetKey = r.target(d.w * .5, py)?.key)
        val actions = mutableListOf<EyeAction>()
        for (t in 1000L..6000L step 50) actions += frame(t)
        assertEquals(1, actions.filterIsInstance<EyeAction.Click>().size)
        assertTrue(actions.none { it is EyeAction.Scroll })
        // Opening the shade changes windows; TrackingService cancels with preserveSelection.
        e.reset(preserveSelection = true)
        for (t in 6050L..9000L step 50) actions += frame(t)
        assertEquals(1, actions.filterIsInstance<EyeAction.Click>().size)
        // Leaving for a real app target and returning requires a new full dwell.
        for (t in 9050L..9500L step 50) e.update(t, EyeState.OPEN, .5 to .5, targetKey = "app-button")
        for (t in 9550L..11000L step 50) actions += frame(t)
        assertEquals(2, actions.filterIsInstance<EyeAction.Click>().size)
    }

    @Test fun contentScrollBandsSuppressClicksEvenOverAppTargets() {
        val d = displays[0]
        val e = engine(d)
        val actions = mutableListOf<EyeAction>()
        for (t in 1000L..3000L step 50) actions += e.update(t, EyeState.OPEN, .5 to top(d).centerPx.toDouble() / d.h, targetKey = "toolbar")
        assertTrue(actions.contains(EyeAction.Scroll(ScrollDirection.UP)))
        assertTrue(actions.none { it is EyeAction.Click })
        val bottomActions = mutableListOf<EyeAction>()
        for (t in 4000L..6000L step 50) bottomActions += e.update(t, EyeState.OPEN, .5 to bottom(d).centerPx.toDouble() / d.h, targetKey = "tab")
        assertTrue(bottomActions.contains(EyeAction.Scroll(ScrollDirection.DOWN)))
        assertTrue(bottomActions.none { it is EyeAction.Click })
    }

    // --- Horizontal and vertical content gestures (production bar path) ------------

    @Test fun productionEdgeBarsDispatchPreservedHorizontalAndVerticalStrokes() {
        val d = displays[1]
        for ((x, expected) in listOf(.02 to ScrollDirection.LEFT, .98 to ScrollDirection.RIGHT)) {
            val e = engine(d)
            val actions = (1000L..3000L step 50).flatMap { e.update(it, EyeState.OPEN, x to .5) }
            val scrolls = actions.filterIsInstance<EyeAction.Scroll>().map { it.direction }
            assertTrue(scrolls.isNotEmpty() && scrolls.all { it == expected })
            assertTrue(actions.none { it is EyeAction.Click })
            val swipe = ScrollSettings.swipe(expected, d.w, d.h)
            assertEquals(.5 * d.w, abs(swipe.to.first - swipe.from.first), 1e-6)
            assertEquals(300L, swipe.durationMs)
            assertEquals(if (expected == ScrollDirection.RIGHT) -1.0 else 1.0, Math.signum(swipe.to.first - swipe.from.first), 0.0)
        }
        assertEquals(.15, ScrollSettings.DISTANCE_FRACTION, 0.0)
        assertEquals(650L, ScrollSettings.DURATION_MS)
        assertEquals(.5, ScrollSettings.HORIZONTAL_SWIPE_FRACTION, 0.0)
        assertEquals(300L, ScrollSettings.HORIZONTAL_SWIPE_DURATION_MS)
        assertEquals(650L, ScrollSettings.swipe(ScrollDirection.UP, d.w, d.h).durationMs)
    }

    // --- App drawer -------------------------------------------------------------------

    @Test fun appDrawerTargetOnlyInAVerifiedLauncherContext() {
        val launcher = "home.example"
        assertTrue(AppDrawerSettings.targetAvailable(launcher, launcher, false, true, false))
        assertFalse(AppDrawerSettings.targetAvailable(launcher, "chat.example", false, true, false))
        assertFalse(AppDrawerSettings.targetAvailable(null, launcher, false, true, false))
        assertFalse(AppDrawerSettings.targetAvailable(launcher, null, false, true, false))
        assertFalse("keyboard", AppDrawerSettings.targetAvailable(launcher, launcher, true, true, false))
        assertFalse("actions gated", AppDrawerSettings.targetAvailable(launcher, launcher, false, false, false))
        assertFalse("state unknown after a request", AppDrawerSettings.targetAvailable(launcher, launcher, false, true, true))
        assertNull(AppDrawerSettings.launcherOrNull("android"))
        assertNull(AppDrawerSettings.launcherOrNull(""))
        assertNull(AppDrawerSettings.launcherOrNull(null))
        assertEquals(launcher, AppDrawerSettings.launcherOrNull(launcher))
    }

    @Test fun launcherCacheLoadsOnFirstUseAndRefreshes() {
        // Regression found on the emulator: a Long.MIN_VALUE sentinel overflowed and never loaded.
        assertTrue(refreshDue(0, null, 5_000))
        assertTrue(refreshDue(Long.MAX_VALUE, null, 5_000))
        assertFalse(refreshDue(10_000, 9_000, 5_000))
        assertTrue(refreshDue(14_000, 9_000, 5_000))
        assertTrue("clock went backwards", refreshDue(8_000, 9_000, 5_000))
    }

    @Test fun ambiguousSecondStageCancelsTheLauncherSwipe() {
        val launcher = "home.example"
        assertTrue(AppDrawerSettings.swipeAllowed(launcher, launcher, false, true, false))
        assertFalse("left launcher", AppDrawerSettings.swipeAllowed(launcher, "chat.example", false, true, false))
        assertFalse("focus unknown", AppDrawerSettings.swipeAllowed(launcher, null, false, true, false))
        assertFalse("no default", AppDrawerSettings.swipeAllowed(null, launcher, false, true, false))
        assertFalse("keyboard", AppDrawerSettings.swipeAllowed(launcher, launcher, true, true, false))
        assertFalse("paused/help/recovery/writing", AppDrawerSettings.swipeAllowed(launcher, launcher, false, false, false))
        assertFalse("gesture in flight", AppDrawerSettings.swipeAllowed(launcher, launcher, false, true, true))
    }

    @Test fun appDrawerTargetIsInertOutsideLauncherAndUsesItsOwnSwipe() {
        val d = displays[0]
        val r = regions(d)
        val apps = r.appsRegion!!
        // Same pixels without a verified launcher: no system target (ordinary app content).
        assertNull(r.target(apps.centerX, apps.centerY, appsAvailable = false))
        assertEquals(NavigationRegions.Kind.APP_DRAWER, r.target(apps.centerX, apps.centerY, appsAvailable = true)!!.kind)
        val swipe = AppDrawerSettings.swipe(d.w, d.h)
        assertEquals(swipe.from.first, swipe.to.first, 0.0)
        assertTrue("finger moves up", swipe.to.second < swipe.from.second)
        assertTrue((swipe.from.second - swipe.to.second) / d.h >= .35)
        assertTrue(swipe.durationMs < ScrollSettings.INTERVAL_MS)
        assertNotEquals(ScrollSettings.swipe(ScrollDirection.DOWN, d.w, d.h), swipe)
        // Sustained gaze on the label yields one request.
        val e = engine(d)
        val clicks = (1000L..5000L step 50).flatMap { e.update(it, EyeState.OPEN, apps.centerX / d.w to apps.centerY / d.h,
            targetKey = r.target(apps.centerX, apps.centerY, appsAvailable = true)?.key) }.filterIsInstance<EyeAction.Click>()
        assertEquals(1, clicks.size)
    }

    @Test fun existingRestrictionsAlsoGateSystemNavigationAndTheDrawer() {
        val launcher = "home.example"
        fun gated() = !AppDrawerSettings.targetAvailable(launcher, launcher, false, TrackerState.externalActionsAllowed(), false) &&
            !AppDrawerSettings.swipeAllowed(launcher, launcher, false, TrackerState.externalActionsAllowed(), false)
        TrackerState.running = true; TrackerState.controls = true; TrackerState.interactionAllowed = true
        assertTrue(TrackerState.externalActionsAllowed())
        TrackerState.pauseControls(); assertTrue("paused", gated()); TrackerState.controls = true
        TrackerState.helpVisible = true; assertTrue("help card", gated()); TrackerState.helpVisible = false
        TrackerState.recoveryOpening = true; assertTrue("recovery", gated()); TrackerState.recoveryOpening = false
        TrackerState.writingOwnsInput = true; assertTrue("writing", gated()); TrackerState.writingOwnsInput = false
        TrackerState.collecting = true; assertTrue("calibration", gated()); TrackerState.collecting = false
        TrackerState.settingsStarted(); assertTrue("NoTouch screen", gated()); TrackerState.settingsStopped()
        TrackerState.signalPending = true; assertTrue("stale camera", gated()); TrackerState.signalPending = false
        assertTrue(TrackerState.externalActionsAllowed())
    }

    // --- Guidance and request wording -------------------------------------------------

    @Test fun pauseNamesItsTouchOnlyResumeEverywhereItIsShown() {
        val paused = trackingStatus(true, false, false, true, null, EyeState.OPEN, 1_000, null, false)
        assertEquals(TrackingPhase.PAUSED, paused.phase)
        assertTrue(paused.advice.contains("조작 재개") && paused.advice.contains("터치"))
        assertTrue(paused.advice.contains("시선으로는 재개되지 않아요"))
        val banner = trackingOverlayLabel(paused, pointVisible = false, dedicatedScreen = false, speaking = false, actionStatus = "")
        assertTrue(banner.contains("조작 재개") && banner.contains("터치"))
        // Other banners are unchanged single messages.
        val missing = trackingStatus(true, true, false, true,
            GazeSample(1_000, TrackingQuality.LOST, null, null, null, 0f, emptyList()), EyeState.LOST, 1_000, null, false)
        assertEquals(missing.message, trackingOverlayLabel(missing, false, false, false, ""))
        assertTrue(missing.advice.contains("자동으로"))
        assertEquals("", trackingOverlayLabel(paused, false, true, false, ""))
    }

    @Test fun pauseAndResumeKeepCalibrationAndNeverAutoResume() {
        TrackerState.running = true; TrackerState.controls = true; TrackerState.interactionAllowed = true
        val model = GazeModel.fit(listOf(-.05, 0.0, .05).flatMap { x ->
            listOf(-.04, 0.0, .04).map { y -> Anchor(EyeFeatures(x, y, .5, .5, .3), .5 + x * 6, .5 + y * 7) }
        })!!
        TrackerState.model = model
        TrackerState.pauseControls()
        assertFalse(TrackerState.externalActionsAllowed())
        TrackerState.accessibilityDisconnected(); TrackerState.accessibilityConnected()
        assertFalse("reconnect keeps pause", TrackerState.controls)
        TrackerState.controls = true // what ACTION_RESUME does while running
        assertTrue(TrackerState.externalActionsAllowed())
        assertSame(model, TrackerState.model)
        TrackerState.model = null
    }

    @Test fun restartWordingMatchesTheCalibrationLifecycle() {
        assertTrue(RecoveryGuidance.STOPPED_RECALIBRATION.contains("9점 보정"))
        assertTrue(RecoveryGuidance.RESTART_IF_PERSISTENT.contains("9점 보정"))
        assertTrue(RecoveryGuidance.CAMERA_RESTART_WARNING.contains("초기화"))
        val stale = trackingStatus(true, true, false, true, null, EyeState.OPEN, 1_000, null, true)
        assertTrue(stale.advice.contains("9점 보정"))
        // The home status reserves four lines; keep recovery advice short.
        for (text in listOf(RecoveryGuidance.PAUSED_ADVICE, stale.advice, RecoveryGuidance.STOPPED_RECALIBRATION))
            assertTrue("$text is ${text.length} chars", text.length <= 50)
    }

    @Test fun statusSaysRequestBecauseDispatchIsNotNavigation() {
        for (request in ControlRequest.entries) assertTrue(requestStatus(request).endsWith("요청"))
        assertFalse(requestStatus(null).contains("요청"))
        for (direction in ScrollDirection.entries) {
            assertTrue(scrollRequestStatus(direction, true).endsWith("요청"))
            assertFalse(scrollRequestStatus(direction, false).contains("요청"))
        }
    }
}
