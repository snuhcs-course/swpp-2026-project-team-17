# Navigation and recovery — Team Member 4 (navigation, recovery, integration testing)

Status: **implemented and verified with automated tests and an emulator direct-action check.
Samsung S23 validation is pending.** Nothing in this document is a phone result.

| Item | Value |
|---|---|
| Branch | `feature/navigation-recovery` |
| Base | `main` @ `64dd98370fb88e516eb97033ee950112bc690eef` (origin/main had not advanced when the branch was created) |
| App version | unchanged: versionCode 82, versionName `0.18.2-scroll-above-navigation` (identify builds by commit + APK SHA-256) |
| Goal | Make navigation in other apps reliable, and make it clear how to recover when interaction stops |

## 1. What changed for the user

All actions use the existing 1-second dwell and the existing edge bars. No timing, dwell or
selection algorithm was changed.

| Action | How to activate it (gaze) | What NoTouch sends to Android | Prerequisites / limits |
|---|---|---|---|
| **Open notifications** | Look at the **status bar at the very top** (clock/icons row) for 1 s | `performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)` — a system request, not a swipe | Any navigation mode. Needs a reported status-bar inset (normal phones). |
| **Close notifications** | Look at the **Back** navigation button for 1 s | `GLOBAL_ACTION_BACK` (existing) | 3-button navigation |
| **Scroll up** (content) | Look at the band **just below the status bar** until the bar fills | Existing centred swipe, 15 % of height, 650 ms (unchanged) | Band moved down out of the status bar (see §2) |
| **Scroll down** (content) | Look at the band just above the navigation buttons | unchanged | unchanged |
| **Previous/next page** | Look at the left/right screen edge (middle 80 %) | Existing swipe, 50 % of width, 300 ms (unchanged) | unchanged |
| **Back / Home / Recents** | Look at the button for 1 s | Global action in the **observed** System UI order (Samsung swapped order supported); fallback: tap at the button cell | **3-button navigation only** |
| **App list (app drawer)** | On the default home screen, look at the white **“앱 목록”** pill just above the bottom scroll bar for 1 s | 1) `GLOBAL_ACTION_HOME`; 2) after 600 ms, re-verify the default launcher is still focused, then one upward swipe (75 % → 35 % of height, 250 ms) | Only shown when the **default launcher** app is focused, no keyboard is open and eye control is active. Requires the launcher to open its app list on an upward swipe (One UI Home: *Home screen settings → swipe up/down to open/close the Apps screen*, to be confirmed on the S23). |

The 앱 목록 pill is hidden after it is used (the launcher state is then unknown — the list may be
open). It comes back after selecting Back, Home or Recents, or after leaving the home app.

### Recovery and resume guidance

| Situation | What the user now sees | What to do |
|---|---|---|
| Face/eyes briefly not visible | Banner “얼굴·눈을 인식하지 못하고 있어요”; advice “다시 보이면 자동으로 이어져요…” | Nothing — tracking continues automatically |
| Not visible for ≥ 20 s | Help card, now with the explanation that waiting is fine and that **‘잠시 쉬기’ needs a touch on ‘조작 재개’ to undo**, placed directly above the 잠시 쉬기 button | Wait (card disappears ~2 s after tracking returns), or touch a button |
| Paused (notification / 잠시 쉬기) | Banner in other apps: “눈 조작을 일시정지했어요 / 알림이나 NoTouch 홈에서 ‘조작 재개’를 터치해 주세요”. Notification: “시선 조작 꺼짐 · ‘조작 재개’를 터치하면…” | **Touch** ‘조작 재개’ in the notification, on NoTouch home, or on the Help screen. Gaze cannot resume (unchanged by design). Calibration is kept. |
| Camera busy / disabled / DND | Fault message; advice now says it may reconnect by itself and that **restarting costs a 9-point recalibration** | Close the other camera app; restart only if it persists |
| Camera signal stalled | “영상 입력을 기다리고 있어요 · 자동으로 이어질 수 있어요. 계속되면 … (9점 보정 다시 필요)” | Wait; restart as last resort |
| Screen off, rotation, permission loss, model/frame error (any `fail()`) | e.g. “화면이 꺼져 추적이 종료됐어요 · 다시 시작하고 보정해 주세요”; advice “추적이 종료되어 보정이 초기화됐어요…” | Restart the camera in NoTouch and **recalibrate** (the service stops and `onDestroy()` clears the session calibration) |
| Help screen “카메라 다시 시작” | New line above the button: “카메라를 다시 시작하면 지금 보정이 초기화되어 9점 보정을 다시 해야 해요.” | — |
| Accessibility service interrupted | unchanged (“다시 켜면 이전 추적 상태로 돌아갑니다” — calibration is kept) | Re-enable the service |

