# Maps and Pod connection walkthrough

> **Historical review.** This record compares the earlier notification adapter
> with the in-process Maps source. Only the latter supplies live guidance today.
> For current setup and permissions, see the [implementation](implementation.md)
> and [phone checklist](phone-pod-checklist.md).

Reviewed on 2026-12-06 against the shared debug/release implementation. This is a walkthrough of authorization, state, deadlines, and failure paths, backed by the named regression suites. Physical firmware behavior remains subject to the acceptance checks in [Pod transport](pod-transport.md).

The following-arrow paths and named new tests below are source additions after
the frozen r4 APKs. They have not yet been built or executed at this update;
see the [full integration record](maps-full-integration.md) for subsequent test
and artifact status. R4's synthetic/native-idle results do not validate them.

```mermaid
flowchart LR
    Maps[Google Maps] --> Listener[Standalone notification listener]
    Maps --> Publisher[Embedded in-process publisher]
    Listener --> Attachment[Bounded parsing and Maps attachment]
    Publisher --> Attachment
    Attachment --> Session[Fresh typed guidance and trip generation]
    Session --> Service[Separately armed Pod service]
    Setup[Selected Pod and remembered setup] --> Transport
    Service --> Transport[Serialized BLE transport]
    Transport --> Guard[Phase, peer, generation, frame and pacing checks]
    Guard --> Pod[Selected Pod characteristic]
    Maps --> Audio[Maps-controlled voice and alerts]
```

Notification access, a Maps attachment, a Pod connection, and enabled Pod output are separate states. A notification cannot connect a Pod. A connected Pod cannot send a maneuver merely because its bytes are known. Google Maps keeps control of navigation, audio, and route changes.

The embedded source replaces notification access with in-process source readiness,
without changing the separate attachment, connection and output grants. It delivers
one current/following pair; the standalone notification path still has no following
input. `MapsPodGuidance.pairedFollowing` requires an attachment and current cue
whose deadline matches the following cue's original observation plus the guidance
lifetime, rejecting negative/overflowing or mismatched boundaries. The serialized
transport rechecks the entire snapshot and each required semantic and physical
approval before a write. A changed/expired/revoked following cue replaces or blanks
only byte `7` while the main cue remains eligible; loss of the main cue withdraws
the display. Secondary distance and bottom-line fields stay blank.

## Maps lifecycle

| Scenario | Traced behavior | Regression coverage |
| --- | --- | --- |
| Attach current trip | Require Notification access, a connected listener, and exactly one bounded current-user Maps navigation source. An unreadable or old cue may keep an attachment waiting with no display. | `MapsTripSessionTest`, recorded-profile tests |
| New or repeated cue | Profile/bitmap interpretation and a valid positive step distance produce typed guidance. Publication age converts to monotonic time; known publications retain their original age or rejection across clock corrections, source changes, and reviews. Future timestamps cannot block genuinely newer input. | `MapsPostClockTest`, distance/profile tests |
| Out-of-order callback | An older publication is discarded before it can replace pending work, change capture order, or clear a newer cue. A genuinely expired current publication still clears guidance. | Two added `MapsPostClockTest` regressions |
| Background parsing | One worker processes one snapshot with at most one latest pending snapshot. A result must still match the attachment generation, source, and capture order. Removal, Stop, or rearm prevents an old result from publishing. | Session capture-order and generation tests; live replay |
| Unreadable, removed, expired, or disconnected | Withdraw the desired turn. A 30-second guidance deadline is never renewed by Pod refresh. Removal/listener loss enters bounded recovery; removal alone is not arrival. | Session expiry/removal/recovery tests; arrival and cancellation replay |
| Next-trip watcher | Explicit one-shot consent requires no active navigation. The actual snapshot must still match the newly observed source and post-arm freshness before consent is consumed. It never enables physical output. | `MapsPostClockTest` watcher cases |
| Stops and continuation | An explicit pause clears the turn and retains the generation. Continuation rechecks source, profile, bitmap, maneuver, distance, and freshness after the rider confirms the same trip. A reused notification key is insufficient. | `MapsContinuationReviewTest`, session continuity tests |
| Custom correction | Bind approval to profile and bitmap identity. Disable/remove/reset invalidates the current cue. A custom correction cannot grant built-in fixture approval or Pod rendering capability. | `MapsSymbolMappingTest`, `TargetMapsApprovalTest`, hardware-record tests |
| Approval and continuation freshness | Fixed-cue, custom-symbol, and continuation reviews share source-scoped publication history. The offered review keeps its monotonic observation time; confirmation rechecks it and the current snapshot without renewing either age. Reviewing the tracked guiding/waiting source also invalidates older parser work: rejected timestamps withdraw synchronously, and fresh snapshots enter the bounded parser without granting approval. | `MapsPostClockTest`, `MapsReviewSnapshotTest`, `MapsContinuationReviewTest` |
| Shared place while editing a route | Invalid shares and failed Maps handoffs show a dismissible message above either screen. Dismissal preserves the route editor and its draft; using a valid place explicitly returns to the editable destination. | `DestinationViewModelTest`; emulator UI smoke check |
| Permissions and Stop | Revocation denies final output eligibility and clears the attachment. Stop clears pending work and watcher consent. Restart begins disarmed. | Session/approval tests and live Stop/reattach replay |

