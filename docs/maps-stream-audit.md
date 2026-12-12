# End-to-end guidance audit, 12 December 2026

**Later r10 physical report:** the rider confirmed that r10's bench arrows
rendered, but Maps guidance and stationary idle Compass did not. See the
[first-cue and stationary Compass follow-up](r10-stationary-ride-followup.md)
for the supplied timeline, diagnosis and subsequent changes. The audit below
records the earlier validation state.

The reported physical failure was **r7**, with only the Pod clock visible and no
navigation arrow. The rider has **not tested r9 on the Pod**. This audit does not
relabel r9 as a failed build or claim to have reproduced the physical fault.

The audit follows native Maps dispatch, current/following extraction, the host
loader and inbox, parsing and symbol registration, attachment and expiry, the
service's atomic guidance collection, selected-Pod eligibility, packet encoding,
GATT scheduling, callbacks, reconnect and screen-off refresh.

## Confirmed defects and corrections

| Boundary | Finding | Correction and evidence |
| --- | --- | --- |
| Native visibility | Raw rerouting or off-route flags could suppress a turn that Maps itself still shows. | Call Maps' actual `bdmr.b` banner predicate and retain raw diagnostic flags. Actual native-object fixtures compare Maps, the bridge and the consumer. |
| Native symbols | Nullable driving side became the string `"null"`; the parser rejected an otherwise usable ordinary or destination step. | Emit JSON null. Native constructors, artwork resolver, extraction and consumer pass both-slot cases. Roundabouts still require rotation/exit evidence. |
| Attachment inbox | An event received before Attach but processed afterward could leave the older cue authorized. | Admit ordered queued input at the attachment boundary, retain its original expiry, and require authorization to match the latest usable cue. Reproduced before the fix; regression cases cover changed turns, withdrawal and expiry. |
| Display refresh | Handler timers can stop during CPU suspension. The production transport host runner reproduced 6,020 ms without display refresh while the cue remained fresh. | A bounded partial wake lease covers real-link setup, accepted writes and eligible live display refresh. Idle, scan, retry, withdrawal and stop release it. Each acquisition has a 15-second platform fallback. |
| Extraction recovery | Duplicate comparison could survive a withdrawal and briefly suppress an identical recovered cue. | Reset duplicate state on capture failure/overflow. This small change has compilation and control-flow review, not a direct runtime regression. |

The first four are demonstrated software defects or scheduling weaknesses. None
alone is established as the cause of the rider's r7 clock-only observation.

## What the earlier tests did and did not establish

The earlier full instrumentation injected handmade JSON through `PodHost.publish`
and drained after individual events. Native dispatch checks used OFF state.
Those checks exercised the consumer and UI but bypassed active native extraction.
The count of passing assertions did not prove a working real direction stream.

The new stream harness instead launches a fixed public route in the actual
patched Maps app and records real native publications while the emulator receives
public GPS fixtures. Optional debug attachment records current and following
consumer cues. It does not publish synthetic guidance, create hardware evidence,
or call a Bluetooth transport. Detached native fixtures are labeled separately.

The rootless Android 15 user emulator reached navigation after its normal location
permission. No navigation-data notice was shown or dismissed in this audit. The
earlier recorded choice to leave that notice pending was not bypassed.

## Observed validation

- Preserved r9 release, live GPS 0–250 m: actual Pod UI showed Left in 505 m and
  following Destination, with all 32 defaults registered.
- Preserved r9 debug, 190-second real route observation: 176 sampled publications,
  Right/Left → Left/Right → Left/Destination → Destination/blank progression,
  zero capture errors and zero dropped publications. Brief unavailable periods
  occurred at departure and native negative-distance transitions.
- R10 native-object check: 11 constructed guidance scenarios plus unchanged-live-
  graph assertion passed, using Maps' real constructors, `rmn.g`, `bdmr.b` and the
  production extraction/parser/reducer. Twenty-four total harness assertions
  include emulator/hardware guards.
- R10 real detour, 190-second observation with screen switched off partway:
  177 publications, all 177 source/consumer sequences matched; six distinct
  native steps, actual reroute withdrawal and recovery under the same attachment,
  arrival retiring both slots. No capture errors, dropped publications or checked
  age/eligibility violations. The naturally observed reroutes were suppressing;
  background-reroute visibility was tested by the separate native-object cases.
- Core: 86 unit tests. Each app/embedded debug/release suite: 243 tests. Final
  Source/Parser review matrices were rerun separately (57 passing tests).
- All four Android lint checks and APK assemblies passed. General Python tests:
  52; embedding tooling tests: 17. The production transport host runner passed
  102 checks against explicit Android/GATT/power fakes.
- Independent debug, release and ARM packaging checks and payload parity passed.
  Maps resources/native code are preserved; all variants use the same payload
  source and the existing signing identity.
- R10 debug instrumentation: 316 synthetic guidance/lifecycle/expiry assertions
  passed. Minified release: 146 UI/component assertions passed, including the
  visible default-symbol catalog. Both reported zero hardware commands. These
  counts are separate from the real navigation and native-object checks above.
- Minified r10 release also recorded 65 actual native publications with zero
  extraction errors/drops. Using its visible Attach control, the release UI
  showed Right in 68 m / following Left. After the bounded observer finished
  and the route was resumed, it showed Left in 457 m / following Destination.
  These are direct UI observations, not private consumer reflection. Captures:
  `audit-r10-release-right.png` and `audit-r10-release-left-verified.png`.

Full transcripts, source hashes and immutable APK provenance are retained under
`.tooling/maps-rootless/validation`, `instrumentation` and `output`. The native
stream analyzer is `tools/maps_embed/tests_harness/summarize_stream.py`.

Stream sampling can miss brief intermediate publications; source and consumer
are checked together only when their sequence numbers match. Consumer-only
expiry is covered separately by the scheduled-expiry instrumentation. Emulator
screen-off operation does not establish OEM Doze behavior, physical Bluetooth
delivery, Pod rendering, or wake-lease battery cost.

## Candidate and remaining acceptance

R10 ARM64 artifact:
`.tooling/maps-rootless/output/maps-integrated-release-identity-r10-arm64.apk`
(109,478,423 bytes), SHA-256
`86d63c41519d54ebbe13b0295d5bad02fa20a9fc8b5f805c235b2f0abb89142c`.

The 32 default icons remain automatically registered for both slots. Pod stays
inside Maps to retain the native upcoming turn. Saved corrections remain separate
from the defaults. Updating uses the same package/signing identity; newer Maps
versions still need a reviewed native adapter. See [Maps updates](maps-updates.md).

This is a software-validated candidate, not physical acceptance. Use the
[embedded phone/Pod checklist](phone-pod-checklist.md) to establish the first
physical current/following pair, sustained locked-phone refresh and recovery.
Capture the adjacent feed, arrows, eligibility, submitted-write and completed-
write rows if the Pod remains on its clock. An Android write callback does not
prove the Pod displayed the packet.

Unsupported departure semantics and unknown numeric distance still withhold
guidance. Negative distance is not changed to zero. Valid later turns recover
automatically within the same attachment. The known live route test does not
cover every road layout, numbered roundabout or device firmware.
