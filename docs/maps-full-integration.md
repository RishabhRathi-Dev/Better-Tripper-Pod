# Full Pod integration into patched Maps — 6 December 2026

The user requested all existing features be integrated first, then emulator
testing, with the actual device later. This record supersedes the migration
status in the earlier [rootless prototype record](rootless-integrated-prototype.md).
The [feature inventory](maps-integration-acceptance.md) remains the acceptance
checklist. The user later authorized installing the completed release or debug
build on the connected phone. That request covers APK installation. Live-route
consent and physical Pod delivery remain separate gates.

**Earlier checkpoint:** identity r4 contains the shared existing Pod implementation
inside Maps. Its debug/release structural checks and the guarded emulator checks
listed below pass. Official Play services support anonymous search/cards/tiles;
MicroG is not required for that tested path. Hardware delivery, the physical
following-arrow slot, and live navigation/traffic/voice equivalence are not yet
accepted. Earlier r2/r3 findings below are preserved history, not unresolved r4
startup or publisher-order defects. R5 adds the following-arrow path and an
ARM release. See the r5 validation below for the current checkpoint.

## Implementation

The `:embedded` module compiles the existing Kotlin app, resources, assets and
core from the same source files as `:app`. It is packaged inside Maps, never
installed as a companion. Maps' Pod button opens the real Pod MainActivity;
all ten activities and three live services are present. The notification listener
is replaced by the in-process publisher and consumer. Separate class loading and
resource package `0x80` preserve Maps' own AndroidX/Kotlin/resources. See the
[assembler](../tools/maps_embed/README.md) for the exact boundary and pinned build.

Pairing, selected-peer rendering evidence, guarded BLE writes, reconnect/presence,
clock sync, GPS-default Compass, optional mounted calibration, appearance,
diagnostics, custom symbol review, shared-place drafts, ordered stops, offline
preparation, simulation and GPS replay reuse the current implementation.
The internal source adds original-age validation, bounded delivery, explicit
attachment/review, terminal withdrawal and an independent following-turn preview.
R4 leaves the existing hardware secondary slot blank and implements only its
source observation/UI preview. The subsequent guarded software extension is
recorded separately below; r4's passing results cannot establish that later
output path. Bottom-line additions remain deferred.

Source-specific controls no longer request notification-listener access. Search
and route intents target this Maps package. Pod preferences/files/channels and
foreground notification IDs are separated from Maps; notification icons use
bitmap/platform resources. Pod appearance changes only its Compose palette,
without setting application-wide night mode. The protected activity dump is
read-only and provides bounded source status for measurement; no production
test receiver or old lab receiver is needed.

## Verification completed before final review fixes

The initial full check run passed core tests, app and payload debug/release tests,
strict lint, both builds and existing standalone parity. The subsequent runtime
checks used the guarded `BetterTripperRootlessLab / emulator-5560`, Android 15
Google Play **user** image with UID 2000 shell. No Frida was used.

Evidence under `.tooling/maps-rootless/validation/`:

- `full-debug-instrumentation-v2.json`: 199 passing synthetic consumer/runtime
  assertions, including real deadline expiry during screen-off, both reroute
  forms, stopover continuation, arrival/cancellation, stop/late events, independent
  following availability, all ten activity launches/recreations, replay assets
  and payload graphics JNI loading. Bluetooth permissions stayed denied;
  hardware service and armed output stayed absent.
- `full-release-instrumentation-v2.json`: 130 passing release compatibility
  assertions for component loading/recreation/resources/assets/native loading.
  This release mode does not test private synthetic guidance reflection.
- `full-pod-first-open.png`, `full-maps-pod-entry.png`: full Compose controls
  inside Maps and the actual Maps Pod button. Activity dump confirms the same
  package/process and an installed internal consumer.
- `full-pod-dark-theme.png`, `full-maps-after-pod-dark.png`, and matching
  `full-pod-theme-uimode-{before,after}.txt`: Pod dark appearance with Maps still
  light and unchanged system/application night-mode dump.

