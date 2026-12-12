# Signal inventory before r11

Reviewed against the r11 candidate source and retained validation on 12 December
2026. This is a readiness inventory, not an installation or physical acceptance.
The adapter is pinned to Maps **11.129.0103**.

The subsequent r12 candidate adds a [one-tap symbol sweep](automatic-symbol-check.md)
to collect physical results for this inventory, including both slots and Compass.

## What the count means

There are **32 normalized navigation meanings**, shared by the main and following
recognizers. There are 32 distinct main selectors and 30 distinct following
selectors: small keep/exit left share one glyph, and small keep/exit right share
another. A known Maps artwork alias does not add another Pod meaning.

The rider confirmed four **Day main-slot bench samples** in r10: straight, left,
right and destination. There is no supplied physical confirmation for other
main glyphs, any following glyph, Compass, or Night appearance. Live Maps-to-Pod
guidance remains unconfirmed even for those four rendered samples.

## Complete navigation mapping

Values below are hexadecimal selector bytes, not pictures of the firmware glyphs.
“Day sample” records only the rider's bench observation.

| Meaning | Main | Following | Physical evidence on this Pod |
| --- | --- | --- | --- |
| Straight | `09` | `09` | Main Day sample |
| Left | `14` | `14` | Main Day sample |
| Right | `15` | `15` | Main Day sample |
| Destination | `00` | `00` | Main Day sample |
| Sharp left | `16` | `16` | Pending |
| Sharp right | `17` | `17` | Pending |
| Slight left | `18` | `18` | Pending |
| Slight right | `19` | `19` | Pending |
| Keep left | `28` | `2B` | Pending |
| Keep right | `27` | `2C` | Pending |
| Exit left | `2E` | `2B` | Pending |
| Exit right | `2D` | `2C` | Pending |
| Clockwise U-turn | `1A` | `1A` | Pending |
| Counterclockwise U-turn | `3D` | `3D` | Pending |
| Clockwise roundabout, exit 1 | `0B` | `0B` | Pending |
| Clockwise roundabout, exit 2 | `0C` | `0C` | Pending |
| Clockwise roundabout, exit 3 | `0D` | `0D` | Pending |
| Clockwise roundabout, exit 4 | `0E` | `0E` | Pending |
| Clockwise roundabout, exit 5 | `0F` | `0F` | Pending |
| Clockwise roundabout, exit 6 | `10` | `10` | Pending |
| Clockwise roundabout, exit 7 | `11` | `11` | Pending |
| Clockwise roundabout, exit 8 | `12` | `12` | Pending |
| Clockwise roundabout, exit 9 | `13` | `13` | Pending |
| Counterclockwise roundabout, exit 1 | `32` | `32` | Pending |
| Counterclockwise roundabout, exit 2 | `33` | `33` | Pending |
| Counterclockwise roundabout, exit 3 | `34` | `34` | Pending |
| Counterclockwise roundabout, exit 4 | `35` | `35` | Pending |
| Counterclockwise roundabout, exit 5 | `36` | `36` | Pending |
| Counterclockwise roundabout, exit 6 | `37` | `37` | Pending |
| Counterclockwise roundabout, exit 7 | `38` | `38` | Pending |
| Counterclockwise roundabout, exit 8 | `39` | `39` | Pending |
| Counterclockwise roundabout, exit 9 | `3A` | `3A` | Pending |

Sources: [recognition registry](../app/src/main/kotlin/dev/bettertripperpod/maps/EmbeddedMapsSymbolRecognizer.kt),
[main encoder](../core/src/main/kotlin/dev/bettertripperpod/core/protocol/PodCodec.kt),
[following encoder](../core/src/main/kotlin/dev/bettertripperpod/core/protocol/PodFollowingManeuver.kt).

## Aliases and limitations

- R11 adds the observed neutral departure shape, `ic_depart/type=1/side=3/subtype=0`,
  unmirrored, as **straight**. This uses `09`, not the catalog's separate depart
  marker. Other departure shapes remain unregistered. No cardinal bearing is inferred.
