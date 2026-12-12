# Patched Maps with integrated Pod features: decision and handoff

Agreed with the user on **6 December 2026**. This is the continuation entry point
for a fresh chat in the same local checkout. It records a product decision and
unfinished prototype work, not a claim that the integrated application works.

**12 December end-to-end audit:** the rider confirms the clock-only failure was
on r7; r9 has not been tested on the Pod. Read the [stream audit](maps-stream-audit.md)
first for native extraction fixes, live Maps replay evidence, transport checks and
the r10 candidate. Physical acceptance is still pending. The user reaffirmed
keeping Pod inside Maps and updating via [patched APKs](maps-updates.md).

The follow-up [default symbol registration work](maps-default-symbols.md) addresses
the empty-looking icon list, supplies all 32 default maneuvers to both slots, and
preserves saved corrections across same-Maps payload updates. Pod remains embedded
to retain the native following-turn source.

**Latest continuation:** the user subsequently directed integration of all existing
features before emulator testing, with physical-device work later. Read the
[full integration record](maps-full-integration.md) and
[feature acceptance inventory](maps-integration-acceptance.md) before continuing.
They supersede the old migration status and order below. The historical
navigation-data notice was left pending; during the later stream audit the
existing emulator entered navigation without showing or dismissing that notice.

The next session should start with the [main-arrow ride log](maps-phone-ride-log-2026-12-06.md)
and the [shared symbol recognition update](maps-full-integration.md#recognize-known-maps-symbols-automatically).
The embedded app uses one recognizer for both arrows. Its 32 typed protocol
maneuvers are allowed by default in both slots after normal Pod setup and
guidance arming. Physical bench results remain separate for each slot.

**Earlier continuation update:** [new rootless prototype work](rootless-integrated-prototype.md)
records the official-Play-services control, embedded consumer/UI build, new tests,
and the user's decision to leave the navigation-data notice pending. The inventory
below is the original handoff snapshot; it must not override that newer evidence or
be read as authorization to dismiss the pending notice.

## Agreed product and constraints

- **One user-facing interface:** add a Pod entry point inside patched Google Maps
  and integrate the current application's Pod functionality there. A separate
  companion application is not the intended final architecture. Keep reusable
  code modular internally; a button merely opening the old companion is not the
  agreed outcome.
- Preserve the existing capabilities in [the feature roadmap](feature-roadmap.md):
  pairing, approved guidance, reconnect/auto-connect, clock, settings/appearance,
  diagnostics, symbol mappings, multi-stop/share/offline workflows and Compass.
  Adapt notification-specific controls to the internal source without silently
  removing their useful behavior or authorization/freshness safeguards.
- **Unrooted operation is a hard requirement. No Frida runtime or Frida-based
  validation for the new prototype. No Maps Platform API keys, billing integration,
  hosted routing, or new external API feature.** ADB is an installer/test tool,
  not a runtime dependency or signing workaround.
- Prefer the phone's **existing Google Play services**. MicroG is only a fallback
  if a specific unresolved compatibility problem is demonstrated. The existing
  prototype's MicroG dependency comes from the chosen upstream patch; it does
  not prove all rootless Maps clones need MicroG.
- Score decisions by **correctness and quality per battery use**. Modest memory
  overhead is acceptable. Measure sustained/background cost, not just peaks.
- GPS course remains the default Compass source for bag/pocket use. Assisted
  magnetic calibration stays optional for a secured, confirmed mount. Preserve
  the current quality, expiry and mount-authorization rules.
- Debug and release must expose the same features. Signing, optimization and
  debuggability may differ; feature gating between build types is not wanted.
- The secondary Pod arrow's target is the **following maneuver (next-to-next
  turn)**. Extra bottom-line information remains deferred. Do not infer a
  following turn from a notification that does not contain it.
- Maps must retain responsibility for routing, traffic, voice and alerts. Retaining
  the Maps interface is not proof that all online services still work. Compare
  stock and patched Maps before making traffic/live-routing equivalence claims.

The user first authorized a rootless emulator prototype, then paused implementation
to discuss architecture, and finally agreed the integrated design and requested
this handoff. Continue the authorized work in the new chat using this decision;
do not resume the superseded separate-companion design. Complete emulator
validation before preparing a phone APK. Do not install a prototype on the
physical phone or write to the Pod during this phase.

