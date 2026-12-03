# EV TripLog navigation motion

## Source audit

The audit used the published Dev 7 commit `12c5c5e`. On December 3, 2026, Bangkok time, this was the head of both `main` and `feature/universal-dashboard`. The latest Stable release was `1.0.1` at `b0e43f7` on `stable`. The existing release workflow assigns the next Dev version on the Dev channel.

| Location at Dev 7 | Finding and decision |
| --- | --- |
| `MainActivity.select` and `renderCurrentTab` | Selection replaced six button backgrounds, removed the content tree and built the destination. Dashboard revisits could decode the cockpit plate again. Prioritize reuse of the actual tab roots and their selection artwork. |
| Menu buttons and the database completion callback | Changing tabs reset My Trips. A new trip/charge snapshot rebuilt the selected history page, including during a transition. Keep list anchors, mark cached history dirty on load, and refresh inside the page wrapper. |
| `SharedMotionController`, `Prefs` | Existing pure-Java controller handles dashboard startup, power accents and gauge geometry. The existing preference has a NISMO override. Extend that controller's policy for navigation and use one Android animation clock owned by the activity. |
| `DashboardMenu` and lifecycle | Dashboard and header hide timers belong to the shell. Overlay entry, Back, pause, detach and configuration changes are boundaries for finishing a tab transition. Existing Back at the root exits the activity. |
| `ThisTripPage` and the hybrid renderers | Classic uses native widgets and a Canvas history graph. Sport dashboards use `PerformanceDashboard` with a static plate and live Canvas instruments. EVO, GT-R, Type R, NISMO and the five AdditionalHybridRenderer themes keep their existing rendering paths. |
| `TelemetryPicker`, history Canvas, `TripDetailPage`, `ChargeDetailPage`, Settings | Graph selection already has a real metric, unit and sampling window. Detail and settings routes replace the shell content, with their own Back behavior. Their contextual transitions belong to Phase 2. |

The reference's relevant design principle is carrying a recognizable visual subject through a change of state. Here that subject is the exact selected-tab artwork. The tab targets and labels stay fixed. A new tap takes control at the positions and opacity already on screen. Motion stays inside the navigation strip and content pane. [Motion design reference](https://zacharyzhang.com/blog/app-animation)

## Phase 1 behavior

- Each visited tab owns one reusable page wrapper. Memory pressure releases detached pages. At rest, one page is attached and the navigation animator holds no listeners or target. Settings changes invalidate cached pages when returning. Live refresh callbacks belong to the logically selected page immediately on tap.
- FULL uses a short departure and arrival along the theme's menu axis. A measured destination takes over the viewport in one frame. Reversing the tab order reverses travel. REDUCED uses a 100 ms low-contrast shade fade and an immediate selection marker. OFF, system animation scale zero and touch exploration switch immediately. Android applies the system duration scale to the standard animator.
- FULL requires the same fresh stationary-state evidence used for dashboard motion. With missing, stale or moving-vehicle data, the shell caps navigation at REDUCED. Tab selection and page builds still execute synchronously in all modes.
- Page construction, text colors and layout are resolved outside animation updates. At most two real page roots attach during handover and only one draws. A touch in the content pane immediately completes the handover before dispatch. Two consecutive clock intervals of at least 32 ms trigger an instant finish and a ten-second cooldown before retry. Detached cached views trade memory for lower revisit cost. History screens still pay their existing data-binding cost after database refresh.

## Theme compatibility

| Registered theme | Selection artwork and placement | Parked FULL, ms / dp |
| --- | --- | --- |
| Classic | Original selected bitmap on the side rail, soft rounded fill in light appearance | 150 / 4 |
| GT-R Performance | Original selected bitmap along the bottom | 150 / 7 |
| NISMO GT3 Edition | Original selected bitmap along the bottom, including sequential GT3 mode | 140 / 6 |
| Type R Edition | Dark red rectangle and red stroke | 145 / 6 |
| GR Motorsport Edition | Dark panel with inset red underline | 160 / 6 |
| N Performance | Graphite fill and blue outline | 155 / 6 |
| RS Digital Cockpit | Graphite fill and red outline | 165 / 5 |
| Taycan Sport | Graphite fill and cyan outline | 200 / 8 |
| BYD XTREME EDITION | Orange slanted tab over the graphite idle tabs | 175 / 7 |
| JDM EVO IX | Graphite fill and red outline | 150 / 6 |

## Phase 2 roadmap

| Route | Proposed implementation | Acceptance case |
| --- | --- | --- |
| My Trips → Trip Details | Capture the tapped trip ID, list anchor and on-screen bounds. Match distance, duration and energy labels by semantic field and unit. Move the card background and text geometry into the measured detail header. | Back restores the same visible trip and focus. A removed, filtered or off-screen source falls back to ordinary navigation. Missing energy stays missing. |
| Power History | Keep the graph viewport stable while switching the picker. Crossfade labels and true sampled paths. Share an axis only for compatible units and ranges. Keep a visible gap for missing intervals. | Unit, ticks, accessibility values and selected sample agree on each committed selection. Intermediate visual geometry never becomes a recorded or announced measurement. |
| Charging → Charge Details | Anchor the card by charge ID and AC/DC type. Measure after list layout and retain the first visible row and offset across Back. | Returning from a charge edit preserves the visible session, including when costs or section heights change. |
| Settings ↔ dashboard | Keep the originating tab and relevant instrument selection. Rebind only settings that changed. Measure settings bounds once and return focus to its opener. | Theme changes, explicit language changes, background return and system scale zero all restore the correct dashboard and focus. |