- Maps mirrors shared artwork for some left/right cues; recognition checks the
  artwork together with type, side, subtype and mirror. The filename alone is
  insufficient to select direction.
- Arrival on the left or right becomes the generic destination symbol; destination
  side is not retained on the Pod.
- Recognized on-ramp shapes become the corresponding turn/slight/sharp/keep or
  native straight fallback. Recognized off-ramp angles become exit-left/right,
  or Maps' straight fallback. Dedicated ramp artwork is not fully preserved.
- Complete roundabouts need a supported exit **1–9** and consistent rotation
  metadata/artwork. Entry-only, exit-only, absent exit, exits outside 1–9 and
  inconsistent rotation have no automatic numbered mapping. Locale is not used
  as a substitute for this evidence.
- Directionless merge, ferry, unknown artwork and other unregistered shapes
  have no automatic live mapping. Some extra firmware candidates exist in the
  [resource catalog](pod-resources.md); a catalog entry is not a supported Maps cue.
- Explicit saved corrections/disables take precedence over matching defaults.
  Embedded defaults require normal selected-Pod setup and explicit trip arming;
  they do not wait for or fabricate 32 individual bench confirmations.

## Main, following and unavailable states

The main arrow and distance refer to the current maneuver. The small arrow is
the following maneuver from the **same observation**, with no second distance.
A missing or unreadable following step blanks only that slot (`FF`) when the
current cue remains valid. Missing/invalid current guidance withdraws both.

A valid symbol alone cannot produce output: the trip must be attached and armed,
the selected Pod ready, and the cue fresh with a valid current-step distance.
Negative or missing distance, stale/lost source, a suppressing reroute, completion
and an unrecognized current cue stop refresh. The app does not substitute an old
turn, promote the following turn, fabricate zero, or show a recalculation glyph.
Clock return depends on the Pod's timeout/reconnect behavior; withdrawal is not
an immediate-clear command. A destination cue can render before completion;
completed/arrival state ends the guidance refresh.

## Compass and other screens

Compass uses a separate screen with **8 directions**: N, NE, E, SE, S, SW, W, NW.
These are not part of the 32 navigation meanings. Maps must be known idle.

- GPS supplies direction of travel. Current policy needs at least **2 m/s
  (7.2 km/h)**, a reading younger than 3 seconds, bearing accuracy within 25 degrees,
  and the required location fields/permission. Stationary GPS cannot provide it.
- Mounted magnetic mode can work while stopped, with a calibrated, secured mount,
  confirmation for this connection and reliable current sensor readings. It uses
  magnetic north; GPS uses true north. Neither mode has physical acceptance in
  this session.
- Native clock sync and Day/Night appearance are implemented. Rerouting screens,
  separate route-start/depart markers, ferries, radar, call overlays, low-battery
  and no-data icons are not live Maps outputs. ETA, trip distance and other bottom-
  line content remain blank. Lane reference samples are not live lane guidance.

## Evidence and what remains

[Every default has software coverage](../app/src/test/kotlin/dev/bettertripperpod/maps/EmbeddedDefaultSymbolsTest.kt)
through recognition, paired source state, selected-Pod eligibility, encoding in
both slots, checksum, write guard and expiry, with independent expected selectors.
Alias and roundabout matrices reject unsupported shapes. These tests do not
establish the actual firmware picture or every native route situation.

The r11 real Maps emulator run observed departure/straight → right → left, with
following right → left → destination, including unavailable-distance withdrawal
and recovery. Fifty-six sampled publications matched their consumer sequence,
with no extraction errors or dropped publications. Constructed native-object
fixtures separately exercised departure and rejection cases. Other glyph families
were not driven on real routes in this r11 run.

R11 is therefore a **software-validated candidate**. The remaining evidence is
physical rendering in each slot and appearance, live Maps-to-Pod pair advancement,
Compass on the motorcycle, and sustained locked-phone/recovery behavior. Start
with the [parked live-cue checklist](phone-pod-checklist.md), then record each
remaining signal family without treating an Android write callback as a displayed
arrow. The [r10/r11 report](r10-stationary-ride-followup.md) records the exact build
and existing checks. No phone installation was performed for this inventory.