These checks exercise synthetic callbacks and component loading, not native Maps
route capture, prolonged Doze, actual Bluetooth transport or physical rendering.
Independent review then found terminal ordering, reactive source-readiness and
heartbeat-sensitive review edge cases. Final acceptance must use rebuilt APKs
after those fixes; the earlier artifacts/evidence are preserved.

The rebuilt `r2` shared sources pass 80 core tests and 170 tests in each app/payload
debug/release variant, both strict lint checks and all APK builds. This includes
33 embedded parser/reducer tests. `full-r2-gradle.txt` records the complete run;
`full-r2-payload-parity.json` records payload parity. The first expanded UI test
runs (`v4`, `v6`) failed to locate the disabled Compose action correctly; the
read-only `full-r2-disabled-attach-debug.xml` confirms the label is enabled while
its clickable parent is disabled. Those failed harness runs remain preserved;
they must not be counted as passing runtime acceptance.

## Final identity r2 emulator checkpoint

The rebuilt official-services identity variants pass independent structural,
host-manifest and frozen-payload parity checks. Their SHA-256 hashes are:

| Artifact under `.tooling/maps-rootless/output/` | SHA-256 |
| --- | --- |
| `maps-integrated-debug-identity-r2.apk` | `607488f4cd028f64c7eae487c299b1ec6308ad1e6f5a0f334d8388f9b837bba1` |
| `maps-integrated-release-identity-r2.apk` | `73a0909bbba05192cd8e6c64c7bc1a910886680a9f1e1be4d925f021d7ccd582` |

Fresh guarded emulator runs use acceptance harness v7, SHA-256
`2dc90638a9ef5e6ac725f9e38cde57344b03874ab9d72c3175986bd7cc615577`.
`full-debug-identity-r2-instrumentation-v7.json` records **221 passing
assertions**, including the new actual Compose readiness update, stable symbol
review across heartbeats, reviewed continuation, terminal ordering and incoming
share cancellation. `full-release-identity-r2-instrumentation-v7.json` records
**138 passing UI/runtime assertions** against the minified release. Both retain
Bluetooth permission denial and report zero hardware commands. Release UI mode
does not exercise private synthetic guidance reflection. The corrected harness
traverses the accessibility tree to check the clickable parent of Compose labels;
no production UI behavior was changed to make the earlier failed lookup pass.

The final release also passes the cold public Golden Gate Park search, showing
map tiles, place card and photos. `full-release-identity-r2-public-search.{xml,png}`
records the actual Pod button; tapping it opens the full Pod controls in the same
Maps process. `full-release-identity-r2-pod-entry.{xml,png,txt}` records that entry.
The cold nonnavigation source remains **waiting**, sequence zero, with no
authoritative idle observation. Consequently Compass remains safely unavailable
until an authoritative Maps idle state is obtained; this initial-state
integration gap needs resolution before full feature acceptance. No navigation
notice was dismissed to obtain these results.

Read-only native inspection then established the existing state source without
initializing navigation: `full-release-identity-r2-native-state-v8.json` records
four samples of `jsr.d → byii.a → jqj.aG → byja.c`. Before Maps activity creation
the final field is the uninitialized provider sentinel. After ordinary Maps
resume it holds a real `bcpt`; its cached `bcpd` and manager mode are both OFF,
with no guided/free navigation object. That same manager remains present after
settling and opening Pod. The v8 instrumentation APK has SHA-256
`88b1312ae02f908cf9faa382a9ef3dcaed495f21ad17ac503f5224304816b0ac`
and passed fourteen guarded assertions. It reads fields only and does not invoke
providers, publish synthetic state, start navigation or dismiss UI. This is
evidence for a narrow initial-idle fix, not proof that it is already implemented.

