# Home arrivals scroll audit · 2026-12-14

Xiaomi 21081111RG, Android 17, 1080 × 2400, 120 Hz, installed 0.1.0-alpha.6 (non-debuggable). Android reported thermal status 0 before and after the repeated pans. No APK replacement or settings changes. The device panel was connected throughout. This measures the home board with live service cards, excluding catalog search and setup.

## Reproduction

1. Open a populated station board and let it settle at the top. This run used the second of two boards, with three selected services and three visible vehicle cards.
2. Reset the app's graphics counters with `adb shell dumpsys gfxinfo co.camilo.transmicrone reset`. Pan from (515, 1720) to (515, 620) over 650 ms. Wait one second after the gesture and collect `adb shell dumpsys gfxinfo co.camilo.transmicrone framestats`.
3. Reset and measure the reverse gesture separately to return to the top. Repeat for four pairs. Use the process summary once per capture. The window sections repeat counters. Use Android's frame deadline counter, excluding the legacy metric.

| Pair | Up missed / rendered | Up frame p95 | Up GPU p95 | Return missed / rendered |
| --- | ---: | ---: | ---: | ---: |
| 1 | 16 / 110 | 28 ms | 4 ms | 6 / 34 |
| 2 | 20 / 109 | 26 ms | 2 ms | 6 / 34 |
| 3 | 17 / 110 | 25 ms | 5 ms | 8 / 112 |
| 4 | 20 / 108 | 25 ms | 2 ms | 4 / 36 |

Upward pans missed 73 of 437 deadlines (16.7%). Return pans missed 24 of 216 (11.1%). The short list reached its boundaries, so these windows include title, dock and edge transitions and settling. Return frame counts varied substantially. Avoid treating direction as the cause.

## Evidence and next experiment

Across the 437 upward frames, grouping zero-flag rows by FrameCompleted > FrameDeadline reproduces the 73 misses. Median IssueDrawCommandsStart to SwapBuffers was 10.27 ms on late frames and 7.70 ms on timely ones. DrawStart to SyncQueued was 1.22 vs 0.38 ms. Android counted 73 slow draw-command submissions and 55 slow UI-thread frames. Categories can overlap. These intervals include potential waits and do not isolate any effect or prove GPU saturation.

First compare the same release configuration with backdrop blur bypassed for both edge bands and floating controls, keeping gradients and geometry fixed (FloatingControls.kt). HomeScreen.kt also attaches a second Haze source to each page's list. Then test title and dock motion independently with blur restored. TitleCollapse.kt changes the viewport and HomeScreen.kt changes the list header spacer during collapse. Keep the same card count, repeat at 120 Hz and compare deadline misses and frame p95. A second physical device would help separate device-specific behavior. Live arrivals can change between runs.

## Follow-up on the same Xiaomi

A temporary signed release used launch options to vary rendering on the same board. Each configuration started in a fresh process with a warm-up pan excluded. Live data remained enabled. The table shows the next two upward pans per configuration. The baseline was repeated after testing the alternatives. The initial fresh baseline missed 63/187 deadlines (33.7%).

| Configuration | Missed / rendered | Late | Frame p95 by pan |
| --- | ---: | ---: | ---: |
| Original effects, repeated baseline | 69/182 | 37.9% | 36, 38 ms |
| Title and dock collapse disabled together | 73/176 | 41.5% | 29, 27 ms |
| All blur inputs at 16% scale | 58/190 | 30.5% | 40, 38 ms |
| Gradient edges, automatic capsule scale | 42/209 | 20.1% | 32, 30 ms |
| Gradient edges, 16% capsule scale | 30/221 | 13.6% | 29, 28 ms |
| Solid capsules and gradient edges | 20/229 | 8.7% | 27, 21 ms |

Gradient variants also removed the nested list capture. The collapse switch changes the viewport and edge behavior, so it cannot isolate the cost of either animation. These samples favor retaining motion. Lowering input resolution alone had limited benefit.

### Repeated comparison

The repeated baseline above continued for four more pans. A fresh run of the selected gradient and 16% capsule configuration followed with one warm-up and six measured pans.

| Configuration | Missed / rendered | Pooled late | Median per-pan late | Median of frame p95 |
| --- | ---: | ---: | ---: | ---: |
| Original | 174/582 | 29.9% | 28.1% | 35 ms |
| Selected | 88/729 | 12.1% | 11.9% | 26.5 ms |

The final selected pan had 173 frames versus 105–115 in the preceding five. Excluding it gives 79/556 (14.2%). Warm-up, live updates, device load and the non-randomized order limit precision. The initial audit used an already-running app, so its 16.7% is a separate observation. The comparison measures the complete effect change and does not identify a single graphics driver operation.

### Final build verification

After removing all experiment switches, the signed live release was installed in place on the Xiaomi. The second board returned current arrivals and updated during the run. After one excluded warm-up (34/84 late), six upward pans missed 25/100, 14/113, 11/115, 12/114, 9/132 and 9/119 deadlines. Overall 80/693 (11.5%) were late. The median of the six frame p95 values was 26 ms. Early scrolling still stutters. Both boards were preserved and the first was reselected.

The debug unit suite passed 156 tests with the optional network benchmark skipped. GlassControlsTest and HomeCollapsingTitleTest passed all 28 tests on the API 35 emulator. Top and scrolled screenshots were reviewed in both themes using test fixtures.
