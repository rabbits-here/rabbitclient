package org.levimc.launcher.core.replay

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayRuntimeTest {
    @Test
    fun detectedRuntimeIsHonestlyUnavailable() {
        val runtime = ReplayRuntimeProvider.detect()
        val status = runtime.queryStatus()
        assertEquals(ReplayState.UNAVAILABLE, status.state)
        assertTrue(status.message!!.contains("native ReplayCore"))
        assertFalse(ReplayRuntimeProvider.isNativeBackendAvailable())
    }

    @Test
    fun capabilitiesDoNotOverclaimNativeFeatures() {
        val caps = ReplayRuntimeProvider.detect().capabilities()
        assertFalse(caps.nativeRecording)
        assertFalse(caps.nativePlayback)
        assertFalse(caps.nativeCameraControl)
        // Local file and editor features are implemented in the repo and do work.
        assertTrue(caps.localRbrFiles)
        assertTrue(caps.opaqueFileImport)
        assertTrue(caps.cameraPathEditor)
        // Add-on trace import is a local conversion. It does not add native playback.
        assertTrue(caps.addonTraceImport)
        // The status message is the base reason plus the verified preloader probe result.
        assertTrue(caps.detail.startsWith(ReplayRuntimeProvider.UNAVAILABLE_DETAIL))
        assertTrue(caps.detail.contains(ReplayHookProbes.UNVERIFIED_WORLD_DETAIL))
        // Unit tests run on the JVM, so the native preloader is not loaded.
        assertFalse(caps.verifiedMenuHooks)
        assertTrue(caps.detail.contains("not installed"))
    }

    @Test
    fun everyRuntimeActionFailsWhenUnavailable() {
        val runtime = ReplayRuntimeProvider.detect()
        val pose = CameraPose(0.0, 64.0, 0.0, 0.0, 0.0, 70.0)
        assertFalse(runtime.armRecording("test"))
        assertFalse(runtime.cancelArmedRecording())
        assertFalse(runtime.stopAndFinalizeRecording())
        assertFalse(runtime.loadReplay(File("does-not-exist.rbr")))
        assertFalse(runtime.setPaused(true))
        assertFalse(runtime.seekTo(1000L))
        assertFalse(runtime.setPlaybackSpeed(2.0f))
        assertFalse(runtime.setCameraInputCaptured(true))
        assertFalse(runtime.setCameraPose(pose))
        assertFalse(runtime.stopPlayback())
        // A failed action must never move the reported state away from UNAVAILABLE.
        assertEquals(ReplayState.UNAVAILABLE, runtime.queryStatus().state)
    }

    @Test
    fun unavailableRuntimeNeverClaimsActiveState() {
        val runtime = UnavailableReplayRuntime("custom reason")
        assertEquals("custom reason", runtime.queryStatus().message)
        assertEquals(ReplayState.UNAVAILABLE, runtime.queryStatus().state)
        assertTrue(runtime.capabilities().detail == "custom reason")
    }

    @Test
    fun speedPresetsCoverRequiredValues() {
        assertEquals(listOf(0.25f, 0.5f, 1.0f, 2.0f, 4.0f), ReplaySpeed.PRESETS)
        assertEquals(0.1f, ReplaySpeed.normalize(0.001f), 0.0f)
        assertEquals(8.0f, ReplaySpeed.normalize(99f), 0.0f)
        assertEquals(1.0f, ReplaySpeed.normalize(1.0f), 0.0f)
    }
}