Release appearance was also checked after a full process restart: the existing
Dark/Default selection remained selected and the Pod screen rendered dark.
Maps subsequently rendered its own light UI. The
`full-release-identity-r2-theme-uimode-{before,after}.txt` dumps are identical;
screenshots `full-release-identity-r2-theme-after-process-restart.png` and
`full-release-identity-r2-maps-after-pod-dark.png` preserve the visual evidence.
One snapshot console print encountered Windows encoding error after writing
both image and XML; those evidence files were inspected successfully.

## Identity r3: authoritative idle and Stop recovery

R3 adds a one-time read of the already-created native manager on its existing
executor, with callback-generation and owner/state identity checks. It never
initializes a provider, refreshes cached guidance, polls, or acquires a wake lock.
A failed or overflowing seed blocks another cached attempt until a fresh native
OFF callback. Stopping an explicitly paused intermediate trip now releases its
idle suppression only if an earlier authoritative OFF remains usable; source
loss, malformed data, active navigation and initially stale OFF still block it.
This changes source eligibility only, never hardware or Compass session consent.

The complete `full-r3-gradle.txt` run passed **80 core tests and 172 tests in each
app/payload debug/release variant**, all lint checks and builds. The embedded
parser/reducer subset now has 35 tests. The native idle helper's 41 assertions
run through a portable, CI-discoverable Java regression test.

| R3 artifact | SHA-256 |
| --- | --- |
| Debug payload | `00b7708d885e664ceb69b8c4310569451dd12bf6a1ffbfd7f2b2ec73cc27b3ed` |
| Original unsigned release payload | `057f730cd008517ad73b239f80dd40c7853e581cb8f827ec6af39e3fc1336662` |
| Prepared release payload | `881e817543f6c0b3b37d220c5042f5f6050e3f0e9a10484ab3d3fc6b566665b5` |
| Integrated debug identity r3 | `6b6ef29139ccbe7eaa263bb0775252c7bce74e0f1a64145a88911ab68a5660f1` |
| Integrated release identity r3 | `60f5d88902a99c8afc03392ba783bc0545018c8bb12bca1d35987b4e9ca0cabe` |

Both integrated artifacts passed independent structure, host/payload parity,
release preparation and identity-method retention checks. Fresh emulator evidence:

- `full-{debug,release}-identity-r3-native-off-v11.json`: 26 passing assertions
  each. The actual native OFF reaches Pod as sequence one, remains usable after
  31.25 seconds screen-off, and survives wake/recreation without another native
  callback or publication. This resolves the observed initial-idle gap.
- `full-release-identity-r3-instrumentation-v11.json`: 138 release UI/runtime
  assertions; no private synthetic guidance test in release mode.
- `full-debug-identity-r3-instrumentation-v12.json`: 235 passing assertions.
  The fixture first settles real native idle, injects consumer loss through the
  actual facade, then tests reactive readiness and ordered synthetic guidance.
  A fresh synthetic cue is aged for 31.25 seconds before attachment. The earlier
  v11 failure expected an unavailable startup source and is retained as a failed
  fixture, not a production regression or passing acceptance.
- `full-release-identity-r3-public-search.{xml,png}` and
  `full-release-identity-r3-pod-entry.{xml,png,txt}`: public cards/photos/tiles
  and actual button entry with source available, idle true and sequence one.

Harness v11 SHA-256 is
`47ee7bf56d4615026bb466abde91f24533f55fa0cd64b24cccaedcd3d2f4da6f`;
v12 is `36b515e60380f5968725b65a6c3d03ddee2256d6734070671add512b042a4ce1`.
All runs retain denied Bluetooth permissions and zero hardware commands.

Further review found that the original prefix hook could observe stop and turn
callbacks in a different order from their native enqueue order. Main-thread
`NavigationService → bcxt.c` and `NavInternal → bcpw.call → bdad` are distinct
producers. The pinned executor is a nonblocking single-worker FIFO; evidence
is retained under `validation/publisher-order/`. R3 therefore remains a checkpoint,
not final guidance acceptance. A narrow atomic enqueue/observation fix and fresh
artifact checks are required before the final idle comparison.

