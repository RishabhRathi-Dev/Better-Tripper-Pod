# Tripper Pod display resource catalog

The Royal Enfield Tripper Pod is a round color TFT with firmware-rendered arrows, digits, labels, and status screens. Better Tripper Pod sends numeric values, icon selectors, and a day/night flag. The reviewed references do not expose a way to upload fonts, bitmaps, arbitrary text, or color palettes. This catalog covers the resources documented by Royal Enfield or identified by the two reference implementations. It is not a complete inventory of private firmware assets, and it does not cover the Tripper Dash or the motorcycle's main instrument cluster. [Royal Enfield Meteor 350 guide](https://www.royalenfield.com/in/en/support/digital-quickstart/meteor350/rider/) · [Upstream Pod protocol](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md)

**Evidence:** A vendor manual documents stock behavior. A hardware capture establishes the bytes used on one setup, and a display observation establishes what rendered there. A software fixture checks which bytes a reference generates. The upstream icon table supplies labels, while its mapping section qualifies some of them as likely. The [release write allowlist](security-and-pod-safety.md#allowlisted-pod-operations) is the source for live Android writes. This catalog enumerates known meanings, candidates, and unknown values without adding permissions to send them.

## Navigation icons

In the `10 11` navigation frame, byte `2` selects the large current maneuver and byte `7` selects the small following maneuver. These are hexadecimal selectors and their slot matters. Royal Enfield's Meteor 350 guide describes the secondary arrow appearing when the current turn is under 100 m and a subsequent maneuver is available. Treat that as official-app display behavior until the target Pod shows whether code, firmware, or both enforce it. [Manufacturer layout example](https://flyingflea.royalenfield.com/content/dam/open-pdf/royal-enfield-meteor_350-dual-discs-non-abs-owners-manual.pdf#page=39) · [Upstream icon table and mappings](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md#L171-L227)

The first release can send only the four initial current maneuvers for a verified Pod, with `FF` in the next slot and `FF FF FF` in the bottom line. The rows below describe the full `00`–`FF` selector space in the reviewed evidence. A listed glyph, fixture, or range is separate from support in the app.

| Hex | Meaning in the reference | Evidence or slot restriction |
| --- | --- | --- |
| `00` | Destination | Large-icon hardware capture |
| `01`, `02` | Destination on left, on right | Icon table |
| `03`, `04` | Right-side merge, left-side merge | Icon table. Confirm meaning from the rendered arrow before mapping a Maps cue |
| `05`, `06` | Fork right, left | Icon table |
| `07`, `08` | Off-ramp right, left | Icon table |
| `09` | Continue straight | Upstream reports checking on the Pod |
| `0A` | Clockwise roundabout without an exit number | Icon table |
| `0B`–`13` | Candidate clockwise family, exits 1–9 | India fork uses these bytes for left-hand traffic and has byte tests. Its inline direction label differs from upstream. Verify rendering and orientation |
| `14`, `15` | Turn left, right | Hardware capture for large `14`. `15` comes from the icon table and mapping |
| `16`, `17` | Sharp left, right | Icon table and Waze mapping |
| `18`, `19` | Slight left, right | Icon table also calls these keep-left/right variants. See the slot-specific mappings below |
| `1A` | Clockwise U-turn | Icon table |
| `1B` | Merge without an indicated side | Icon table |
| `1C` | Recalculating screen | Render reported with a special packet layout. Sources disagree on using `1C` as an ordinary maneuver |
| `1D`, `1E` | On-ramp right, left | Icon table. `1E` has conflicting interpretations |
| `1F`, `20` | Slight right, left on-ramp | Icon table. `1F` has conflicting interpretations |
| `21`, `22` | Sharp right, left on-ramp | Icon table |
| `27`, `28` | Soft exit or keep right, left | Upstream reports checking both large icons on the Pod |
| `2B`, `2C` | Lane emphasis left, right | Reference uses these as small keep/exit cues |
| `2D`, `2E` | Slight right, left off-ramp glyphs | Upstream reports checking both on the Pod and uses them for sharp exits |
| `2F`, `30` | Keep/sharp off-ramp right, left | Icon table |
| `31` | Counterclockwise roundabout without an exit number | Icon table |
| `32`–`3A` | Candidate counterclockwise family, exits 1–9 | Upstream uses this family for right-hand traffic. Software fixtures cover numbering. Target rendering needs verification |
| `3C` | Depart marker | Also borrowed as the small radar marker in the compatible reference layout |
| `3D` | Counterclockwise U-turn | Icon table and Waze mapping |
| `3E`, `3F` | Boat ferry, rail ferry | Icon table |
| `41` | Compass screen selector at byte `2` of a separate screen layout | Compass hardware fixtures. Byte `10 = 41` in regular navigation is a different field |
| `42` | No mobile data indicator | Icon table only for our purposes. Do not substitute it for valid offline guidance |
| `44` | Low battery indication | Icon table. The manufacturer describes a phone battery warning. This is not a Pod battery reading |
| `45` | Route-start candidate when used in the large slot | Reported by the protocol notes, with a regression-only fixture and an unverified workflow. Upstream tried it in the small slot and saw no icon |
| `FF` | Blank | Use as the documented absent following-maneuver sentinel. Do not assume it clears the current screen |
| `23`–`26`, `29`–`2A`, `3B`, `40`, `43`, `46`–`FE` | Unassigned in the reviewed evidence | Leave disabled. A byte used elsewhere in a packet has no implied meaning as a maneuver selector |

The reference uses `28`/`27` for large keep-left/right and `2E`/`2D` for large exit-left/right. Both small arrows use `2B`/`2C` for those left/right cues. Both references send `3D` for Waze's generic U-turn. That mapping does not establish the correct direction for a Google Maps U-turn. Numbered roundabouts use `base + exit` for exits 1–9. Require a supported direction family, a reliable exit number, and confirmation in the intended slot before adding a selector. Missing data produces no numbered code. [Upstream codec](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperProtocol.java) · [India fork roundabout defaults and tests](https://github.com/Fahrudeen/wazetripper-india/commit/0f07c323ee434e4c74e1fee374e1baa117783a0b)

The upstream untested ranges overlap selectors reported elsewhere in the same repository. For `27` and `28`, prefer the specific observations of the large exit icons. For `41`, use the captured Compass screen and its distinct payload. The old radar fixture with small `45` is tagged as a real transmission, and the protocol reports the Pod drew no small glyph. The newer small `3C` layout is the reference radar variant. Neither enables radar in the app. [Upstream icon and radar notes](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md#L149-L204) · [Packet fixtures](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/test/com/waze/wazetripper/PacketsCheck.java#L145-L193)

## Compass symbols

Compass is a later idle screen with `10 11 41` at bytes `0..2`. Its template sets byte `6` to the day/night flag, byte `7` to `FF`, bytes `11..13` to `FF FF FF`, and byte `14` to the heading. Bytes `3..5`, `8..10`, and `15..17` are zero. The ordinary CRC follows at `18..19`. Use a separate typed operation and wait for profile approval. Directions select firmware arrows by sector. [Compass layout, heading checks, and fixture](feature-roadmap.md#2-compass-in-idle-mode)

| Direction | N | NE | E | SE | S | SW | W | NW |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Byte `14` | `10` | `50` | `20` | `70` | `40` | `80` | `30` | `60` |

## Digits, units, and fixed characters

The display formats binary values in its own font. `0`–`9`, decimal separators, time separators, and unit labels appear as firmware glyphs. There is no character-map command or arbitrary string field in the reviewed protocol. The official display illustration shows metre and kilometre labels with numeric examples. Android locale can affect how we parse Maps distances. It does not select the Pod's font, script, decimal punctuation, or unit labels. [Manufacturer display illustration](https://flyingflea.royalenfield.com/content/dam/open-pdf/royal-enfield-meteor_350-dual-discs-non-abs-owners-manual.pdf#page=39) · [Upstream packet fixtures](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/test/com/waze/wazetripper/PacketsCheck.java)

| Resource | Bytes and format | Display boundary |
| --- | --- | --- |
| Distance to turn | Navigation `3..5`. Unsigned big-endian value plus unit `01` for metres through 999 or `02` for tenths of a kilometre from 1,000 m | Input `167 m` becomes `00 A7 01`. Input `2,542 m` becomes `00 19 02`, representing 2.5 km. Convert `ft` or `mi` from Maps before encoding. No imperial unit code is verified here |
| Total distance | Navigation `11..13`. Same encoding as distance to turn | Uses the shared bottom display line |
| Time remaining | Navigation `11..13`. `[hours, minutes, 00]` in the reference | The Pod formats the numeric duration. Eight minutes is `00 08 00` |
| ETA | Navigation `11..13`. `[hour, minute, 00]`. 24h hour is `0..23`. The reference's 12h hour is modulo 12 with `40` for AM or `80` for PM ORed in | For example, 17:28 encodes `11 1C 00` in 24h or `85 1C 00` in 12h. This is a numeric format, not permission to send letters |
| Blank bottom line | Navigation `11..13 = FF FF FF` | Absent optional data. There is no general-purpose blank-screen command |
| Native clock | `50` with hour and minute at bytes `1..2`. The approved setup form uses 24h hours `0..23`. The reference 12h format uses `1..12` with `40` added for AM and no bit for PM | Sets the time value. The Pod controls clock mode and appearance independently |
| Pairing PIN | `21 01` asks the Pod to show its generated PIN. Command `20` carries the user-entered digits as ASCII in `1..6` with zero padding when applicable | The vendor documents six displayed digits. Preserve leading zeros and enforce the verified device profile's length. These bytes are for the pairing exchange |

The references do not expose street names, destinations as text, free-form messages, custom fonts, emoji, or Unicode codepoints on the Pod. Keep those in the phone UI where appropriate.

## Colors, backgrounds, and intensity

| Resource | Known behavior | Control from the companion |
| --- | --- | --- |
| Day background | Royal Enfield describes a bright white display | Byte `6 = 00` in an approved navigation frame or a separately approved Compass frame |
| Night background | Royal Enfield describes a dark display. Exact RGB and brightness are unspecified | Byte `6 = 01` in the same screen types. Validate the visual change per Pod profile |
| Distance-dependent arrow fill or emphasis | Royal Enfield describes an arrow filling as the turn approaches. The upstream codec labels part of byte `6` as intensity. The reference values below are not a calibrated palette or verified visual levels | Reference only. Use the approved `00`/`01` values in the initial implementation |
| Orange and green helmet graphics | The vendor's startup and pairing flow names these colors | Firmware state graphics. No independent color or bitmap control was found |
| Other foreground/background colors | Official images show warm-colored arrows. Exact colors for glyphs, panels, brand marks, and overlays are unspecified and should not be sampled as normative RGB | There is no confirmed RGB field, brightness command, or uploadable palette in the reviewed path. Phone themes are independent. [Official Meteor 350 product image](https://www.royalenfield.com/content/dam/royal-enfield/india/motorcycles/specifications/royal-enfield-meteor-350-technical-specifications.pdf#page=5) |

Upstream encodes the following byte `6` values by **distance to the current maneuver**. Its example logic adds `01` at night. Do not treat these values as RGB, brightness percentages, or selectable app themes. The public Pod FAQ and model guide describe different stock day/night switching behavior, so do not infer a common schedule from the vendor pages. Our companion uses its explicit [appearance preference](feature-roadmap.md#7-dark-mode). [Royal Enfield Pod FAQ](https://www.royalenfield.com/in/en/motorcycles/tripper/) · [Meteor 350 guide](https://www.royalenfield.com/in/en/support/digital-quickstart/meteor350/rider/) · [Upstream intensity notes](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md#navigation)

| Turn distance | 0–10 m | 11–20 m | 21–45 m | 46–70 m | 71–95 m | 96+ m |
| --- | --- | --- | --- | --- | --- | --- |
| Reference day | `50` | `40` | `30` | `20` | `10` | `00` |
| Reference night | `51` | `41` | `31` | `21` | `11` | `01` |

## Native screens and overlays

| Resource | What is known | Project handling |
| --- | --- | --- |
| Power-on sequence | The Meteor 350 manual shows a Royal Enfield logo, orange helmet graphic, Built with Google branding, and software version on startup | Firmware rendered. No app asset or replay command is needed |
| Pairing and ready screens | The manual shows a PIN for initial pairing and a green helmet as the flow advances to guidance | Let the Pod display these states. Do not infer PIN acceptance from an Android write callback |
| Clock | Native screen when no display frame has been sent after setup. Separate from the bike's main clock. Clock retention across disconnection or ignition depends on the setup under test | Follow the [clock recovery plan](pod-transport.md#timers-and-recovery). The time write and appearance preference leave screen selection to the Pod |
| Route start and recalculating | Candidate `45` route-start glyph and `1C` special recalculating layout. The exact upstream fixtures are regression locks. Its protocol notes report recalculation rendering on a Pod | Reference only. The external fixture labeled `STOP_NAV` verifies a CRC, and does not establish a stop or clock command |
| Radar marker | Compatible mode borrows `3C` in byte `7` and the bottom line for radar distance. The proposed `8..9` distance has no confirmed rendering. The India fork changes the mode default | Outside the current display allowlist. No dedicated radar glyph was identified |
| Call overlay | Reference describes a distinct `40 05` command. Its exact fixture locks bytes. The upstream README leaves the workflow unverified | Outside scope. The companion requires no phone call data |
| Generic idle marker | A reference frame using `3C` can render a depart-style screen and still expire under the watchdog | Do not send it as a clock command or clear operation |

[Manufacturer startup flow](https://flyingflea.royalenfield.com/content/dam/open-pdf/royal-enfield-meteor_350-dual-discs-non-abs-owners-manual.pdf#page=41) · [Reference screens and overlays](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/docs/PROTOCOL.md#41-other-screens-and-commands)

## Phone assets and implementation use

Upstream's `TripperIconData.java` embeds a 192×192 bezel image for its Android overlay and panel. Its overlay draws its own connection indicator and uses phone UI colors. The India fork preserves these assets. They are not Pod firmware glyphs, fonts, or colors. Better Tripper Pod can use original artwork and accessible theme colors for UI and previews. Label a preview as illustrative unless it is based on a capture of the supported Pod. [Upstream phone bezel asset](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperIconData.java) · [Upstream Android overlay](https://github.com/jnsdias/wazetripper/blob/7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07/src/com/waze/wazetripper/TripperOverlay.java)

When adding a supported resource, record the Pod model and firmware, selector and slot, reference or capture, day/night result, and clear or timeout behavior. Verify the semantic Maps cue and the rendered Pod icon separately. Keep unassigned selectors and undocumented formats in static research notes or fake-transport tests. Do not enumerate unknown IDs on live hardware.
