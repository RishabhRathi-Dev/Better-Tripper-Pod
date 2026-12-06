# Rootless integrated Maps prototype: 6 December 2026 continuation

This records new unrooted work after the [architecture handoff](patched-maps-handoff.md).
The agreed product is unchanged: Pod functionality belongs inside patched Maps.
At this earlier checkpoint the Kotlin application's full feature set had not
been migrated. The subsequent [full integration record](maps-full-integration.md)
and [acceptance inventory](maps-integration-acceptance.md) supersede that status.

## Official Google Play services control

Built from the original SHA-pinned Google-signed Maps 11.129.0103 APK. The new
package is `app.bettertripper.android.apps.maps`. The initial control changes only
the manifest: package identity, its owned authorities/permissions, removal of
shared UID, and application label. All eight DEX files, native libraries, assets
and resources remain byte-identical. It retains official Google Play services
routes and does not change request identity headers or add a routing API.

The normal baseline is `.tooling/maps-rootless/packaging/output/official-maps-baseline.apk`,
SHA-256 `3bc9b52c1cc301b8e6ca4ccbc2f89f17a9c8ef5b84e1e6a1a00bdc03d3958826`.
The separate comparison baseline adds only `debuggable=true` to match the research
bridge: `official-maps-lab-baseline.apk`, SHA-256
`8f910e9a172a3ba4af28b968691d93663c96fb16d492122ccebc004931921679`.
Both remain x86_64 emulator artifacts, signed with the existing ignored lab key.

The first control installed and reached Maps' normal sign-in/navigation onboarding
on `BetterTripperRootlessLab`, serial `emulator-5560`, Android 15 Google Play **user**
image with shell UID 2000. Optional sign-in was skipped. It was then stopped with
the navigation-data notice unaccepted. Automatic approval review rejected the
Dismiss tap as a potential privacy/telemetry consent decision; the user explicitly
chose **Leave notice pending**. No preference copying, bypass, or alternative
consent acceptance was performed. Clone navigation testing must remain pending.

The startup log includes `GservicesPersistence` denying the clone access to the
device ID. This does not establish a location, search, routing, or traffic failure.
No demonstrated unresolved compatibility issue currently justifies MicroG.
The old MicroG clone remains preserved as historical build evidence.

## In-process prototype

The compiled bridge now calls an embedded consumer directly. It adds a native Pod
button to Maps and opens a platform Activity in the same package/process. It uses
no standalone receiver, AndroidX/Compose/resource merge, location polling, extra
foreground service, wake lock, Frida, or BLE transport. The diagnostic service is
private, non-sticky, and uses Maps' process lifetime; external lab Activity commands
require Android's privileged DUMP permission.

The final UI-tested APK is
`.tooling/maps-rootless/output/maps-rootless-official-embedded-ui-final.apk`,
SHA-256 `bfa1b6a61e4312af2a10ceb9800d3fcf6f49e933f250f4b548a6b6e745448cb2`.
Its sibling provenance records source hashes. Only `classes2.dex` and
`classes6.dex` are patched; `classes9.dex` adds 22 helper classes without
colliding with the original 58,826. All 5,089 resource/native/asset entries checked
by the bridge builder are unchanged. Earlier builds are preserved separately.

Atomic current/following snapshots retain their original monotonic observation
time. The bounded policy rejects stale/future/reordered/retired-session data and
unavailable states. Review added explicit observation arming, a terminal latch
against guidance after OFF/arrival, and a pre-arm timestamp barrier. Stop and
process restart stay disarmed. The prototype's pair validity is structural
diagnostic eligibility, never physical-output authorization. A destination without
a following step is unavailable under this initial all-or-nothing pair policy.

The UI explicitly identifies pairing, BLE, Compass and other production controls
as not yet integrated. No companion Activity is launched. The current production
Kotlin source, protocol allowlist, secondary-slot restrictions, GPS-default Compass,
mount authorization and debug/release feature parity remain unchanged.

## Runtime evidence and remaining gates

Stock Maps calculated the public San Francisco route, rendered roads and alternate
routes, and advanced from the right turn at Lawton Street (100 ft / 30 m) to the
left turn at 47th Avenue (0.3 mi / 483 m) across a 24.5-second screen-off replay.
The power dump reported Asleep. Stock logs show TTS binding, synthesis and delivered
audio frames; this is playback-path evidence, not an audible voice comparison.

