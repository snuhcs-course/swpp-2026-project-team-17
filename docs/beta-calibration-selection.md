# Beta calibration and selection stability — Team member 2

Base: course/main 8a1c8e8 (v76). Branch: calibration-selection-stability.

## Implemented changes
- Preserve the existing regression mapping, sensitivity, and ordinary-frame smoothing.
- Following a >150 ms coordinate gap, advance smoothing by one 66 ms frame. Missing input no longer causes a large first-frame catch-up step. This does not manufacture coordinates during detection loss.
- Pause external dwell for at most 200 ms on brief uncertain/closed input or an empty-space departure within 0.02 normalized Euclidean distance of the previous target sample. Missing time does not earn progress. A different button immediately starts a new full dwell; long loss cancels.
- Content notifications revalidate the target identity instead of cancelling every dwell indiscriminately. Window changes still cancel. Local text fingerprints detect replacement suggestions at unchanged bounds; these fingerprints are not uploaded.
- Add a calibration preparation dialog. Existing home layout and tutorial are preserved. The in-progress instruction is shortened.

## Calibration guidance for app and tester sheet
Start approximately 30–50 cm from the camera, with the phone supported. This is guidance, not a hard distance gate or a measured accuracy guarantee. Use habitual glasses, visible eyes, diffuse frontal lighting, and avoid backlight/lens glare. Look at each target; natural blinking is allowed. The test sheet owner should copy this wording into the existing sheet.

## Ownership
Only calibration setup and common gaze selection are changed. Text entry UI, tutorial flow, scrolling and system navigation are not redesigned. Share the common dwell and target revalidation changes with the text-entry owner before integration. Do not merge main automatically: team requested Saturday integration.

## Validation and remaining evidence
Final v77 validation: 254 unit tests passed (0 failures/errors/skips); debug APK assembly passed. APK versionCode 77 and existing debug signing certificate verified. Build log: beta-v77-validation.log.

Automated tests cover preserved ordinary interpolation and edge reachability, stationary noise, post-gap response, brief dwell pauses, neighbouring-target cancellation, long uncertainty, duplicate clicks, double blink and scrolling regression cases.
Physical S23 evaluation has NOT been performed in this change. No claim of measured accuracy improvement or reduced human error rate is made.

## Repeatable before/after phone test
Use the same phone, orientation, glasses, lighting, distance and target layout for v76 and this branch. Perform one calibration per build; record any extra recalibrations.
1. Hold gaze at centre and four corners for 6 seconds each; compare raw versus displayed telemetry traces (jitter, gaps and recovery), not only a screenshot.
2. Blink naturally 10 times while gazing at a target. Check the calibrated location returns without centre reset; count failures.
3. Select each of five buttons five times. Record completion time, intended target, actual action, accidental clicks and cancelled dwells.
4. Intentionally look at a neighbouring button mid-dwell; the previous button must never click.
5. Repeat with content updates/AI suggestions; unchanged targets should retain dwell and changed suggestions should restart it.
6. Repeat at 30/40/50 cm and with usual glasses/without glasses when appropriate; record illumination and reflection conditions. These conditions are unvalidated until tested.

Acceptance: no clicks during missing/closed input; no stale-target click after a genuine change; calibration model remains unchanged by blinking; compare selection time, accidental clicks and recalibration count before deciding Go/No-Go. Record actual trials rather than treating unit-test success as user accuracy.
