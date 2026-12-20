package org.levimc.launcher.core.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayHookProbeTest {
    @Test
    fun activeMenuHooksAreReportedButDoNotUnlockReplay() {
        val runtime =
            ReplayRuntimeProvider.detect(
                ReplayHookProbe {
                    ReplayHookSnapshot(
                        hooksInstalled = true,
                        pauseMenuOpen = true,
                        hudScreenOpen = true,
                        showingMenu = true
                    )
                }
            )
        val caps = runtime.capabilities()
        val status = runtime.queryStatus()

        // The probe result is real state and is shown.
        assertTrue(caps.verifiedMenuHooks)
        assertTrue(caps.detail.contains("Verified preloader hooks are active"))
        assertTrue(caps.detail.contains(ReplayHookProbes.UNVERIFIED_WORLD_DETAIL))

        // Menu hooks are not world hooks: replay must stay unavailable.
        assertEquals(ReplayState.UNAVAILABLE, status.state)
        assertFalse(caps.nativeRecording)
        assertFalse(caps.nativePlayback)
        assertFalse(caps.nativeCameraControl)
        assertFalse(runtime.armRecording("test"))
        assertFalse(runtime.stopAndFinalizeRecording())
        assertFalse(runtime.seekTo(1000L))
        assertFalse(runtime.setCameraPose(CameraPose(0.0, 64.0, 0.0, 0.0, 0.0, 70.0)))
    }

    @Test
    fun missingMenuHooksAreReportedAsNotInstalled() {
        val runtime = ReplayRuntimeProvider.detect(ReplayHookProbe { ReplayHookSnapshot() })
        val caps = runtime.capabilities()
        assertFalse(caps.verifiedMenuHooks)
        assertTrue(caps.detail.contains("Verified preloader hooks are not installed"))
        assertTrue(caps.detail.contains(ReplayHookProbes.UNVERIFIED_WORLD_DETAIL))
        assertEquals(ReplayState.UNAVAILABLE, runtime.queryStatus().state)
    }

    @Test
    fun probeFailureFallsBackToNotInstalled() {
        val runtime =
            ReplayRuntimeProvider.detect(
                ReplayHookProbe { throw IllegalStateException("native bridge missing") }
            )
        val caps = runtime.capabilities()
        assertFalse(caps.verifiedMenuHooks)
        assertTrue(caps.detail.contains("not installed"))
        assertEquals(ReplayState.UNAVAILABLE, runtime.queryStatus().state)
    }

    @Test
    fun describeNeverClaimsWorldData() {
        val active = ReplayHookProbes.describe(ReplayHookSnapshot(hooksInstalled = true))
        val inactive = ReplayHookProbes.describe(ReplayHookSnapshot(hooksInstalled = false))
        assertTrue(active.contains("are active"))
        assertTrue(inactive.contains("not installed"))
        for (text in listOf(active, inactive)) {
            assertTrue(text.contains(ReplayHookProbes.UNVERIFIED_WORLD_DETAIL))
            assertTrue(text.contains("No verified hook exists"))
        }
    }

    @Test
    fun defaultSnapshotIsFullyInactive() {
        val snapshot = ReplayHookSnapshot()
        assertFalse(snapshot.hooksInstalled)
        assertFalse(snapshot.pauseMenuOpen)
        assertFalse(snapshot.hudScreenOpen)
        assertFalse(snapshot.showingMenu)
    }
}