## Final identity r4 integration checkpoint

R4 resolves that ordering issue while reusing the exact tested r3 payloads.
Under the shared bridge lock it records the original observation time, submits
the original native runnable once, then captures only accepted submissions.
Another producer or the delivery worker cannot interleave those operations.
Rejection retains earlier queued terminal events, appends a withdrawal,
invalidates pending idle reads and preserves the original exception. The
[pinned ordering proof](../tools/maps_embed/PUBLISHER_ORDER.md) records the
exact executor and register evidence. It adds no timer or executor.

| Final integrated artifact under `.tooling/maps-rootless/output/` | SHA-256 |
| --- | --- |
| `maps-integrated-debug-identity-r4.apk` | `136534750d79a95915c3443e36a9728666fba9648205e1e8b0a0a9f190f9c51e` |
| `maps-integrated-release-identity-r4.apk` | `c953ca0f0d6975436ec859b500e33c2bb16fac4a9fc5a7810d82c1a149826498` |

Independent emitted-method audits preserve all 58,827 compatibility-baseline
classes and 316,700 methods except the two exact reviewed application/publisher
edits. Twenty isolated Pod helper classes occupy `classes10.dex`; the identity
helper in `classes9.dex` remains unchanged. Both variants pass structural,
host/payload parity, release preparation and 58-method identity-retention checks.
The Java boundaries pass 41 idle and 22 dispatch assertions; six packaging
regressions also pass. These Java tests are discoverable by CI without the
proprietary Maps APK. The r3 shared-source tests/lint/builds remain applicable
because the nested payload APK bytes are unchanged.

Final guarded emulator checks use harness v13, SHA-256
`0c67162f6a2a301b2c35690fbf5e69a275c66c808ae68797258a92aa8d81cc5f`:

- `full-debug-identity-r4-instrumentation-v13.json`: **235** passing synthetic
  guidance and UI/lifecycle assertions.
- `full-release-identity-r4-instrumentation-v13.json`: **138** passing release
  UI/resource/native compatibility assertions.
- `full-release-identity-r4-native-off-v13.json`: **26** passing real idle-state
  checks, including screen-off persistence beyond thirty seconds and recreation
  with no additional callback/publication.
- `full-{debug,release}-identity-r4-native-dispatch-v13.json`: **36** passing
  assertions each. Two callers submit the existing cached OFF through the real
  native publisher and compiled dispatch edit; the original executor completes
  both tasks, callbacks increase by two, one duplicate coalesces, and no errors
  or dropped data appear. The manager's original OFF object remains unchanged.
  These are synthetic no-op native inputs, not read-only inspection or live
  navigation. Distinct active/OFF ordering is supported by the deterministic
  Java test and exact DEX audit, not claimed from identical OFF runtime inputs.

All these runs retain denied Bluetooth access and zero hardware commands.
No physical phone or ARM Maps artifact was used. Real navigation, traffic,
voice, prolonged Doze and actual Pod delivery remain separate acceptance gates.

## Following-arrow software extension and r5 builds

The final feature review distinguished preserved existing features from the
new following-arrow objective: r4 had source data and a preview, but no optional
following field in `PodCommand.Navigation`. The existing pinned protocol
references were sufficient to implement the guarded software path before any
physical test, so that work proceeds within the agreed integration phase.

The shared source now carries an optional typed following maneuver in the same
navigation command. Its explicit 32-candidate slot table uses `2B/2C` for small
keep/exit left/right; byte 7 is `FF` when absent. Bytes 8–9 and the bottom line
remain blank. The INITIAL profile rejects every non-null following maneuver.
The live profile still requires the normal main-cue approval and a separate
selected-Pod small-slot approval; it cannot reuse a large-arrow approval.

