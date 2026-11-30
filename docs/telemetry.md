# NoTouch telemetry

## v66: automatic ANR-termination aggregation without BigQuery

Production endpoint: `https://notouch-server.vercel.app/v1/telemetry/sessions`.
Dashboard: `https://notouch-server.vercel.app/telemetry.html` (private read token).
No Google Cloud commercial-use declaration, BigQuery query, or paid-plan upgrade
is required for this route. The existing relay and Redis store are reused.

This measures **ANR-terminated process sessions / uploaded eligible process
sessions**, grouped by session-start date (Asia/Seoul) and build, with a `<1%`
observed target. It is NOT the broader Crashlytics/Play ANR rate. Android 11+
`ApplicationExitInfo.REASON_ANR` is examined on the next launch; recovered ANRs,
evicted OS history, offline/unuploaded sessions, and never-reopened apps can be
missed. No data is unknown, never a successful 0%. Recent rates are provisional.

The app keeps at most 128 session records from the last 30 days, off the UI thread.
It uploads on startup and every 15 minutes while the process runs, with bounded
network timeouts. Failed uploads retry on that interval or the next launch.
The existing telemetry opt-out disables this path and clears its local ledger;
it does not delete already uploaded data. OS exit information is associated with
the original recorded PID/start interval and build, not the restarting build.
Crashlytics' process-state summary is left untouched. Backup/device-transfer
excludes this ledger.

Only random session IDs, build numbers, session-start timestamps and an ANR
termination flag are sent, authenticated using the existing per-install Keystore
key with an endpoint-bound signature. No gaze, screen text, camera data, exception
trace or OpenAI request is sent to this endpoint. Redis stores a hashed installation
identifier and deduplication records; records expire 45 days after their last
accepted update. The dashboard reads 30 days. Client reports are not hardware
attested and therefore are not tamper-proof public reliability measurements.

The atomic Redis update counts retries once, upgrades an existing session to ANR
once, never downgrades it, and rejects altered session metadata. Report reads
require a separate bearer token whose SHA-256 is stored as the server secret
`NOTOUCH_TELEMETRY_TOKEN_SHA256`. The token is not shipped in the APK or Git.
On the maintainer machine it is in `server/vercel/.vercel/telemetry-read-token.txt`.
Paste it into the dashboard; the browser keeps it only in memory and refreshes
every 60 seconds. No public metrics endpoint was added.

Verification: 229 Android unit tests passed, Kotlin compilation and lint passed;
23 server tests passed. Real Redis checks in an isolated synthetic namespace passed
for retry deduplication, late ANR updates, no downgrade, and metadata conflicts;
the synthetic keys were deleted. Production returns 401 without a token and 200
with it, currently with no session rows. Existing prediction config still returns
200/enabled. **Physical-device OS ANR capture remains unverified** (no phone attached).
The new uploader requires v66 or later; v65 cannot use this route.

Reference: https://developer.android.com/reference/android/app/ApplicationExitInfo

## Required metrics (v65)

| Requirement | Implementation / interpretation |
| --- | --- |
| ANR, target <1% | Firebase Crashlytics system ANR reports on Android 11+. Team KPI: distinct Firebase sessions with an ANR / distinct eligible collected Firebase sessions, same build and reporting period. Older Android is unsupported, not zero ANRs. |
| Crash report | Crashlytics Java/Kotlin fatal reports plus NDK crash capture: exception/stack, device/OS, build, session and feature breadcrumbs. MediaPipe's stripped native libraries may lack full symbol names. |
| Feature usage | `feature_usage`, `feature`, `count=1`: tracking start, calibration start, click/scroll request, writing-panel open, text insert request, voice start, AI prediction request. Count requests separately from completed results; never count all callback stages as separate uses. |
| Response time | `response_time`, `operation`, `duration_ms`, `result`: gesture dispatch-to-callback, text insertion-to-confirmation, AI/config HTTP request duration including failures. `gaze_window` supplies frame latency mean/p95/max. |

Use the event count grouped by `feature` for usage. Response-time results must be
segmented by operation and result: report mean and p95, not only successful calls.
Gesture duration includes the configured swipe/tap time, not dwell waiting or proof
the intended button was activated. Prediction HTTP duration excludes debounce and
executor waiting; it is not the full time from typing to rendered candidates.
Calibration is counted per run; collection itself is not a latency benchmark.

Crashlytics follows the existing collection switch. Fatal exceptions are captured by
the SDK without a custom uncaught-exception handler. No intentional crash/ANR trigger
is installed in the normal UI. Exception messages/stacks and SDK installation/session
metadata are part of crash reports; custom logs do not include message contents,
screens, images, microphone data or keys.

