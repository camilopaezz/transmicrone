# Glass blur budget audit · 2026-12-15

Applies the `android-glass-ui` blur budget to every screen: one `hazeSource` per screen attached only while blur is on, one `hazeEffect` per control at `GlassInputScale` (`HazeInputScale.Fixed(.16f)`), gradient-only edge bands, no `HazeProgressive`, one `blurEnabled` switch on the scaffold state (API 31+ and Ajustes → Reducir transparencia), and the `GlassEffectKey` semantics marker. Behaviour is described in [android-design.md → Blur budget](../android-design.md#blur-budget).

## What changed

| Area | Before | After |
| --- | --- | --- |
| Edge bands (search, details, setup, settings) | Masked 20 dp blur, `HazeInputScale.Auto` (½ with a mask), full width | Surface gradient, no effect |
| Capsule input scale outside home | `Auto` (⅓) | `Fixed(.16f)` |
| Blur switch | Haze default per state; API < 31 drew a 94% fallback tint through the effect | `HazeState(blurEnabled)` on the scaffold; source and effects detached when off |
| Board picker sheet | Effect in a separate window sampling home's source | Solid fill, no effect |
| Refresh capsule entrance | Partial alpha over glass | Scale in the draw layer |

## 1. Budget audit (deterministic)

Code: one `hazeSource` (`FloatingScaffold`, guarded by `blurEnabled`) and one `hazeEffect` (`FloatingControlSurface`, `inputScale = GlassInputScale`) in `ui/common/FloatingControls.kt`. No `HazeProgressive`, no effect in a lazy item, no per-screen `HazeState`.

`GlassBudgetTest` (API 35 emulator, 720 × 1600, 320 dpi) passed 15/15. Every screen with blur off had 0 effects. Summed effect layout area with blur on:

| Screen | Effects (top / scrolled) | Area dp² |
| --- | ---: | ---: |
| Home | 3 / 3 (3 with the board picker open) | 25 830 |
| Home with snackbar (recorded override) | 4 | 42 470 |
| Empty home | 2 | 12 090 |
| Search | 2 / 2 | 17 152 |
| Place details | 3 | 33 244 |
| Service details, pinned directions | 3 / 3 | 31 860 |
| Setup, place step | 2 / 2 | 17 152 |
| Setup, services step | 3 / 3 | 47 252 |
| Settings | 2 / 2 | 7 228 |

No effect spans the window width or covers a quarter of the window. Before this change, each scrollable non-home screen also drew one or two full-width blurred bands (header height + 20 dp, and dock or panel height + 20 dp). Those areas were not instrumented in the previous build. `GlassControlsTest` passed 15/15 on the same run.

## 2. Main-thread and 3. render cost (emulator, relative)

- Emulator 37.2.12, AVD `Lean_Android_API_35_Glass` (Android 15, x86_64, 720 × 1600, 320 dpi, default refresh rate), cold-booted with `-no-snapshot-load -gpu swiftshader -no-window -no-audio`. Renderer: `Android Emulator OpenGL ES Translator (Google SwiftShader)`, SwiftShader 4.0.0.1.
- Builds: `preview` build type (release + R8, debug-signed, profileable, `-PmockFeed=true`), same package, swapped with `install -r` so the saved board persisted. After each install: `cmd package compile -m speed -f`. **A** = `143d45a` with the same build type applied, **B** = this branch, **C** = B with Reducir transparencia on.
- Data: one mock board at Ricaurte - NQS with six services (18 vehicle cards). The 25 s quiet mock refresh could land during a capture.
- Gesture: fresh process, one excluded warm-up, then six captures per build per round. Each capture used `gfxinfo reset`, a 650 ms pan (360, 1150) → (360, 410) through `agent-device gesture pan`, a 1 s wait, then `framestats`, followed by a return to the top. Order: A, B, C, then C, B, A (12 captures per build). Rows with `Flags` 0; render proxy is the median `IssueDrawCommandsStart` → `FrameCompleted` per capture; UI proxy is the median `IntendedVsync` → `SyncQueued`.
- Deviation: the Device panel stream stayed attached during captures, because gestures went through the bound device tool. It affected all builds equally, but it adds host load.

| Build | Late / rendered | Frames per gesture, median [range] | Frame p95, median [range] | Render proxy ms, median [spread] | UI proxy ms, median [spread] | Slow draw | Slow UI |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| A (before) | 442/627 (70.5%) | 54 [42–57] | 118.2 [116.8–148.4] | 35.53 [31.98–38.29] | 24.63 [17.91–29.57] | 435 | 265 |
| B (after) | 494/713 (69.3%) | 56 [52–79] | 118.8 [116.8–150.2] | 36.45 [31.37–38.21] | 26.78 [17.48–31.60] | 487 | 313 |
| C (after, blur off) | 461/725 (63.6%) | 55 [41–82] | 104.5 [100.3–134.5] | 32.42 [30.03–35.10] | 16.35 [14.78–24.14] | 443 | 252 |

Reading:

- **No regression on home.** B's render and UI medians both lie inside A's spread. Home changed least in this pass: it already used gradient edges and 16% capsule sampling since 2026-12-14. The structural savings on the other screens (removed full-width blurred bands, ⅓ → 16% sampling) were audited in step 1 but not frame-measured in this session.
- **Render cost of glass: inconclusive.** C's render median (32.42 ms) lies inside A's and B's spreads, so blur on and off cannot be told apart on this proxy.
- **Blur-off lowers the UI-side interval.** C's UI median (16.35 ms) is below B's whole spread, and its frame p95 median (104.5 ms) is below A's and B's minimum. Under SwiftShader, `IntendedVsync` → `SyncQueued` includes back-pressure from the render thread, so this points to glass cost reaching the UI side. It is not pure composition work.
- Absolute numbers are meaningless here: software rendering misses most deadlines for every build.

## Captures reviewed

Preview build B, Ricaurte - NQS mock board: home dark top and scrolled, home light top and scrolled, home dark at font scale 3.2 (compact fallback: add/edit in the header, no dock), Buscar dark scrolled, Ajustes with Reducir transparencia on. Content under the capsules read as soft color, rims showed in both themes, bands faded at the list ends, and the solid fallback was legible.

## Follow-up

Repeat step 3 on service details or search, where this pass removed the full-width blurred bands, and on the Xiaomi at 120 Hz with mirroring stopped, comparing against C.
