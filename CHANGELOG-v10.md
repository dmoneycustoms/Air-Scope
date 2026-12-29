# AirScope 10 — engineering change log

## Implemented in this build
- BOS mode renamed in the UI to BOS v2 and expanded with reference-mode and confidence-threshold controls.
- Added best/second-best match uniqueness and local-texture confidence gating.
- Added median global-translation compensation for common frame motion.
- Added temporal vector smoothing and a repeated-frame persistence counter.
- Added confidence and persistence statistics and per-block confidence visualization.
- Added explicit frozen, slow-adaptive, and adaptive reference update modes.
- Fixed stale previous-frame storage (`prev[i] = prev[i] || cur[i]`) by advancing the complete prior-frame buffer after each processed frame.
- Removed unused default microphone and Internet permissions; the audio-scope mode generates a local tone and does not capture mic input.
- Bumped Android app version to 10.0.0 / 10001.

## Verification performed here
- JavaScript extracted from `index.html` passed `node --check` (syntax check).
- Android Gradle build was attempted, but could not start because the Gradle 8.2 distribution was not cached and this environment could not resolve `services.gradle.org`. No APK was produced and no Android runtime/camera validation is claimed.

## Remaining validation work
- Build on a machine with Android SDK 34 and Gradle dependency access.
- Run on the target Samsung device and verify camera permissions, rear/front switching, torch, exposure controls, recording, snapshots, wake lock, and sustained frame rate at each resolution.
- Validate BOS repeatability with a fixed camera and controlled background; quantify false positives under camera shake, exposure drift, low texture, and moving background.
- Add physical calibration only with an independently measured reference and a documented optical geometry.

## 10.0.1
- Snapshot and Record now save to Pictures/AirScope and Movies/AirScope.
- Fixed Calibrate always reading 0.01 outside Shadowgraph mode.
- Fixed Screen light not exiting on tap, repeat zoom using the wrong area, stale torch/lock state.
- Fullscreen and Awake now use native Android controls.
- Page served via WebViewAssetLoader; system bar insets applied; camera released in background.
- Flat BOS blocks no longer produce vectors. Fixed debug signing key added.
- Audio-scope tone is offset from the frame rate so all phase bins fill.

## 10.1.0
- CSV session logging to Downloads/AirScope.
- Accelerometer motion level and dominant frequency, with a warning when the phone moves.
- Camera lock covers exposure, focus and white balance where supported.
- Mode names describe what is measured.

## 10.2.0
- Pro camera screen (CameraX): manual shutter, ISO, focus, white balance lock, live difference view.

## 10.3.0
- Pro camera: GPU (OpenGL ES 3.1 compute) BOS view and CSV logging with motion level.

## 10.4.0
- Splash screen; 960x720 target analysis; heat palette and BOS overlay; GPU time readout.

## 10.5.0
- Coarse-to-fine dense GPU flow with false-match rejection, motion magnification, 1x/3x/10x zoom.

## 10.6.0
- Activity map and Frequency map views; dominant_hz CSV column.

## 10.7.0
- Ported from SpiritScan: anomaly view, sonar screen, click/haptic feedback, detection test.