## Dev verification and rollback

Phase 1 uses the repository's signed Dev channel. The feature-branch Actions run builds the candidate, checks its signer and package, profiles both revisions on one API 29 emulator, and exercises a replacement install containing isolated trip and charge fixtures. The released APK must retain the Dev 7 certificate, package and version-code convention.

### Why the implementation changed during testing

The first paired run measured a 32.44 ms Dev 7 p95 frame duration and 66.44 ms for the two-page crossfade. Temporary hardware layers and a slow-frame fallback improved the p95 tab-handler time from 18.45 to 4.24 ms in a second pair, but the candidate's p95 frame duration was still 66.41 ms against 49.10 ms for that run's baseline. This led to the single-visible-page handover. Each pair used its own hosted runner, so cross-run baseline values vary. [First experiment](https://github.com/0xsacool/Trip-Recorder-TH/actions/runs/46935491859) · [Hardware-layer experiment](https://github.com/0xsacool/Trip-Recorder-TH/actions/runs/46937838973)

### Measurement scope

The benchmark uses the real MainActivity compiled into an isolated QA package, with a fixture database and the recorder service absent from its manifest. Dev 7 and the candidate run sequentially on the same landscape Android 10 AVD using SwiftShader, 1600 × 720 at 160 dpi, system animation scale 1, NISMO GT3, FULL and fresh stationary test inputs. After visiting all six tabs, it performs 60 selections, 270 ms apart. Android Window FrameMetrics supplies total frame durations. The UI-thread timer measures the synchronous tab click handler. A single process PSS reading follows the workload. Frame counts differ because an instant change requests fewer frames. Handler time, total frame duration and display FPS are distinct measurements.

### Final paired profile

| Android 10 AVD metric | Dev 7 | Phase 1 |
| --- | ---: | ---: |
| Synchronous tap handler p95 | 14.39 ms | 2.99 ms |
| Total frame duration p50 | 20.28 ms | 21.91 ms |
| Total frame duration p95 | 44.79 ms | 43.27 ms |
| Frames above 16.67 ms / frames observed | 103 / 127 (81.1%) | 210 / 313 (67.1%) |
| Missing FrameMetrics callbacks | 0 | 0 |
| Selections starting a navigation animator / 60 | 0 | 27 |
| End-of-workload process PSS | 33,870 KiB | 42,590 KiB |

The candidate handled taps faster. Median frame time rose 1.63 ms and p95 fell 1.52 ms in this pair. The runner produced more frames and more over-budget frames in absolute terms. The slow-frame policy allowed instant selection during cooldown. Cached pages and rendering raised measured PSS by 8.52 MiB. A single PSS sample cannot establish long-term retention. Neither revision sustained a 16.67 ms frame budget on this software renderer. [Final Android 10 run and downloadable evidence](https://github.com/0xsacool/Trip-Recorder-TH/actions/runs/46940398697)

### Regression results

| Acceptance area | Observed result |
| --- | --- |
| All six tabs, rapid taps, reversals, Back | Passed for all ten registered themes and three requested motion modes. A controlled mid-frame reversal retained the displayed view and translation. Root Back during motion finished the activity. |
| Settings and theme changes | Settings/Back during handover passed. Changing the preference inside the Settings route and returning selected the correct menu axis across all ten themes. The harness exercised the actual activity with programmatically selected theme values. |
| Theme identity | Settled selection-strip PNGs at the Attainment tab matched Dev 7 byte for byte for all ten themes and the additional Classic Light variant. The comparison covers the navigation strip at the tested size. |
| Accessibility and motion | System scale zero with FULL created no navigation animator. Pure-Java tests cover the touch exploration gate, stale/moving-state cap and timing profiles. Real TalkBack interaction remains a device check. |
| Dashboard auto-hide and foreground return | Idle timer hid the actual rail, the menu toggle restored it, and tab selection worked. Pause during motion released the clock. The product APK returned from Home during the install test. |
| Scroll, cache and animator lifetime | My Trips restored its row and pixel offset after memory trim. At rest the host held one page with identity transform and no navigation clock. Low-memory trim released inactive page references. A long parked-car memory soak remains outstanding. |
| Recording and persistence | Existing CI tests for distance, energy, range, auto-start, charging detection, renderers, preferences, updater signer and versioning passed. Signed Dev 7 → candidate → Dev 7 replacements preserved the fixture trip distance and charge energy. Live BYD telemetry, sleep/wake, real recording and charge detection still require car testing. |

For a presentation issue, select OFF for the affected theme. For a code rollback, use the repository's existing backup/export facility, then install the signed Dev 7 APK over Dev 8 without uninstalling or clearing app storage. Both have the same package and version code. Revert the Phase 1 change on a development branch and publish a higher Dev prerelease through the existing pipeline if an updater-delivered rollback is needed.

Owner acceptance on a parked Atto 3 remains necessary. Compare both APKs with the same history, theme, orientation, menu configuration, motion mode and system scale. Check the six destinations, rapid reversals, Settings/Back, auto-hide, sleep/wake and a real trip and charge before approving Stable.
