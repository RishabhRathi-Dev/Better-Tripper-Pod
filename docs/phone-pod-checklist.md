# Maps and Tripper Pod acceptance checklist

The rider confirmed **r10 rendered bench arrows, but no Maps guidance or stationary
GPS Compass**. The [r11 follow-up](r10-stationary-ride-followup.md) addresses the
departure cue and attach/send flow. Live physical acceptance remains pending.
Record the exact APK filename and SHA-256; software tests alone do not establish
physical acceptance.

Install the signed ARM release from the [build guide](../README.md). Update
`app.bettertripper.android.apps.maps` in place with the same signing key to keep
your setup. One APK contains both Maps and the Pod controls. Android's
Notification access setting can stay off.

Operate the phone while parked. Use a passenger/observer or controlled ride for
moving checks. Initially leave auto-connect, the next-trip watcher and Compass off.

## Parked setup and first live cue

The [automatic symbol check](automatic-symbol-check.md) runs all 32 main arrows,
14 non-roundabout following arrows and eight fixed Compass directions with one tap, recording
write failures and rider-marked missing/wrong samples in a copyable report.
Roundabout exit numbers are checked only on the main arrow.

- [ ] Open **Better Tripper Pod**. Verify the map appears, tap **Pod**, then use
  Back to return to the map. Confirm both screens use the same app task.
- [ ] Stop competing Pod apps. Open **Pod → Open Pod controls → Set up your Pod**, grant Nearby
  devices access, scan before ignition-on, select your Pod and enter its displayed
  PIN. Confirm the physical setup cue only when seen.
- [ ] Reconnect the remembered Pod and check its clock. Physically verify and
  confirm at least one main-arrow sample at **167 m** on this selected Pod. Check
  left/right and a following-arrow sample too. Record the actual rendering.
- [ ] **Maps guidance settings** must show **Built-in Maps symbols (32)** with
  glyphs and registration for both arrows. Empty **Saved corrections** is normal;
  no individual default-icon capture is needed. Check any existing disabled or
  changed correction.
- [ ] Start a route in the same patched Maps app. In Pod controls, choose
  **Use connected Pod for navigation → Send current Maps trip to Pod**. If the
  trip was attached as a preview before connecting, use **Send Maps guidance to
  Pod** instead. Verify the selected Pod, attached trip and enabled output.
  Compare a recognized current maneuver/distance with the physical Pod.
- [ ] The known neutral departure arrow should now use the straight Pod glyph
  when Maps supplies a valid distance. Rerouting, negative distances and unknown
  symbols still wait; a fresh supported cue recovers without another attach/arm.

Bench commands working does not prove the live Maps path is attached and armed.

## Next-trip preview while parked

- [ ] End navigation. In **Pod**, tap **Attach the next Maps trip**. Return to
  the map and reopen **Pod**. Check that **Cancel next-trip attachment** works.
- [ ] Request a preview again and start directions from Pod controls. Verify the
  new trip attaches once and the Pod stays disarmed until you choose to send.
  Repeat with an ordered route. End each trip before the next check.
- [ ] Confirm GPS replay stays unavailable during a trip or pending preview.
  Opening a search or shared link from Pod controls should cancel the preview request.

## Controlled ride and recovery

- [ ] Check two different consecutive turns. The main arrow/distance must match
  Maps' current step; the small arrow is the maneuver **after** it. Observe a pair
  advance, such as **left / right → right / destination**, on the physical Pod.
- [ ] Check decreasing distance, metre/kilometre changes and a roundabout if
  available. Missing following data should blank only the small slot while a
  valid main turn continues. Record wrong, missing and delayed cues separately.
- [ ] Lock the phone for **5–10 minutes** spanning several turns. Guidance should
  advance without reopening Pod controls. Record clock-only intervals, drops,
  recovery delays and whether unlocking changes them. Check voice/headset routing.
- [ ] When Maps hides guidance for rerouting/source loss, old Pod turns must stop
  refreshing; fresh usable guidance should recover. A background route refresh
  with a usable Maps turn card should not itself force the Pod to its clock.
- [ ] Parked, cycle ignition/drop the link during an active session. Reconnect the
  same Pod and verify only the current fresh pair returns. Repeat with the phone
  locked; record recovery time and any stale turn.
- [ ] Test arrival and **Stop Pod connection**, including during retry. Stop must
  end output/recovery while Maps remains usable. Ignition must not revive a stopped
  session. A separate trip needs explicit attachment and arming with the watcher off.

Withdrawal stops refresh; immediate blanking/native-clock return is not promised.
Record the actual watchdog/disconnect and clock-return time.

## Separate clock-only failure causes

When parked, use **Ride diagnostics → Mark test moment**, then **Copy report**.
Record Maps' cue, the phone's Pod preview and both physical arrows at that time.

| Evidence | Failure boundary to investigate |
| --- | --- |
| Maps waiting; visibility/distance/extraction unavailable | Source extraction or eligibility, before BLE |
| Phone guiding; output disarmed or setup unverified | Selected Pod, attachment or arming |
| Output eligible; no live navigation write submitted | Scheduling or transport admission |
| Navigation write submitted, then timeout/disconnect without completion | Android/BLE delivery or deadlines |
| Navigation write completed; physical Pod still shows clock | Hardware rendering/protocol or later refresh gaps |
| Only keepalive or bench writes complete | Live Maps delivery remains unproven |

**Android write completion is not proof of a rendered arrow.** Pair submitted and
completed **navigation** writes with physical observations; keepalive callbacks
prove neither arrow slot.

## Optional checks after guidance passes

- [ ] Test Nearby permission loss/Bluetooth off, then explicit restoration and
  reconnect. Denying status notifications alone should not revoke guidance.
- [ ] With Maps ended, test idle GPS Compass with precise Location and movement.
  Stationary/poor GPS withdraws heading; navigation suppresses Compass. Test
  stationary direction with **Mounted phone (magnetic)**, calibrate the secured
  mount and use **Save and start Compass**. A later session can reuse that
  [saved alignment](r19-mounted-compass-lean.md) if the mount is unchanged.
  After a brief same-Pod radio interruption, Compass should resume only with a fresh
  heading after reconnect.
- [ ] Compare the same patched APK under matched conditions, unplugged:
  **A: Pod connection stopped; B: connected, attached and armed**. Run 30–60 minutes
  each, then reverse order. Record battery points/hour alongside cue quality and
  drops. Stock Maps is a separate comparison because its version/package may differ.

## Record

Phone / Android / power-saving setting: ____  Maps version / language: ____

Pod model / firmware: ____  APK / SHA-256: ____  Date / route: ____

| Check | Physical main / following | Phone preview / output state | Timestamp / diagnostics |
| --- | --- | --- | --- |
| Parked samples and attach/arm | | | |
| Consecutive turn pair | | | |
| Locked-phone guidance | | | |
| Reroute / unavailable cue | | | |
| Reconnect | | | |
| Arrival / Stop / later trip | | | |

Mark unexercised cases. Exclude PINs/private route details from shared reports.
Details: [Pod transport](pod-transport.md), [default symbols](maps-default-symbols.md),
[patched Maps updates](maps-updates.md).
