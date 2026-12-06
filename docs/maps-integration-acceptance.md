# Full Pod integration into Maps: feature inventory and acceptance

This inventory accompanies the [agreed architecture and handoff](patched-maps-handoff.md).
The user subsequently requested that **all existing app features be integrated
before further emulator tests**, with physical-phone/Pod work only after that
work and emulator acceptance. This document records required coverage and
validation gates, not a claim that the new integrated build has passed them.
Historical companion tests and the earlier minimal embedded preview do not
establish full integration.

## Implementation boundary

The full Pod application is compiled from the shared app Kotlin, resources,
assets and core module into an isolated payload APK. It lives inside the patched
Maps APK at `assets/better-tripper-pod/payload.apk`; Android installs only the
patched Maps app. The Pod button opens the embedded `dev.bettertripperpod.MainActivity`
within that same package/process. There is no separate Pod launcher or companion
installation.

The payload uses resource package `0x80`, while the pinned Maps host retains its
existing `0x7f` table. A public `AppComponentFactory` routes Pod components through
a `DelegateLastClassLoader`; the payload retains its own AndroidX, Kotlin,
Compose and native libraries. Original Maps components use the original
factory/loader. Runtime resource loading and Pod context wrappers must preserve
this distinction. The payload is an internal implementation module, not a
second application requiring installation.

The pinned original Maps input has 58,826 class definitions. The current
official-services identity baseline retains all of them, changes twelve
reviewed header-write calls in `classes4.dex` and `classes6.dex`, and adds the
single compatibility helper in `classes9.dex`, for 58,827 baseline classes.
It keeps the existing Google Play services paths and does not add MicroG.

Relative to that identity baseline, Pod integration modifies the startup and
guidance publisher owners in `classes2.dex` and `classes6.dex`, preserves the
baseline's `classes9.dex` exactly, and appends its host/bridge helper DEX as
`classes10.dex`. Thus the composed identity-r2 APK changes original DEX files
2, 4 and 6, with distinct compatibility and Pod helpers in 9 and 10. Original
host resources, assets, native libraries and component declarations remain
intact. Classes added by the Pod stage are limited to the reviewed host/bridge
namespaces; the full app dependency graph stays isolated in the payload.
Each artifact's frozen contract and independent report record its exact helper
inventory; future host fixes must not inherit a stale fixed helper-class count.

## Feature acceptance inventory

The source manifest currently defines ten activities and four services. These
are implementation entry points, not fourteen independent user-facing apps.
The notification listener may be replaced by the internal source; its useful
review, diagnostics, attachment and freshness behavior must remain reachable.

