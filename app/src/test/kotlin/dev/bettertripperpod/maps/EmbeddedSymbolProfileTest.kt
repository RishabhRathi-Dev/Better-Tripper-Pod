package dev.bettertripperpod.maps

import org.junit.Assert.*
import org.junit.Test

class EmbeddedSymbolProfileTest {
    private val profile = EmbeddedSymbolProfile("app.bettertripper.android.apps.maps", 1067529190L,
        EmbeddedMapsSource.PROFILE, "device/build")

    @Test fun payloadUpdatesKeepTheSameSymbolProfileWithoutAnInstallTimestamp() {
        assertTrue(profile.accepts(profile.copy().storageKey))
        assertTrue(profile.accepts("${profile.packageName}|${profile.versionCode}|1000|device/build"))
        assertTrue(profile.accepts("${profile.packageName}|${profile.versionCode}|2000|device/build"))
    }

    @Test fun changedMapsPackageVersionOrAndroidCannotInheritCorrections() {
        for (changed in listOf(profile.copy(packageName = "other.maps"), profile.copy(versionCode = 1067529191L),
            profile.copy(versionName = "other"), profile.copy(androidBuild = "other/build"))) {
            assertFalse(changed.accepts(profile.storageKey))
            assertFalse(changed.accepts("${profile.packageName}|${profile.versionCode}|1000|device/build"))
        }
    }

    @Test fun malformedLegacyProfilesAreRejectedAndBuildIdentityIsExact() {
        val prefix = "${profile.packageName}|${profile.versionCode}|"
        for (stored in listOf(null, "", "${prefix}device/build", "${prefix}x|device/build", "${prefix}0|device/build",
            "$prefix-1|device/build", "${prefix}1000|device/build/other", "${prefix}1000|device/build|extra")) {
            assertFalse(profile.accepts(stored))
        }
        val delimitedBuild = profile.copy(androidBuild = "device|build")
        assertTrue(delimitedBuild.accepts("${prefix}1000|device|build"))
    }
}