## Read first

1. This document, [README](../README.md), and [feature roadmap](feature-roadmap.md).
2. [Maps adapter and recorded experiments](maps-adapter.md),
   [implementation](implementation.md), and [logical walkthrough](logic-walkthrough.md).
3. [Pod transport](pod-transport.md), [display resources](pod-resources.md),
   [security and Pod safety](security-and-pod-safety.md), and
   [upstream comparison](upstream-comparison.md).
4. Local research READMEs listed below. `.tooling/` is ignored by Git, so use
   this same local checkout; a fresh clone/worktree will not contain the artifacts.

## Checkout and current application

- Workspace: `D:\Coding\Projects\Better-Tripper-Pod`, Windows PowerShell.
- Branch at handoff: `main`; HEAD `2c0b905` (`Ship feature parity and harden Maps,
  Pod, and compass flows`). That commit predates this research and was already
  pushed. Handoff/research documentation is uncommitted; preserve it.
- Production Kotlin/Compose and BLE implementation has **not** been migrated
  into Maps. The current application still uses notifications and leaves the
  secondary arrow/bottom line blank. No new phone APK was prepared or installed
  during these Maps experiments.
- Main UI: `app/src/main/kotlin/dev/bettertripperpod/MainActivity.kt`.
  Android transport: `app/src/main/kotlin/dev/bettertripperpod/ble/PodHardwareService.kt`
  and neighboring files. Pure session/protocol/display/Maps logic is under
  `core/src/main/kotlin/dev/bettertripperpod/core/`.
- Do not merge an entire companion APK's DEX/resources blindly into Maps:
  AndroidX/Compose classes and resource IDs can conflict. Design the embedded
  entry point and reuse the existing core/transport deliberately.

## What the earlier experiment established

Historical artifacts: `.tooling/maps-hook-research/`. They use Frida and are
**reference evidence only**, not the implementation or test mechanism to resume.

On Maps `11.129.0103` / version code `1067529190`, Android 15 x86_64, the internal
publisher exposed current and following steps with the screen off. Right/left
advanced to left/destination, and arrival/cancellation were observed. The final
reroute capture contained two route replacements and OFF after active cancellation.

Important learned behavior:

- The first replacement supplied a complete new pair directly, without a preceding
  rerouting warning. The second withdrew both steps with distance `-1` first.
  Replace the complete pair on route change; never require a warning to arrive.
- Reject stale/reordered/cross-session data, clear unavailable states, and do not
  allow late guidance after OFF. Route identity is process-local, not a durable trip ID.
- The verified publisher is `bcpt.e(bcpd)`. The older `bdfb.a(bcpd)` notification
  observer missed OFF after unregistering and is not the preferred hook.
- Current step is `bdei.d().c`; following step is `rpw.R` (`S` is previous).
  `rmn.g(step)` supplies drawable and mirror flag. `ic_turn_right` with mirror
  true means left. `ic_place` is destination; `da_turn_unknown` is unusable.
- `gpsReady` stayed false despite normal guidance. Maps' own location-pending
  gate also checks route state. Normalized location age is not independently
  proven provider freshness. Absent accuracy may be NaN; optional diagnostics
  must not invalidate an otherwise complete pair.
- `GoogleMapsApplication` inherits a **final** `onCreate` from `jkl` through
  `jsr` and `jkg`. Edit the existing owner method; do not add an illegal override.

Reports: `correctness-final.json` and `overhead-final.json` in that research
directory. Historical capture validation and 19 correctness-validator tests,
seven measurement tests and aggregation self-tests passed. Nine historical
70-second trials showed about 139 MiB extra process PSS with Frida, mostly its
runtime/server. Those numbers **do not describe the compiled rootless prototype**
and are not physical battery-drain measurements.

## Rootless prototype artifacts and exact status

All paths below are relative to `.tooling/maps-rootless/` unless stated otherwise.

