# Embedded synthetic acceptance harness

This separate framework-only instrumentation APK runs inside the pinned patched Maps process. It uses the existing private payload class loader and actual `PodHost.publish` → `EmbeddedRuntime` → `MapsAttachment` path. It adds no production test receiver, exported service, or external command API.

The default `full` mode checks original observation age, passive versus explicit attachment, explicit symbol review, independent following availability, deadline withdrawal, direct and announced reroutes, intermediate stop and reviewed continuation, arrival, OFF/cancellation, late data after termination, and Stop. Instrumentation turns the emulator screen off for a synthetic callback and real deadline expiration, then restores it. This exercises a running in-process consumer during screen-off, not native Maps navigation or prolonged Doze. It asserts that no remembered verified Pod, active hardware service, or armed output exists before and after these checks. Bluetooth connect and scan permissions must both be denied. Mapping files are backed up and restored exactly; temporary synthetic observations end disarmed. No Bluetooth, mock location, network, Maps route creation, or consent interaction is requested.

Both modes launch and recreate all ten production Activities, checking saved-state restoration, the actual component factory, class loader and payload resources. They load both bundled replay assets through the wrapped AssetManager and initialize the existing graphics JNI class through the payload loader. The latter proves native library loading; Android 15 normally uses the platform path iterator, so it does not claim that the older native path iterator rendered a screen.

The full mode first opens normal Maps and its actual Pod entry, verifies authoritative idle and waits for the one-shot bootstrap to settle. It then supplies an explicitly oversized message to the public payload façade, exercising its existing consumer-loss path without resetting private fields. While Main remains resumed and the trip stays IDLE, both the readiness StateFlow and the actual Compose Attach button must change from unavailable to available after a fresh synthetic publication. That publication ages for 31.25 real seconds before attachment, proving stale input is not refreshed. The harness holds symbol and continuation reviews across semantic heartbeats and verifies an ordered OFF that predates a malformed-data withdrawal still ends authorization. After a paused stop receives OFF, explicit Stop must restore known idle eligibility while keeping hardware output disarmed and cancelling next-trip watching. Both modes open an incoming public-place text share, verify the review dialog and cancel it without opening a route.

The full debug mode also reads the real atomic `MapsAttachment.podGuidance`
publication and checks both slots and their original 30-second deadline across
review, direct replacement, rerouting, following absence and actual scheduled
expiry. It constructs a separate, memory-only `PodMirrorWriteState` with test
approval predicates and encodes its commands through the real `PodCodec`.
These checks cover independent small-slot approval, byte 7 blank by default,
whole-pair replacement, revocation, source-identity withdrawal and expiry.
They also verify native unreadable-following markers, mode-2 extraction errors,
and recovery after 25 seconds of active rerouting using a detached production
reducer with synthetic monotonic times. The live source owner clock is unchanged.
They instantiate no transport or service and neither read nor save fake
hardware approval. They prove software selection/encoding only, not physical
small-arrow rendering, Bluetooth delivery or day/night equivalence. This
private-class reflection remains confined to full debug mode; release
`ui-only` behavior and production APIs are unchanged.

`-e mode ui-only` supports the unchanged minified release payload. It uses only the kept public host/facade, Android APIs and manifest component names; it skips private production reflection, synthetic guidance and mapping-file mutations. It requires absent stored hardware evidence and remembered-device files, denied Bluetooth permissions and no running hardware service. It checks release UI/runtime compatibility without claiming release synthetic guidance coverage or adding test-specific keep rules.

`-e mode connection-startup-acceptance` is a separate debug-only, cold-process check.
With Bluetooth denied and no hardware evidence, normal Maps first leaves the Pod
payload unloaded when the startup hint is OFF, then loads it through the real host
resume callback when that boolean hint is ON. The exact Maps Activity must reach
payload visibility tracking. Actual Stop must preserve the hint and suppress the
same session through recreation; backgrounding and opening Maps again must restore
foreground eligibility. The complete original startup preference map, including
absent keys, is restored in `finally`. No hardware record, association, permission,
route or Pod control screen is created. This proves loader-hint and lifecycle
integration, not verified-Pod switch persistence or physical Bluetooth reconnection.
Run it separately after the operator stops the target process; it refuses an
already-loaded payload and uses private debug state only for assertions.