Status lines now say **“… 요청”** (request) for clicks, scrolls and navigation, because only the
request's acceptance is known — not whether the page actually moved or the panel opened.

## 2. Region geometry and routing

All values are in full-display pixels (`DisplaySpace.bounds`) and derive from real window insets:
`DisplaySpace.statusBarTopInset()` (`WindowInsets.Type.statusBars()`, ignoring visibility, API 30+;
the platform `status_bar_height` dimension before that) and the existing
`navigationBarBottomInset()`. No device-specific heights are hard-coded.

```
y = 0 ┌──────────────────────────────────────────┐
      │  NOTIFICATIONS target (full width)       │  0 … statusInset   (capped at 10 % of height)
      ├──────────────────────────────────────────┤
      │  8 dp gap (normal app content)            │
      │  ▬▬▬ content scroll-UP band (x 10–90 %) ▬▬ │  statusInset+8dp … +48dp   (TopScrollBand)
      │                                          │
 left │                                          │ right   x 0–6 % / 94–100 %, y 10–90 %
 bar  │                                          │ bar     (unchanged)
      │                                          │
      │           [  앱 목록  ]  (launcher only)   │  48 dp tall, x 30–70 %, 8 dp above the DOWN band
      │  ▬▬ content scroll-DOWN band (x 10–90 %) ▬ │  48 dp, ending 8 dp above nav bar (unchanged)
      ├──────────────────────────────────────────┤
      │   Back │ Home │ Recents (observed order)  │  navigation-bar inset, 3-button mode only
y = H └──────────────────────────────────────────┘
```

* `NavigationRegions.target(x, y, appsAvailable)` resolves, in order: notifications strip → 앱 목록
  pill (only when `appsAvailable`) → bottom navigation buttons. Every region has one stable dwell
  key (`system-navigation:notifications`, `system-navigation:apps`, `system-navigation:<column>`),
  so the **existing one-shot selection** prevents repeated requests while gaze stays on it. That
  selection survives the window-change cancellation (`reset(preserveSelection = true)`) caused by
  the shade or launcher transition.
* `routeSelection()` maps a region to a `ControlRequest`; `ControlAccessibilityService.request()`
  performs it: notifications → global action only (never an injected tap, so nothing lands on the
  opened shade); buttons → observed global action or existing cell-tap fallback; 앱 목록 → the
  two-stage launcher request; otherwise the existing click gesture.
* The top band is applied only to the external-app pipeline (`TrackingService` → `pipeline.bars`).
  NoTouch's own home and tutorial screens keep their previous local top bar (0–6 %); the overlay
  draws the UP bar at the band that is actually hit-tested in each case.
* Launcher context: `PackageManager.resolveActivity(MAIN/HOME, MATCH_DEFAULT_ONLY)`, refreshed every
  5 s; the Android chooser (`android`) or no result means “no default launcher” → no pill. The
  focused application window and IME visibility are refreshed from `TYPE_WINDOW_STATE_CHANGED` and
  `TYPE_WINDOWS_CHANGED` events (not per gaze frame). A manifest `<queries>` entry for the HOME
  intent keeps this resolvable under Android 11+ package visibility.
* Package identity alone never sends the swipe: stage 1 is an explicit Home request (returns the
  launcher to its workspace and closes folders or an open app list); stage 2 re-reads focus,
  keyboard, all interaction gates and the gesture-busy flag, and cancels on any doubt
  (`AppDrawerSettings.swipeAllowed`).

