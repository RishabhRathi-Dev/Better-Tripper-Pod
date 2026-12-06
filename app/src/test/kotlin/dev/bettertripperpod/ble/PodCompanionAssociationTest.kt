package dev.bettertripperpod.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodCompanionAssociationTest {
    @Test
    fun matchesAddressesCaseInsensitivelyAndRetainsTheExactAssociationId() {
        val selected = requireNotNull(PodCompanionAssociation.from("1A:2B:3C:4D:5E:6F", 41))
        assertEquals(selected, PodCompanionAssociation.from("1a:2b:3c:4d:5e:6f", 41))
        assertNotEquals(selected, PodCompanionAssociation.from("1A:2B:3C:4D:5E:6F", 42))
        assertNotEquals(selected, PodCompanionAssociation.from("1A:2B:3C:4D:5E:60", 41))
        assertNotEquals(selected, PodCompanionAssociation.from("1A:2B:3C:4D:5E:6F", null))
        assertFalse(selected.toString().contains(selected.address))
    }

    @Test
    fun rejectsMalformedAddressesPlaceholdersAndUnusableAssociationIds() {
        val invalid = listOf(
            "",
            "1A-2B-3C-4D-5E-6F",
            "1A:2B:3C:4D:5E:ZZ",
            "00:00:00:00:00:00",
            "02:00:00:00:00:00",
            "FF:FF:FF:FF:FF:FF",
        )
        for (address in invalid) assertNull(PodCompanionAssociation.from(address, 10))
        assertNull(PodCompanionAssociation.from("1A:2B:3C:4D:5E:6F", 0))
        assertNull(PodCompanionAssociation.from("1A:2B:3C:4D:5E:6F", -1))
    }
}