| Check | Status |
| --- | --- |
| Exact rootless emulator/AVD/user-image/UID guard | Passed before device operations |
| Official-services baseline installation/startup | Passed to onboarding; navigation notice left pending |
| Clone location, map rendering, search, online routing and traffic | Not validated after onboarding |
| Embedded in-process consumer and entry point | Pod Activity opens inside clone; Observe/button, private service dump, Stop and inactive restart checked; Maps overlay button still awaits navigation/onboarding validation |
| Screen-off pair advancement, both reroute paths, arrival/cancellation | New rootless capture pending; historical Frida captures do not count |
| Stale/reordered/future/terminal input | Host parser/reducer regressions; runtime guidance pending |
| Source death/restart | Force-stop/restart clears observation; no active-guidance source-death claim |
| Stock-versus-clone voice | Pending; no audible or headset equivalence claim |
| Three-condition matched CPU/PSS/support-service series | Stock-only full-window driver check passed; matched comparison pending clone navigation |
| Current feature migration and secondary-arrow Pod rendering | Not complete; no physical Pod writes authorized in this phase |
| ARM phone APK | Not prepared; emulator acceptance gate remains unmet |

The measurement driver now uses embedded diagnostics, includes official GMS and
TTS plus installed legacy support/experiment packages in a fixed UID union, and
deduplicates shared UIDs. Unused experiment packages must stay stopped. It verifies
APK hashes, process continuity, original observation timestamps, replay/sample
timing, screen state and observer errors. Full windows remain 70 seconds with
eight samples and a 60-second replay at offsets 5–65 seconds, in three
counterbalanced repetitions per condition. Separate idle windows and startup
launch timing are supported. Launch duration is not startup CPU or energy.

Emulator CPU and PSS cannot establish battery drain, mAh or battery-life percentages.
Support process churn and observer time remain visible; a missing counter stays
unavailable. No comparative overhead result should be quoted until the matched
series passes.

The stock-only check accepted one 70.00044-second window with all eight samples
asleep and 61 timely GPS fixes (maximum delivery lateness 35.70 ms). The observed
Maps/GMS/TTS UID union used 5,250 ms of CPU, or **75.00 ms/s**, with **628.32 MiB**
median simultaneous PSS (sample range 611.91–697.65 MiB). Stock Maps accounted for
42.43 ms/s, GMS for 26.43 ms/s and TTS for 6.14 ms/s. Whole-system busy CPU was
149.57 ms/s, including unrelated Android and observer work. No clone, old receiver
or MicroG processes appeared in that window. These are single-run baseline
observations, not integration deltas. The report explicitly contains eight missing
trials and no comparisons.

The observer issued 173 ADB operations over setup/sample/final collection, with
9.103 seconds summed command wall time, plus 61 GPS commands. Resource sample
collection took 0.896–1.351 seconds. Observer wall time is not observer CPU cost.
The original configuration and source hashes are archived alongside that run.

Runtime controls testing exposed a separate issue: a warm `am start -W` could
report intent delivery without applying the Pod command. Explicit Android
`singleTop` delivery made both Start and Stop take effect; the manifest and host
controls now use it and measurement checks command readiness. UI inspection also
found status-bar overlap; the Pod Activity now applies platform system-bar/cutout
insets. Those checks do not require accepting the pending Maps notice.

Host validation passed four binary-manifest tests, 20 guidance-policy scenarios,
three consumer-store scenarios and 35 measurement/replay/report tests, including
command-readiness regressions added after the runtime finding. The final APK also
passed a Pod-only cold-start, warm-rearm/new-epoch and confirmed-service-Stop test
on the guarded emulator (`validation/final-command-readiness.json`). Its initial
and stopped screens both report INACTIVE and hardware output unavailable.
Signature, 16 KB alignment, helper class collision, manifest protection and
resource integrity checks passed. No production source changed, so the full
production Android build/test suite was not rerun for these ignored prototypes
and documentation changes.

## Local sources and evidence

All research files below remain ignored by Git and require this same checkout.

- `.tooling/maps-rootless/packaging/official-README.md`: exact changes, builds,
  binary-manifest tests and provenance.
- `.tooling/maps-rootless/embedded/README.md`: consumer, UI, service, tests and
  observation lifecycle.
- `.tooling/maps-rootless/bridge/build_bridge.py`: pinned DEX injection/signing.
- `.tooling/maps-rootless/measurement/README.md`: frozen configuration, host tests,
  stock-only check and pending comparison commands.
- `.tooling/maps-rootless/measurement/stock-smoke-summary.json` and
  `stock-smoke-analysis.md`: accepted stock-only run and explicit limitations.
- `.tooling/maps-rootless/measurement/official-final-series-config.json`: the
  final APK's frozen future comparison configuration; earlier configurations and
  stock-smoke source snapshots are preserved.
- `.tooling/maps-rootless/validate_lab.py`: parent-owned guarded evidence helper.
- `.tooling/maps-rootless/validation/`: XML/screenshots, power state and startup logs.

Continue with the user-selected notice state intact. Complete unaffected host/UI
checks, retain their exact artifact hashes, and do not label the prototype as the
finished integrated product. Production migration follows the handoff's feature
and safety requirements after emulator acceptance. The lab emulator was stopped
after validation. No physical phone was selected, no Pod writes occurred, and no
ARM phone APK was prepared.