## 3. Files changed

| File | Change | Why it is navigation scope |
|---|---|---|
| `NavigationRegions.kt` | Notification strip, 앱 목록 region, `Kind`, `ControlRequest`, `routeSelection`, request wording, `AppDrawerSettings` | Core navigation regions/routing |
| `EdgeScrollBar.kt` | `TopScrollBand`; configurable UP band (default unchanged) | Separates content scroll from the status bar |
| `ControlAccessibilityService.kt` | Window context cache, default-launcher resolution, `request()` (replaces `tap()`), two-stage drawer request, telemetry labels | Navigation action routing |
| `DisplaySpace.kt` | `statusBarTopInset()` next to the existing navigation-bar inset | Real inset for the strip/band |
| `TrackingService.kt` (shared) | Sets the top band on the external pipeline and refreshes both content bands from real insets at most once per second (watchdog); passes band centre / 앱 목록 region to the overlay; “요청” status text; pause/screen-off/fault advice wording | Only navigation wiring and recovery text; camera lifecycle, calibration policy, gaze pipeline untouched |
| `DotOverlay.kt` (shared) | Draws UP bar at the hit-tested band; draws 앱 목록 pill; help card shows body + pause note | Drawing must match hit-testing; recovery card text |
| `TrackingStatus.kt` | `RecoveryGuidance`; PAUSED banner names its touch-only resume; MISSING/SIGNAL/STOPPED advice | Recovery guidance |
| `RecoveryActivity.kt` | Restart-costs-calibration line; pause/resume line | Recovery guidance |
| `res/values/strings.xml` | Help body/pause note; accessibility-service description rewritten (edge bars, system navigation, prerequisites; writing/privacy sentences kept verbatim) | Supported-action description was stale (wink mode, 1/3 zones) |
| `AndroidManifest.xml` | `<queries>` for MAIN/HOME | Default-launcher resolution |
| `NavigationRecoveryTest.kt` (new), `GazeStabilizerTest.kt` (one assertion) | 16 tests; banner assertion now states the PAUSED contract (other phases unchanged) | Tests |

Not changed: calibration, gaze prediction/filtering/eye classification, `InteractionEngine` /
`TutorialDwell` (dwell and selection), text entry, dictation, AI/network code, tutorial screens,
NoTouch home layout, keep-screen-on behaviour, the wink detector (still unused in production).

## 4. Verification actually performed

### 4.1 Automated (JVM, lint, build)

Baseline at `64dd983` (same machine, JDK 23, `-PtargetAbi=arm64-v8a`): **284 JVM tests, 0 failures**.

On this branch (`:app:testDebugUnitTest :app:assembleDebug :app:lintDebug -PtargetAbi=arm64-v8a`):
**BUILD SUCCESSFUL; 300 JVM tests, 0 failures/errors/skips** (284 existing + 16 new).
Lint: **0 errors, 62 warnings — same count as the base commit** (measured on a temporary worktree
of `64dd983`). New: `InternalInsetResource` + `DiscouragedApi` for the API < 30
`status_bar_height` fallback (same pattern as the existing navigation-bar fallback). Gone:
`UnusedResources` (help body string is now shown) and `TypographyFractions` (old “1/3” wording).
The existing `androidTest` (`FrameLifetimeTest`) still references the removed `ITrackerEngine`
and was not run; that is pre-existing and unrelated.

New tests (`NavigationRecoveryTest`, 16): status strip vs. top band never overlap across five
synthetic display sizes/insets; bottom buttons / bottom band / 앱 목록 region stay separate;
gesture-mode still offers notifications but no buttons; zero status inset → no target; routing of
every region; sustained gaze on the notification target yields **one** request, also after the
window-change cancellation, and a new one only after leaving and returning; scroll bands suppress
clicks over app targets; production `useBars = true` horizontal path with preserved 50 %/300 ms and
vertical 15 %/650 ms constants; launcher-only availability (unknown launcher, chooser, other app,
keyboard, gated actions, pending request); second-stage cancellation on any ambiguity; 앱 목록
pixels are inert outside a verified launcher; the drawer swipe is distinct from content strokes;
pause/help/recovery/writing/calibration/NoTouch screen/stale camera all gate the new actions;
pause keeps calibration and survives an accessibility reconnect; recovery wording matches the
calibration lifecycle and fits the 4-line home status; “요청” wording; launcher-cache refresh.

