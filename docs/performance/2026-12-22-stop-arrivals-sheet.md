# Stop arrivals sheet blur · 2026-12-22

Relative comparison on an emulator, not a statement about phone frame rates. Emulator 37.3.10, AVD `Pixel_9_API_36` (1080 × 2424, 60 Hz), cold boot with `-no-snapshot-load -gpu swiftshader`; `dumpsys SurfaceFlinger` confirmed SwiftShader. The T3 Code device panel was attached throughout. One temporary minified, non-debuggable build with sample data, compiled with `-m speed`, switched variants through a system property. The switches were removed afterwards.

## Reproduction

Service 8 toward Guatoque (27 stops), light theme, sheet open on the third stop with three buses. Each capture resets `gfxinfo`, pans the route from (540, 900) by −500 px over 650 ms, waits one second, and reads `framestats`. Each process excludes one warm-up pan and keeps three. Two processes per variant ran in mirrored order, giving six pans per variant. Render is the median `IssueDrawCommandsStart` to `FrameCompleted`; UI is the median `IntendedVsync` to `SyncQueued`. Cells show the median of six pans, with the range where recorded.

| Run | Variant | Render | UI | Frame p95 |
| --- | --- | ---: | ---: | ---: |
| 1 | Solid sheet | 64.3 ms (60.8–67.0) | 50.8 ms | 199 ms |
| 1 | Glass sheet | 74.1 ms (72.3–83.2) | 64.0 ms | 224 ms |
| 1 | All blur off | 50.7 ms (47.6–51.5) | 39.7 ms | 153 ms |
| 2 | Solid sheet | 61.5 ms (57.6–66.7) | 49.6 ms | 188 ms |
| 2 | Glass sheet | 73.1 ms (70.6–77.1) | 63.9 ms | 218 ms |
| 2 | Glass sheet, gradient edges, 16% capsule sampling | 64.0 ms (61.8–67.6) | 54.7 ms | 198 ms |

The glass sheet alone rendered outside the solid sheet's range in both runs. Replacing the blurred edge bands with gradients and sampling the header capsules at 16% brought its median back inside that range, settings every screen has used since the [glass budget](2026-12-15-glass-budget.md). UI time stayed about 5 ms above the solid sheet; it includes scheduling delay on a CPU shared with software rendering. Nearly every frame missed its deadline in all variants, including blur off, so deadline counts do not discriminate here. A physical-device comparison has not been made.

## Budget audit

One `hazeSource`. With the sheet open, three effects: back, title, and sheet. `GlassBudgetTest` counts them, lists the sheet as the one large effect, and checks that the covered direction dock adds none. The sheet spans the window width up to 640 dp. These captures predate the arrival cards inside the sheet and its `surfaceContainerLow` tint; neither changes the number or bounds of effects, and neither has been measured.
