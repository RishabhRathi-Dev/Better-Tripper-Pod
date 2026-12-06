# Better Tripper Pod security and hardware safety

The companion uses the BLE link for the selected Tripper Pod's approved display and clock functions. Every write must pass a local allowlist and session check. Remove the ability to send arbitrary bytes, even in debug builds. The protocol comes from interoperability observations and firmware behavior varies, so no app-side check can guarantee harmless behavior on every unit. Release only the operations and device configurations that pass the bench checks below. The initial build covers one selected Pod and one user-started connection session. The [roadmap](feature-roadmap.md) keeps that single-Pod scope. Its later features require separate review before expanding the initial allowlist, lifecycle, or Android permissions.

## App and data security

| Boundary | Required control |
| --- | --- |
| App entry points | The exported launcher opens the UI. Ignore incoming command, destination, device, and frame extras. Start scanning, pairing, and mirroring through explicit user actions in the visible app. Opening a Maps search for a new trip leaves the companion disarmed. **Attach current Maps trip** checks an active notification snapshot before arming. The system-bound listener supplies ongoing observations to the armed session. A notification callback cannot start a mirror or a Pod connection. The session service and any internal receivers stay private. Use an explicit, immutable `PendingIntent` for Stop. It can stop only the companion session. |
| Permissions and integrations | Request Nearby devices and user-granted Notification access only when needed. `POST_NOTIFICATIONS` is for the app's own silent status notification. Direct place search to the installed Google Maps app through a package-targeted intent. Keep network, location, broad package queries, audio, mic, accessibility, and unrelated permissions out of the initial release manifest. Inspect the merged manifest, including permissions and exported components introduced by dependencies. Preserve Maps' audio focus, output, volume, speech, and alerts. Do not invoke listener controls that alter notification effects or dismiss Maps notifications. |
| Maps input | Treat notification text, images, layouts, and keys as untrusted data. Accept observations only from the OS-delivered Google Maps package and a verified notification layout. Apply limits before conversion, then emit typed maneuver and distance hints. Never invoke actions found in a Maps notification, deserialize arbitrary objects, or accept an instruction to write or reconnect from a notification. The [Maps adapter guide](maps-adapter.md) specifies the extraction limits and failure behavior. |
| Data retention | Store only the chosen Pod identity and necessary preferences in private storage. Exclude device identity and any later presence authorization from cloud backup and device transfer via backup rules, or place them in `noBackupFilesDir`. Keep PINs, search text, destination drafts, route observations, and any later compass samples in memory and out of `rememberSaveable`, `SavedStateHandle`, logs, crash reports, and analytics. Clear the PIN field on submit, cancel, or leaving the pairing flow. Forget Pod clears the remembered selection and stops its reconnects. No telemetry or accounts are needed. |
| Appearance | Use bundled app palettes and typed local settings. Resolve saved theme and appearance IDs against a fixed list and fall back to the default for an unknown entry. Palette changes never reach the transport. A later verified Pod day/night preference can set byte `6` to `00` or `01` only on an otherwise eligible screen through the normal write guard. Saving the setting in clock mode or while disconnected sends no BLE frame. |
| Build and diagnostics | Pin dependency and wrapper versions, verify the wrapper distribution checksum and reviewed Gradle dependency metadata, and keep signing material out of source and logs. Release builds expose no debug capture or bench screen. Debug fixtures are in-memory by default. Any debug export needs a local user action and redaction of identifiers, PINs, addresses, and maneuver text that reveals a route. |

