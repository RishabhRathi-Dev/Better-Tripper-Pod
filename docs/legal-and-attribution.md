# Ownership, attribution, and project scope

## Purpose

Better Tripper Pod is an independent, noncommercial hobby project exploring
learning, interoperability, and new uses for lawfully owned Tripper Pod hardware.
The intent is to give owners more freedom to experiment with their devices
beyond the original intended workflow, in the spirit of fair use and research.
It is not an official product or a manufacturer-supported replacement.

## Third-party ownership and affiliation

The maintainer does not own or claim rights in:

- The Tripper Pod hardware, firmware, communication protocol, or built-in display assets.
- Google Maps software, map tiles, geographic data, navigation content, imagery,
  or other content provided by Google and its licensors.
- Royal Enfield, Tripper, Google, Google Maps, Waze, or other third-party names,
  logos, and trademarks.

Rights in these materials remain with their respective owners. Product names
are used to identify compatibility and explain the research. This project is
not affiliated with, sponsored by, endorsed by, or approved by Royal Enfield,
Google, or the authors of the reference projects. Protocol documentation and
implementation describe interoperability observations; they do not transfer
ownership of the underlying protocol or establish an official specification.

## Source-only publication

The project publishes source code and documentation, not compiled application
binaries. It does not distribute standalone APKs, embedded payload APKs, patched
Maps packages, app bundles, or firmware, and will not be published on the Google
Play Store. CI builds packages for validation without uploading binary artifacts.
Local development and device testing require building from source.

Google Maps packages, extracted proprietary resources, map datasets, and signing
keys must not be committed or attached to project issues or pull requests.
Historical integration records refer to local research files under ignored
directories; those paths are not download offers or files supplied by this repo.
The checked-in Gradle wrapper JAR is build tooling, not an application release.

The experimental Maps assembler requires separately supplied inputs. Having a
copy of an APK or owning a Pod does not itself establish permission to modify,
combine, redistribute, or use third-party software in a particular way. Use only
inputs and workflows you are entitled to use. This notice grants no rights in them.

## Fair-use intent and its limits

"Fair use" describes the project's intent, not a blanket legal exemption or a
guarantee against claims. Copyright exceptions, including fair use, fair dealing,
and interoperability provisions, depend on the jurisdiction and circumstances.
In the United States, fair use is assessed case by case; noncommercial or
educational purpose alone does not settle the question. See the
[U.S. Copyright Office's fair-use guidance](https://www.copyright.gov/fair-use/).

Separate contractual and intellectual-property obligations may still apply.
For example, the [Google Maps terms](https://www.google.com/help/terms_maps/)
include restrictions on redistribution and use with other products for real-time
navigation. This project's source-only policy and notices do not establish that
either integration path complies with those terms. Consult Google's
[legal notices](https://www.google.com/help/legalnotices_maps/) and applicable
terms directly; they can change.

This is a statement of purpose and attribution, not legal advice. For a decision
about publishing, modifying, or using third-party material in your jurisdiction,
seek advice from a qualified lawyer. No disclaimer can guarantee legal protection.

## Reference projects and source licensing

The protocol and transport work was informed by:

| Reference | Reviewed revision |
| --- | --- |
| [jnsdias/wazetripper](https://github.com/jnsdias/wazetripper) | `7c4235d5c4de5a1a60aa74ea6ece0c06e9ffab07` |
| [Fahrudeen/wazetripper-india](https://github.com/Fahrudeen/wazetripper-india) | `0f07c323ee434e4c74e1fee374e1baa117783a0b` |

The [recorded source comparison](upstream-comparison.md) and
[engineering reference](engineering-reference.md#kotlin-implementation-and-validation)
identify those projects' Apache-2.0 licensing and upstream credits, including
wazeology. Check the license and notices at the specific revision before reusing
material, and preserve all required attribution. An acknowledgment alone is not
a substitute for license compliance.

No project-wide source license has been selected for Better Tripper Pod. Public
source availability is not a blanket permission to reuse or redistribute it.
Third-party dependencies and any material carrying its own license remain
subject to their respective terms. Neither a future project license nor these
notices would license Google Maps, map data, the Pod protocol, or other rights
the maintainer does not hold.

## Experimental software

The project is provided as an experimental hobby implementation, without a
promise of fitness, reliability, continued support, or compatibility with a
particular device. Test setup and display behavior while parked and retain
independent judgment when navigating. See the
[device checklist](phone-pod-checklist.md) and
[security and hardware safety guide](security-and-pod-safety.md).