| Capability | Existing implementation to reuse | Required embedded behavior and regression evidence |
| --- | --- | --- |
| Pod entry and main controls | [MainActivity](../app/src/main/kotlin/dev/bettertripperpod/MainActivity.kt), [VariantTools](../app/src/main/kotlin/dev/bettertripperpod/VariantTools.kt) | Maps Pod button opens the full controls and diagnostics tabs. Back returns to the same Maps task. All screens load in both build variants, including after configuration change/process recreation. No second launcher or companion handoff. |
| Pairing and remembered Pod | [PodBenchActivity](../app/src/main/kotlin/dev/bettertripperpod/PodBenchActivity.kt), [PodBenchTransport](../app/src/main/kotlin/dev/bettertripperpod/ble/PodBenchTransport.kt), [PodHardwareEvidence](../app/src/main/kotlin/dev/bettertripperpod/ble/PodHardwareEvidence.kt) | Nearby permission, bounded selected-peer scan, client/server GATT, PIN display/submission, separate physical pairing confirmation, remembered identity and per-maneuver evidence remain distinct. Fake-transport rejection tests must still produce zero writes. No hardware writes during emulator development. |
| Guidance approval and transport | [LivePodGuidanceControls](../app/src/main/kotlin/dev/bettertripperpod/LivePodGuidanceControls.kt), [PodHardwareService](../app/src/main/kotlin/dev/bettertripperpod/ble/PodHardwareService.kt), [PodBenchWriteScope](../app/src/main/kotlin/dev/bettertripperpod/ble/PodBenchWriteScope.kt) | User explicitly attaches a trip and separately enables approved Pod guidance. Internal source availability replaces Notification-access requirements without bypassing source/Pod approval, freshness or connection-generation checks. Preserve allowlisted 20-byte frames, CRC, 200 ms pacing, one in-flight write, latest desired display, 2.5 s callback watchdog and no catch-up burst. |
| Following maneuver | Core guidance/display/codec and the compiled publisher adapter | Current and following steps are observed atomically; the secondary slot means the following maneuver. The frozen r4 checkpoint previews the following step but leaves hardware byte 7 blank (`FF`). New source adds a typed byte-7 path with a separately approved small-slot glyph, the current trip's original-age boundary and complete-command authorization immediately before submission. Unknown, stale, withdrawn or cross-session following data remains unavailable; main-slot approval never grants small-slot approval. This new source still requires build and emulator validation, followed later by selected-Pod physical rendering evidence. Bottom-line extras remain deferred. |
| Route lifetime | [MapsAttachment](../app/src/main/kotlin/dev/bettertripperpod/maps/MapsAttachment.kt), core `MapsTripSession` | Direct route replacement and explicit rerouting withdrawal both clear/replace the complete pair correctly. Preserve source observation time, sequence/session barriers, stale/reordered rejection, OFF/arrival/cancellation withdrawal, source-death behavior and disarmed process restart. Unknown Maps profiles fail closed. |
| Reconnect and auto-connect | [PodHardwareActivity](../app/src/main/kotlin/dev/bettertripperpod/PodHardwareActivity.kt), [PodCompanionPresence](../app/src/main/kotlin/dev/bettertripperpod/ble/PodCompanionPresence.kt), [PodReconnectBackoff](../app/src/main/kotlin/dev/bettertripperpod/ble/PodReconnectBackoff.kt) | Manual connection, remembered retry, foreground opt-in and permission-protected system presence remain separate. Match the saved peer/association, bound scans/backoff, clear old queues, and cancel all recovery on Stop/Forget/permission loss. Presence starts clock readiness, not navigation or sensors. |
| Clock | `PodHardwareService`, `PodBenchTransport`, core session controller | Remembered setup syncs local 24-hour time. Manual sync and time/timezone broadcasts coalesce. Once a display was submitted on a connection, defer clock work until a safe remembered setup/native-clock path. A clock write is not a display-clear command. |
| GPS Compass | [PodDisplayControls](../app/src/main/kotlin/dev/bettertripperpod/PodDisplayControls.kt), [PodDisplayPreferences](../app/src/main/kotlin/dev/bettertripperpod/ble/PodDisplayPreferences.kt), [ForegroundCourse](../app/src/main/kotlin/dev/bettertripperpod/route/ForegroundCourse.kt) | GPS remains the default for bag/pocket use; precise Location, reliable moving course, age/accuracy/speed gates and visible-session consent remain mandatory. Maps navigation, uncertain route state, link loss, low-quality/expired course and Stop withdraw Compass. No new background-location grant is required for Pod Compass. |
| Optional mounted Compass | [MountedCompassControls](../app/src/main/kotlin/dev/bettertripperpod/MountedCompassControls.kt), [MountedCompassSource](../app/src/main/kotlin/dev/bettertripperpod/route/MountedCompassSource.kt), `MagneticSensorFusion` | Preserve parked secured top-edge-forward consent, stable assisted calibration, manual-calibration compatibility, selected source persistence, fresh paired sensor evidence, two-second expiry and session mount confirmation. Link loss revokes mount confirmation before reconnect; reconnect cannot restore it. |
| Appearance | [AppearanceActivity](../app/src/main/kotlin/dev/bettertripperpod/AppearanceActivity.kt), [AppAppearance](../app/src/main/kotlin/dev/bettertripperpod/ui/AppAppearance.kt), `PodDisplayControls` | Keep System/Light/Dark and all four palettes, plus Pod Day/Night/By-local-time selection. Pod appearance must not call application-wide night mode in the shared Maps app. Switching screens refreshes current preferences. Maps keeps its own appearance and route. |
| Diagnostics and previews | [RideDiagnostics](../app/src/main/kotlin/dev/bettertripperpod/diagnostics/RideDiagnostics.kt), `PodConnectionLogActivity`, `MapsProbeActivity`, `PodDisplayPreviewActivity`, `PodSessionPreviewActivity` | Preserve bounded redacted transport/ride timelines, marker/clear actions, source/profile/cue inspection and fake display/session tools. Internal-source diagnostics must expose the new publisher rather than requiring a notification listener. Logs stay private; PINs, addresses, route/destination text and raw frames stay excluded. |
| Custom symbol review | [MapsSettingsActivity](../app/src/main/kotlin/dev/bettertripperpod/MapsSettingsActivity.kt), [CustomMapsSymbols](../app/src/main/kotlin/dev/bettertripperpod/maps/CustomMapsSymbols.kt), `MapsSymbolMapping` | Retain capture/review/save, enable/disable, remove/reset and supported typed maneuver choices. Bind internal symbol identity to the pinned source profile, mirror flag and fresh cue. Recheck offered/current identity and original age on confirmation. Never use a custom mapping to bypass unsupported profile or Pod rendering approval. |
| Next-trip watcher and stopover continuation | [MapsTripOptions](../app/src/main/kotlin/dev/bettertripperpod/MapsTripOptions.kt), `MapsAttachment` | One-shot watch remains explicit and does not enable physical output. Pause at stop withdraws display. Continuation requires user confirmation plus a fresh current-source review; route/process IDs alone are not durable trip consent. |
| Search, share and ordered stops | [MapsLauncher](../app/src/main/kotlin/dev/bettertripperpod/maps/MapsLauncher.kt), [SharedPlaceImport](../app/src/main/kotlin/dev/bettertripperpod/maps/SharedPlaceImport.kt), [RouteEditor](../app/src/main/kotlin/dev/bettertripperpod/ui/RouteEditor.kt) | Search, coordinates, driving/two-wheeler choices and up to eight ordered intermediate stops target the current patched Maps package. Keep bounded `text/plain` share review, reject streams/URI or Intent clip payloads, preserve source/viewport distinctions and require explicit destination use. Do not launch stock Maps by hardcoded package or loop an imported share back into Pod controls. |
| Offline preparation | [OfflinePreparation](../app/src/main/kotlin/dev/bettertripperpod/OfflinePreparation.kt), `MapsLauncher` | Preserve downloaded-area and voice checklist and coordinate-based route handoff. No network/API routing fallback is introduced. Later tests separately establish ongoing offline guidance, a fresh downloaded-area route, voice and physical Pod rendering. |
| Driving test and GPS replay | [RouteTestActivity](../app/src/main/kotlin/dev/bettertripperpod/RouteTestActivity.kt), [MockRouteReplayService](../app/src/main/kotlin/dev/bettertripperpod/route/MockRouteReplayService.kt), replay assets | Preserve simulation and both public traces, mock-provider cleanup, pause/resume/stop and bounded explicit test wake lock. These features remain in debug and release. Mock replay is not enabled merely by opening Maps or receiving presence. |