Hardware evidence version 3 appends a separate following mask. Versions 1/2
restore that mask as zero. A following confirmation requires pre-existing
main-slot evidence for the same peer; it cannot create or broaden remembered
setup, foreground or presence eligibility. Parked samples use a fixed large
straight arrow at 75 m alongside the chosen small candidate. Completion only
offers a review token: the rider must explicitly confirm that exact small
symbol. Reselection, link replacement, loss of visibility or eligibility makes
the old token unusable. No token or rendering evidence is created in live mode.

The hardware service consumes one atomic current/following publication with the
same original-age deadline, rather than combining separate UI StateFlows. Both
slots are replaced together and checked again at actual submission. Changed
source, main-cue loss or terminal state withdraws the pair. Missing, unapproved,
revoked or expired following data leaves an eligible main arrow with a blank
small slot. The existing scheduler includes the following expiry; it adds no
polling service, timer or catch-up queue. Connection generation, exact peer,
CRC/typed frame guard, write pacing and callback watchdog remain in force.

The full r5 Gradle run passed 86 core tests, 203 tests in each app and payload
variant, debug/release lint, builds and the independent payload parity check.
The new tests cover slot encoding and CRC, INITIAL denial, evidence migration,
stale parked confirmations, pair age, zero-write dispatch races, independent
withdrawal and retry behavior. The guarded Android 15 debug harness v14 passed
292 assertions with Bluetooth permissions denied and zero hardware commands.
The added assertions exercise synthetic current/following pairs, original
deadlines, independent approval, revocation, byte 7 and blank fallback.
The matching x86-64 release passed 138 UI/runtime checks, 26 native idle checks,
and 36 native dispatch checks using two synthetic OFF inputs. Those results
are recorded separately from the debug guidance tests.
Actual small-slot meaning, Day/Night rendering and distance-dependent firmware
visibility still require the later physical phase. No new bottom-line field,
small-distance encoding or inferred following turn is introduced.

The ARM release was built from a verified original Google-signed ARM Maps APK
at the same version and code as the x86-64 lab build. The ARM preparation step
proved all 5,494 non-native, non-signature stock entries are byte-identical to
the lab input, including the manifest, resources and all eight DEX files. It
reused the reviewed compatibility delta and preserved all 14 ARM libraries.
The independently checked output retains all 58,827 compatibility host classes
and 316,700 host methods apart from the two reviewed Pod method edits.

| R5 artifact under `.tooling/maps-rootless/output/` | SHA-256 |
| --- | --- |
| `maps-integrated-debug-identity-r5.apk` | `96d8c0592366119e3f0ae7ea0bdf3bcac1bff30bfcc6b2faacad83bcfb84c683` |
| `maps-integrated-release-identity-r5.apk` | `f053b49d6a4a29ee849de96f835e5c320f84718b2495887adeb0687850890b11` |
| `maps-integrated-release-identity-r5-arm64.apk` | `489d2ba28b818d3535b9fae88177b2b3e2bc1943b23b52ee1a46e8935f0e6c06` |
| `maps-embedded-acceptance-tests-v14.apk` | `edaff3e9133a79dcfe0cb2824e77df43451335d2ca2b1bd4191b4477e0a6aef6` |

The signed r5 ARM release was installed via USB on the connected Android 14
CPH2401 phone. The resumable USB transfer verified the whole APK SHA-256 on the
phone before installation. Android reported `Success` and `arm64-v8a` with the
expected package and version. The Maps launcher opened, and tapping its actual
Pod button resumed the embedded MainActivity in the same app. This first phone
smoke confirms installation and UI entry.

After installation, the user reported seeing traffic feedback in the patched
Maps app on the phone. This records the observed traffic UI. Live route
selection, rerouting and spoken prompts still lack a matched stock comparison.

