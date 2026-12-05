package dev.bettertripperpod.ble

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodHardwareRecordTest {
    @Test
    fun restoresOnlyTheRecordedBuildAndAssociationForTheRememberedPeer() {
        val record = PodHardwareRecord(PEER, 0b0010, foreground = true, presence = PodCompanionAssociation.from(PEER, 7))
        val bytes = encoded(record, sdk = 36)
        assertEquals(record, decode(bytes, "recorded", 36))
        assertNull(decode(bytes, "updated", 36))
        assertNull(decode(bytes, "recorded", 35))
    }

    @Test
    fun anUnqualifiedPeerOrUnknownGlyphCannotRestoreAutomaticConnection() {
        for (mask in listOf(0, 0b1_0000)) {
            val record = PodHardwareRecord(PEER, mask, foreground = true)
            assertNull(decode(encoded(record, sdk = 35), "recorded", 35))
        }
    }

    private fun encoded(record: PodHardwareRecord, sdk: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { record.write(it, "recorded", sdk) }
        return bytes.toByteArray()
    }

    private fun decode(bytes: ByteArray, build: String, sdk: Int): PodHardwareRecord? =
        DataInputStream(ByteArrayInputStream(bytes)).use { PodHardwareRecord.read(it, build, sdk) }

    private companion object {
        const val PEER = "23:45:67:89:AB:CD"
    }
}