| Artifact | State at handoff |
| --- | --- |
| `packaging/output/maps-11.129-rootless-baseline.apk` | Separately signed MicroG-based Maps clone, built, structurally checked and installed on the lab emulator. Runtime compatibility was not exercised. |
| `output/maps-rootless-bridge.apk` | Compiled publisher bridge APK built and signature/alignment/resource checks passed. Not installed or runtime-tested. Still sends to the superseded lab receiver. |
| `bridge/src/dev/bettertripperpod/bridge/NativeTurnBridge.java` | Compiled callback, cached reflection, atomic bounded snapshots, sequence/process identity, duplicate coalescing and bounded background delivery. No Frida or location polling. Needs an in-process consumer instead of broadcasts. |
| `bridge/tool/InjectBridge.java` | Inserts calls in `jkl.onCreate` and `bcpt.e`; edits only `classes2.dex` and `classes6.dex`. |
| `bridge/build_bridge.py` | Builds helper DEX, grafts it onto the compatibility baseline, signs and checks unchanged resources/native libraries. Profile-pinned; review before reuse. |
| `receiver/` | Superseded standalone lab capture APK, not the final product. Parser/reducer tests and timestamp/freshness patterns are useful to reuse. |
| `measurement/` | Rootless CPU/PSS/system counters, replay and draft series driver. See limitations below. |
| `create_lab.py`, `lab.py` | Google Play user-image AVD creation and strict emulator/AVD/UID guards. No Frida import. |

No embedded Pod activity, button, consumer or diagnostic service had been
implemented when work was paused. The last task assignments proposing them
were interrupted. Do not mistake the existing standalone receiver for an
integrated implementation.

Key hashes (SHA-256):

- Original Google-signed input, `.tooling/maps-hook-research/input/maps-11.129.0103.apk`:
  `94b7ee50c7902f3a5dbf13fcfb01a3871631d93e560254f32db87223a42e8c90`.
- Compatibility baseline:
  `e1ee47c258ef73063456cf6ab9ddb270fe3ab9f135ec3c6dbdfd7cdc29a777c1`.
- Built compiled bridge APK:
  `9658fef86d6f0eabc552fefbaba948870485e6a1643c22066c7179a17e6e3e7e`.

Both Maps inputs and the downloaded MicroG asset are **x86_64 only**. They are
not ARM phone payloads. Verify artifact/source hashes before comparing builds.
The shared lab signing key lives under `keys/`; it is ignored and test-only.
Do not commit keys or treat that key as production signing material.

### Packaging and Google Play services

Read `packaging/README.md`, `build_compat.py`, source/licenses under `source/`,
and adaptations under `adapted/`. Tools/releases/provenance are retained locally:
Morphe Desktop 2.6.3, hyperstown/maps-patches 1.0.0, evaluated fangkampanat bundle
1.5.0, MicroG-RE 7.3.0, isolated JDK 21 and Kotlin compiler. Existing JDK 17,
Android SDK 36 and build-tools 35.0.0 remain in the repository's `.tooling/`.

The emitted clone package is `app.morphe.android.apps.maps`. Shared UID removal,
owned provider/permission renaming, exact older resolution overloads and
identity-header shapes were adapted with strict input/version guards. All
58,826 original classes were retained, no duplicate classes were found, native
library bytes were unchanged, and an unpatched negative control was rejected.

**This baseline deliberately redirects to MicroG.** Its injected startup code
requires MicroG. Neither that dependency nor Maps' package/certificate checks
proves a clone retaining official Play services cannot work. No such comparison
has run. Start that alternative from the original APK, retain official service
routes, and identify actual failures; changing one MicroG package constant is
not an adequate experiment. Normal Play services supports third-party location
clients, while some authentication paths can be certificate-sensitive.

