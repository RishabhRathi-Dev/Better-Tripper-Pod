# Better Tripper Pod security and hardware safety

The Pod code uses the BLE link for one selected Tripper Pod's approved display and clock functions. Every write passes the same local allowlist and session checks in debug and release; neither has an arbitrary-byte console. The protocol comes from interoperability observations and firmware behavior varies. Claim compatibility only for operations and configurations that pass the physical checks below. The [roadmap](feature-roadmap.md) separates implemented features from outstanding evidence. Following-arrow changes described here postdate the frozen r4 APKs and are not validated by their results; see the [full integration record](maps-full-integration.md) for current build/test status.

## App and data security

| Boundary | Required control |
| --- | --- |
| App entry points | The exported launcher opens the UI and accepts only bounded text shares for an explicit destination-draft review. Ignore incoming command, device, and frame extras. Start scanning, pairing, and physical mirroring through explicit user actions. Opening a Maps search disarms the previous trip and one-shot watcher. **Attach current Maps trip** validates an active snapshot; **Attach next Maps trip** explicitly arms one local attachment and never starts BLE or enables output. The session service and internal receivers stay private. Stop uses an explicit immutable `PendingIntent` and ends only the companion session. |
| Permissions and integrations | Both manifests contain BLE, optional precise/coarse Location for GPS Compass, foreground-service, companion-presence, notification, and explicit mock-route testing permissions. They contain no INTERNET, audio, microphone, accessibility, broad package query, or background Location permission. Search uses a package-targeted Maps intent. `POST_NOTIFICATIONS` is only for silent session status. Inspect both merged manifests and dependency components. Preserve Maps audio focus, routing, volume, speech, alerts, and notifications. |
| Maps input | Treat notification text, images, layouts, and keys as untrusted data. Accept observations only from the OS-delivered Google Maps package and a verified notification layout. Apply limits before conversion, then emit typed maneuver and distance hints. Never invoke actions found in a Maps notification, deserialize arbitrary objects, or accept an instruction to write or reconnect from a notification. The [Maps adapter guide](maps-adapter.md) specifies the extraction limits and failure behavior. |
| Data retention | Store the chosen Pod identity, rendering approvals, profile-scoped custom symbol digests/maneuvers, mount calibration, and necessary preferences in private storage; never persist sampled headings or raw notification images. Exclude device identity and presence authorization from cloud backup and device transfer via backup rules, or place them in `noBackupFilesDir`. Keep PINs, search text, destination drafts, route observations, and compass samples in memory and out of `rememberSaveable`, `SavedStateHandle`, logs, crash reports, and analytics. Clear the PIN field on submit, cancel, or leaving the pairing flow. Forget Pod clears the remembered selection and stops its reconnects. No telemetry or accounts are needed. |
| Appearance | Use bundled app palettes and typed local settings. Resolve saved theme and appearance IDs against a fixed list and fall back to the default for an unknown entry. Palette changes never reach the transport. The Pod day/night preference can set byte `6` to `00` or `01` only on an otherwise eligible screen through the normal write guard. Saving the setting in clock mode or while disconnected sends no BLE frame. |
| Build and diagnostics | Pin dependencies and the wrapper, enforce dependency verification, and keep signing material out of source/logs. Both builds expose the same private diagnostics, bench, simulation, and GPS replay controls. Fixtures and route observations are in memory by default. Exports require explicit local action and redaction of identifiers, PINs, addresses, and route text. CI checks both APKs for matching features, protected components, permissions, and replay assets. |

