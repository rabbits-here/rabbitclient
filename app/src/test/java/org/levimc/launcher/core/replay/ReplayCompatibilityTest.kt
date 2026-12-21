package org.levimc.launcher.core.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayCompatibilityTest {
    @Test
    fun minimumVersionIsScriptModule1170() {
        assertEquals("1.21.60", ReplayCompatibility.MIN_MINECRAFT_VERSION)
        assertEquals("1.17.0", ReplayCompatibility.REQUIRED_SCRIPT_MODULE)
    }

    @Test
    fun supportedVersionsAtOrAboveMinimum() {
        for (version in listOf("1.21.60", "1.21.60.1", "1.21.70", "1.21.130", "1.26.70.00", "2.0.0")) {
            val check = ReplayCompatibility.check(version)
            assertEquals("Expected $version to be supported", true, check.supported)
            assertEquals("Supported", check.status)
            assertTrue(check.detail.contains("supports the add-on recorder"))
            assertTrue(ReplayCompatibility.isSupported(version))
        }
    }

    @Test
    fun olderVersionsAreUnsupported() {
        for (version in listOf("1.21.50", "1.21.0", "1.20.80", "1.19.70")) {
            val check = ReplayCompatibility.check(version)
            assertEquals("Expected $version to be unsupported", false, check.supported)
            assertEquals("Not supported", check.status)
            assertTrue(check.detail.contains("older than 1.21.60"))
            assertFalse(ReplayCompatibility.isSupported(version))
        }
    }

    @Test
    fun unknownVersionIsReportedAsUnknownNotSupported() {
        for (version in listOf(null, "", "  ", "unknown", "Unknown version", "null")) {
            val check = ReplayCompatibility.check(version)
            assertEquals("Expected $version to be unknown", null, check.supported)
            assertTrue(check.detail.contains("1.21.60"))
            assertFalse(ReplayCompatibility.isSupported(version))
        }
    }

    @Test
    fun compatibilityNeverClaimsNativeReplay() {
        val ok = ReplayCompatibility.check("1.21.60")
        assertFalse(ok.detail.contains("playback available"))
        assertFalse(ReplayRuntimeProvider.isNativeBackendAvailable())
    }
}
