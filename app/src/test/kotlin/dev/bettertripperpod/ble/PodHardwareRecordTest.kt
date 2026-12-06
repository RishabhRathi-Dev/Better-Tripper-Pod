package dev.bettertripperpod.ble

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.bettertripperpod.core.model.Maneuver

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
        for (mask in listOf(0L, -1L, 1L shl Maneuver.entries.size)) {
            val record = PodHardwareRecord(PEER, mask, foreground = true)
            assertNull(decode(encoded(record, sdk = 35), "recorded", 35))
        }
    }

    @Test
    fun preservesEveryExpandedGlyphWithoutSignOverflowOrCrossApproval() {
        for (maneuver in Maneuver.entries) {
            val record = PodHardwareRecord(PEER, maneuver.evidenceBit())
            assertEquals(record, decode(encoded(record, 36), "recorded", 36))
            for (other in Maneuver.entries) {
                assertEquals(maneuver == other, record.maneuvers and other.evidenceBit() != 0L)
            }
        }
    }

    @Test
    fun migratesVersionOneBaselineEvidenceWithoutApprovingNewSymbols() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeInt(1); it.writeUTF("recorded"); it.writeInt(36); it.writeUTF(PEER)
            it.writeInt(15); it.writeBoolean(false); it.writeBoolean(false)
        }
        assertEquals(PodHardwareRecord(PEER, 15), decode(bytes.toByteArray(), "recorded", 36))
    }

    @Test
    fun versionTwoPreservesMainForegroundAndPresenceWithoutApprovingTheSmallSlot() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeInt(2); it.writeUTF("recorded"); it.writeInt(36); it.writeUTF(PEER)
            it.writeLong(Maneuver.LEFT.evidenceBit()); it.writeBoolean(true); it.writeBoolean(true); it.writeInt(7)
        }
        val restored = checkNotNull(decode(bytes.toByteArray(), "recorded", 36))
        assertEquals(PodHardwareRecord(PEER, Maneuver.LEFT.evidenceBit(), true, PodCompanionAssociation.from(PEER, 7)), restored)
        for (maneuver in Maneuver.entries) assertFalse(restored.allowsFollowing(PEER, maneuver))
        assertEquals(restored, decode(encoded(restored, 36), "recorded", 36))
    }

    @Test
    fun followingApprovalIsIndependentPerGlyphAndPeerAndPreservesExistingOptIns() {
        val original = PodHardwareRecord(PEER, Maneuver.STRAIGHT.evidenceBit(), true, PodCompanionAssociation.from(PEER, 7))
        for (maneuver in Maneuver.entries) {
            val updated = checkNotNull(original.withFollowingSample(PEER, maneuver))
            assertEquals(original.maneuvers, updated.maneuvers)
            assertEquals(original.foreground, updated.foreground)
            assertEquals(original.presence, updated.presence)
            assertEquals(updated, decode(encoded(updated, 36), "recorded", 36))
            for (other in Maneuver.entries) {
                assertEquals(maneuver == other, updated.allowsFollowing(PEER, other))
                assertFalse(updated.allowsFollowing(OTHER_PEER, other))
            }
            assertFalse(original.allowsFollowing(PEER, maneuver))
            assertNull(original.withFollowingSample(OTHER_PEER, maneuver))
        }
        val both = checkNotNull(original.withFollowingSample(PEER, Maneuver.LEFT)?.withFollowingSample(PEER, Maneuver.RIGHT))
        assertTrue(both.allowsFollowing(PEER, Maneuver.LEFT))
        assertTrue(both.allowsFollowing(PEER, Maneuver.RIGHT))
    }

    @Test
    fun smallSlotEvidenceCannotCreateInitialSetupEligibility() {
        val unqualified = PodHardwareRecord(PEER)
        assertNull(unqualified.withFollowingSample(PEER, Maneuver.LEFT))
        val followingOnly = unqualified.copy(followingManeuvers = Maneuver.LEFT.evidenceBit())
        assertFalse(followingOnly.allowsFollowing(PEER, Maneuver.LEFT))
        assertNull(decode(encoded(followingOnly, 36), "recorded", 36))
    }

    @Test
    fun protocolDefaultsCoverBothTypedSlotsOnlyForTheVerifiedPeerWithoutCreatingBenchEvidence() {
        val record = PodHardwareRecord(PEER, Maneuver.STRAIGHT.evidenceBit())
        val unverified = PodHardwareRecord(PEER)
        assertEquals(32, Maneuver.entries.size)
        for (maneuver in Maneuver.entries) {
            assertTrue(record.allowsCurrent(PEER, maneuver, useProtocolDefaults = true))
            assertTrue(record.allowsFollowing(PEER, maneuver, useProtocolDefaults = true))
            assertFalse(record.allowsCurrent(OTHER_PEER, maneuver, useProtocolDefaults = true))
            assertFalse(record.allowsFollowing(OTHER_PEER, maneuver, useProtocolDefaults = true))
            assertFalse(unverified.allowsCurrent(PEER, maneuver, useProtocolDefaults = true))
            assertFalse(unverified.allowsFollowing(PEER, maneuver, useProtocolDefaults = true))
            assertEquals(maneuver == Maneuver.STRAIGHT, record.allowsCurrent(PEER, maneuver))
            assertFalse(record.allowsFollowing(PEER, maneuver))
        }
        assertEquals(record, decode(encoded(record, 36), "recorded", 36))
    }

    @Test
    fun versionThreeRejectsUnknownSmallSlotBitsAndIncompleteOrTrailingRecords() {
        val record = PodHardwareRecord(PEER, Maneuver.LEFT.evidenceBit(), followingManeuvers = Maneuver.RIGHT.evidenceBit())
        for (unknown in listOf(-1L, 1L shl Maneuver.entries.size)) {
            assertNull(decode(encoded(record.copy(followingManeuvers = unknown), 36), "recorded", 36))
        }
        val bytes = encoded(record, 36)
        for (length in bytes.indices) assertNull(decode(bytes.copyOf(length), "recorded", 36))
        assertNull(decode(bytes + byteArrayOf(0), "recorded", 36))
        assertEquals(record, decode(bytes, "recorded", 36))
    }

    @Test
    fun malformedFlagBytesCannotRestoreOptIns() {
        for ((foreground, presence) in listOf(2 to 0, 0 to 2)) {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use {
                it.writeInt(3); it.writeUTF("recorded"); it.writeInt(36); it.writeUTF(PEER)
                it.writeLong(Maneuver.LEFT.evidenceBit()); it.writeByte(foreground); it.writeByte(presence); it.writeLong(0)
            }
            assertNull(decode(bytes.toByteArray(), "recorded", 36))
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
        const val OTHER_PEER = "23:45:67:89:AB:CE"
    }
}
