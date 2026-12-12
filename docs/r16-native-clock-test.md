# R16 manual native-clock byte-6 test

R16 adds the user-requested parked test of whether byte 6 in native clock
command `50` affects appearance. This is an explicit, one-shot experiment;
neither the reference sources nor existing daytime captures establish that
this field controls the native clock. [Source review and evidence limits](native-clock-appearance-investigation.md)

The bench's **Send standard clock sync** uses byte 6 `00`; **Test native clock
Night** uses byte 6 `01`. Each uses the phone's actual current local hour/minute
and its corresponding CRC. Normal time synchronization and reconnect packets
remain unchanged. Navigation and Compass retain their normal byte-6 Day/Night
flag. The custom clock removed in R15 remains removed; the test does not render
a navigation screen as a clock.

## Eligibility and lifetime

The control is available only in the visible parked bench on a ready,
remembered Pod link, before any display screen has been submitted on that
connection. Starting symbol tests, navigation or Compass first makes that
connection unsuitable for this native-clock comparison; the control stays
disabled until a fresh physical connection. If idle Compass is enabled,
disable it before opening normal Pod controls or connecting through the bench
so it does not use the new link first. Opening the bench alone does not reset
an existing link's display history. A phone-initiated disconnect does not
guarantee that the Pod advertises again; an ignition cycle may be needed, as
described in the existing [clock recovery notes](pod-transport.md#timers-and-recovery).

Each press requests one packet. The request is not saved and is never
automatically replayed after reconnect, reopening or a later session. A
successful Android write callback confirms transport completion only; it
does not establish whether the Pod accepted a theme field or changed its
visible clock.

## Parked comparison

1. Park the motorcycle and open the Pod bench with a fresh, ready remembered
   connection that is showing the native clock. Do this before running any
   display or symbol sample. Record its visible appearance and the local time.
2. Press **Send standard clock sync** (byte 6 `00`). Observe and record the
   clock appearance before and after that single write; this is the baseline.
3. Press **Test native clock Night** (byte 6 `01`). Record whether the native
   clock becomes dark, stays unchanged, or shows another result. Also note
   whether the connection remains ready. A successful write alone is not a
   positive appearance result.
4. Press **Send standard clock sync** again and record the same observations.
   Compare the complete `00 → 01 → 00` sequence: did both transitions change
   appearance, did only one change it, or did neither change it?

The final `00` packet is a comparison, not a guaranteed restore command.
The firmware's meaning for this field is the question being tested; it may
ignore the field or behave differently from the navigation flag. Record the
observed round trip rather than inferring success from the button label or
write acknowledgement. A link loss ends the pending test; a later test needs
another explicit press on an eligible native-clock connection.

## Validation status

Validation passed: 86 core tests; 311 tests in each app and embedded debug/release
variant; all four lint checks and APK assemblies; and 699 transport host checks.
The isolated Android emulator passed 429 debug acceptance assertions and 178
release UI acceptance assertions, with zero hardware commands. Debug/release
payload parity and all three final APK embedding audits also passed.

The R16 phone candidate was
`.tooling/maps-rootless/output/maps-integrated-release-identity-r16-arm64.apk`
(109,548,055 bytes; SHA-256
`9b5cd0312d12603e93ad0e1fbf7aeaee7fe60d9da385b84e3f6abbb6d8b04b71`).
It was subsequently installed on the physical phone. The rider reported that
the native clock was already dark and **Send standard clock sync** (byte 6
`00`) did not turn it light. No successful appearance round trip is established.
This observation does not prove that firmware ignores byte 6 or follows a
fixed clock-theme schedule. [R17](r17-automatic-appearance.md) changes ordinary
display appearance to an automatic local-time policy; the R16 APK remains a
historical test artifact.
