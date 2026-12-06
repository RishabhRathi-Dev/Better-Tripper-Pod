# Phone/Pod test checklist

Copy **Better-Tripper-Pod-0.1.0-phone-test.apk** to your phone and open it to install: Android 12+, optimized release, local test certificate, package `dev.bettertripperpod`, about 2.8 MiB. Stop the separate debug copy if installed; use this copy for testing.

**Operate the phone only while parked.** Use an observer for timing. Initially keep auto-connect and the next-trip watcher off.

## Parked setup: two separate approvals

- [ ] Keep Bluetooth on; stop competing Pod apps. **Open Pod controls → Set up your Pod → Grant Nearby devices access → Scan for Pod** before ignition-on. Select your Pod and **Submit displayed PIN** using its six-digit PIN.
- [ ] **Confirm physical pairing cue → I saw the cue** only for an established success cue; otherwise stop. Then **Stop bench and disconnect → Reconnect remembered Pod** for fresh remembered setup before samples/handoff; check the clock.
- [ ] **Show [maneuver] sample** for each needed maneuver; verify arrow/167 m before **Confirm [maneuver] at 167 m on Pod**. Check Day/Night. Library browsing is not approval; glyph support is device-specific.
- [ ] **Use connected Pod for navigation**; grant Notification access. Start Maps navigation, return parked and **Attach current Maps trip**. **Review supported turn**: compare arrow/next-step distance before **Arrow and distance match**. Approve supported cues individually; leave unknowns unavailable. **Send Maps guidance to Pod** and verify physical output.

If Android reports restricted settings, use this app's **Settings → Apps → Better Tripper Pod → More → Allow restricted settings**, then retry Notification access. [Android's instructions](https://support.google.com/android/answer/12623953?hl=en).

## Maps guidance and Stop

- [ ] Check turns, decreasing step distance and metre/kilometre transitions while locked. Compare speech/alerts/audio routing with Maps alone. Record wrong, missed and delayed displays.
- [ ] Observe rerouting, stale/unreadable cues and arrival/end: old guidance must stop refreshing. With the next-trip watcher off, a separate trip needs explicit attachment. Mark unexercised cases.
- [ ] Parked: **Stop Pod connection** during guidance and during retry. Connection, Compass and recovery stop while Maps continues; ignition cycling must not revive the stopped session. Withdrawal does **not** promise immediate blanking/native-clock return: record watchdog behavior and clock-return time.

## Reconnection and permissions

- [ ] Active session: cycle ignition, including while locked. Time recovery to **Pod connected**; check same-Pod recovery without stale turns. **Try reconnect now** advances retry. Test [auto-connect modes](feature-roadmap.md#4-auto-connect-on-ignition-and-recover-a-dropped-link) separately.
- [ ] Nearby permission loss/Bluetooth off must stop BLE; restore and reconnect explicitly. Notification-access loss stops Maps output but may retain the eligible clock link. Denying silent status notifications alone must not revoke guidance.

## Idle Compass

- [ ] Maps ended, Pod ready: enable **Show Compass when idle**. Default **Bag / pocket (GPS)** needs precise Location and movement (at least 2 m/s). Start from visible controls; test locked-screen delivery. Stationary/poor GPS withdraws heading; phone orientation must not affect it.
- [ ] Optional **Mounted phone (magnetic)**: secure phone top-edge-forward, below 70° above horizontal. **Calibrate mount**, confirm placement, hold still until **Save alignment**, then **Confirm phone is secured in the calibrated mount**. Compare an independent compass. No Location needed; interference remains possible. Reconfirm after reconnect; recalibrate after repositioning. Choose GPS before removing the phone.
- [ ] Navigation/pending Maps guidance suppresses Compass. Poor/stale magnetic data withdraws heading without silently switching to GPS.

## Paired battery check

- [ ] Match route, phone, Maps mode, voice/headset, brightness/lock pattern, network, Bluetooth, battery saver and starting charge/temperature. Run unplugged, without recording/probes.
- [ ] **A: Maps alone** — stop/force-stop the companion. **B: Maps + bridge** — connect, attach and enable approved output. Run **30–60 minutes each**, repeating A→B then B→A. Keep Compass off; test idle Compass separately.
- [ ] Record cue quality, drops/recovery and typical/worst turn-to-Pod delay alongside power. **Battery points/hour = (start % − end %) × 60 ÷ minutes**. Lower drain with worse guidance fails.

## Results

Phone/Android: ____  Maps version/language: ____  Pod model/firmware: ____

APK/SHA-256: ____  Date/route: ____  Failures or unexercised checks: ____

| Order / A or B | Minutes | Battery start→end / points per hour | Wrong/missed cues | Drops / recovery | Delay / heat / notes |
| --- | --- | --- | --- | --- | --- |
| 1 | | | | | |
| 2 | | | | | |
| 3 | | | | | |
| 4 | | | | | |

Parked: **Ride diagnostics → Mark test moment**; **Copy report** afterward. Logs do not prove rendering. Exclude PINs/private route details. Details: [Maps](maps-adapter.md), [Pod](pod-transport.md), [Compass/battery](feature-roadmap.md).