### 4.2 Emulator direct-action check (not Samsung, not camera-driven)

Environment: Android Emulator AVD `Pixel_6a` (Android 17 / API 37 `google_apis_playstore`,
x86_64, 1080×2400, 420 dpi), Pixel Launcher (`NexusLauncherActivity`) as default HOME, switched to
3-button navigation; AVD run with `-read-only` (no changes persisted). A **temporary debug-only
broadcast receiver** (never committed, deleted before the final build) set the interaction gates
and called the production `ControlAccessibilityService.request(x, y)` / `scroll()` at fixed
points. This verifies region resolution, routing and the Android outcome. It does **not** verify
camera tracking, dwell, overlay drawing, or any Samsung behaviour.

| Check | Result (observed) |
|---|---|
| Insets from the service context | status bar 132 px, navigation bar 126 px; 앱 목록 region x 324–756, y 1980–2106 |
| Notifications (point y = 2 px) | `NOTIFICATIONS` accepted; focus became `NotificationShade`; screenshot shows the expanded shade |
| Close with Back cell | Shade closed, launcher focused. Routed as `CLICK` (cell-tap fallback): on this image the observed System UI button row was not found |
| 앱 목록 on Pixel Launcher | `APP_DRAWER` accepted (Home, then swipe); launcher view ids `apps_view`/`apps_list_view` present; screenshot shows “All apps”; pill hidden while pending |
| Back from app list | Home workspace shown; 앱 목록 pill available again |
| 앱 목록 in Settings app | Not offered; request returned `null`; no swipe |
| Horizontal LEFT / RIGHT on home | Moved to the launcher’s −1 page (`MinusOneActivity`) and back to the workspace |
| Vertical DOWN / UP in Settings | List moved down, then back to the top (screenshots) |
| While paused | notifications/apps requests `null`, scroll `false`; shade did not open |

Defects found by this check and fixed before commit (both now covered):
1. The default-launcher cache started at `Long.MIN_VALUE`, so `now - last` overflowed and the
   launcher was never resolved (no 앱 목록 at all) → `refreshDue()` with a null sentinel + test.
2. Returning from the app list through the **cell-tap fallback** did not clear the pending state,
   so the pill stayed hidden on the home screen → any successful navigation-button selection now
   clears it.

Also observed: right after switching navigation mode, both insets read 0 once from an app
context. `TrackingService` now refreshes both content-scroll bands from the real insets at most
once per second (like the navigation-region cache), so a transient value cannot leave the UP
band over the notification target. Note for testers: `uiautomator dump` suppresses accessibility
services and reconnects NoTouch (resetting its state) — do not run it during a test session.

## 5. Build / reproduce

```powershell
# JDK 17 or 21 per README; JDK 23 also works with Gradle 8.13. Keep settings local to the terminal.
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:JAVA_HOME = "<JDK 17/21/23 home>"
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug -PtargetAbi=arm64-v8a
```

The S23 APK is `app/build/outputs/apk/debug/app-debug.apk` built from the committed branch head
with `-PtargetAbi=arm64-v8a`. Record its SHA-256 with every test session.

## 6. Known risks and pending Samsung checks

1. **Top band now covers the app toolbar row.** The UP band (status bar + 8 dp … + 56 dp) overlaps
   typical toolbars, so toolbar buttons in that band can no longer be dwell-clicked (same trade-off
   the team accepted for the bottom band in a8837e5/64dd983). Check on the S23 how often this
   blocks needed buttons.
2. **Status-bar strip height.** The S23 status bar is thin; the strip relies on edge clamping
   (gaze above the screen clamps to y = 0). Measure dwell success and accidental opens.
