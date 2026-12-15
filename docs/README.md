# Documentation

Start with the [project overview](../README.md) for scope and local builds, the
[contribution guide](../CONTRIBUTING.md) for development checks, and the
[ownership notice](legal-and-attribution.md) for third-party rights. This is a
source-only hobby project; local APK references are not distributed downloads.

## Setup and architecture

| Guide | Contents |
| --- | --- |
| [Phone and Pod checklist](phone-pod-checklist.md) | Parked setup and target-device validation |
| [Engineering reference](engineering-reference.md) | Detailed overview, protocol frames, validation matrix, and preserved development notes |
| [Implementation](implementation.md) | Android modules, UI, permissions, and lifecycle |
| [Logic walkthrough](logic-walkthrough.md) | State transitions, failure handling, and regression coverage |
| [Feature roadmap](feature-roadmap.md) | Feature scope and acceptance criteria |
| [Security and hardware safety](security-and-pod-safety.md) | Trust boundaries, write restrictions, and data handling |

## Protocol and navigation

| Guide | Contents |
| --- | --- |
| [Pod transport](pod-transport.md) | BLE setup, pairing, pacing, and recovery |
| [Pod resources](pod-resources.md) | Display selectors and evidence limits |
| [Automatic symbol check](automatic-symbol-check.md) | Parked rendering checks and reports |
| [Maps adapter](maps-adapter.md) | Standalone notification source, simulation, audio, and offline checks |
| [Upstream comparison](upstream-comparison.md) | Reference revisions, credits, and implementation decisions |
| [Host checks](../tools/tests/README.md) | Focused transport and compass verification |

## Experimental Maps integration

These guides describe version-specific local research. Some steps require local
third-party inputs that a fresh clone does not contain. Read the
[rights and distribution limits](legal-and-attribution.md) before using them.

- [Assembler and local build instructions](../tools/maps_embed/README.md)
- [Maps update workflow](maps-updates.md)
- [Full integration record](maps-full-integration.md)
- [Feature acceptance inventory](maps-integration-acceptance.md)
- [Default symbol registry](maps-default-symbols.md)
- [Guidance recovery](maps-guidance-recovery.md)
- [Native stream audit](maps-stream-audit.md)

## Development and device records

These are dated research and validation records. Historical build paths and
successful checks describe that particular revision and environment; they do
not establish current compatibility across devices.

- [Patched Maps decision and handoff](patched-maps-handoff.md)
- [Rootless integration prototype](rootless-integrated-prototype.md)
- [Phone and Pod ride log, 6 December 2026](maps-phone-ride-log-2026-12-06.md)
- [R10 stationary ride follow-up](r10-stationary-ride-followup.md) and [R11 signal readiness](signal-readiness-r11.md)
- [R13 diagnostics and recovery](r13-ride-followup.md)
- [R14 distance and connection follow-up](r14-ride-followup.md)
- [R15 native clock](r15-native-clock-only.md) and [R16 clock test](r16-native-clock-test.md)
- [Native-clock appearance investigation](native-clock-appearance-investigation.md)
- [R17 automatic appearance](r17-automatic-appearance.md)
- [R18 calibration and compass](r18-calibration-compass.md)
- [R19 mounted compass and lean](r19-mounted-compass-lean.md)
