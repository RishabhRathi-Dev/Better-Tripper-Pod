package dev.bettertripperpod.route

import dev.bettertripperpod.core.display.MountCalibration
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MountedCompassAuthorizationTest {
    @After
    fun clearSession() = MountConfirmation.revoke()

    @Test
    fun savedAlignmentDoesNotAuthorizeAnotherMountOrAStoppedSession() {
        val mounted = MountCalibration(30.0, -20.0, 0.0)
        MountConfirmation.revoke()
        assertFalse(MountConfirmation.allows(mounted))
        assertFalse(MountConfirmation.allows(null))
        MountConfirmation.confirm(mounted)
        assertTrue(MountConfirmation.allows(mounted))
        assertFalse(MountConfirmation.allows(mounted.copy(offsetDegrees = 40.0)))
        MountConfirmation.revoke()
        assertFalse(MountConfirmation.allows(mounted))
    }
}