## Pod lifecycle

| Scenario | Traced behavior | Regression coverage |
| --- | --- | --- |
| First use | Select one physical peer, verify the GATT profile, and submit only the rider's current PIN. Pairing stays provisional until physical confirmation; PINs are never replayed. Only the original daytime baseline evidence samples can precede remembered setup. | Write-scope, sample-phase, and hardware-record tests |
| Remembered connection | Discover fresh GATT resources, then resume, local 24-hour clock, two pings, and settle. Completion and minimum spacing govern progression; ordinary connection success alone is not READY. | Session/setup and write-scope tests |
| Arm output | Require the current Maps generation, a ready remembered peer, permission, accepted Maps semantics, and that peer's rendering approval for the exact maneuver. Recheck at submission. | Hardware-record, approval, mirror-write, codec, and guard tests |
| Optional following output | Require an atomic same-original-age pair, current semantic approvals and separate small-slot evidence. Recheck the complete pair at dispatch; a following-only change replaces the desired frame, and expiry/revocation blanks the small slot without suppressing valid main guidance. | Added `MapsPodGuidanceTest`, following authorization cases in `EmbeddedMapsSourceTest`, `PodFollowingWriteStateTest`, `FollowingNavigationTest`; execution status in the integration record |
| Small-slot parked confirmation | A remembered visible bench sends fixed large straight/75 m Day plus the typed following candidate. Only the exact completed sample/link token can record a separate small-slot bit; no large-slot grant, old-record migration grant, or first-use bypass. Stop, pause, reselection and new link invalidate the token. | Added `PodBenchFollowingSampleTest`, hardware-record and first-use policy cases; physical rendering remains open |
| Concurrent writes | One operation is in flight; display data replaces older unsent data. Apply the 200 ms floor, phase gaps, and 2.5-second callback deadline. A callback from an old GATT instance cannot complete a replacement connection's write. | `PodBenchWriteScopeTest`, `PodConnectionPolicyTest` |
| Owner stalls | If both the accepted-write deadline and setup deadline have expired, handle the accepted-write timeout first so an eligible remembered session recovers. Scheduler and callback entry share the same rule. | Added timeout-precedence regression |
| Link loss and reconnect | Close the failed generation, discard queued frames, and retry only the same eligible peer with bounded scans/backoff. Fresh discovery/setup is mandatory; only currently eligible guidance may return. Policy violations, permission loss, and Stop terminate recovery. | Connection-policy, backoff, and mirror-write tests |
| Magnetic confirmation on reconnect | Every non-ready or bench link state revokes the old mount assertion before state publication. Returning to READY cannot recreate it; the rider confirms the secured mount again. GPS session eligibility remains independent of mount confirmation. | `MountedCompassConfirmationTest` reconnect and bench cases |
| Bench/navigation handoff | Preserve the same verified ready link and the original scope of an in-flight write, while clearing the old mode's desired display. Expanded/library/night samples require remembered setup. | Write-scope, reference-screen, and phase tests |
| System association | Suspend application discovery/retries while the system picker owns discovery. Token validation rejects late results after Stop or Forget. Presence is a separately authorized clock-only start, not Maps or sensor authorization. | Association request and presence tests |
| Idle Compass and clock | Navigation and uncertain/paused Maps states suppress Compass. GPS needs reliable moving course; fixed-mount magnetic mode needs calibration and session confirmation. Clock requests coalesce and defer after any display submission until a fresh remembered setup. | Display-policy, mounted-compass, clock-policy tests |
| Source selection and magnetic readings | GPS is the default for bag/pocket use; explicit source choices persist. Optional magnetic mode tries magnetic rotation, geomagnetic rotation, and checked magnetometer/accelerometer fusion in that order without Location. Stale, poorly synchronized, unreliable, or physically implausible samples withdraw heading. Raw fusion does not claim numeric angular accuracy. | `PodCompassPreferenceTest`, `MagneticSensorFusionTest`, `MountedCompassTest`; Android Compass-policy check |
| Assisted calibration | A parked, secured, top-edge-forward confirmation and a stable window enable saving without a typed heading. Save rechecks consent, stability and freshness. Pausing or deselecting drops consent and samples; failures and movement drop the window. Existing manual calibration storage remains readable. | `AssistedMountCalibrationTest`; Android UI checks |
| Carry mode | GPS course ignores saved mount calibration and phone orientation; switching revokes mount confirmation. Precise Location and reliable movement remain mandatory. Stopping or losing reliable course withdraws the display rather than replaying a magnetic or GPS heading. | `CarriedCompassTest`; Android Compass-policy calibration fixtures |
| Mount confirmation and sensor failure | Confirmation rechecks the live ready connection and resumed controls. Disconnect and Stop revoke it. Exhausted sensor startup requires explicit Retry; transient quality failures retain sampling. Calibration reports asynchronous terminal failure and can retry when reopened. | `MountedCompassConfirmationTest`, `CompassSamplingStateTest`; calibration callback walkthrough |
| Changed Compass sector | An accepted sector or appearance change makes the latest frame due promptly, subject to the same 200 ms write floor. Hysteresis and unchanged readings retain the two-second refresh; withdrawal and Maps takeover clear the Compass comparison. | `PodCompassRefreshTest` |
| Stop/Forget | Revoke transport ownership before withdrawing sources, because source callbacks can synchronously drive transport work. Clear timers, recovery, output, and sensor consent; Forget also clears identity/evidence. | Teardown reentrancy regression and live Stop checks |