The `tracking_wait` camera watchdog is **not an OS ANR** and is never counted as one.
ANR <1% is a target, not an achieved result. Firebase sessions and Crashlytics BigQuery
export must be linked before running [the session-rate query](telemetry-anr-rate.sql).
Crashlytics and sessions export are now linked in Seoul (`asia-northeast3`), with
streaming disabled. Export delivery and live SQL execution are not yet verified;
Google Cloud signup is blocked by its commercial-use requirement. No scheduled
aggregation, measured rate or cloud alert is claimed. Crashlytics issues remain viewable in its
console without the optional SQL export. Play's user-based ANR rate is a different metric.

Device acceptance is still pending: use a disposable debug test build/device to trigger
one fatal exception and one real OS ANR, restart, and verify reports in Crashlytics.
Exclude those intentional test runs from release KPI reporting. Confirm ordinary
feature/response events and opt-out behavior in Analytics DebugView as well.

References: [Crashlytics setup](https://firebase.google.com/docs/crashlytics/android/get-started),
[ANR support](https://firebase.google.com/docs/crashlytics/troubleshooting),
[export schema](https://firebase.google.com/docs/crashlytics/bigquery-dataset-schema).

Based on Tutorial 09, pages 16–29: Firebase Analytics custom events and DebugView.
This is observation only; it does not alter calibration, prediction, smoothing or dwell decisions.

## Setup

### Console configuration verified on November 29, 2026

Analytics property `566102475` now has these event-scoped custom definitions:

| Display name | Event parameter | Type |
| --- | --- | --- |
| NoTouch feature | `feature` | Dimension |
| NoTouch operation | `operation` | Dimension |
| NoTouch result | `result` | Dimension |
| NoTouch build | `app_build` | Dimension |
| NoTouch duration ms | `duration_ms` | Metric, milliseconds |

For usage, filter to `event_name = feature_usage`, group by NoTouch feature and
NoTouch build, and use **event count**. This measures requests, not completed tasks.
For response timing, filter to `event_name = response_time`, group by operation,
result and build. Divide the summed duration metric by the corresponding event
count for mean latency. Do not interpret a summed duration as a mean or p95;
percentiles require event-level data. In particular, exclude `gaze_window`, which
also has a `duration_ms` parameter but measures a different interval.

Console verification: Crashlytics reports that the app was detected and is waiting
for a crash. This is not evidence that a crash or ANR report has been delivered.
The Analytics standard report for November 1–28 contained no data; it did not
include November 29 and is not proof that current-day upload has failed.
No device is currently attached through ADB, so end-to-end acceptance is pending.

Remaining acceptance gates:

1. Run v65 with the team configuration on a test device; confirm `telemetry_started`,
   `feature_usage`, and `response_time` with build 65 in DebugView.
2. Verify opt-out, then use a disposable test build for a fatal crash and a real
   Android 11+ OS ANR. Restart and verify each report; exclude test failures from KPIs.
3. Resolve Google Cloud account eligibility without making a false commercial-use
   declaration. Verify the exported sessions/ANR tables, execute the SQL and then
   configure a supported recurring aggregation. Until then, ANR-rate automation is
   **not operational**. No paid plan or billing upgrade has been enabled.

These cloud definition changes do not require rebuilding the v65 APK.

Team project: `notouch-team-17`, Android package: `dev.gazedot`.
Console: https://console.firebase.google.com/project/notouch-team-17/overview
The configuration is installed on the maintainer's machine. It is intentionally
ignored by Git: teammates must also download/copy `app/google-services.json`
before building a telemetry-connected APK. Pulling main alone is not sufficient.

1. Create a team Firebase project with Google Analytics enabled.
2. Register the exact Android package `dev.gazedot`.
3. Download `google-services.json` to `app/google-services.json` (ignored by Git).
4. Run `./gradlew :app:assembleDebug`. A build without the JSON is allowed, but does **not** upload telemetry.
5. From v63, collection starts by default when the app opens; no developer-settings setup is required. An explicitly saved opt-out remains respected. The existing switch can still disable collection.
6. Enable DebugView on the test device:

```sh
adb shell setprop debug.firebase.analytics.app dev.gazedot
```

Open Firebase Console → Analytics → DebugView. Start tracking, calibrate, click and scroll.
Disable debug mode after testing:

```sh
adb shell setprop debug.firebase.analytics.app .none.
```

No OpenAI API key or prediction-server change is involved. Firebase configuration presence alone does not prove server receipt; verify a real event in DebugView.

## Events

| Event | Meaning |
| --- | --- |
| `telemetry_started` | Collection active when the app process starts |
| `telemetry_enabled` | Collection re-enabled in settings |
| `tracking_start`, `tracking_stop` | Camera tracking service lifecycle |
| `gaze_sample` | At most one delivered sample/second: normalized displayed x/y, pre-filter mapped raw_x/raw_y when available, eye state, quality, phase, latency |
| `gaze_window` | Delivered frames per 10-second window, open/stale/missing-point counts, p95 processing/delivery latency, maximum capture timestamp gap, successive point jumps >0.15 normalized units |
| `tracking_wait` | Watchdog entered waiting state |
| `frame_error` | Exception class only, never exception message or image |
| `calibration_start`, `calibration_review`, `calibration_apply` | Calibration stages, fit availability/internal validation RMS/application result |
| `control_result` | Click/scroll requested, blocked, rejected, completed or cancelled; direction and duration |

Each event has app_build, trace_session (random per process/opt-in), sequence, and monotonic elapsed_ms. Firebase also supplies its standard device/app metadata. No user ID is set.

`completed` means Android finished dispatching a gesture, **not** that the user selected their intended target. No arbitrary other-app UI taps are monitored. Text-entry contents, labels, app package names, camera images, audio and biometric landmark features are not sent.

## Analysis and limitations

- Gaze coordinates are **estimates**, not known actual fixation targets. No accuracy percentage is inferred from normal use.
- Large jump counts include intentional saccades. Missing points may be expected during calibration. Analyze `phase` and eye state; these metrics alone do not diagnose a bug.
- `internal_rms` is existing same-fixation calibration validation, not independent width-normalized target accuracy.
- `gaze_window` measures frames delivered to the main thread, not every camera frame. A watchdog event catches stalls with no delivered sample.
- Compare app_build, eye/quality, raw vs displayed coordinates and latency to investigate freezes followed by jumps.
- Snapshot sampling does not retain every transition. Existing six-second GazeTrace diagnostics remain available for higher-resolution investigation.
- Local fallback keeps only the latest 300 events in memory; use **최근 테스트 기록 공유** before closing the process. This is not durable storage. Firebase upload/report display may be delayed and requires connectivity/configuration.
- From v63, collection is on by default for team testing; explicit opt-outs persist. Turning it off stops future collection and clears local events/SDK local analytics state; it does not delete events already uploaded to the team's Analytics property.
- No advertising ID or automatic screen-name collection is requested. Update the team's store/privacy disclosure before a public telemetry-enabled release.

## Real-device acceptance checklist (pending)

Local verification (2026-11-28): `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`
passed with the team's Firebase Android configuration: 212 tests / 0 failures / 0 errors,
lint 0 errors. v62 (`0.16.2-telemetry`) is an arm64 debug APK with the existing signing
certificate. Generated Firebase project/app resources match the supplied configuration;
the packaged manifest keeps Analytics collection off by default. Actual DebugView
receipt and device overhead are not yet tested (no device connected).
Firebase BoM is pinned to 33.16.0 for the existing Kotlin 2.1 compiler; Fragment
1.8.6 prevents Analytics' transitive dependency from breaking Activity Result compatibility.

1. Fresh install or upgrade without an explicit preference: collection starts automatically.
2. Confirm `telemetry_started` and matching app_build in DebugView; explicitly disable and restart to verify opt-out persists.
3. Start camera, calibrate, run 20 seconds: check gaze_sample/window and calibration stages.
4. Execute click and all four scroll directions: inspect requested and terminal callback separately.
5. Briefly close eyes/cover camera: inspect eye/quality and waiting events; do not label this accuracy failure.
6. Disable collection; perform actions: no new custom events locally or remotely (previously queued events may appear later).
7. Missing config/offline: app must keep operating; share bounded local trace, and never claim remote receipt.

Sources: https://firebase.google.com/docs/android/setup and https://firebase.google.com/docs/analytics/android/configure-data-collection

v63 validation (2026-11-28): testDebugUnitTest, assembleDebug and lintDebug passed; 212 tests, zero failures/errors, zero lint errors. Actual device receipt remains pending.

v65 validation (2026-11-29): testDebugUnitTest, assembleDebug and lintDebug passed; 224 tests, zero failures/errors, zero lint errors. APK signature/version and Crashlytics mapping ID verified. No physical crash/ANR delivery or live BigQuery query has been verified.