## Permission, storage and resource boundaries

The embedded Pod needs the same BLE, connected-device/location foreground-service,
notification and companion-presence permissions as the current app. GPS replay
retains its explicit mock-location/special-use service permissions. The presence
service must remain protected by `BIND_COMPANION_DEVICE_SERVICE`; all other Pod
services stay private. Only the reviewed `text/plain` share Activity remains
exported outside that system presence path. No Pod startup provider is imported.

The Maps host already requests background Location and Bluetooth scanning
without `neverForLocation`. Manifest permissions are application-wide, so an
embedded feature cannot claim a separate OS permission sandbox. Preserve
pre-existing Maps permission attributes and add only missing Pod permissions;
do not change Maps scanning semantics by blindly adding the standalone Pod
flag. Pod code must still restrict its own scanning to its selected hardware
workflow and GPS sampling to eligible foreground sessions. This inheritance
is not permission to broaden Pod behavior.

The agreed integrated manifest uses `allowBackup=false` to retain the Pod data
boundary. This disables application backup for the combined Maps app as well;
the former Maps backup agent is not evidence that added Pod files would have
been excluded. Hardware evidence and ride diagnostics already use
`noBackupFilesDir`; preference names and files must not collide with Maps.

Android system processes cannot resolve the payload's `0x80` resources merely
because the app process loaded them. Manifest component labels/themes/icons
must be literal/platform/host-visible values. Notifications and other remote
UI references need bitmap/platform resources where appropriate. Verify launcher
icons, foreground-service notifications/actions, permission dialogs, presence
UI and restored components. Pod contexts must expose the payload loader,
resources and assets while preserving the real host package/UID.