## Repeated review cycle

The follow-up passes found clock-age reuse through rejected or superseded publications and through confirmation paths that recalculated wall-clock age. The fixes preserve publication evidence across those paths and across replacement sources. They also fixed hidden share errors while the route editor was open. Independent reviewers then rechecked the changed Maps entry points, timestamp policy, BLE lifecycle, and protocol boundaries. The final logical pass identified no further concrete defects in those reviewed flows; this does not establish physical Pod compatibility.

The subsequent flow review found three more concrete state problems: a magnetic mount assertion surviving physical reconnect inside a running service; old controls instances retaining source/toggle/appearance or calibration state after another instance changed it; and a stale custom-symbol toggle overwriting a newer reviewed maneuver. Link-state revocation, resume-time preference reads before source start, and a key-based update of only the current mapping's enabled flag address these paths. Protocol checks continue to use both pinned inspiration implementations, including the India implementation branch.

Clock history is bounded: each source retains 64 exact publication stamps, up to eight conservative ranges for retired timestamps, and up to eight prior clock-epoch spans. Up to eight source identities are retained without eviction; another source requires an explicit new attachment or Stop/reset. This prevents bounded-memory cleanup from silently assigning an old cue a new age.

A known older publication cannot replace a newer cue even after a clock correction. An unseen timestamp overlapping a prior epoch's observed span withdraws guidance because `postTime` alone cannot distinguish a delayed old cue from a new one. Compacted retired-range interiors use the same rule; their exact known endpoints remain obsolete.