[Android security checklist](https://developer.android.com/privacy-and-security/security-tips) · [Pending intent protection](https://developer.android.com/privacy-and-security/risks/pending-intent) · [Android backup rules](https://developer.android.com/identity/data/autobackup) · [Gradle dependency verification](https://docs.gradle.org/current/userguide/dependency_verification.html)

### Later destination import and search

If Maps share formats are verified on the target phone, review a dedicated exported activity for `ACTION_SEND` with `text/plain`. Accept bounded, recognized text shapes as untrusted input and show a destination draft for the rider to review. An accepted share can only populate that draft. Require a separate user action to open Maps or arm mirroring, and reject unsupported URLs, payload types, and extras. Skip automatic URL expansion, redirects, and file or content URI reads. Test that a malformed or unsolicited share cannot change an active trip or trigger BLE activity. [Android Sharesheet input](https://developer.android.com/develop/ui/compose/sharing/receive) · [Maps adapter guide](maps-adapter.md)

In-app Google Places autocomplete would introduce network access and an API key for a billing-enabled Google Cloud project. Review data sent with search requests, eligible app signing certificates, API and application restrictions, billing, and changes to the merged manifest before enabling it. Keep the Maps-first flow available without that configuration. [Google Places SDK usage and billing](https://developers.google.com/maps/documentation/places/android-sdk/usage-and-billing) · [Google Maps Platform API security](https://developers.google.com/maps/api-security-best-practices)

## BLE trust and pairing

- Show only supported Tripper Pod candidates and ask the user to select the physical unit while parked. Match the selected or explicitly remembered device and the verified service and characteristic on each connection. If identity changes or the discovered profile differs, stop and require selection in the app. Never reconnect to a different device solely because it advertises `RE_DISP`.
- The name, address, UUIDs, and CRC help select a device and check framing. They are not proof of its identity. The PIN is the observed Pod application exchange. A successful Android write callback does not prove PIN acceptance or link encryption. Where the target Pod supports authenticated, encrypted bonding without breaking interoperability, verify it on the bench and require it for that profile. Record when transport security is unverified. Do not implement a custom cipher or send dummy credentials to bypass a pairing error.
- For first use, require the user to read the PIN on the physical display. Submit it only while the selected Pod is awaiting it. Never automatically retry, cache, replay, or log a PIN. After a failed attempt or timeout, require a user action to retry in a new pairing phase. Mark readiness as provisional until a verified device response or a user-confirmed setup cue observed on the physical display establishes acceptance. Establish that cue on the bench before relying on it. Remember the device for resume only after confirmation. A provisional session cannot send navigation frames to confirm itself.
- Keep the phone's GATT server scoped to the active transport session and do not advertise. Check the peer and connection generation, service and characteristic, offset, preparation mode, and a small supported payload bound before inspecting inbound data. Reply only as the GATT request requires. Reject unsupported requests and treat unknown payloads as opaque. Do not use inbound data as a relay, to trigger writes, or as proof of pairing without verified semantics.

The companion cannot add security that the Pod firmware does not support. Keep sensitive data off the link beyond the minimum PIN and display values needed for interoperability. [Android BLE security guidance](https://developer.android.com/develop/connectivity/bluetooth/ble/ble-overview)

## Later presence-based reconnect

Closed-app auto-connect is a separate opt-in for the one confirmed Pod. Use Android's Companion Device Manager association and its system-bound service. Accept a presence callback as a trigger for one bounded connection attempt only when the current local opt-in and association match. Apply the same peer, profile, generation, and operation checks as in a visible session. A presence-triggered link defaults to native clock readiness. The auto-connect grant does not authorize launching Maps, arming mirroring, prompting for a PIN, or starting location. Keep visible-app connection available when the background path is unavailable.

User Stop or disabling auto-connect cancels active attempts and presence observation until the user arms it again. Forget Pod also removes this app's association and local identity. Handle Bluetooth off, permission revocation, device identity changes, and force-stop as loss of eligibility. Verify that late presence callbacks cannot reopen a stopped session. Use the supported Android background start path and avoid periodic app scans. [Android BLE background guidance](https://developer.android.com/develop/connectivity/bluetooth/ble/background) · [CompanionDeviceService](https://developer.android.com/reference/android/companion/CompanionDeviceService)

## Allowlisted Pod operations

Use typed operations internally. The codec builds the 20-byte frame and the BLE transport owns the sole call to `BluetoothGatt.writeCharacteristic`. Immediately before that call, recheck that the active user session, connection generation, selected peer, characteristic, compatibility profile, and operation phase agree. Validate the exact command layout, lengths, zero padding or reserved constants, value ranges, and CRC. A byte-valid frame for the wrong phase or capability remains forbidden. Reject failures locally before they reach Android's BLE stack.

| Allowed operation | State and payload rules |
| --- | --- |
| Show PIN `21 01` | Once in an explicit first-use pairing attempt for the selected device after profile discovery. All remaining payload bytes zero. |
| PIN submit `20` | One user-submitted value while awaiting the on-screen PIN. Enforce the verified profile's exact length within the one-to-six-digit wire field. Royal Enfield documents six digits. Encode as ASCII, preserve leading zeros, and zero-fill unused positions. |
| Resume `21 00` | Once per connection initialization for an explicitly remembered device. All remaining payload bytes zero. |
| Clock `50` | In the remembered-device setup sequence. One extra write is allowed on explicit request while the debug bench is visible on a fresh remembered link in native clock mode, before any display sample. Use the local hour `0..23`, minute `0..59`, and zero unused bytes. |
| Keepalive `03 00` | During the observed pairing, initialization, or ready phase on the active link. Zero padding. Use the idle timer and documented setup sequence. Do not queue pings behind multiple pending operations. |
| Navigation `10 11` | Only ready, with current validated guidance and an approved device profile. Start with straight `09`, left `14`, right `15`, and destination `00`. Read the encoded distance as unsigned big-endian. Unit `01` permits `0..999` and unit `02` permits `10..65535` tenths of a kilometre. An unknown distance cannot become zero. Reject input outside the representable range at the operation boundary. Byte `6` is `00` for day or `01` for night when verified for the device profile. Next icon `FF`, bytes `8..9` `FF FF`, byte `10` `41`, bottom line `FF FF FF`, and bytes `14..17` zero in the first release. |

The broader protocol tables are reference material. They do not authorize extra operations. No firmware, DFU, factory reset, memory access, vendor diagnostic commands, characteristic probing writes, raw GATT console, or guessed icons. The only normal GATT write target is the selected Pod's verified characteristic. Debug samples share the selected-link, phase, and pacing checks. After remembered setup, the visible bench can send fixed typed library samples and the two night references below on explicit request. Their allowlist requires the complete frame, including the CRC.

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

Expand a device profile only after reviewing the exact fields, adding positive and rejection fixtures, and observing the behavior on the target Pod. Evidence for one available icon does not extend to other icons or to both icon slots. Additional symbols require verified Maps signals and Pod renderings. A numbered roundabout also needs a known direction family and an exit from 1 to 9. Unknown or conflicting values cannot become a different maneuver. Radar, experimental screens, and populated optional fields remain disabled until their individual sources and layouts are verified.

In the parked debug profile, live Compass is a separate typed operation with
its own frame template and profile capability. A write requires a ready
remembered connection, visible Pod controls, explicit opt-in, precise
Location permission, verified Maps idle state, and a fresh moving GPS course.
Pending navigation, unreadable guidance, rerouting, and stopovers suppress
Compass. Leaving controls or losing bearing eligibility clears the request.
There is no background location capture. The live profile authorizes the
day/night appearance byte for eligible baseline navigation and Compass only.
Live manual or time-change clock sync requires separate phase validation.

## Keep traffic and recovery bounded

- Keep one GATT operation in flight, one replaceable pending screen frame, and a finite setup sequence. Apply both a minimum send interval and the setup phase gaps. As a conservative starting setting for bench tests, use at least 200 ms between writes, including consecutive setup pings. Use the longer phase gap where applicable. Refresh an active display about every 2 s. Tune against measured target hardware behavior before release. Cap input separately so notification churn cannot increase BLE throughput. Never use packet bursts to catch up.
- Clear pending screen frames when guidance is stale or invalid, the user stops, a required permission is revoked, or a new session starts. Do not send a guessed clock, loading, or blank command to clear the display. Route end may let the Pod's watchdog close the link, with a bounded reconnect to clock mode while the user session is still active. User Stop cancels reconnect entirely.
- A transient listener disconnect invalidates guidance, with reconciliation allowed only during the same armed mirror when Notification access is still granted. Verified Notification access revocation during mirroring disarms Maps and stops outgoing navigation. Keep the eligible Pod link in clock mode. Nearby devices permission loss stops BLE immediately. Denial of `POST_NOTIFICATIONS` affects the app's own notification visibility and does not revoke mirroring. In a later compass build, loss of its optional location grant stops compass sampling and screen refresh. Fall back to the native clock path on an otherwise eligible connection.
- Treat invalid outbound frames, unexpected profile changes, and broken write ordering as faults. Discard pending writes and close the link. For a previously ready session, recover only the same peer using bounded scan windows and increasing delays up to 60 seconds. Stop immediately on required BLE permission loss, a user stop, or a policy validation failure. Exit the physical test if the unit shows an unexpected screen, unstable power, heat, or a reset.

## Checks before support is claimed

| Check | Evidence to collect |
| --- | --- |
| Offline codec and write guard | Exercise bad lengths, reserved bytes, CRCs, unsupported commands, out-of-range fields, wrong phase or characteristic, wrong peer, stale generations, and permission revocation. Assert the fake GATT transport receives **zero** writes for every rejected operation. Test that valid data from Maps produces only the approved navigation layout. |
| Fake transport and flood tests | Run malformed notification, malformed frame, and timing or callback tests against parsing, the guard, and test doubles. Verify bounded memory, write rate, setup order, expiry, retries, and no replay after reconnect or Stop. Never intentionally send malformed or unknown frames to a real Pod. |
| Physical Tripper Pod | While parked, exercise selected-device setup with the PIN shown on the display, normal known frames, lock screen, an ignition cycle, link loss, route end, and return to the native clock. Simulate incorrect PINs in the fake transport. Run a steady session at the intended production rate. Check that there are no unexplained resets or display artifacts and normal Pod operation resumes after disconnect. Record the phone OS, Pod model and firmware when known, operation, and observed outcome. |
| Later capabilities | Test each new command, field, icon slot, and theme bit only in its approved screen and phase. Test compass suppression during navigation and loss of heading, zero appearance writes in clock mode, and no unauthorized reconnect after Stop, Forget Pod, or permission revocation. Compare Maps audio before and after enabling the companion and each new shared-device behavior. |
| Release review | Check the merged manifest and release artifact, backup exclusions, privacy of logs, dependency checks, and absence of diagnostic write controls. Claim compatibility only for configurations and commands tested. Record unverified firmware and operations explicitly. |

The hardware test gate is still pending. Byte-level golden vectors establish framing only. The physical test establishes observed operation under the tested workload, with the app's allowlist and failure handling limiting what can reach the Pod.