[Android security checklist](https://developer.android.com/privacy-and-security/security-tips) · [Pending intent protection](https://developer.android.com/privacy-and-security/risks/pending-intent) · [Android backup rules](https://developer.android.com/identity/data/autobackup) · [Gradle dependency verification](https://docs.gradle.org/current/userguide/dependency_verification.html)

### Destination import and deferred API search

The launcher accepts `ACTION_SEND` with `text/plain`, validates at most 4,096 characters, and shows a destination review before populating an editable in-memory draft. It rejects unsupported schemes/hosts, ambiguous destinations, invalid explicit destination fields, attachments, and URI/intent ClipData. Viewport coordinates are not treated as destinations. An opaque allowlisted Maps link can be opened only by a separate user action. There is no URL expansion, redirect following, or file/content URI read. Receiving a share never changes the active mirror or triggers BLE. [Android Sharesheet input](https://developer.android.com/develop/ui/compose/sharing/receive) · [Maps adapter guide](maps-adapter.md)

In-app Google Places autocomplete would introduce network access and an API key for a billing-enabled Google Cloud project. Review data sent with search requests, eligible app signing certificates, API and application restrictions, billing, and changes to the merged manifest before enabling it. Keep the Maps-first flow available without that configuration. [Google Places SDK usage and billing](https://developers.google.com/maps/documentation/places/android-sdk/usage-and-billing) · [Google Maps Platform API security](https://developers.google.com/maps/api-security-best-practices)

## BLE trust and pairing

- Show only supported Tripper Pod candidates and ask the user to select the physical unit while parked. Match the selected or explicitly remembered device and the verified service and characteristic on each connection. If identity changes or the discovered profile differs, stop and require selection in the app. Never reconnect to a different device solely because it advertises `RE_DISP`.
- The name, address, UUIDs, and CRC help select a device and check framing. They are not proof of its identity. The PIN is the observed Pod application exchange. A successful Android write callback does not prove PIN acceptance or link encryption. Where the target Pod supports authenticated, encrypted bonding without breaking interoperability, verify it on the bench and require it for that profile. Record when transport security is unverified. Do not implement a custom cipher or send dummy credentials to bypass a pairing error.
- For first use, require the user to read the PIN on the physical display. Submit it only while the selected Pod is awaiting it. Never automatically retry, cache, replay, or log a PIN. After a failed attempt or timeout, require a user action to retry in a new pairing phase. Mark readiness as provisional until a verified device response or a user-confirmed setup cue observed on the physical display establishes acceptance. Establish that cue on the bench before relying on it. Remember the device for resume only after confirmation. A provisional session cannot send navigation frames to confirm itself.
- Keep the phone's GATT server scoped to the active transport session and do not advertise. Check the peer and connection generation, service and characteristic, offset, preparation mode, and a small supported payload bound before inspecting inbound data. Reply only as the GATT request requires. Reject unsupported requests and treat unknown payloads as opaque. Do not use inbound data as a relay, to trigger writes, or as proof of pairing without verified semantics.

The companion cannot add security that the Pod firmware does not support. Keep sensitive data off the link beyond the minimum PIN and display values needed for interoperability. [Android BLE security guidance](https://developer.android.com/develop/connectivity/bluetooth/ble/ble-overview)

## Opt-in presence-based reconnect

Closed-app auto-connect is a separate opt-in for the one confirmed Pod. Use Android's Companion Device Manager association and its system-bound service. Accept a presence callback as a trigger for one bounded connection attempt only when the current local opt-in and association match. Apply the same peer, profile, generation, and operation checks as in a visible session. A presence-triggered link defaults to native clock readiness. The auto-connect grant does not authorize launching Maps, arming mirroring, prompting for a PIN, or starting location. Keep visible-app connection available when the background path is unavailable.

User Stop cancels active attempts and suppresses automatic restart for the current visible app session and current presence indication, while preserving saved connection preferences. A later app opening or departure/appearance cycle can reconnect when its saved preference remains enabled. Disabling ignition auto-connect removes local authorization before unregistering presence observation. Forget Pod also removes this app's association and local identity. Handle Bluetooth off, permission revocation, device identity changes, and force-stop as loss of eligibility. Verify that late presence callbacks cannot reopen a stopped session. Use the supported Android background start path and avoid periodic app scans. [Android BLE background guidance](https://developer.android.com/develop/connectivity/bluetooth/ble/background) · [CompanionDeviceService](https://developer.android.com/reference/android/companion/CompanionDeviceService)

## Allowlisted Pod operations

Use typed operations internally. The codec builds the 20-byte frame and the BLE transport owns the sole call to `BluetoothGatt.writeCharacteristic`. Immediately before that call, recheck that the active user session, connection generation, selected peer, characteristic, compatibility profile, and operation phase agree. Validate the exact command layout, lengths, zero padding or reserved constants, value ranges, and CRC. A byte-valid frame for the wrong phase or capability remains forbidden. Reject failures locally before they reach Android's BLE stack.

| Allowed operation | State and payload rules |
| --- | --- |
| Show PIN `21 01` | Once in an explicit first-use pairing attempt for the selected device after profile discovery. All remaining payload bytes zero. |
| PIN submit `20` | One user-submitted value while awaiting the on-screen PIN. Enforce the verified profile's exact length within the one-to-six-digit wire field. Royal Enfield documents six digits. Encode as ASCII, preserve leading zeros, and zero-fill unused positions. |
| Resume `21 00` | Once per connection initialization for an explicitly remembered device. All remaining payload bytes zero. |
| Clock `50` | In remembered setup, or a coalesced manual/phone-time-change request on a ready remembered link before any display frame has been submitted on that connection. After a screen, defer to the next remembered setup; clearing desired guidance alone does not prove native clock mode. Bench sync requires visible controls. Use local hour `0..23`, minute `0..59`, and zero unused bytes. |
| Keepalive `03 00` | During the observed pairing, initialization, or ready phase on the active link. Zero padding. Use the idle timer and documented setup sequence. Do not queue pings behind multiple pending operations. |
| Navigation `10 11` | Requires a ready, verified peer, explicit guidance arming and valid current guidance. Embedded Maps allows the 32 typed maneuvers by default in both slots. The standalone app requires per-maneuver rendering confirmation. Read distance unsigned big-endian: unit `01` allows `0..999`, unit `02` allows `10..65535` tenths of a kilometre. Unknown distance cannot become zero. Byte `6` is `00` or `01`. Byte `7` is an independently eligible following selector or `FF`. Its small keep/exit selectors are `2B`/`2C`. Bytes `8..9` are `FF FF`, byte `10` is `41`, the bottom line is `FF FF FF`, and bytes `14..17` are zero. |

The initial codec capability profile rejects every non-null following maneuver.
The broader typed display profile alone does not authorize physical output:
the current/following pair must be from the same original-age boundary and still
current at dispatch, with recognized or reviewed Maps semantics for both cues.
Bench results remain separate for the selected peer and slot. The embedded
defaults do not create evidence records or qualify a new peer. Revoking either cue's
mapping cannot be bypassed by a cached preview. Following-only loss or expiry
blanks byte `7` while retaining eligible main guidance; main-cue loss withdraws
the whole display. Standalone notifications do not supply following data.

Version-3 hardware records keep separate main and following maneuver masks.
Version-1/2 records migrate with no following approvals. The explicit remembered
bench sample shows large straight/75 m in Day mode and the selected small
candidate. Confirmation is bound to the exact completed sample and current
link, and cannot approve the large straight glyph. An old confirmation fails
after reselection, pause, Stop or reconnect. Small evidence requires existing
main evidence for the same peer and cannot create initial setup eligibility.
Neither mask proves night rendering; no target small-slot rendering has been
established by the source changes.

The broader protocol tables are reference material. They do not authorize extra operations. No firmware, DFU, factory reset, memory access, vendor diagnostic commands, characteristic probing writes, raw GATT console, or guessed icons. The only normal GATT write target is the selected Pod's verified characteristic. Bench samples share the selected-link, phase, and pacing checks in both variants. After remembered setup, the visible bench can send fixed typed library samples and the two night references below on explicit request. Their allowlist requires the complete frame, including the CRC.

| Parked reference screen | Exact allowed frame |
| --- | --- |
| Left at 167 m in night mode | `10 11 14 00 A7 01 01 FF FF FF 41 FF FF FF 00 00 00 00 A4 9E` |
| Southeast Compass in night mode | `10 11 41 00 00 00 01 FF 00 00 00 FF FF FF 70 00 00 00 CE D1` |

Leaving the visible bench clears samples. Library frames and night reference frames cannot qualify a glyph for mirroring.

The parked build uses one foreground service and one transport for bench and
navigation. An explicit switch can transfer display control on the same ready,
verified remembered link. Clear the former mode's pending display and let a
submitted operation finish under its original write scope. Recheck the new
mode and its normal eligibility gates before its first write. Stop ends the
shared connection and cancels recovery. Selecting another Pod requires a new
session.

Enable a new live capability only after reviewing its exact fields, adding positive and rejection fixtures, and observing the behavior on the target Pod. Evidence for one available icon does not extend to other icons or to both icon slots. Additional symbols require verified Maps signals and Pod renderings. A numbered roundabout also needs a known direction family and an exit from 1 to 9. Unknown or conflicting values cannot become a different maneuver. Radar, experimental screens, secondary distance and bottom-line extras remain disabled until their individual sources and layouts are verified.

Live Compass is a separate typed operation available in both builds. Visible controls authorize it for the current ready remembered session and verified Maps-idle state. GPS is the default for bag/pocket use and requires precise Location and a fresh reliable moving course (true north). Optional mounted mode requires reliable magnetic orientation, a saved mount alignment, and explicit confirmation that the mount remains unchanged for this session; samples expire after two seconds. Assisted calibration requires a parked, secured phone with its top edge pointing forward and a stable sample window; **Save and start Compass** also confirms that mount for the current ready ride session; it does not infer arbitrary phone-to-bike alignment or remove magnetic interference. Previously saved manual alignments remain valid. Magnetic mode does not need Location or invent a GPS course while stationary. Select GPS before putting the phone in a bag/pocket; freely moving phone sensors cannot preserve bike heading. Link loss, pending navigation, unreadable guidance, rerouting, and stopovers suspend sampling. Radio retry within the same remembered-Pod session preserves the magnetic mount assertion, but resumes output only after readiness and a fresh matching sample; scan, connection, and write guards remain pinned to that session's verified Pod identity. Terminal connection failure and service/session shutdown revoke the assertion. Stop, bench mode, source change, required permission loss, or disabling Compass revokes session authorization. Ignition presence alone starts neither source. No background Location permission is requested. Day/night is a profile capability for typed navigation and Compass; validate its rendering separately on the target Pod.
Live manual and time-change clock requests use the clock-phase guard above.

## Keep traffic and recovery bounded

- Keep one GATT operation in flight, one replaceable pending screen frame, and a finite setup sequence. Apply both a minimum send interval and the setup phase gaps. As a conservative starting setting for bench tests, use at least 200 ms between writes, including consecutive setup pings. Use the longer phase gap where applicable. Refresh an active display about every 2 s. Tune against measured target hardware behavior before release. Cap input separately so notification churn cannot increase BLE throughput. Never use packet bursts to catch up.
- Clear pending screen frames when guidance is stale or invalid, the user stops, a required permission is revoked, or a new session starts. Do not send a guessed clock, loading, or blank command to clear the display. Route end may let the Pod's watchdog close the link, with a bounded reconnect to clock mode while the user session is still active. User Stop cancels reconnect entirely.
- A transient listener disconnect invalidates guidance, with reconciliation allowed only during the same armed mirror when Notification access is still granted. Verified Notification access revocation during mirroring disarms Maps and stops outgoing navigation. Keep the eligible Pod link in clock mode. Nearby devices permission loss stops BLE immediately. Denial of `POST_NOTIFICATIONS` affects the app's own notification visibility and does not revoke mirroring. In GPS Compass mode, loss of its precise Location grant stops sampling and screen refresh. Fall back to the native clock path on an otherwise eligible connection.
- Treat invalid outbound frames, unexpected profile changes, and broken write ordering as faults. Discard pending writes and close the link. For a previously ready session, recover only the same peer using bounded scan windows and increasing delays up to 60 seconds. Stop immediately on required BLE permission loss, a user stop, or a policy validation failure. Exit the physical test if the unit shows an unexpected screen, unstable power, heat, or a reset.

## Checks before support is claimed

| Check | Evidence to collect |
| --- | --- |
| Offline codec and write guard | Exercise bad lengths, reserved bytes, CRCs, unsupported commands, out-of-range fields, wrong phase or characteristic, wrong peer, stale generations, and permission revocation. Assert the fake GATT transport receives **zero** writes for every rejected operation. Test that valid data from Maps produces only the approved navigation layout. |
| Fake transport and flood tests | Run malformed notification, malformed frame, and timing or callback tests against parsing, the guard, and test doubles. Verify bounded memory, write rate, setup order, expiry, retries, and no replay after reconnect or Stop. Never intentionally send malformed or unknown frames to a real Pod. |
| Physical Tripper Pod | While parked, exercise selected-device setup with the PIN shown on the display, normal known frames, lock screen, an ignition cycle, link loss, route end, and return to the native clock. Simulate incorrect PINs in the fake transport. Run a steady session at the intended production rate. Check that there are no unexplained resets or display artifacts and normal Pod operation resumes after disconnect. Record the phone OS, Pod model and firmware when known, operation, and observed outcome. |
| Later capabilities | Test each new command, field, icon slot, and theme bit only in its approved screen and phase. Test compass suppression during navigation and loss of heading, zero appearance writes in clock mode, and no unauthorized reconnect after Stop, Forget Pod, or permission revocation. Compare Maps audio before and after enabling the companion and each new shared-device behavior. |
| Release review | Check both merged manifests/APKs for feature parity, backup exclusions, private diagnostics, protected system services, log privacy, and dependency verification. Every diagnostic write must use the same typed guard; raw writes remain unavailable. Claim compatibility only for configurations and commands tested. Record unverified firmware and operations explicitly. |

The hardware test gate is still pending. Byte-level golden vectors establish framing only. The physical test establishes observed operation under the tested workload, with the app's allowlist and failure handling limiting what can reach the Pod.
