# Native clock appearance investigation

Reviewed online on 12 December 2026. The initial issue was that the native
clock stayed light after selecting Night; it did not disappear. The later
R16 observation below began with the native clock already dark.

The experimental R14 custom clock was removed at the user's request in
[R15](r15-native-clock-only.md). The normal byte-6 Day/Night flag remains for
navigation and Compass. Native-clock appearance remains under investigation;
the public evidence below is retained without claiming a native-clock fix.

## What the public evidence supports

Royal Enfield's **Tripper Pod** FAQ describes an automatic night transition at
19:00. It does not document an override for the native clock. This is distinct
from ambient-light behaviour described for the newer Tripper Dash.
[Official Tripper FAQ](https://www.royalenfield.com/in/en/motorcycles/tripper/)

The Himalayan manual describes app-selectable day/night modes and a clock
fallback, but does not establish that the app's theme selection changes the
native clock or identify a command to do so.
[Official Himalayan 410 manual, Tripper section](https://www.royalenfield.com/content/dam/open-pdf/royal-enfield_himalayan-410-owners-manual-uk-euro-5.pdf#page=43)

The reviewed public implementations separate native time setting (`50`) from
navigation display appearance (`10 11`, byte 6). Native time has hour/minute
fields, with no documented theme byte. The reference accepts either raw
24-hour time or a 12-hour value with an AM flag. There is no evidence that
switching those representations would make a manual Night selection affect
the clock. Better Tripper Pod continues sending the actual local time.
[Upstream time encoder](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperProtocol.java#L82-L104)

Live remote refs matched the locally reviewed source: upstream main
`7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07`, and the India fork's actual
`codex/india-tripper-apk` branch
`0f07c323ee434e4c74e1fee374e1baa117783a0b`. The India changes cover Indian
roundabouts, radar handling and write timeouts; they do not add native-clock
theme control. The upstream issue list had no issues at review time.
[Upstream project](https://github.com/jnsdias/wazetripper) ·
[India branch](https://github.com/Fahrudeen/wazetripper-india/tree/codex/india-tripper-apk) ·
[India change discussion](https://github.com/Fahrudeen/wazetripper-india/pull/1)

Motolog advertises Light/Dark/Auto display controls, but the post does not
identify native-clock theme support or publish a corresponding protocol.
That is useful inspiration, not evidence for a new packet.
[Motolog display-control announcement](https://www.reddit.com/r/RoyalEnfieldHunter350/comments/1va0aj6/motolog_update_full_tripper_pod_display_control/)

## Historical R14 fallback, removed in R15

R14 introduced **Show themed clock when Maps is idle**, disabled by default.
It composed documented display fields: blank main and
following arrows, ordinary zero-metre distance, the selected Day/Night flag,
and current local 24-hour time in the bottom hours/minutes line. The documented
distance field supports metres or tenths of kilometres, not arbitrary `HH.MM`
formatting; R14 did not repurpose it as a clock. Bottom-line time is demonstrated
in the upstream captured 17:28 arrival-time frame.
[Display fields and icon table](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md#4-screens-cmd_navigate-10-11) ·
[Captured packet fixtures](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/test/com/waze/wazetripper/PacketsCheck.java)

That screen was an app-rendered fallback, not a native-clock override. R14's
codec and write-guard tests covered its field composition; its combined
physical layout was not established on this Pod. R15 removes the setting and
custom display path entirely. The R14 report and APKs remain historical
artifacts and are superseded.

Public research found no documented native-clock theme override; it does not
establish that no such mechanism exists in firmware. Further native-clock
investigation is pending. No time spoofing or undocumented clock field is
introduced by removing the fallback.

## Review of the Portuguese comments and native-clock byte 6

The boolean `is12h` selects the time format; it is not a night-mode option.
The native-time comment describes hour/minute, raw 24-hour values, and the
12-hour AM marker in byte 1. `buildSetTimePacket` allocates a fresh zero-filled
18-byte buffer, assigns only bytes 0, 1 and 2, then appends the CRC. Byte 6
therefore stays zero. The comment about activating byte 6 for the night theme
belongs to `buildCompassPacket`, whose command is `10 11`. The navigation
comment describes distance-dependent intensity plus one at night, or just
the night flag. The corresponding India implementation is unchanged.
[Upstream time and Compass encoders](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperProtocol.java#L93-L156) ·
[Navigation byte 6](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperProtocol.java#L177-L201) ·
[India time and Compass encoders](https://github.com/Fahrudeen/wazetripper-india/blob/0f07c323ee434e4c74e1fee374e1baa117783a0b/src/com/waze/wazetripper/TripperProtocol.java#L93-L156)

Manual synchronization and the reconnect handshake pass the saved 12/24-hour
choice directly to that encoder and queue its result without adding a theme
byte. The handshake schedules Resume, time synchronization and two pings;
it contains no theme-setting step. `TripperNight` reads Waze's map theme, and
its Portuguese comment specifically describes updating byte 6 in Compass and
navigation packets every two seconds.
[Manual sync](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperBridge.java#L299-L318) ·
[Handshake](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperBridge.java#L696-L718) ·
[Theme-reader scope](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperNight.java#L4-L12)

The native-time fixtures identified as real captures are 13:54 and 13:55 in
12-hour format, both with byte 6 zero. They are daytime fixtures, not a test
of a native night flag, and cannot establish that firmware rejects byte 6.
[Captured time fixtures](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/test/com/waze/wazetripper/PacketsCheck.java#L99-L108)

This source review provides no confirmation that byte 6 of `50` controls
native-clock appearance. At source-review time that was an untested firmware
hypothesis, not a demonstrated incompatibility. Normal native time synchronization stays
unchanged; the custom clock remains removed at the user's request.

## Explicit R16 test

The user has authorized a manual test of `50` with byte 6 set to `01`, using
the phone's current local time, compared with the standard `00` packet. It is
restricted to a ready remembered link in the visible parked bench before any
display screen is sent. Each request is one-shot, is not persisted, and never
replays automatically after reconnect. Normal time synchronization is unchanged.

The [R16 comparison procedure](r16-native-clock-test.md) records native clock
appearance through `00 → 01 → 00`. An Android acknowledgement is not proof of
a theme change, and sending `00` afterward is not a guaranteed restoration.
This test is intended to obtain physical evidence for the hypothesis; it does
not change the interpretation of the reference code above or establish a
native-clock Night feature in advance.

## R16 observation and R17 automatic policy

After installing R16, the rider reported that the native clock was already
dark and the standard `50` byte-6 `00` action did not turn it light. This is
not a demonstrated appearance round trip and does not prove that byte 6 is
ignored, that the clock follows a fixed schedule, or that an override is
impossible. Normal native synchronization remains unchanged.

R17 uses one app policy for companion screens, navigation and Compass: Day
from 07:00 inclusive to 19:00 exclusive, Night otherwise, in phone local time.
The official FAQ supports the evening time but does not give a morning time.
07:00 is an explicit approximation supported by a Scram owner's observation.
Manufacturer quick-start instructions also describe manually selected app
day/night mode without automatic switching; they do not resolve the native
clock's full behavior. No supported native-theme query or ambient-light
mechanism was found. The app schedule is not a claim of firmware equivalence.
[Official Tripper FAQ](https://www.royalenfield.com/in/en/motorcycles/tripper/) ·
[Owner's 07:00 observation](https://www.reddit.com/r/royalenfield/comments/10wyvoo) ·
[Manufacturer quick-start guide](https://www.royalenfield.com/in/en/service/quick-start/?motorcycle=Hunter+350) ·
[R17 implementation and validation](r17-automatic-appearance.md)