Withdrawal records a rejected current publication and its monotonic receipt time: neither a preceding duplicate nor unseen queued evidence older than the withdrawal can restore the previous turn. Known current duplicates retain their original age and do not prematurely close the new-epoch window. Unambiguous fresh posts outside the excluded ranges remain eligible after a clock correction. The rider can wait for such input or explicitly reattach.

## Correctness and quality per unit of work

Performance decisions preserve update semantics, freshness, authorization, and protocol deadlines. Deterministic regressions quantify avoidable work without claiming a measured battery percentage:

| Workload | Work avoided | Behavior retained |
| --- | --- | --- |
| Eight navigation cues in the same encoded 100 m distance bin | One initial Pod screen instead of eight early identical writes | Newest raw guidance/deadline, approvals, appearance changes, two-second watchdog refresh, and prompt real screen changes within completion-plus-200 ms pacing |
| A queued Maps cue expires before its decoder starts | Zero bitmap/profile decodes for that cue | Original observation age and stale withdrawal; a decoder that overruns the deadline is still rejected afterward |
| Twelve posts while paused at a confirmed stop | Zero unconfirmed bitmap/profile decodes | Publication-clock history and source removal tracking; explicit continuation rechecks fresh snapshots and the original age |
| Hidden route simulation screen | No 150 ms UI polling while below RESUMED | The monotonic playback clock catches up on return; instrumentation-driven simulation and real Maps/BLE services remain active under their own contracts |

The live session preview intentionally continues to model Maps events while Maps is foreground; suppressing that work would change its diagnostic evidence. Live ride GPS and magnetic subscriptions still run only for eligible idle Compass; explicit calibration and diagnostic previews have their own visible-session lifetimes. BLE keeps its required refresh/keepalive deadlines, and retry scan timing remains unchanged. Real energy use, sensor interference, and physical rendering latency require a paired phone/Pod measurement.

## Lint decisions

Retained contexts now have `Application` types, making their process lifetime explicit without suppressing leak warnings. Other changes use KTX for asynchronous preference edits and bitmap allocation, remove unused strings, use count labels that remain grammatical at zero/one/many, and give value-returning composables lowercase names. Explicit annotation targets remove the Kotlin migration warnings.

Three application `UseKtx` exceptions remain documented at synchronous preference operations: fixed-fixture approval, custom-symbol approval, and mock-provider ownership. The emulator Compass-policy check also checks synchronous preference restoration. AndroidX `edit(commit = true)` discards `commit()`'s Boolean result; these paths must detect a failed disk write. They retain explicit commits rather than weakening failure handling. There is no project-wide lint suppression or lint baseline. `warningsAsErrors` enforces all remaining warnings for both variants of the app and embedded payload.

The shared [lint configuration](../lint.xml) treats only SDK, build-tool and dependency update notices (`OldTargetApi`, `AndroidGradlePluginVersion`, `GradleDependency`, and `NewerVersionAvailable`) as informational. These checks depend on installed SDKs or live repository metadata, so new releases can otherwise break an unchanged, pinned build. Notices remain visible in the full CI text reports; version upgrades require separate compatibility testing. API compatibility, target SDK expiration, security, and all other lint checks retain their existing severity.

The [upstream comparison](upstream-comparison.md) records what transfers from the original projects and what differs because those projects run inside Waze. Build, emulator, and physical evidence are kept separate in the [implementation acceptance guide](implementation.md).