Sources: [upstream compatibility patch](https://github.com/hyperstown/maps-patches),
[other Maps patch implementation](https://github.com/fangkampanat/gmaps-patches),
[Play services setup](https://developers.google.com/android/guides/setup),
[client authentication](https://developers.google.com/android/guides/client-auth).

### Emulator and measurement state

- Dedicated rootless AVD: `BetterTripperRootlessLab`, serial `emulator-5560`,
  Android 15 **Google Play user image**, shell UID 2000. It is **stopped**.
- Verified ordinary-shell `/proc` process CPU ticks/start time, system CPU,
  boot ID, UID/process inventory, memory and `dumpsys meminfo` are readable.
  `CLK_TCK` is 100. `capability.json` and `active-capability.json` are one-sample
  probes only; the latter observed stock Maps. They are not overhead trials.
- Stock Maps' optional sign-in and navigation welcome were dismissed. The
  MicroG-based baseline and MicroG installed successfully, but patched Maps
  navigation was not launched/validated. An earlier receiver APK was installed;
  the final receiver build on disk may be newer than the installed one.
- Old AVDs `BetterTripperHookLab` / `emulator-5558` and `BetterTripperTest` /
  `emulator-5556` are stopped. Never use the root-capable/Frida lab as evidence
  of rootless operation. Always name and verify the intended emulator, not the
  connected physical phone. Do not kill the shared ADB server.
- `measurement/test_measure.py`: 13 host tests passed. `receiver/run_tests.py`:
  14 parser/reducer scenarios passed. Android delivery and permissions remain
  untested for the compiled sender.
- `measurement/replay.py` and `run_series.py` were **not executed/tested**. The
  driver still expects `receiver_package` and its foreground service; adapt it
  to embedded diagnostics and remove separate receiver activation/required PID.
- Intended comparison: stock Maps, compatibility clone without Pod integration,
  and embedded clone. Use a consistent package/UID union including official
  GMS and MicroG if present; deduplicate shared UIDs. Attribute supporting-service
  work honestly, and keep unused receiver/clone processes stopped.
- Intended plan is three counterbalanced repetitions per condition, 70-second
  measured windows, a fixed 60-second GPS replay at offsets 5–65 seconds and
  eight screen-state/resource samples. Freeze input/build hashes and validate
  timing, process continuity, screen state and capture errors before accepting a run.
- `dumpsys cpuinfo` has stale/variable intervals and is auxiliary evidence only.
  BatteryStats CPU/wakeup metrics were unavailable in probes. Do not infer mAh
  or battery-life percentages from emulator CPU/PSS. No Perfetto tool is needed
  given available counters; its optional download was not completed.
- No rootless screen-off capture, reroute/cancellation test, timed overhead
  series or final rootless summary exists yet. The old Frida summarizer is not
  compatible with the new measurement schema.

## Continuation sequence and acceptance

1. Review local uncommitted changes/artifacts and these decisions. Use the same
   checkout and preserve prior evidence. Confirm no old helper or device task is running.
2. Build a minimal separately signed clone retaining official Play services.
   First verify startup, map rendering, location, search, online routing/traffic
   and voice without signing into an account. Report specific failures. Use the
   existing MicroG baseline only as a comparison/fallback, not an assumed requirement.
3. Add the compiled publisher and an **in-process** bounded turn consumer plus
   the embedded Pod entry point. Reuse existing core/transport and preserve
   lifetime, authorization and resource boundaries. Replace the lab broadcast
   design. Unknown Maps versions must fail closed rather than guessing field shapes.
4. Exercise screen-off current/following advancement, direct route replacement,
   explicit rerouting withdrawal, arrival, active cancellation, source death,
   stale/reordered input and restart. Add regressions for discovered failures.
   Do not conflate mode 0/error withdrawal with a usable pair. Snapshot both
   turns together and preserve original monotonic observation timestamps.
5. Adapt/test the measurement driver, smoke-test it, then run the full matched
   comparison including support processes. Separate startup, steady navigation
   and idle behavior where material. Publish uncertainty and observer cost.
6. Migrate the current feature set into the integrated interface without debug/
   release exclusions. Reuse the reviewed Pod protocol and safeguards. The
   following-arrow slot still needs actual Pod rendering evidence before live use.
7. Update docs and run the checks appropriate to changed code, including the
   full production checks when production code changes. Only after emulator
   acceptance prepare an ARM-compatible phone APK and a concise parked checklist.

The current repository's full Android command is documented in README:

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug :app:assembleRelease
```

Also retain the repository's Python/protocol fixture checks and APK feature-parity
checks when relevant. No full Android suite was rerun for this documentation-only
handoff. Do not label earlier companion or historical Frida results as validation
of the new integrated rootless app.