Native `libandroidx.graphics.path.so` remains byte-exact inside the payload.
Preserve each ABI and class/JNI names; renaming the library is not a safe
collision fix. Later runtime checks must exercise actual Compose paths that
load it, child/parent class identity, Parcelable/SavedState restoration, resource
qualifiers and locale/font-scale changes. No successful static archive check
proves these runtime behaviors.

## Automated host gates

[`tools/maps_embedding_inventory.py`](../tools/maps_embedding_inventory.py)
independently reads the actual APK ZIP entries, binary Android manifest,
resource-table package IDs and DEX class definitions/checksums. It inventories
shared feature sources and existing regression suites. Its isolated-payload
contract rejects lost host classes/resources/native libraries/components,
dependency classes merged into root DEX, duplicate class/ZIP entries, resource
package collisions, changed source APK hashes, unsafe component exports,
missing feature permissions/FGS properties, system-visible `0x80` resources,
extra Pod launcher/provider/process and missing or modified replay assets.

[`tools/test_maps_embedding.py`](../tools/test_maps_embedding.py) supplies
synthetic malformed/collision/regression APK fixtures. They are host tests only,
never installation or runtime evidence. Run them and the source inventory with:

```powershell
python -B -m unittest discover -s tools -p test_maps_embedding.py -v
python -B tools/maps_embedding_inventory.py --source
```

The assembler's frozen contract must contain the exact input SHA-256 values,
payload entry, reviewed host modifications, factory and root namespaces:

```json
{
  "schema": 1,
  "mode": "isolated-payload",
  "host_sha256": "<hash of compatibility baseline>",
  "payload_sha256": "<hash of compiled full Pod payload>",
  "payload_entry": "assets/better-tripper-pod/payload.apk",
  "allowed_host_changes": ["AndroidManifest.xml", "classes2.dex", "classes6.dex"],
  "application_factory": "dev.bettertripperpod.host.PodComponentFactory",
  "bootstrap_class_prefixes": ["Ldev/bettertripperpod/host/", "Ldev/bettertripperpod/bridge/"],
  "replaced_components": ["dev.bettertripperpod.maps.MapsNotificationListener"]
}
```

Validate each built variant with `--host`, `--payload`, `--embedded` and
`--contract`. Then compare the integrated APK manifests with `--compare-debug`
and `--compare-release`; feature components, permissions, SDK behavior and
application attributes must match except debuggability. Each payload must use
the shared source and pass the appropriate Kotlin/core tests. Signing and
optimization may differ; feature behavior may not.

When the separately reviewed compatibility baseline already contains
`classes9.dex`, the frozen integration contract explicitly declares
`"helper_dex": "classes10.dex"`. The inspector requires the next root DEX
position, exact preservation of the baseline helper, and all new Pod bootstrap
classes in the declared new DEX. Only actual APK signature metadata is exempt
from byte preservation; `META-INF/services/*` and other runtime metadata remain
protected.

The CI-safe payload check needs no proprietary Maps APK:

```powershell
python -B tools/maps_embedding_inventory.py --payload-debug embedded/build/outputs/apk/debug/embedded-debug.apk --payload-release embedded/build/outputs/apk/release/embedded-release-unsigned.apk
```

It checks the feature component classes and filters, shared permissions, replay
assets, resource package `0x80`, backup boundaries and exact native ABI contents
in both payloads. It also inspects actual declared methods to ensure the public
static `EmbeddedRuntime.install`, `onSnapshot` and `isInterested` reflection
entry points survive optimization. A class name or string reference alone does
not satisfy that contract.

