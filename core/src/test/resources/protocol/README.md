# Independent synthetic CRC corpus

`crc-ccitt-false-synthetic.tsv` contains 60 deterministic 18-byte payloads and
their expected CRC-16/CCITT-FALSE values. They are synthetic checksum inputs,
not valid Pod operations, hardware captures, or evidence that a Pod rendered a
screen. Do not replay them to hardware.

Generated on 6 December 2026 using Python 3.14.3's standard-library
[`binascii.crc_hqx(payload, 0xffff)`](https://docs.python.org/3/library/binascii.html#binascii.crc_hqx). The initial value selects the CCITT-FALSE
variant (polynomial `0x1021`, no reflection, no final XOR). No production
`PodCodec` code participates in generating the expected values. The JVM test
reads the checked-in expectations and does not require Python.

The corpus covers zero and maximum bytes, signed-byte boundaries, alternating
bits, ascending/descending bytes, each payload position with its low or high
bit set, and 16 SHA-256-derived payloads with fixed ASCII seeds. SHA-256 is only
used to select repeatable varied input; `binascii` supplies every CRC.

To regenerate or independently check from the repository root:

```powershell
python core/src/test/resources/protocol/generate_crc_fixtures.py
python core/src/test/resources/protocol/generate_crc_fixtures.py --check
```

The technique was informed by the original WazeTripper project's separate
reference-CRC checks. These fixture values are generated locally, not copied
from its tests. See the pinned source and comparison in
[`docs/upstream-comparison.md`](../../../../../docs/upstream-comparison.md).
