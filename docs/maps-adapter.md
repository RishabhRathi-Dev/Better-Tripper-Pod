# Google Maps adapter for Kotlin

**Architecture continuation:** the agreed target is a single patched Maps
interface containing the current Pod features, using existing Google Play
services if compatible. The current notification adapter and historical research
below remain useful reference evidence; integrated rootless runtime validation
is pending. Read the [patched Maps decision and handoff](patched-maps-handoff.md)
before resuming implementation.

Google Maps performs place search, routing, localization, voice and alerts.
The first usable mirror will show a verified current maneuver and its step
distance for one trip. The rider can select a place in Maps and attach the
companion to the active trip, or launch navigation to a known destination from
the companion. The companion uses Android's notification listener for guidance
updates. See the [Kotlin implementation handoff](implementation.md) for the
session contracts and the [feature roadmap](feature-roadmap.md#5-multiple-stops)
for explicit multi-stop continuation and remaining evidence requirements. All application features described here are present in debug and release; the debug package is used by the automated instrumentation harness only.

## Search in Google Maps

**Search in Google Maps** opens the installed Maps app with a place name,
business name, or address query. Accept a bounded, nonblank query and encode it
as a single `q` value. Google Maps shows the results and provides place
selection and navigation controls. This path needs no Google Maps Platform API
key or location permission in the companion. Google Maps handles lookup with
its own connectivity and settings. [Maps search intent](https://developer.android.com/guide/components/google-maps-intents#search_for_a_location)

```kotlin
fun searchIntent(query: String): Intent =
    Intent(
        Intent.ACTION_VIEW,
        Uri.parse("geo:0,0?q=${Uri.encode(query)}"),
    ).setPackage("com.google.android.apps.maps")
```

The search intent is a one-way handoff. The place selection stays in Maps.
Use this path for broad terms and ambiguous addresses because the turn-by-turn
intent can choose the first match for an ambiguous query. Ask the rider to
pick the place and start navigation in Maps, then return to Better Tripper Pod
while parked and tap **Attach current Maps trip** to arm the mirror. Handle
`ActivityNotFoundException` and keep the query available for editing if Maps is
missing or disabled. [Maps turn-by-turn intent](https://developer.android.com/guide/components/google-maps-intents#launch_turn-by-turn_navigation)

When opening a search from the companion to start a different trip, stop the
current mirror before handing off to Maps. The rider controls the current trip
in Maps and explicitly attaches again after starting the new trip.

## Mirror current Maps trip

The shared Compose attachment supports a fake preview and separately armed Pod output.
The supported profile is the Android 15, Maps `11.129.0103`, 420 dpi,
`en-US` emulator configuration from the driving run. It uses the captured
right and left bitmap fingerprints with a positive whole-title step distance.
Other built-in profiles require their own evidence. Unknown bitmaps may be assigned through the explicit custom-symbol review below; unreadable layouts and distances produce no guidance. Physical output requires a remembered ready Pod and its separate per-maneuver rendering confirmation.

The attachment checks the active Maps notifications on explicit user
action. One navigation notification establishes the source even if its cue
is too old or unreadable, such as on a long straight. The attachment can
wait for that source without a display frame while it remains active. A
complete approved cue within the 30-second freshness window is usable
immediately. Age is based on when Android posted the notification. Delayed
callbacks keep that age and duplicate posts cannot extend it. Publication age is converted to monotonic time, with a new wall-clock epoch after a phone time correction; raw `postTime` ordering never rejects a fresh turn solely because the clock moved backward. Clear guidance
when it expires or becomes unreadable. Source loss and listener disconnect
still use the bounded 10-second recovery window and require verified
continuity for a replacement source.
An older callback in the same clock epoch, or a known older publication across a clock correction, is discarded before replacing pending work or invalidating the current cue. It is distinct from a genuinely stale current publication, which must withdraw guidance. Rejected publication ages stay rejected; fixed-cue, custom-symbol, and continuation confirmations use the same source-scoped monotonic history and retain the offered review's age. Switching sources cannot renew a previously observed publication. Bounded history retains conservative exclusions rather than forgetting old evidence; see the [repeated-review policy](logic-walkthrough.md#repeated-review-cycle).
Removal alone cannot distinguish arrival from cancellation. The preview
keeps no trip state after process death.

The debug preview has an **Inspect active Maps notifications** action to test
the source independently. Start the debug probe, start a trip in Maps, then request a
snapshot from the visible probe. The result opens in a dialog. Compare it with the step
shown in Maps at capture time. The probe reports snapshots separately from
live post counts and marks notifications that changed during inspection.

For the parked hardware build, **Attach current Maps trip** offers a review
when the current notification matches a supported turn that still needs
approval on this phone. **Review supported turn** in the probe is another
entry point. Compare the offered arrow and step distance with the Maps banner
while parked, then confirm. The app checks the active notification again
before storing approval. Approval applies to that arrow on the same Maps
installation, Android build, density, and locale. Fixed-fixture review remains separate from the custom-symbol editor and cannot establish continuity across trip replacements.

For the physical mirror, use these additional gates.

1. **Attach current Maps trip** checks Notification access and the connected
   listener's active snapshot for one navigation notification from Google
   Maps in the current user profile. The same action works for a trip
   started directly in Maps. Report a missing or ambiguous source or an
   unavailable listener before creating an attachment.
2. With the remembered Pod ready, **Send Maps guidance to Pod** can arm the
   attached trip while it waits for a usable cue. Every display write still
   needs a fresh approved maneuver and step distance. A fresh phone cue
   requiring approval can be reviewed from the existing attachment.
3. End the mirror at verified route end or on **Detach Maps trip**. A different
   trip requires a fresh user action. Stop mirroring leaves Maps navigation
   and audio running.

Once armed, the listener can detect and process eligible guidance updates as
they arrive. It sends typed maneuver and distance events into the session.
Automatic trip detection would require a separate opt-in and verified
notification and Android lifecycle behavior. The first milestone starts
mirroring and its Bluetooth work through the rider's explicit action.
[Android active notifications](https://developer.android.com/reference/android/service/notification/NotificationListenerService#getActiveNotifications())

### Attach once for a trip with multiple stops

For the multi-stop milestone, the rider builds and starts the ordered route in
Google Maps, then taps **Attach current Maps trip** once while parked. Keep
that local mirror generation through verified leg transitions so the rider
can stay in Maps for the rest of the trip. The rider edits, removes, or skips
stops and uses **Continue** in Maps when prompted. Maps handles rerouting and
navigation between stops. [Add and reorder stops in Google Maps](https://support.google.com/maps/answer/144339?co=GENIE.Platform%3DAndroid)

At an intermediate stop or a guidance gap, clear desired and queued guidance
immediately and pause Pod display refresh. A verified intermediate stop can
stay paused while Maps waits for the rider to continue. Resume with a fresh
verified maneuver and step distance if the tracked notification or a
replacement from a verified notification profile establishes continuity with
the current trip.
Continuity requires observed same-route signals from the target Maps profile.
A reused key, a new post, or timing alone is insufficient. If bounded
recovery ends without continuity evidence, disarm and require a fresh attach.
Close the mirror on verified final arrival, confirmed cancellation, or
**Detach Maps trip**. Never replay guidance from the previous leg.

To pass the device check, start a route with at least two intermediate stops
and a final destination. Attach once, lock the screen during travel, and
complete each verified leg without reopening the companion. Exercise a
notification replacement and remove an intermediate stop in Maps. Check that
the Pod stops receiving the old maneuver during gaps and shows only the new
leg's verified maneuver and distance when guidance resumes. In a separate run,
cancel the route and start another trip, including a case that reuses the
notification key. Confirm the second trip requires an explicit attach.

Start with the dedicated emulator and fake display. For each checkpoint, record
the state visible in Maps and compare it with a redacted notification timeline.
Capture posts and removals in callback order, including when a notification
disappears before it can be sampled. Use session-local source numbers to compare
keys without recording them. Record when the display was off and whether a
source reappeared after a pause, cancellation, or a new trip. Keep this evidence
in memory during the debug probe and retain only sanitized observations in the
runbook. A checkpoint visible only in the Maps UI is verification evidence for
the run, and supplies no signal to the attachment adapter.

The emulator-only driving instrumentation exposes `timeline`, `snapshot`, and
`mirror` commands. Grant Notification access on the dedicated emulator and
install both [debug APKs](#automated-emulator-test). Keep this command running
in its own terminal while observing Maps.

```powershell
adb -s emulator-5556 shell am instrument -w dev.bettertripperpod.debug.test/dev.bettertripperpod.testing.DrivingTestInstrumentation
```

Start the probe from **Tests and diagnostics → Google Maps probe** before starting the
route. Read the callback timeline from a second PowerShell terminal.

```powershell
$serial = 'emulator-5556'
$reply = adb -s $serial shell am broadcast --receiver-foreground -a dev.bettertripperpod.debug.test.DRIVING -p dev.bettertripperpod.debug --es command timeline
if (($reply -join "`n") -match 'data="([A-Za-z0-9+/=]+)"') {
    [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($Matches[1])) | ConvertFrom-Json
}
```

The timeline retains the last 64 callbacks and reports how many older events
were dropped. A source number identifies the same notification key within one
capture only. `sameWhenAsPreviousPost` compares Maps' notification time field
with the previous post for that source. The removal reason comes from Android.
An optional correlation number represents Android's app-supplied Locus ID.
It stays local to the capture and gives the probe a way to compare replacement
cards without exposing the stored value. The snapshot can identify the fixed
English **Resume navigation** wording when it appears in a standard field.
Read `snapshot` for current field shapes and bitmap fingerprints and `mirror`
for the current fake display. Stop the probe when the capture is complete.

For a target-phone check, open **View callback timeline** in the running debug
probe at each stop or immediately after Continue or End trip. The phone shows
the same redacted callback data in a scrollable dialog. Copy only the rows
needed to compare the checkpoint. Keep free-form notification text and route
details out of the record.

#### Two-stop emulator observation

On the recorded Android 15, Maps `11.129.0103`, 420 dpi, `en-US` profile, the
Maps route preview kept two ordered stops at 320 m and 970 m along the [direct
trace](test-routes/sf-sunset-direct.gpx), followed by the existing destination.
Starting from that preview and attaching at the first right turn produced a
30 m fake display frame. Replay at 10 m/s and hold at each waypoint with the
screen on to show the arrival panel. A separate first-stop approach with the
display off produced navigation callbacks and an unreadable destination
approach card.

To repeat the observation, preview a driving route in Maps using the public
coordinates below. Confirm the order in Maps before tapping **Start**. Hold for
about 14 seconds at each stop, then use **Continue** from the arrival panel.

| Point | Trace offset | Coordinates |
| --- | --- | --- |
| Start | 0 m | `37.757907,-122.499320` |
| First stop | 320 m | `37.756874,-122.501722` |
| Second stop | 970 m | `37.754794,-122.506625` |
| Destination | End | `37.750119,-122.506297` |

| Checkpoint | Visible Maps state | Notification observation |
| --- | --- | --- |
| Approach to first stop | Destination pin and distance | The navigation card lost its whole-field step distance and readable bitmap. The fake display cleared before the stop and bounded recovery expired. |
| Both intermediate stops | Arrival panel with **Continue** and **End trip** | The navigation card remained active and a separate silent **Resume navigation** card with no category appeared. |
| Continue from first stop | A fresh left turn at 322 m | Android reported app cancellation for both cards. Maps posted fresh navigation under the original navigation key around 0.3 seconds later. The fake display stayed detached. |
| Continue from second stop | Maps started the final leg | Both cards were cancelled and the original navigation key was reused again. The order of the removals differed from the first stop. |
| Final arrival and Done | Maps showed the final arrival panel | One navigation card remained. It had an empty title and 46 m in its summary field. There was no **Resume navigation** card. Closing the panel cancelled the remaining navigation card. |
| Separate trip after Done | A fresh right turn at 30 m | Maps reused the navigation key for the new trip. The fake display remained detached. |
| End trip at an intermediate stop | Maps stopped navigation | Android cancelled both cards for the same reason as on **Continue**. Neither card remained active. |

The **Resume navigation** card is a candidate signal for an intermediate
pause on this profile. Continue and End trip produced the same removal reasons,
and a separate trip reused the navigation key. Keep the emulator adapter on
bounded recovery while evaluating a reproducible same-trip signal on the target
phone and Maps configuration. The Kotlin and fake display checks exercise one
attachment across both stops given verified continuity. Skip and edit checks,
and all physical display and audio checks, remain open.

The Kotlin lifecycle input is intended for a notification profile that
exposes a verified opaque trip token at attachment and in later events. A
profile can classify an intermediate stop, final arrival, or cancellation
only when the event identifies that attached trip. A replacement still
needs a readable and fresh step. Record a distinct token for a separate
run of the same itinerary before enabling a profile. The recorded emulator
profile supplies neither a verified token nor those lifecycle events.
After a verified pause, readable guidance under the old source key without
that token starts bounded recovery. Guidance resumes only if the profile
establishes continuity within the recovery window.

The Compose editor's driving handoff also reached both intermediate stops in
the order set by its reorder control. The second stop offered **Continue** to
the final leg. Across 25 callbacks in the second-leg probe, Maps supplied no
Locus ID. The active snapshot did not expose the fixed resume wording in the
standard fields inspected by the probe.

## Launch Maps

Search, direct navigation, ordered directions, and opening a reviewed shared
link hand off to the installed Maps app. A successful handoff stops the previous
Maps attachment and cancels its next-trip watcher; a failed launch leaves them
unchanged and reports the error. Launching Maps does not start a Pod connection
or arm physical output. After Maps starts navigation, the rider explicitly
attaches the current trip and separately enables output on an eligible Pod.

The intent has no documented route ID or destination callback. A reused key or
a newer post cannot establish which destination Maps is navigating to. The
optional next-trip watcher is for navigation subsequently started directly in
Maps; it is not retained across a new companion handoff.

`MapsLauncher` validates and encodes the destination, restricts the intent to the
Maps package, and handles `ActivityNotFoundException` and `SecurityException`.
Pod setup is independent of whether the handoff succeeds.

```kotlin
enum class MapsTravelMode(val intentValue: String) {
    Driving("d"),
    TwoWheeler("l"),
}

fun navigationIntent(destination: String, mode: MapsTravelMode): Intent =
    Intent(
        Intent.ACTION_VIEW,
        Uri.parse("google.navigation:q=${Uri.encode(destination)}&mode=${mode.intentValue}"),
    ).setPackage("com.google.android.apps.maps")
```

`destination` is a short, validated, specific address or a finite latitude and
longitude within geographic bounds, written with a decimal point and comma
separator irrespective of locale. Build the intent from the user-confirmed
destination and the fixed mode enum. Treat the destination only as an encoded
query value. Route broad or ambiguous inputs through **Search in Google Maps**
so the rider can confirm the desired place in Maps.
The exported launcher accepts only bounded `text/plain` shares for a reviewed
draft; it ignores incoming connection commands and device parameters. Receipt
alone cannot launch Maps, attach a trip, or enable Pod output. Prefer known
coordinates for the first offline test to avoid
depending on address lookup. Maps calculates the route from the phone's current
location. Two-wheeler mode is region dependent, and choosing driving changes route
eligibility. Keep the mode explicit and let the user resolve unavailable modes
in Maps.

See [Maps navigation intents](https://developer.android.com/guide/components/google-maps-intents#launch_turn-by-turn_navigation),
[Android package visibility](https://developer.android.com/training/package-visibility/use-cases),
and [Maps two-wheeler directions](https://support.google.com/maps/answer/11473680).

## Custom symbols and trip controls

**Maps settings → Review current symbol** offers the current bounded bitmap and a positive whole-title step distance. Compare both with Maps while parked, choose one of the 32 typed maneuvers, and confirm. The app rechecks the active source, bitmap, profile, and freshness before saving. A mapping stores only the profile, normalized pixel digest and dimensions, typed maneuver, and enabled state; it does not retain the image, street name, or trip history. Up to 64 entries can be enabled, disabled, removed, or reset. Profile changes (Maps installation, Android build, locale, or density) invalidate prior mappings. Disabling or deleting an active mapping clears guidance immediately and reparses the eligible cue. Custom mapping approval does not grant fixed-fixture approval or Pod rendering approval.

**Attach next Maps trip** is an explicit one-shot watcher. It requires a connected listener, Notification access, and no active navigation when armed. A newly observed navigation attaches in memory; it never starts BLE or enables physical output. Stop, listener/permission loss, disconnect, or process death cancels the watcher. Start the next trip directly in Maps: companion search/navigation handoff clears the current attachment and watcher.

For stops, **Pause at this stop** clears guidance while retaining the attachment. After using Continue in Maps, **Confirm same trip continues** reviews and rechecks a fresh cue before resuming the same generation. This is the implemented fallback for the missing automatic continuity signal documented in the historical two-stop capture. Notification-key reuse alone never establishes continuity.

Ongoing cue parsing runs on one background worker with at most one latest pending snapshot. Attachment generation and capture order reject obsolete results after stop, replacement, or a newer callback.

## Destination entry options

### Share a place draft

The launcher accepts bounded `ACTION_SEND` `text/plain` shares and presents an explicit review. Plain place text, an explicit `q`, `query`, or `destination` on an allowlisted Google Maps URL, or a label accompanying a recognized link can populate an editable in-memory search draft. Viewport `/@lat,lng` coordinates are never inferred as the destination. Malformed, ambiguous, oversized, attachment, and unsupported URI payloads are rejected. Share errors appear above either the home screen or route editor; dismissing them preserves the route draft. A received share never launches navigation, arms a trip, or touches BLE. Opaque short links stay unresolved locally and offer an explicit **Open in Google Maps** handoff. No network lookup, redirects, or URI content reads are performed. Real share-format coverage still needs target-phone testing. [Share a location in Google Maps](https://support.google.com/maps/answer/7101463?co=GENIE.Platform%3DAndroid) · [Receive shared text in Android](https://developer.android.com/develop/ui/compose/sharing/receive)

### In-app place search

Deferred at the user's request: no external API integration is implemented. If a future scope calls for type-ahead results inside the Compose UI,
evaluate **Places SDK for Android Autocomplete (New)**. The service needs
network access, a Google Cloud project with Places API (New) and billing
enabled, and a restricted API key. Request only the place fields needed to
confirm the destination and handle quota, network loss and cancelled
selection. Keep Maps responsible for navigation after confirmation. The
initial Maps search and attach path and coordinate launch are available
without this integration. [Places Autocomplete (New)](https://developers.google.com/maps/documentation/places/android-sdk/place-autocomplete) · [Places usage and billing](https://developers.google.com/maps/documentation/places/android-sdk/usage-and-billing)

## First phone probe

Implement a passive Android `NotificationListenerService` in the app's `maps`
package. The user grants notification access in Android Settings. It is separate
from the permission to make the companion's own status notification visible.
Keep ongoing and silent Maps notifications eligible.

```xml
<service
    android:name=".maps.MapsNotificationListener"
    android:exported="false"
    android:label="@string/maps_notification_listener_name"
    android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE">
    <intent-filter>
        <action android:name="android.service.notification.NotificationListenerService" />
    </intent-filter>
</service>
```

1. Send the user to `Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS` during
   setup and query access when they return. Report denied or revoked access in
   the app. Some Android installations apply restricted settings to sideloads.
2. Use `onListenerConnected` to mark the listener ready and
   `onNotificationPosted` to observe updates. Use active snapshots for the
   user-initiated launch check, the explicit attach action and eligible
   armed-session recovery. An eligible new launch waits for valid content
   posted after arming, even if Maps updates an existing key. While disarmed,
   skip payload capture outside the one-shot user-initiated checks.
   Check the system-provided posting package `com.google.android.apps.maps` in
   the current user profile before reading extras.
   Combine ongoing state, category, channel and notification key with a recognized
   navigation payload. Ignore unrelated Maps notifications without clearing
   the active route.
3. Capture a bounded in-memory snapshot and move parsing and BLE work off the
   callback thread. Keep diagnostics off by default. An opt-in debug probe can
   report category, flags, whether the same key was updated, which allowlisted
   extras had the expected type, and which icon or layout inputs were usable.
   Bound sample count, size and lifetime. Redact street and destination strings,
   coordinates, notification keys and device identifiers before sharing
   fixtures. Keep raw payloads and notification history out of logs.
4. Inspect ordinary notification fields first, including `EXTRA_TITLE`,
   `EXTRA_TEXT`, `EXTRA_BIG_TEXT`, `EXTRA_TEXT_LINES`, `EXTRA_SUB_TEXT`,
   `EXTRA_TITLE_BIG`, `EXTRA_SUMMARY_TEXT`, `EXTRA_INFO_TEXT`, and `getLargeIcon()`.
   Android defines these fields. Their meaning and availability in Maps must be
   observed. Read only allowlisted fields of the expected type. Treat text and
   images as data. Ignore embedded actions, links, pending intents and URIs.
   The probe reports numeric distances with their field and position. A
   distance embedded in text can be the next step or the trip total. The
   Android progress values are unitless metadata in the probe. [Notification fields](https://developer.android.com/reference/android/app/Notification)
5. Compare each observation to the actual next maneuver and distance in Maps.
   Record Android and Maps versions, phone model, locale and Maps units, travel
   mode, screen state, and the Live Updates setting. Check an unrelated post,
   repeated updates on one key, a long steady leg, rerouting, cancel, arrival,
   screen lock, and starting a second trip while the listener remains connected.
   The first probe requires both the intended arrow and a reliable step distance.
   After the probe passes, test search and attach from a place-name query and
   from a trip started directly in Maps. Include no search results, cancelling
   from a preview, no active trip, unreadable guidance, denied Notification
   access, and withdrawal of the permission after attach. In each case check
   what Maps shows, whether the app armed a session, and whether the Pod
   received the expected guidance or no new frame.

Maps for Pebble reports instances where the arrow and step distance are in a
custom layout. StarPath reports turns that are only identifiable from an icon
and an extras-only parser that cannot reliably extract next-turn distance.
Gadgetbridge reports versions with Live Updates that hide the needed fields.
These are observations about specific deployments. Start with the user's
existing Maps settings. If a test build cannot read a Live Update, report that
condition and test any manual notification setting change separately.

See [Android notification listener](https://developer.android.com/reference/android/service/notification/NotificationListenerService),
[notification listener settings](https://developer.android.com/reference/android/provider/Settings#ACTION_NOTIFICATION_LISTENER_SETTINGS),
[restricted settings](https://support.google.com/android/answer/12623953),
[Maps for Pebble](https://github.com/peblum/maps-for-pebble/blob/main/docs/google-maps.md),
[StarPath](https://github.com/LiberiFatali/starpath/blob/main/docs/IMPLEMENTATION.md),
and [Gadgetbridge](https://freeyourgadget.codeberg.page/gadgetbridge_org/basics/integrations/navigation/#google-maps).

### First phone observation

On a CPH2401 running Android 14, Google Maps `26.48.00.1027729593` with the
phone locale `en-US` delivered navigation notifications to the debug listener
while the screen was unlocked. The probe counted 60 Maps posts and recorded a
longest gap of about 17 seconds at the time of inspection. The latest sample
had category `navigation`, the same key as the previous post, a bitmap large
icon, and no custom layout available to the probe. The notification text and
subtext were present.

The ordinary text fields produced no maneuver hint or whole-field distance
token in that latest sample. Some earlier samples yielded a `0 m` token whose
meaning remains unverified. The snapshot dialog on the same setup showed one
active navigation notification with the same field pattern. These results
establish that the listener receives and can query navigation notifications on
this phone. Confirm the arrow and the distance to the next step against the
Maps screen before accepting this layout for mirroring.

The updated snapshot shows a thumbnail of an available in-memory navigation
icon and a digest of its normalized pixels. Image inspection runs only on an
explicit snapshot request and processes at most four notifications. The input
limit is 512 pixels on either edge, 131,072 pixels total, and 1 MiB of pixel storage.
The thumbnail is at most 64 pixels on either edge and is shown only in the
debug dialog. Use it to compare the icon with the actual Maps turn, then compare
the field-position distance hints with the distance to that turn. [Android icon types](https://developer.android.com/reference/android/graphics/drawable/Icon)

### Follow-up phone observation

The updated probe retrieved a 90 × 90 bitmap from an active navigation
notification on the same CPH2401, Android 14, and Maps `26.48.00.1027729593`.
The thumbnail showed an upward arrow with a segmented tail. The frozen capture
contained `0 m` as the whole title field and `71 km` within the subtext. Live
posts visible after that capture showed `2.9 km` and `300 m` in the title while
the subtext still held `71 km`. The expanded title, expanded text, and summary
were absent in the frozen sample. There was no readable maneuver wording or
usable unitless progress indicator.

A second frozen capture showed a left-turn bitmap with `3.1 km` in the title
and `71 km` in the subtext. The rider confirmed that Maps showed a left turn in
`3.1 km`. The expanded Maps notification independently showed the left arrow and
`3.1 km` in the main card, with `71 km` in the trip summary. This verifies the
bitmap and whole-title distance for this captured turn. The normalized bitmap
digest was `087647aa5beb0f7f6a84a147174c6305a99444e235de7a28d08991985fdd7ad5`.

Verify the source format across additional turns and lifecycle changes before
enabling live mirroring. The straight-looking icon and the `0 m` sample still
need their own comparisons.

The debug review can recognize the exact 90 × 90 left-turn fingerprint and
whole-title distance for parked comparison on an `en-US` phone. Recognition
on the captured CPH2401 profile now uses the existing rider confirmation
when the phone is on Android 14, Maps `26.48.00.1027729593`, 480 dpi and
`en-US`, with the same icon digest and a positive whole-title distance.
On that profile the current, fresh left cue is eligible as soon as the
rider enables guidance and the connected Pod has a matching rendering
confirmation. Other configurations still require local review for a
recognized cue. An unrecognized cue needs new comparison evidence.

If a turn can be seen in Maps but the Pod stays on its clock, check the
launcher status for connection, enablement and cue eligibility. The
**Ride diagnostics** report records bounded Maps snapshot counts, attachment
phase, cue rejection reason, and validated image dimensions and digest.
It also includes Pod transport and Android write-completion events. Compare
an unsupported cue with a redacted snapshot in **Google Maps probe** while
parked.

For a parked retest, start turn-by-turn navigation and check that the current
Maps banner shows a left turn with a positive distance. Switch to the companion
and tap **Attach current Maps trip**. If offered a review, compare the arrow
and distance with Maps before confirming. The Pod write path still requires
the separate **Send Maps guidance to Pod** action and a bench-confirmed arrow.
If the attempt reports an unsupported arrow or layout, open **Google Maps
probe**, start the probe, then select **Inspect active Maps notifications**.
Record the redacted snapshot's category, icon dimensions and digest, the
title-field distance, and the matching arrow and step distance visible in Maps.
Omit street and destination names, coordinates, notification keys, and device
identifiers. A bench rendering check alone does not identify a Maps cue.

### Following-turn emulator experiment

On 6 December 2026, a public street replay tested two closely spaced turns on
Android 15 with Maps `11.129.0103`, `en-US`, at 420 dpi. Maps displayed a right
turn followed by a separate **Then left** cue. Its expanded notification and
screen-off notification exposed only the immediate maneuver, step distance,
road text, and trip summary. The custom compact, expanded, and heads-up
`RemoteViews` were all absent. This is evidence for that notification profile,
not a claim about every Maps version.

A separate root-capable Google APIs emulator then tested an observation-only
hook inside Maps, without a Maps Platform API key or BLE output. The bundled
Maps APK had a different signing identity from the Google Play emulator's APK,
but all eight DEX files were byte-identical. Static analysis located the
internal navigation-state publisher and an ordered current/following-step
link. Runtime captures demonstrated right/left advancing to left/destination
with the screen off, followed by arrival and an explicit navigation OFF state.
The final deviation replay changed routes twice while asleep and emitted OFF
when active navigation was cancelled after waking the display. It produced
116 callbacks and 116 captured navigation events, with zero hook errors.

Rerouting exposed two paths. Earlier captures cleared the current/following
pair before both replacements. In the final publisher capture, the first
replacement supplied a new right/left pair directly, replacing left/destination
without an intermediate recalculating event. The second replacement first
reported recalculating with both steps absent and distance `-1`, then supplied
the new route. The original validator failed because it required a warning
before every replacement. Validation now checks direct replacement and explicit
withdrawal separately, including no return to the old route, ordered following
steps, and OFF without subsequent guidance. The cause of the direct replacement
was not established. A future consumer must replace the whole pair when route
identity changes and clear unusable states; it cannot rely on a recalculating
callback always arriving first.

The research hook uses the version-specific `bcpt.e(bcpd)` publisher; the
earlier notification-observer experiment used `bdfb.a(bcpd)`. It reads current
step `bdei.d().c` and its following link `rpw.R`. Resource identity and the
mirror flag jointly identify left versus right. Obfuscated names, route-object
identities, and these internal field contracts are not a stable public API or
a durable trip identifier. The research eligibility flag is not production
approval. In particular, Maps' `gpsReady` flag remained false while location
updates and normal guidance continued; its own location-pending
condition also depends on route state.

The first instrumentation attempt encountered an ART native crash. The final
publisher experiment used Frida `17.31.0` with the upstream Java bridge `7.1.0`
fix and kept power-service queries outside the hook. No global runtime
deoptimization or location polling timer was added to the hook.
[Upstream Java bridge fix](https://github.com/frida-packages/frida-java-bridge/pull/410)

The overhead comparison used three counterbalanced runs per condition, each
with a 70-second screen-off measurement window after warm-up. Every run
replayed the same 60-second GPS sequence inside that window. Process identity,
sample timing, and replay timing checks passed for all nine runs. All 72 power
snapshots reported `Asleep`. The table reports medians with observed ranges;
CPU is summed process CPU milliseconds per elapsed second, and memory is
proportional set size (PSS), summed across simultaneous process samples.

| Condition | Maps + research server CPU (ms/s) | Maps + research server PSS (MiB) |
| --- | ---: | ---: |
| Maps alone, server absent | 41.43 (26.71–42.14) | 237.34 (235.00–238.63) |
| Frida attached, empty script | 40.29 (32.00–41.86) | 375.67 (373.57–379.74) |
| Frida attached, following-turn hook | 42.43 (39.43–43.29) | 376.82 (374.59–377.63) |

The consistent cost was approximately 139 MiB of additional process memory,
mostly instrumentation overhead: the Frida server alone used approximately
120 MiB. The small difference between pooled CPU medians is not a precise
hook-cost estimate. Maps chose different replacement routes between blocks,
and cache, network, and run-to-run CPU variation remained despite the matching
GPS input. Host ADB sampling also perturbed the emulator and required more
commands when the research server was present.

The three hook runs recorded 74, 73, and 72 callbacks, with zero hook errors,
in separate counter intervals of approximately 71 seconds. The hook had no
polling timer. Instantaneous hook-run wake-lock snapshots were zero; these
snapshots cannot rule out transient locks or wakeups between samples. This
measures selected emulator process work, not whole-device energy, physical
battery drain, or the cost of a future packaged patch. It does not establish
an additional battery percentage per hour.

Final capture validation, all nine measurement validations, 19 correctness
validator tests, seven process-measurement tests, and the aggregation self-test
passed. Local reports are `correctness-final.json` and `overhead-final.json`
inside the research directory below.

This establishes feasibility for the recorded version and maneuvers. The hook
is an emulator-only research artifact, not part of either application build.
The shipped app still reads notifications and leaves the secondary arrow and
bottom line blank. Phone compatibility, modified-APK installation, other
maneuvers, physical battery drain, and secondary-slot rendering remain
unverified. Local captures and tooling are retained under
`.tooling/maps-hook-research/` and are excluded from version control.

### Simulated driving check

The scripted route runs the same `MapsTripSession` reducer as attachment.
Its fixtures provide explicit continuity at two stops, including a changed
source on the second continuation. Compare the session number at the two
resumptions and the empty display during each stop. The scripted evidence
does not change the Android notification profile's continuity requirements.

Install the debug APK on an Android 12 or newer emulator or phone. Open
**Tests and diagnostics → Driving test**. Use **Simulation → Run simulation** to watch
all 23 checkpoints, or **Next check** to step through them. The scenario uses
local fixtures and the Kotlin guidance parser. It covers straight, left, right,
and destination cues, metric and imperial distances, a steady leg, an
off-route event, missing and stale guidance, a replacement notification, an
unsupported layout and maneuver, an intermediate stop and resumed leg, final
arrival, and cancellation of a second trip. Its lifecycle events are scripted.

Use a Google Play virtual device with Maps installed or a parked test phone for
**GPS replay**. The Android SDK command-line tools can create the emulator.
[Android Emulator command-line guide](https://developer.android.com/studio/run/emulator-commandline)

1. Complete first-run Maps setup, allow navigation notifications, and end any
   open navigation. Keep the Pod disconnected. Record Android and Maps
   versions, locale, and the previous mock location selection.
2. On a fresh device, tap **Build number** seven times in **About phone** to
   enable Developer options. In **Developer options → Select mock location
   app**, choose the debug installation of **Better Tripper Pod**. Grant
   Notification access to the **Better Tripper Pod Maps probe**. Go back to
   **GPS replay**.
3. Tap **Prepare direct route**. When the simulator is parked at the start,
   tap **Open Google Maps** to start turn-by-turn guidance. Confirm its street
   sequence. Within the 90-second starting hold, use Recent apps to return to
   the test and tap **Begin driving**.
4. Switch back to Maps during the drive. Return to the app and pause the replay
   to hold a position while you compare Maps and **Inspect active Maps
   notifications**. The clock keeps running in Maps and while the screen is off.
5. Repeat with **Prepare reroute test** and compare what happens at 44th Avenue.
   Use a separate run for cancellation. End test navigation in Maps and stop
   any running replay. Restore the previous mock location selection. If the
   app reports pending cleanup, select it again and tap **Clear test providers**
   before restoring that setting.

The San Francisco test starts at `37.757907,-122.499320` on 40th Avenue and
ends at `37.750119,-122.506297` on 47th Avenue. The planned 1.49 km trace
turns right at Lawton Street and left at 47th Avenue. The first turn is
about 10 seconds into the drive at 10 m/s. The reroute trace turns south at
44th Avenue during the Lawton leg and heads west again at Moraga Street.
Recheck the street sequence in Maps before using either trace. Maps must
initially continue west past 44th Avenue for the detour to leave its route.
Road data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright).

| Check | Evidence to record |
| --- | --- |
| Idle and start | No active Maps notification before navigation. A fresh navigation post once Maps starts guidance. |
| Turn and distance | Compare the Maps banner with a frozen probe snapshot on each leg. Record agreeing, conflicting, or missing arrows and step distances. Check that remaining trip distance stays separate. |
| Background and screen off | Compare callback counts and timestamps before and after a moving segment. Record the screen state reported by the probe for each inspected sample. |
| Reroute | Compare the Maps banner, notification key continuity and any removal, stale guidance, or replacement during and after recalculation. |
| Arrival and cancel | Observe them in separate trips. For each, inspect whether the navigation card changes or disappears and whether the listener reports a removal. |
| Restore | End test navigation, stop injecting fixes, remove the test providers, and restore the previous mock location selection. Confirm that the phone reports its regular providers. |

The 21-step local simulation reached completion on an Android 15 Google Play
emulator. The GPS replay supplied the public starting fix through both the GPS
and framework fused providers. Android removed both test providers after the
initial hold timed out during Maps first-run setup.

Maps `11.129.0103` on that emulator showed a straight departure from its
default position with a segmented arrow and no displayed step distance. The
matching active notification had a 126 × 126 bitmap, a whole-title `0 m`
token, and a subtext distance equivalent to the 37-mile trip summary. This
sample supports treating the `0 m` token as unavailable for that departure
layout. Leaving navigation returned Maps to the route preview and the probe
recorded Maps notification removals.

When the replay seeded the San Francisco starting fix again, Maps displayed a
0.9-mile route from 40th Avenue via Lawton Street and 47th Avenue. The bundled
trace follows that corridor. The app's fixes advanced about 180 m over
18 seconds with the emulator display asleep. Maps continued to show
**Searching for GPS** on that version during the framework mock run. Keep
Android playback results and Maps turn-by-turn results separate when recording
the test.

#### Emulator GPS input

If Maps holds the initial instruction while the in-app replay moves, play the
same trace from the emulator. End the app replay first so its test providers
have been removed. Open the emulator's **Extended controls → Location →
Load GPX/KML** and select the [direct trace](test-routes/sf-sunset-direct.gpx)
or the [44th Avenue detour](test-routes/sf-sunset-reroute.gpx). Set the
emulated position to the start point, open Maps navigation to the destination
listed above, and start the Maps probe in the debug app. Play the track at
1× and compare the Maps banner and probe snapshots at each turn. The GPX
timestamps provide a 15-second starting hold, a 149-second drive, and a
10-second arrival hold. The emulator can run as a standalone SDK tool.
[Android Emulator location controls](https://developer.android.com/studio/run/emulator-extended-controls#location)

The Android 15 emulator's console GPS input advanced turn-by-turn guidance
on Maps `11.129.0103`. The live notification and Maps banner agreed at both
turn checkpoints.

| Maps banner | Probe bitmap and step distance | Trip-distance subtext |
| --- | --- | --- |
| Right in 100 ft | Right, 30 m | 1,448 m |
| Left in 0.3 mi | Left, 483 m | 1,287 m |

Along the first turn and westbound leg, the display was asleep for 24.5 seconds
of replay. The listener retained same-key navigation updates marked
`screen off`, including a change from a 644 m step distance to 483 m.
The snapshots exposed both arrows as 126 × 126 bitmaps. At the end of the
direct trace, Maps showed the final arrival screen and the active snapshot
found no Maps notification. The last recorded navigation post had an empty
title and a 46 m trip distance in subtext.

The corresponding Kotlin profile checks the recorded emulator configuration,
navigation category, and the exact left or right bitmap fingerprint. It
reads only the whole notification title for step distance. Missing or zero
step distances, additional arrow shapes, and target-phone layouts stay
unavailable until independently verified.

On the second trip, Maps initially showed a left turn at 47th Avenue in
0.2 mi. The detour down 44th Avenue changed the next instruction to a right
at Ortega Street. After the replay turned onto Moraga Street, Maps offered a
left turn at 45th Avenue in 200 ft. The probe matched the left arrow and
read 61 m in the title, with 805 m in the trip summary. Cancelling the
second trip left no active Maps notification.

#### Automated emulator test

Use a dedicated Android Emulator and Python 3.10 or newer. Turn the display
on, unlock it, and use `adb devices` to find its serial. Build both APKs from
the repository root.

```powershell
.\gradlew.bat --dependency-verification strict :app:assembleDebug :app:assembleDebugAndroidTest
python -B tools/driving_test.py --serial emulator-5556 --simulation-only
```

On Linux or macOS, invoke the wrapper with `bash ./gradlew`. Replace
`emulator-5556` with your emulator's serial. The harness installs the debug
app and its instrumentation APK. The simulation-only run steps through the
23 checkpoints in the app without changing location or notification access.
For live runs, the runner waits for instrumentation to start before granting Notification access; starting instrumentation restarts its target process. If an existing grant has lost its binding, the emulator-only runner rebinds that listener and restores the original grant on exit, including partial failures.

The live test uses an Android 15 Google Play AVD with Google Maps
`11.129.0103`, the `en-US` locale, and 420 dpi density. The notification arrow
assertions use the bitmaps captured on that profile. Complete Maps first-run
setup, allow location and navigation notifications, and end any active
navigation. Stop the app's **GPS replay** if it is active.

```powershell
python -B tools/driving_test.py --serial emulator-5556
```

The runner uses emulator GPS input for the public direct route and detour. It
attaches from the Compose launcher once Maps shows a readable turn and
compares the fake candidate frame with the notification and Maps banner. It
checks the exact screen-off notification arrow and step distance against the
fake display frame, rerouting, clearing after arrival and cancellation,
and explicit Stop while Maps continues. It checks that a separate trip needs
a new attachment. The harness temporarily disables Maps picture-in-picture
so it can switch back to the same full-screen Maps task after Attach or Stop.
It restores that setting and the emulator GPS position and removes any
Notification access it granted. If Android has no original GPS fix, set one
in Extended controls or pass `--restore-position LATITUDE LONGITUDE ALTITUDE`
with the position to restore. Use `--verbose` to print the ADB commands.
Run the live test locally where Maps can calculate routes. GitHub CI checks the
route fixtures and builds the instrumentation APK.

The milestone 1b emulator run attached at a 30 m right turn onto Lawton
Street. It accepted the next left-turn update while the emulator display was
asleep and matched the 483 m step shown after wake. Guidance cleared when
the arrival card disappeared, and the detour required its own attach. During
that attachment, the fake display followed the recalculated turns. Explicit
Stop left Maps navigating, and cancelling after reattaching cleared the
candidate again. Both replays used one destination per trip.

The roadmap handoff replay passed all 23 simulation checkpoints and both
live routes on the recorded profile. The screen-off notification and fake
display agreed on the 483 m left turn, including the independently encoded
candidate frame. The run also verified arrival, a separate trip requiring
attachment, rerouting, explicit Stop while Maps continued, and cancellation
after reattachment. Physical Pod rendering still requires the parked check.

The follow-up emulator replay passed both routes and all 23 simulation
checkpoints. In the same run, the active Maps notification suppressed idle
Compass before attachment, and Compass became eligible again after the
arrival card was dismissed. The emulator's Maps profile does not supply
physical-phone evidence for the inline turn confirmation.

The long-straight regression attaches to the existing navigation notification
at departure. In the emulator the initial cue left the fake display clear.
The same attachment then accepted the 30 m right turn, followed by the 483 m
left turn with the screen off. Reducer tests cover a wait beyond the
freshness window and withdrawal when the tracked notification is removed.

## Input boundaries

Package and profile checks establish the notification's origin. Validate the
content independently before it becomes guidance. Apply size limits before
copying or parsing text, enforce bounded icon dimensions and pixel counts
before processing, and cap how often repeated snapshots trigger parsing or
image work. Make the limits explicit in the implementation and test rejection
at their boundaries. Reject oversized or malformed fields instead of
truncating an instruction into something the parser might misread. Keep only
the latest pending snapshot for the active notification and process stop and
removal signals separately so bursts cannot delay teardown.

Keep `RemoteViews` optional and isolated behind a tested Maps layout profile.
Use a known layout only when captures show that it contains fields missing from
the ordinary extras. Limit traversal depth, view count, text length and image
work. Skip unexpected layouts or resources without following external image
references. If a layout is unknown, throws, exceeds a budget or yields
conflicting fields, an affected observation from the tracked source becomes
unavailable. Keep ordinary notification parsing independent of this extractor
and avoid deserializing arbitrary extras.

Only supported typed hints cross from the Maps parser into the session.
Examples include a known maneuver, a bounded distance in metres or a typed
unavailable reason. The session and fixed codec decide which display update is
allowed for the verified Pod profile. Notification data cannot invoke a
hardware operation or supply commands, raw frame bytes, characteristic IDs, or
timing controls. See [security and Pod safety](security-and-pod-safety.md).

## Parser and session rules

Keep Android notification objects and icon loading in `maps`. Pass plain Kotlin
values to the pure `:core` parser. Emit `GuidanceEvent` values for the app's
`session` coordinator to reduce into `GuidanceState`. The `ble` package sends
only what the codec can encode for the verified Pod profile.

For a first parser, normalize only a distance token that an observed layout
identifies as the next-step distance. Require a complete, nonnegative number
and a known unit. Use locale-aware number parsing with full token consumption
and normalize non-breaking spaces and Unicode digits where fixtures require
it. Convert km, ft and mi to metres, round once to the nearest metre, and
reject overflow. Keep an unrecognized or absent token as unknown.

| Signal | How to use it |
| --- | --- |
| Maneuver | Use an unambiguous instruction or a verified arrow mapping. Treat absent, conflicting or ambiguous evidence as unknown. A map pin, compass heading, generic U-turn or incomplete roundabout direction can lack the detail the Pod requires. |
| Distance to maneuver | Parse an observed step-distance field with the display locale and unit. Cover metric and imperial fixtures. Keep total trip distance separate and preserve absence as unknown. |
| Street | A text field may be a street, destination, status, or combined instruction. Use any relevant text only at the parsing boundary. Free-form text stays out of the first display contract. |
| ETA and trip summary | Leave the Pod bottom line and secondary maneuver blank in the first release. Later parsing must distinguish arrival time, remaining duration and total distance. |
| Rerouting and lost GPS | Invalidate the previous arrow while the route is unsettled. Resume on fresh, valid guidance for the same trip. |
| Arrival and removal | Distinguish a verified intermediate stop from final arrival. A removed navigation notification invalidates its guidance immediately. Resume through a replacement only within bounded recovery and with verified same-trip continuity. End the mirror on final arrival, confirmed cancellation, or recovery expiry. |

Stamp callbacks with the local mirror generation, notification key when
applicable, capture order, and monotonic receipt time before handing them off.
Emit `GuidanceAvailable`, `GuidanceUnavailable(reason)`, `SourceRemoved` and
`SourceDisconnected` according to the [guidance lifecycle](implementation.md#guidance-lifecycle).
Discard stale parser completions after a newer event, source removal, listener
disconnect, or rearm. Keep the Pod connection generation separate.

When the tracked source becomes unreadable, reroutes, disappears, or temporarily
disconnects, clear the desired display and pending screen updates immediately.
Use a bounded recovery window to check a replacement. Resume refreshes only
with fresh guidance and evidence that the same attached trip continues. A
temporarily unreadable route is still pending or active for
[Compass eligibility](feature-roadmap.md#2-compass-in-idle-mode). The
[Pod watchdog and recovery path](security-and-pod-safety.md#keep-traffic-and-recovery-bounded)
handles any previously displayed screen. User Stop invalidates the app session,
discards pending writes and cancels timers and reconnects while Maps continues
the trip.
After a process restart, mirroring starts disarmed. Reconcile a transient listener
reconnect only within the same armed session and while Notification access is
still granted. If the user revokes Notification access during mirroring, disarm
Maps and clear its pending writes. The eligible Pod connection can return to
clock mode. Revoking Nearby devices permission closes the link and cancels
recovery. A new user action is needed after restoring the applicable grant.

Keep capture event driven and reuse verified icon classifications within a
bounded session cache. A changed distance is actionable even when the arrow
matches. Coalesce intermediate distance updates and send the latest accepted
guidance through the paced transport. The transport's periodic display refresh
does not extend navigation freshness. After BLE reconnect, send only the
currently eligible validated hint and discard the old write queue. Measure Maps
callback gaps, including steady legs, before settling the freshness limit.
Keep the adapter idle while disarmed, apart from system service callbacks that
can be dropped at entry. See [power measurement and limits](feature-roadmap.md#6-save-power-without-sacrificing-accuracy).

Build parser fixtures from redacted probe captures and pair every fixture with
the corresponding Maps screen interpretation. Include turn-only, icon-only,
ambiguous and malformed frames, localized decimal and spacing variants,
destination distance versus step distance, reroute, notification replacement,
and a stale update delivered during teardown. Preserve unknown values and
exercise the Pod's verified clear behavior before allowing partial guidance.

Store sanitized cases under `core/src/test/resources/maps/` once the scaffold
exists. Each case should identify whether it is synthetic or captured, list the
Android and Maps versions for captured input, name the locale and extractor
profile, and state the expected outcome and source fields. Example unit cases
below demonstrate the normalized input boundary. They do not assume Maps puts
these strings into any specific extra.

| Synthetic input | Locale | Expected result |
| --- | --- | --- |
| Verified left arrow, step distance `180 m` | `en-IN` | Left at `180` metres |
| Verified right arrow, step distance `1,2 km` | `de-DE` | Right at `1200` metres |
| Verified right arrow, step distance `350 ft` | `en-US` | Right at `107` metres |
| Verified left arrow, only trip distance `2.1 km` | `en-IN` | `GuidanceUnavailable(MissingDistance)` |
| Bare street name, no verified arrow, step distance `40 m` | `en-IN` | `GuidanceUnavailable(UnknownManeuver)` |

## Audio and offline acceptance

Use the same phone, route, Maps settings and output during each baseline and
bridged run. Keep the companion status silent. Android and Maps handle
audio while the Pod receives GATT display data. The companion does not request
audio focus, play TTS, use the microphone, change audio routes or invoke listener
hints that suppress effects. The companion theme applies to its own UI. The
optional Pod Follow app setting can use the companion's light or dark mode.
Google Maps keeps its own appearance, voice settings and active trip when the
companion UI is recreated.

Compare Maps alone with Maps plus the Pod on the target phone speaker and
helmet intercom. Verify spoken turns, alerts-only, mute, and ordinary media
ducking with active playback. Repeat with the screen locked, during a Pod retry,
and after using Stop mirroring mid-trip. Missing, duplicated or rerouted audio
caused by the bridge blocks release.

For the offline proof, download an unexpired Maps area that covers the whole
single-destination route and load the chosen Maps voice while online. Keep
Bluetooth and location available while disabling mobile data and Wi-Fi. Run
both a **new** coordinate-based driving route started offline and a run that
loses network after guidance starts. Include screen lock and route end. Record
four independent outcomes for each run.

| Check | Evidence |
| --- | --- |
| Routing | Maps starts or continues driving guidance within the downloaded area. |
| Voice | Maps speaks the anticipated cues using the selected output and the cached voice. |
| Notifications | The listener receives timely direction and step distance from the active Maps source. |
| Pod | The physical display shows the matching arrow and distance and returns to its verified idle state after guidance ends. |

In a partial network-loss check on the recorded emulator profile, Maps began
the direct route online and the fake display attached at the 30 m right turn.
With Wi-Fi and mobile data disabled and no active default network, Maps
advanced to a 483 m left turn. The notification's step distance and the fake
display matched it within the same attachment. The run covered continuation of
an already calculated route. A fresh offline start with a downloaded area and
the target phone's cached voice and Pod rendering checks remain open.

### Automated fresh offline start

The signed-out test emulator offered sign-in and no offline map download menu.
With both network switches off and no downloaded area, the fresh coordinate
route did not start. The harness restored both switches after the expected
failure. Run the acceptance check below with a downloaded area to exercise a
fresh route and readable turns. [Download offline areas in Google Maps](https://support.google.com/maps/answer/6291838?co=GENIE.Platform%3DAndroid)

Use the dedicated awake, unlocked emulator and the same build and Maps profile
as the [automated emulator test](#automated-emulator-test). Before running, use
Maps to download an unexpired offline area that covers the public Sunset
District trace. Verify the download in Maps and end any active navigation.
The runner uses the emulator's configured Wi-Fi and mobile data switches.

```powershell
python -B tools/driving_test.py --serial emulator-5556 --offline-start
```

The runner records both switch settings, disables Wi-Fi and mobile data, and
waits for Android to report no active default network before launching a fresh
driving route to `37.751165,-122.506371`. It checks route start, the right turn
at Lawton Street, and the following left turn at 47th Avenue. It attaches once
and compares the supported arrows and step distances with the fake display.
The selected emulator's network and GPS settings are restored on exit. Run the
target-phone checks above to verify cached voice and physical Pod rendering.

Google documents offline driving within the downloaded area without live
traffic or alternate routes. Readable offline notifications and audible voice
require separate checks on the target phone. Offline multi-stop and two-wheeler
support have their own test gates. A failed two-wheeler run never falls back
automatically to driving.

See [Android audio focus](https://developer.android.com/media/optimize/audio-focus),
[Android BLE in the background](https://developer.android.com/develop/connectivity/bluetooth/ble/background),
[Google Maps offline areas](https://support.google.com/maps/answer/6291838?co=GENIE.Platform%3DAndroid),
and [Google Maps voice guidance settings and downloads](https://support.google.com/maps/answer/11523237?co=GENIE.Platform%3DAndroid).