`-e mode native-state-inspect` is a separate read-only research mode. It launches the normal Maps Activity without a destination, reads only already-cached fields along `jsr.d → byii.a → jqj.aG → byja.c → bcpt.a`, then opens the existing Pod entry and repeats the read. Exact class checks stop at absent/uninitialized caches. It never invokes a native provider, manufactures a source event, injects GPS, starts navigation or dismisses a consent/permission dialog. The report records cache classes/presence, native mode and guided/free-state presence booleans only, plus read timing and identity consistency. Those observations do not themselves authorize Compass or establish safe event ordering.

`-e mode native-off-acceptance` uses that same real cold-Maps path, then verifies the installed host's OFF bootstrap through Pod's existing protected Activity dump. It checks authoritative idle availability across more than 30 seconds with the screen off and after normal Activity recreation. Publication sequence and native callback counters must stay unchanged: this mode does not publish, poll a provider, or supply synthetic guidance. It remains separate from the explicitly injected consumer-loss and guidance fixtures in `full` mode. This is idle-state acceptance, not real turn delivery, prolonged Doze, GPS course quality, or Bluetooth output validation.

`-e mode native-dispatch-acceptance` is explicitly synthetic, not read-only. After normal Maps → Pod reaches authoritative idle, two concurrent callers pass the exact already-cached native OFF object to the existing `bcpt.b` method. This exercises the compiled `bcpt.e` executor-call replacement using Maps' own original runnable and executor. A marker on that executor proves both original tasks drained; callback, error, drop, coalescing and publication counters plus Pod's protected dump verify delivery. The cached manager/state must remain OFF with the original object identity, and no hardware service may start. No active guidance, route object, GPS input, provider initialization or consent interaction is created. This mode checks the native dispatch call site's runtime linkage; it does not substitute for real navigation validation or the separate dispatcher ordering tests.

`-e mode native-stream-audit` opens the fixed public Sunset route and samples
real `PodHost.latest` publications for `-e seconds 120` (10..600 seconds). It
does not publish a synthetic event or dismiss notices. Before and after the
stream, the same denied-Bluetooth, absent-evidence and absent-service guards
apply. Optional `-e attach true` uses the existing attachment through debug
payload reflection, reports both consumer slots, and stops attachment at the
end. With `-e attach next` the debug harness opens Maps and Pod controls, requests
a preview while idle, and invokes the destination action. It checks that the
request survives launch and observes automatic attachment without manually
attaching. Run this path with `python tools/driving_test.py --serial emulator-5560 --next-trip`.
Release payloads support the default read-only observation mode.

Each sampled publication is retained as a `native_stream_sample` status line.
The final report contains bounded summary counts. `summarize_stream.py` reads
the saved transcript, reports matching source/consumer sequence counts and
checks age/eligibility only on matched samples. This is sampling, not a lossless
capture: brief intermediate states and consumer-only expiry may be missed.
Two guided publications establish that navigation was observed; evaluate the
reported duration, cue progression and gaps separately for a sustained run.

With a debug payload containing the audited bridge, `-e nativeFixtures true`
additionally runs detached actual-native-object cases once a guided graph is
cached. The report labels these separately from real stream samples. The
fixtures use Maps' own constructors, artwork resolver and banner predicate,
then invoke the actual production extraction/parser/reducer; they never
publish their constructed graph. See
[`NATIVE_GUIDANCE_SEMANTICS.md`](../NATIVE_GUIDANCE_SEMANTICS.md) for exact
semantics, retained-source evidence and validation limits.

Build from the checkout with:

```powershell
python tools/maps_embed/tests_harness/build.py --output .tooling/maps-rootless/output/maps-embedded-acceptance-tests.apk
```

The builder never contacts a device and refuses to overwrite an existing output. It compiles against the local Android framework, signs with the existing lab key, and records source hashes, APK hash, signature and manifest evidence. The target APK must be signed with that same lab key.