3. **One UI Home app drawer** — unverified. Depends on the swipe-up setting and on One UI accepting
   a 250 ms injected stroke; a stroke starting on an icon or a scrollable widget may behave
   differently.
4. **Overlay over the expanded shade.** The dot uses `TYPE_ACCESSIBILITY_OVERLAY` on Android 12+
   (expected above the shade); with the `TYPE_APPLICATION_OVERLAY` fallback it may be hidden.
   Android may also hide overlays on protected surfaces — this is not bypassed.
5. **Content bands inside the shade**: the scroll-down stroke (finger moves up) may collapse the
   shade instead of scrolling it. Close the shade with Back.
6. **Gesture navigation** remains unsupported for Back/Home/Recents (notifications still work).
7. **Screen timeout**: screen-off ends tracking and clears calibration (unchanged). Record the
   timeout setting for every session; no keep-screen-on change was made.
8. The 앱 목록 pill can stay hidden if a caregiver presses the physical Home while NoTouch has a
   drawer request pending in the same launcher; selecting Back/Home/Recents by gaze restores it.

## 7. Test cases (to be mapped to the team's S1–S5)

S1–S5 are **not defined in this repository**. The cases below are navigation/recovery cases with
their own IDs; map them once the official scenario sheet is supplied. Do not rename them to S1–S5.

| ID | Case | Expected | Maps to S# |
|---|---|---|---|
| NR-01 | Notifications: dwell on status bar in an ordinary app | Shade opens once; no second request while still looking | |
| NR-02 | Close shade with Back button | Shade closes; previous app visible | |
| NR-03 | Keep looking at the status bar after the shade opened (5 s) | No repeated request; nothing inside the shade activates | |
| NR-04 | Scroll up in a long list using the band below the status bar | Content moves; shade does **not** open | |
| NR-05 | Scroll down (band above nav buttons) | Content moves; no nav button activation | |
| NR-06 | Home screen: page left/right via edge bars | Page changes and stays | |
| NR-07 | Home screen: dwell on 앱 목록 | App list opens; pill hides | |
| NR-08 | From app list: Back or Home | Returns to home screen; 앱 목록 pill visible again | |
| NR-09 | 앱 목록 never appears in a normal app, with keyboard open, in NoTouch screens or while paused | Pill absent; no upward swipe | |
| NR-10 | Back / Home / Recents (record observed button order) | Correct action each time | |
| NR-11 | Move gaze off a target before 1 s | No action | |
| NR-12 | Look away 5 s, return | Banner, then automatic continuation; no card; no click on return | |
| NR-13 | Look away ≥ 25 s, return | Card with wait/pause explanation; disappears ~2 s after return; no click-through | |
| NR-14 | Card → 잠시 쉬기 | Paused banner names ‘조작 재개’; gaze does nothing | |
| NR-15 | Resume by touching notification ‘조작 재개’ | Gaze control returns; no recalibration | |
| NR-16 | Resume by touching NoTouch home ‘조작 재개’ | Same | |
| NR-17 | Screen off → on | Notification “화면이 꺼져 추적이 종료됐어요…”; restart requires 9-point calibration | |
| NR-18 | Help → 카메라 다시 시작 | Warning line shown; calibration required afterwards | |
| NR-19 | While paused / help card / writing panel: dwell on app targets and edges | No click, scroll or navigation | |

## 8. Samsung S23 checklist

Record before the session: S23 model number, Android version, One UI version, One UI Home
version, navigation mode (must be **buttons**), **observed button order** (Back–Home–Recents or
Recents–Home–Back), One UI Home “swipe up/down to open Apps screen” setting, “Apps button” setting
if present, screen timeout, font size, distance, lighting, glasses, APK SHA-256 and commit.

1. Install the prepared APK; enable NoTouch 눈 조작; start the camera; calibrate; finish or skip
   the tutorial (tutorial unchanged).
2. **Status bar → notifications** (NR-01, NR-03): open from home and from one app; keep looking.
3. **Close** with Back (NR-02).
4. **Top scroll band** (NR-04) in a long list; confirm it does not open the shade; note toolbar
   buttons you could not select.