**Physical follow-up, 6 December 2026.** The rider reported that the main arrow
failed. Prioritize main-arrow reliability and rendering before the small arrow.
The [full pasted ride log](maps-phone-ride-log-2026-12-06.md) shows initial
pairing reaching ready, Android completing
parked sample writes, and the remembered link reconnecting after a drop. During
live guidance, Android completed straight-arrow display writes at 21:40:36
and 21:42:11. Maps then reported source lost at 21:40:53 and invalid distance
at 21:42:15, respectively. The app withdrew the display before the ensuing
Bluetooth failures. Later, Maps repeatedly alternated between rerouting, source
lost, invalid distance and phone approval required. Android's write callback
does not establish what the Pod rendered. The log does not distinguish a
missing or incorrect main arrow from an arrow that briefly appeared and then
vanished. On resumption, establish which happened and correlate the first
withdrawal with the Maps source state. Keep stale and invalid cues blocked.

### Recognize known Maps symbols automatically

One recognizer now resolves both the main and following maneuvers for the
pinned Maps build. It checks the artwork, mirror flag and semantic fields for
straight, ordinary/slight/sharp turns, supported exits and destination. Where
Maps reuses artwork for an ambiguous cue, it still requires an explicit
correction. Existing enabled corrections take precedence. Disabling one blocks
that cue until it is reviewed again or the correction is removed.

In the embedded app, after normal verification of the selected Pod and explicit
guidance arming, both slots allow all 32 typed protocol maneuvers by default.
Each slot uses its own selector table. The default does not populate bench
evidence, and a bench result remains specific to the selected Pod and slot. The
legacy standalone app retains its per-glyph output gate. Unknown or stale Maps
cues, missed freshness deadlines and source withdrawal still block output.

R6 passed the shared core, app and payload unit tests, debug/release lint, and
payload parity. The unrooted emulator passed 291 debug assertions covering
synthetic recognition and fallback, and 138 release UI assertions. Both runs
sent zero hardware commands. The signed ARM64 release passed independent APK
structure validation. It is `maps-integrated-release-identity-r6-arm64.apk`
under `.tooling/maps-rootless/output/`, SHA-256
`b4fbd1f1ab3469c959a88fd1645a9c46d261fd0f79271e31af93e77a6df68b35`.
R6 still needs physical rendering and live guidance verification on the phone.

The follow-up diagnostics build adds `Maps arrows`, `Submitted Maps display
write` and `Android completed Maps display write` entries in **Pod → Tests and
diagnostics → Ride diagnostics**. The first row reports what Maps supplied for
each slot and the resulting preview. It distinguishes an absent or unreadable
following step, a non-following step index, an unrecognized symbol, and a cue
waiting for usable current guidance. The write rows report the actual main and
following selectors. `FF` means the app sent an empty following slot. Android's
completion callback provides no evidence of physical rendering. Unchanged arrow
pairs are coalesced, and the log includes no route text, distances, coordinates,
peer addresses or complete frames.

After the main arrow passes, test the small following arrow. While parked, use the
Pod bench to confirm one large symbol on the selected Pod, reconnect the
remembered Pod, and open **Verify the small following arrow**. First try left
and right with **Choose following-turn sample**. Each sample should show a
large straight arrow at 75 m and the selected small arrow. Record a small-slot
approval only if that exact glyph appears. In a later authorized attached trip,
check that the small arrow shows the maneuver after the main arrow, changes
with a route replacement, and becomes blank when the following cue is absent.
Repeat the established main-arrow, distance, reconnect, clock, Compass,
screen-off and route-end cases on the same release as physical regressions.

## Compatibility and measurement limits

Official services remain the first target. Cronet loads from Google Play
services. Logs show the lab clone certificate rejected specifically by the
private account provider; that alone does not identify a routing failure.
The clone has Internet permission but no location grant. A public place search
without navigation also stayed blank in the official baseline with no Pod code,
while stock Maps returned cards/photos for the same cold search after ten seconds.
See `full-baseline-public-search-after10s` and
`full-stock-public-search-after10s` screenshots/XML. This established a baseline
compatibility issue independent of Pod integration; the following control
resolved the observed public-search symptom.