Only the guarded emulator operator may install/run it. First reverify `BetterTripperRootlessLab` / `emulator-5560`, Google Play Android 15 user image and UID 2000 shell; never select a physical device. Then use the explicit serial for the usual `am instrument -w dev.bettertripperpod.embeddedtest/.EmbeddedAcceptance` command, or insert `-e mode ui-only` for release. The harness additionally refuses non-emulator hardware, non-user builds, another target package/version, an initially noninteractive screen, granted Bluetooth permissions, or remembered hardware evidence. A failed initial guard does not modify mapping files or launch Activities.

Each assertion is emitted as instrumentation status. The final `report` bundle contains structured JSON, and the `stream` ends with `EMBEDDED_ACCEPTANCE PASS` or `FAIL`. Preserve the complete output and the exact target/test APK hashes. A crash or missing final report is a failure. Rootless guidance delivery, screen-off navigation, traffic, voice and stock-Maps comparisons require separate real navigation validation; passing synthetic tests provides no evidence for those behaviors.

The full debug run also checks the Ride diagnostics recording switch, disabled
marker behavior, persisted OFF after activity recreation, retained report text and
export/clear controls while paused, and recording after resuming. It snapshots the
original preference (including the absent-key default), persisted report/atomic
backup files and in-memory rows, pauses unrelated harness logging, and restores all
of them through the diagnostics worker during cleanup. No document export or
clipboard write is performed. Release UI-only checks the saved/default switch and
marker state across recreation without changing diagnostic history; private buffer
reflection is restricted to the debug run.

The bench checks also verify that the parked native-clock Night/standard actions
and their pre-display connection explanation are visible and disabled without a
remembered ready Pod. Full debug mode previews all four pending/completed labels
using detached presentation state, preserves the actual disconnected/evidence
flags, and restores the original state. It never presses either action, grants
Bluetooth access or submits a clock packet. These assertions cover UI wording and
availability only; a completed label does not prove a physical clock appearance.

R17 full debug checks seed legacy Pod Day/Night overrides and phone
Light/Dark/System overrides, then exercise the production preference loaders.
They require the obsolete keys to disappear while preserving palettes and
unrelated Compass/source/alignment settings. The phone cases reset only the
lazy preference cache to exercise startup loading; no sensor, service, mount
confirmation or remembered-device record is created. Both original preference
maps and the in-memory phone cache/state are restored before other checks and
again during final cleanup. Debug and release UI checks verify automatic
appearance text, retained palette choices and absence of ongoing manual
brightness selectors. Existing parked diagnostic Day/Night and native-clock
test controls remain separate. These checks do not establish a physical Pod
clock schedule or timed rendering on hardware.

`SettingsPersistenceAcceptance` is a separate debug-only instrumentation entry.
Run `-e phase seed`, externally force-stop the target, then `-e phase verify`;
always force-stop again and run `-e phase restore` in the operator's cleanup.
All phases require the pinned Google SDK-phone user emulator, denied Bluetooth
permissions and absent remembered Pod records/services. Seed and verify also
require a cold payload, and verify rejects the seed PID. No Activity, heading
source, hardware connection or route is started.

Before seeding, it durably stores the exact typed maps for `pod-display`,
`appearance`, `ride-diagnostics` and `connection-startup` in private no-backup
`embedded-settings-persistence-backup.json`. An existing backup blocks a new
seed. Production setters save idle magnetic Compass, a four-field alignment,
Amber and recording OFF; only the nonauthorizing loader boolean is set directly.
Writes and the diagnostic worker are drained. Verification checks persistence,
automatic appearance and loss of the detached in-memory mount assertion after
process death. Diagnostic file hashes must remain unchanged; unfinished log
atomic-file recovery blocks seeding. Restore does not load the payload, restores
the complete original maps including absent keys, and removes only its own
backup after successful checks. Keep that backup on any restoration failure.

The normal UI pass also opens the real calibration dialog without a connected
Pod, selects every forward edge in landscape, and checks the portrait layout.
It never checks the secured-mount consent or saves calibration. Screenshots
wait for the window animation to settle and are written to the target app's
external files directory as `calibration-*.png`. The focused
`-e mode calibration-ui-only` mode repeats just these UI checks. Original
Compass preferences and requested orientation are restored on exit.