Production changes still require the repository's full unit/lint/build checks,
independent protocol fixtures and existing companion feature-parity tooling.
Add regressions for the internal adapter's stale/OFF/session/review paths and
the shared-process seams discovered during migration. Static presence is only
one gate; a disabled button or unavailable core feature does not satisfy this
inventory.

### Final static package checks recorded on 6 December 2026

The independent inspector passed the frozen debug and release integrated APKs:

| Artifact | SHA-256 |
| --- | --- |
| Integrated debug | `88ca323a80f780f3b50e2fc2cb1a487c3599ea01830b31a52c05aef588249cf9` |
| Integrated release | `8dfaae54664fc8dfa482c0f5e24345e2ff906f8ae7c3481040df79845d03cb20` |
| Frozen debug payload | `b206244e81746a42c264906b13c5a5beb69bdd7901cc49d21d287e38c5d1fb10` |
| Frozen prepared release payload | `54d85bf0c50e9dfb61b54ef267b410ab6d49e756c27e38d4a62e610a4d2e994e` |

Evidence is preserved under `.tooling/maps-rootless/output/` as
`maps-integrated-{debug,release}-final.independent-check.json`, their separate
contracts, `maps-integrated-final.parity.json`, and
`maps-integrated-final.payload-parity.json`. Both host variants retain all Maps
classes/resources/native entries within the reviewed hook contract, add only
the ten host/bridge helper classes, and import ten Pod activities plus three
services. The full payload retains all fourteen original component classes;
the notification listener is intentionally not registered in the Maps host,
where its source role is replaced in process.

Release preparation removes exactly the two generated `assets/dexopt/`
baseline profile assets because installing payload profiles against Maps DEX
would be invalid. The independent
`maps-integrated-release-final.preparation-check.json` verifies the archived
original release payload, prepared hash, exact two removed entries, and all
114 retained entry hashes. No payload DEX, manifest, resource, native library or
feature asset was changed by preparation. These are structural checks, not
claims that the integrated runtime or physical hardware works.

That checkpoint recorded 22 passing static-inspector host regressions and 47
measurement host regressions, including 12 for the full-payload driver.
Its payload idle config freezes the checked debug APK and matched
official-GMS debug baseline. Its hash is
`1d3e930f003ea3d8a17735ff749ff62778d089adc4529cf8ab6c3810689502e9`.

The later **r2** source checkpoint preserves those artifacts and adds independent
checks for debug APK
`82d05fe1c31bd550e427fff23cfe297455f25d70ab13956c7544e409e0c3b643`
and release APK
`d82d12eecab7bd72f6335b98a047884ebb58f64806cfc6f5f86b2edcf5a8d137`.
Both pass their isolated-payload contracts, host-manifest parity, frozen-payload
parity and the release's exact two-profile preparation check. Evidence uses
`maps-integrated-{debug,release}-r2.*`, `maps-integrated-r2.parity.json` and
`maps-integrated-r2.payload-parity.json` under the same output directory.

Read-only source review confirms r2 pending symbol reviews retain their offered
expiry across harmless heartbeat/distance updates, while meaningful changes
and subsequent reversions invalidate them. Continuation review separately
rejects distance changes and preserves the original offered deadline. Ordered
OFF/arrival retires authorization even when stale or preceding a withdrawal
barrier; the explicitly paused intermediate-stop case still requires review.
These source/packaging findings do not establish real routing compatibility.

`integrated-r2-idle-config.json` freezes r2, its independent check and a fixed
60-second premeasurement warmup; SHA-256
`5b0002cba607a62150d031931de045fbcc41e2ab95177f99aa638e469827c628`.
Fifteen focused full-payload measurement tests pass, including frozen-warmup
selection and refusal to pool different warmup profiles. The first earlier
full-payload smoke remains invalid due to support-process disappearance and a
20-second recovery-process CPU-read timeout; its raw data and a separate
diagnosis are preserved. No missing CPU/PSS counters were inferred or omitted
to accept that attempt.

