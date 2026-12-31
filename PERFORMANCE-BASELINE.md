# AI Web 1.7 — Device Performance Baseline

## Scope

This branch starts the 1.7 performance work from the 1.6 release baseline. It is not a release candidate yet. No Chromium security settings, WebView feature flags, or GPU defaults are changed in this stage.

## Measurement sequence

Run the same sequence on the same physical device, Android build, WebView provider version, display refresh rate, network, and page set:

1. Cold launch: force-stop AI Web, launch, record time until the home chooser is interactive. Repeat at least 5 times.
2. Warm launch: background and resume the app; repeat at least 5 times.
3. Scroll: use the same long, image-heavy page and repeat the same scroll gesture for 30 seconds.
4. GPU comparison: repeat the scroll and launch tests with the existing manual Hardware GPU toggle ON and OFF. Do not change any other setting between runs.
5. Memory: record app PSS after launch, after a 10-minute browsing session, and after returning to the home chooser.
6. Navigation: repeat the same page navigation and record the existing page-load measurement plus browser performance timing where available.
7. Stability: keep one session open for at least 30 minutes; record renderer restarts, reloads, login loss, and visible stalls.

## Reporting rules

- Compare medians, not a single best run.
- Keep device temperature, battery saver, refresh rate, and network conditions as consistent as possible.
- A DNS resolution result is not a page-load or service-availability result.
- The diagnostics screen now runs a bounded 10-second Android Choreographer frame-callback sample. It reports app/UI frame pacing (average interval, p95, estimated callback rate, and delayed-frame counts); it is not a direct measurement of Chromium renderer FPS or GPU execution.
- The frame probe runs only while the diagnostics dialog is open and stops when the dialog is dismissed or the activity pauses. It does not collect continuously in the background.
- Do not infer GPU acceleration quality from the selected Android View layer alone.
- Do not change GPU policy, V8/JIT behavior, cache strategy, or Chromium security settings until measurements identify a repeatable bottleneck.

## Current known baseline

- Primary target for physical-device validation: Realme 9 Pro, Android 14, Android System WebView 159.0.8154.107 (reported by the user).
- Existing app diagnostics report Android/WebView versions, PSS, app heap, cold launch and warm resume timing, last navigation duration, local Navigation Timing milestones, bounded UI frame pacing, renderer restarts, memory-pressure events, cache trims, and DNS resolution.
- The 1.6 CI workflow previously passed lint, JVM tests, Android 15 emulator test, Baseline Profile generation, CodeQL, release APK build, and APK signature verification.
- No physical Realme 9 Pro benchmark has been run yet.

## 1.7 implementation stages

1. Add deterministic frame-interval aggregation and unit tests (complete).
2. Connect sampling to a bounded, lifecycle-aware Choreographer collector in diagnostics (complete).
3. Capture numeric Navigation Timing API milestones (DNS, connect, TTFB, DOM milestones, load and transfer size) locally after page load; do not collect page content or URLs (complete).
4. Record cold launch time from Activity creation to the first home-screen pre-draw, and warm resume time to the next frame; show the latest values in diagnostics (complete).
5. Compare repeated cold/warm startup and navigation samples under controlled conditions; do not change WebView/GPU policy without evidence (next).
4. Build and run CI; compare GPU ON/OFF only in a controlled environment before considering any default change.
