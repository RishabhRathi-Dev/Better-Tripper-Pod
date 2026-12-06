package dev.bettertripperpod.core.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IndependentCrcCorpusTest {
    @Test
    fun matchesIndependentSyntheticEighteenBytePayloadCorpus() {
        val fixtures = checkNotNull(javaClass.getResourceAsStream("/protocol/crc-ccitt-false-synthetic.tsv"))
            .bufferedReader(Charsets.US_ASCII).use { reader ->
                reader.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            }
        assertEquals(60, fixtures.size, "The independent corpus must remain complete")
        val names = mutableSetOf<String>()
        for (line in fixtures) {
            val fields = line.split('\t')
            assertEquals(3, fields.size, "Malformed independent fixture: $line")
            val (name, payloadHex, crcHex) = fields
            assertTrue(names.add(name), "Duplicate independent fixture: $name")
            val payload = payloadHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            assertEquals(18, payload.size, name)
            val expected = crcHex.toInt(16)

            assertEquals(expected, PodCodec.crc16CcittFalse(payload), name)
            // Production frames append two checksum bytes. The bounded CRC must
            // ignore them, even when the suffix contains an extreme signed byte.
            assertEquals(
                expected,
                PodCodec.crc16CcittFalse(payload + byteArrayOf(0x80.toByte(), 0xFF.toByte()), length = 18),
                "$name with a frame suffix",
            )
        }
    }
}