The separate nondebug release r2 idle config has SHA-256
`6b140bc93f29297bd8213bf6de067b7c4350fe1772df0b14586f4c34b0ac3494`
and fixes the same 60-second settling period. It pairs release r2 with the
nondebug official compatibility baseline, preserving the debug configs. It is
prepared evidence infrastructure, not a completed overhead campaign; any
subsequently accepted compatibility-control patch requires fresh matched
baseline/integrated artifacts and a new configuration.

The subsequent **official-services identity r2** checkpoint has separate inputs:

| Artifact | SHA-256 |
| --- | --- |
| Header-only nondebug control | `bab5b2bfdd2d6cfe008857b312a3acfdfad2d545a898d9046168d3eeab71dd6d` |
| Matched debug control | `545a1009c697bceba1acd25a7727f1041ee309c14eb30b66b6d34f5ff477008a` |
| Integrated debug identity r2 | `607488f4cd028f64c7eae487c299b1ec6308ad1e6f5a0f334d8388f9b837bba1` |
| Integrated release identity r2 | `73a0909bbba05192cd8e6c64c7bc1a910886680a9f1e1be4d925f021d7ccd582` |

Independent inspection confirms the control modifies only `classes4.dex` and
`classes6.dex`, adds exactly the compiled `RequestIdentity` helper as
`classes9.dex`, and preserves the manifest, resources, native libraries and all
5,493 other nonsignature entries. The source-reviewed method comparator was
independently recompiled and replayed: all 58,826 original classes and 316,685
original methods remain, with twelve reviewed header invokes replaced by twelve
local bridges. The only semantic comparator normalizations are omitted static
values interpreted as typed DEX defaults, and identical protected try ranges
grouped while preserving exception-handler order. No arbitrary instruction,
debug or exception-range differences are ignored.

The matching debug baseline changes only `application android:debuggable=true`;
all 5,495 other nonsignature entries are identical. Both full identity r2 builds
pass the isolated-payload contract and host/payload parity. The control helper
remains byte-identical in `classes9.dex`; ten Pod helpers are added in
`classes10.dex`. An independent replay confirms all 58 methods of the six
identity producer classes plus helper, including the twelve header bridges,
remain unchanged after Pod assembly. These checks add no MicroG dependency,
PackageManager interception, new keys or hosted routing.

Reports are preserved as `official-identity-control-a9592a0f.independent-check.json`,
`official-identity-lab-baseline-r2.independent-check.json`,
`official-identity-control-a9592a0f-method-audit/*`, and
`maps-integrated-{debug,release}-identity-r2.*` in the output directory.
The static inspector now has 24 passing regressions. The prepared matched
release idle config is `integrated-release-identity-r2-idle-config.json`, SHA-256
`4881a7baaa5f0250bf1fd1950a36019e0a3a89835f9b0c6425f7f02873695913`,
with the same fixed 60-second warmup. Prior configs and rejected measurements
remain intact. Successful static composition is separate from runtime,
navigation-consent and resource-comparison acceptance.

The **identity r3** checkpoint is separately archived. Debug APK SHA-256 is
`6b6ef29139ccbe7eaa263bb0775252c7bce74e0f1a64145a88911ab68a5660f1`;
release is
`60f5d88902a99c8afc03392ba783bc0545018c8bb12bca1d35987b4e9ca0cabe`.
Independent contracts retain all 58,827 identity-baseline classes, its exact
`classes9.dex`, and add sixteen Pod helpers in `classes10.dex`. Host and payload
debug/release parity pass. The release original/prepared proof verifies only
the two generated ART profile assets were removed; all 114 retained entries
are byte-identical. The `.contract.json`, `.independent-check.json`,
`.preparation-check.json` and parity reports remain beside these APKs.

This checkpoint adds a guarded, once-per-process native idle observation using
only already-existing manager objects. It does not initialize a provider or
refresh cached active guidance. A native callback attempt invalidates a pending
idle observation; queue ordering, identities and OFF state are rechecked before
publication. Sink failure blocks retry until a real native OFF callback.
Explicit Stop can restore Compass after an already accepted intermediate-stop
OFF without changing its timestamp or sequence; unknown, blocked and active
sources remain rejected. These static/host checks do not resolve the separate
native publisher invocation-versus-commit ordering finding or prove real
navigation correctness.