5. **Home screen** pages left/right (NR-06); **앱 목록** (NR-07); return with Back and Home (NR-08).
   If the list does not open, check the One UI Home swipe setting, then retry once and record both.
6. **Vertical scrolling** (NR-05) and **Back/Home/Recents** (NR-10).
7. **Leaving a target** early and staying on a target (NR-11, NR-03).
8. **Recognition loss** short and long (NR-12, NR-13).
9. **Pause and touch resume** from notification and home (NR-14 – NR-16).
10. **Screen off / restart** consequences (NR-17, NR-18) — last, because they clear calibration.
11. **No activation under overlays or while paused** (NR-09, NR-19).

## 9. Results template

Copy `results-template.csv` (same folder). One row per attempt. **Keep failed, blocked and
abandoned attempts.** Assisted completion is not hands-free success: report
“completed_unassisted” and “completed_assisted” separately, with all attempts as the denominator.

- `outcome`: `completed_unassisted` | `completed_assisted` | `failed` | `blocked` | `abandoned`
  (`blocked` = stopped by a defect outside this feature; fill `bug_id` and `feature_owner`).
- `completion_or_end_time_s`: time to completion, or to the moment a failed/abandoned attempt ended.
- `accidental_clicks`: unintended activations observed by the moderator; `unintended_navigation`:
  e.g. the shade opened while trying to scroll.
- `recalibrations` + reasons; `touch_interventions` + who/why (each touch counts, including resume).
- `mapped_scenario_S1_S5`: leave empty until the official definitions are supplied.
- Fix the retry limit (e.g. 3 attempts per case) and the moderator-help rule before the session.

## 10. Coordination notes

**Team Member 2 (shared service / calibration)**
- Edited sections: `TrackingService` (top band wiring, overlay inputs, status text, pause and
  `fail()` advice — camera lifecycle untouched), `DotOverlay` (bar position, 앱 목록 pill, help card
  text), `ControlAccessibilityService` (routing). `InteractionEngine`, `GazePipeline`,
  `TutorialDwell` and calibration are unchanged.
- Guidance now states that any `fail()`/restart clears the session calibration. If calibration
  persistence across restarts is ever added, update `RecoveryGuidance` at the same time.
- Open: `COORDINATES_UNAVAILABLE` advice (“보정할 때의 얼굴 위치를 확인”) is weakly grounded since
  translation/distance no longer cause it — wording left for you. Runtime posture hints
  (`FaceFrame.setupIssue`) are not shown and were not added.
- Double blink: tutorial says it recalibrates; outside the tutorial it starts dictation.
- `docs/calibration-main-integration.md` still describes a retargeting step that main no longer has.

**Team Member 1 (tutorial / post-tutorial guidance)** — proposed wording, not applied:
- Home step 3 (`MainActivity`): “버튼을 1초 바라보면 선택돼요. 화면 위(상태 표시줄 아래)·아래·왼쪽·
  오른쪽 가장자리를 바라보면 스크롤돼요. 맨 위 상태 표시줄을 바라보면 알림창이 열리고, 뒤로 버튼으로
  닫을 수 있어요. 홈 화면에서는 ‘앱 목록’ 버튼으로 앱 목록을 열 수 있어요. 뒤로·홈·최근 앱은 3버튼
  내비게이션에서만 지원돼요.”
- Tutorial scroll practice still uses the old top bar position (0–6 %) on its own screen; in other
  apps the top bar is now just below the status bar. Consider one sentence: “다른 앱에서는 위쪽
  막대가 상태 표시줄 바로 아래에 있어요.”
- Tutorial text “양눈을 빠르게 두 번 깜빡여 다시 보정” applies only inside the tutorial.
- Pause/resume sentence for post-tutorial guidance: “‘잠시 쉬기’나 알림의 ‘조작 일시정지’를 쓰면
  시선으로는 다시 켤 수 없어요. 알림이나 NoTouch 홈의 ‘조작 재개’를 터치해 주세요. 그냥 화면을
  보지 않고 쉬면 돌아왔을 때 자동으로 이어져요.”
