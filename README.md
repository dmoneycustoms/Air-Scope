# AirScope 10 — Android Field Lab

AirScope 10 is an offline, camera-based visualization and experimentation app. It retains the seven original modes and upgrades the Background-Oriented Schlieren-style (BOS) displacement path with confidence gating and temporal analysis.

## Modes

- **Live** — camera preview and luminance statistics.
- **Thermal** — false-colour mapping of camera luminance. This is not a thermal-camera measurement.
- **Shadowgraph** — temporal luminance-change visualization.
- **BOS v2** — block-matching displacement visualization with confidence, global camera-translation compensation, temporal smoothing, persistence, and selectable reference behavior.
- **Rolling shutter** — row-wise luminance variation visualization. This is not a calibrated microphone or vibration measurement.
- **Particles** — bright-feature highlighting; it does not identify particle composition.
- **Audio-scope** — phase-binned camera-image response synchronized to the app's generated tone. It does not capture microphone audio.

## BOS v2 changes

1. **Frozen / slow-adaptive / adaptive reference modes.** Frozen preserves the initial reference; adaptive modes update it at different rates. Reset the reference after changing scene geometry or lighting.
2. **Per-block match confidence.** A best-vs-second-best match separation is combined with local texture strength. Low-texture and ambiguous blocks are suppressed rather than presented as confident flow.
3. **Global translation compensation.** Median accepted block displacement estimates common camera translation and subtracts it from local vectors. This helps with small hand movement; it is not a full camera-motion model.
4. **Temporal smoothing and persistence.** Accepted local vectors are smoothed across frames; persistent blocks are counted after repeated detections.
5. **Expanded live diagnostics.** Peak residual displacement, accepted blocks, mean confidence, and persistent blocks are surfaced in the HUD statistics.
6. **Baseline correction.** The prior-frame buffer now advances each processed frame. Previously it used a logical-OR latch, so nonzero pixels could remain stale and calibration could compare against an old frame.

## Build

Requires JDK 17, Android SDK platform 34, and network access the first time Gradle downloads its wrapper distribution/dependencies.

```bash
./gradlew assembleDebug
./gradlew assembleRelease
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Permissions and privacy

- Camera permission is requested at runtime.
- No microphone permission is requested by default. Audio-scope uses a locally generated oscillator, not microphone input.
- The manifest no longer requests Internet access. Image processing is local to the device.

## Interpretation limits — read before relying on results

- Camera luminance and apparent displacement are **relative image-domain signals**, not direct measurements of air velocity, temperature, humidity, gas identity, concentration, or particle mass.
- BOS-style visualization can respond to refractive-index gradients, but it can also respond to camera shake, autofocus, exposure changes, rolling shutter, compression, background texture, and lighting flicker.
- Pixel displacement is not physical displacement. No mm/s, temperature, or flow-rate calibration is implemented.
- Confidence is an algorithmic match-quality indicator, not a probability that air is present.
- The global translation estimate is a median image-motion correction, not full optical-flow stabilization.
- Results require controlled validation: fixed camera, stable exposure/lighting, textured background, repeatable reference setup, and comparison against an independent instrument before making physical claims.

## Version

- Android `versionName`: `10.7.0`
- Android `versionCode`: `10009`
- Package: `com.ns.airscope`
- minSdk 26 · targetSdk 34