The subsequent **identity r4** host correction preserves those same payload
bytes. Debug APK SHA-256 is
`136534750d79a95915c3443e36a9728666fba9648205e1e8b0a0a9f190f9c51e`;
release is
`c953ca0f0d6975436ec859b500e33c2bb16fac4a9fc5a7810d82c1a149826498`.
The publisher now submits the original runnable to the original executor and
then captures the accepted state, under one shared lock, using the observation
time recorded before submission. The pinned executor is one-worker FIFO and
does not run the task inline or wait for it. A rejected submission appends a
withdrawal after prior queued terminal history and invalidates idle eligibility;
it never publishes the rejected state. The original exception is preserved.
The source argument and exact original DEX executor evidence are documented in
[`PUBLISHER_ORDER.md`](../tools/maps_embed/PUBLISHER_ORDER.md).

An independently compiled emitted-DEX audit verifies all 58,827 original
identity-baseline classes and 316,700 methods in both r4 APKs: only the exact
application initializer and reviewed publisher register-save/dispatch edits
are allowed. Twenty isolated Pod helper classes occupy `classes10.dex`.
All other original method metadata, fields, instructions, debug items and
protected ranges compare equal under the previously reviewed DEX semantic
normalizations. The old r3 prefix-capture artifact fails this new contract as a
negative control. Structural contracts, host/payload parity and the unchanged
release preparation proof also pass. Reports are the separate
`maps-integrated-{debug,release}-identity-r4.*` artifacts; r3 remains archived.
The production host boundaries have 41 idle-bootstrap and 22 dispatch assertions
in the discoverable tests. These checks fix the static ordering finding but do
not substitute for live guidance acceptance.

## Emulator gate after implementation is complete

Only once every inventory row has a concrete integrated path and host checks
pass, resume the guarded `BetterTripperRootlessLab / emulator-5560` user-image
validation. Test all Activity/service paths in both variants, share import,
themes without changing Maps, configuration/process recreation, permission loss,
fake-transport safety, GPS/magnetic simulation, diagnostics and assets/native
loading. Use the emulator only; no physical-phone installation or Pod writes.

Then establish current/following guidance with the screen off, both reroute
forms, arrival/cancellation, stale/reordered data, source death and restart.
Compare online routing/traffic and voice with stock Maps using the existing
Google Play services first. The clone's navigation-data notice was explicitly
left pending earlier; implementation work does not resolve that choice. Do not
accept it or infer consent from elapsed time.

Run the full matched resource series only after runtime compatibility passes.
Include official Play services, TTS and any active fallback service in a fixed
deduplicated UID union. Separate launch, steady navigation and idle results;
preserve failed/missing trials and observer cost. The earlier stock-only
70-second measurement is a driver check, not the overhead of this full payload.
Historical Frida evidence remains historical and must not validate this build.

While navigation consent stays pending, the separately prepared
`.tooling/maps-rootless/measurement/run_payload_series.py` can compare
**nonnavigation screen-off idle** after implementation/loader acceptance. Its
new schema-4 conditions are pinned stock Maps, integrated Maps with Pod UI
unopened in a fresh process, and the same integrated APK after opening the real
Pod MainActivity. The official identity compatibility base remains a separately
checked assembly input, not the measurement reference. Each condition occurs
three times at balanced order positions, with a
70-second measured window. The driver uses only launcher intents and read-only
activity diagnostics, refuses navigation mode, and never attaches or arms Pod.
Its report includes deduplicated support UID CPU/PSS and observer costs. It
cannot substitute for the still-pending routing, voice, screen-off real-guidance
or physical battery tests. The earlier preview driver/configs and archived
stock measurement remain intact and are not used as full-payload acceptance.