A separate compatibility control then changed only twelve precisely matched
request-header invocations to retain the original Maps package/certificate
identity, keeping official Play services and the original manifest, resources,
assets and native code. The serialized DEX verifier accounts for all original
methods and the added local bridges/helper. Control APK
`packaging/output/official-maps-identity-control-a9592a0f.apk` has SHA-256
`bab5b2bfdd2d6cfe008857b312a3acfdfad2d545a898d9046168d3eeab71dd6d`.
The cold public search now returns Golden Gate Park's card, photos and map tiles
after ten seconds, recorded in `official-identity-public-search-after10s.{xml,png}`
and its log. This resolves the observed anonymous search/tile issue without
MicroG. It does not establish sign-in, live navigation, voice or routing parity.
The identity r2, r3 and r4 Pod artifacts incorporate this control; r2 and r3
passed the public-search checkpoints above, and r4 preserves the same audited
request-identity methods. These checkpoints do not establish
sign-in or real navigation parity.

The first idle measurement smoke is invalid and retained under
`.tooling/maps-rootless/measurement/payload-idle-smoke/`. A GMS process exited
and a Maps recovery-process CPU read timed out during sampling, leaving too few
continuous samples. `diagnosis.json` records the exact evidence. No CPU, battery
or comparative overhead conclusion may be drawn from this failed smoke.
The new driver supports a declared fixed 60-second stabilization for every
condition; this excludes startup work and must not be presented as startup cost.

The separate final-release identity r2 smoke under
`measurement/payload-release-identity-r2-idle-smoke/` is valid: all five samples
over twenty seconds stayed asleep with stable UID/process accounting and no
sampler errors. Its matched configuration has SHA-256
`4881a7baaa5f0250bf1fd1950a36019e0a3a89835f9b0c6425f7f02873695913`.
This checks measurement mechanics only. R3 resolved the authoritative
initial-idle/Compass integration gap; r4 then resolved publisher enqueue order.
No comparative overhead or battery conclusion is claimed from this smoke.

The first r4 stock comparison is preserved under
`measurement/payload-release-identity-r4-stock-idle-full/`. Its first stock trial
is valid, but its second trial is rejected: stock's queued WorkManager job
restarted stock Maps 119 ms after the setup force-stop and 5.45 seconds before
the patched app started. Thus that trial contains both Maps packages. Its
complete counters do not make it an isolated comparison. The event/main logs
and process/service dumps remain under `validation/r4-measurement02-*`.

The measurement driver now repeats the stop of all experiment packages after
APK installation/hash verification and before the selected launcher. It never
kills processes during warmup or sampling to rescue a trial. A stateful
regression reproduces setup-time revival and verifies the final reset; it fails
against the archived old driver. All 59 measurement tests pass. The revised
driver SHA-256 is
`aaa8e51aa110cd74abfa87f3f7f26e0c29b8d3ab1385a5b6b344b396ec56fbb2`.
The unchanged stock comparison configuration SHA-256 is
`069f231725090218d94698cbe43af92528ca9033ddb272d95284f9d3bad78715`.
The second campaign in `measurement/payload-release-identity-r4-stock-idle-attempt2/`
completed all nine valid trials. Median whole-setup PSS was 383.42 MiB for
stock, 415.50 MiB for r4 with Pod closed, and 418.75 MiB after opening Pod.
Matched-block CPU differences versus stock were +7.29 ms/s with Pod closed
(range −3.43 to +23.29) and +3.43 ms/s with Pod open (range −7.43 to +12.43).
The summary retains per-UID support services, raw samples and observer timing.
This is r4 screen-off idle evidence. Battery life, active navigation and r5
performance remain unmeasured.

Live screen-off navigation, real reroutes/arrival, traffic/online routing, voice
against stock and navigation overhead still require separate validation. The
notice remains pending by the user's choice. Actual Bluetooth delivery and
small-slot rendering require separate Pod testing.