The prepared `integrated-release-identity-r3-stock-idle-config.json` has SHA-256
`dcaf8f2f1fe42ff034c59d25a5cc38f0ff2b253efecec322e130521b5efa2f67`.
It fixes 60-second warmup and requires available source, explicit Maps idle and
positive sequence in the Pod-open condition before and after measurement.
Twenty-four focused host tests cover strict idle, dynamic stock/clone targets,
the constant support UID union, opposing Maps process exclusion, and refusal
to combine incompatible campaigns. The prior schema-3 configs retain their
compatibility-clone reference and weaker source scope; they cannot establish
total overhead versus stock. For schema 4, stock-to-integrated differences
include the compatibility changes and passive bootstrap, while closed-to-open
differences isolate the additional observed cost of opening Pod. Preserved
account/cache/notice state and startup CPU/energy remain explicit limitations.

The r3 measurement config is superseded before any full campaign. The separate
final r4 config is `integrated-release-identity-r4-stock-idle-config.json`,
SHA-256 `069f231725090218d94698cbe43af92528ca9033ddb272d95284f9d3bad78715`.
It preserves the strict idle requirement, stock reference, support UID union
and 60-second warmup while pinning the audited r4 release. After the current
runtime gates, the full first 70-second stock trial can serve as the actual
target-switching/sampling check; no additional 20-second smoke is required.
The driver stops on a failed trial and retains its evidence. No comparative
conclusion is emitted before all nine trials pass. A source/config change
requires a fresh campaign with matching archived inputs.

The first r4 resource attempt stopped after its valid stock baseline because
trial 02 observed both stock and integrated Maps processes. Its CPU/PSS counters
are complete, with eight asleep samples and no sampling errors, but it fails
the required process-isolation contract. The retained logs identify a queued
stock `SystemJobService` starting 119 ms after force-stop and 5.448 seconds
before the clone's main process, supporting a setup job race rather than a
clone-runtime trigger in this occurrence. No stock counters were removed.
The amended driver adds one setup-only stop of all experiment packages after
install/hash verification and before the selected launcher; support services
and measured windows remain untouched. Its SHA-256 is
`aaa8e51aa110cd74abfa87f3f7f26e0c29b8d3ab1385a5b6b344b396ec56fbb2`.
All 59 measurement tests pass, including a stateful regression that the archived
old driver fails. The replacement campaign passed all nine trials under the
unchanged r4 config. See the [integration record](maps-full-integration.md) for
the idle results and limits. The rejected attempt remains preserved.

## Following-arrow software completion after the r4 checkpoint

The frozen r4 artifacts and their idle measurement campaign predate the new
following-arrow transport changes. They do not validate or measure this later
source. R5 passed shared unit tests, both variants' lint and build checks, and
292 debug emulator assertions using synthetic guidance with zero hardware commands.

The typed navigation command carries an optional following maneuver. Its
default remains blank, and the INITIAL profile rejects every non-null following
field. PARKED_DISPLAY encodes the documented small-slot candidate in byte 7;
keep/exit use `2B`/`2C`, independently of the corresponding large-slot selectors.
The synthetic CRC fixtures are software checks, not captured rendering evidence.

The live transport receives one current/following publication, requires matching
original observation age, and rechecks source authorization, selected-peer
evidence and the entire command before submission. Following expiry or revocation
blanks that slot while retaining eligible main guidance; reconnect and watchdog
refresh cannot renew either observation. Rerouting, source loss and terminal
events still withdraw or replace the complete pair.

Physical small-slot evidence uses a separate version-3 bitmask. Existing
version-1/2 records grant no small-slot approval. A remembered, confirmed parked
connection can submit a fixed large-straight/75-metre/day sample with a selected
small glyph; a successful callback only enables a rider review. That review is
bound to the current sample and connection, and reselecting, pausing or losing
the connection invalidates it. Neither slot's evidence approves the other.
Build, variant parity, and the synthetic emulator checks passed. Actual parked
rendering on the selected Pod remains a separate gate.

## Physical acceptance after emulator completion

An ARM-compatible release is built and independently checked. The user authorized
APK installation on the connected phone. Use the parked hardware checklist for actual selected-peer
pairing, rendering approval for each used glyph/slot, reconnect/ignition,
native-clock recovery, GPS bag/pocket behavior, secured magnetic calibration,
voice/headset routing and paired power measurements. Hardware following-arrow
rendering and true battery drain remain separate evidence requirements. Keep
bottom-line additions deferred.
