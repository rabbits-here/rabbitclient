package org.levimc.launcher.core.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayCameraPathTest {
    @Test
    fun emptyPathReturnsNull() {
        assertNull(ReplayCameraPath.sample(emptyList(), 0L))
        assertTrue(ReplayCameraPath.previewSamples(emptyList(), 1000L, 10).isEmpty())
    }

    @Test
    fun clampsBeforeAndAfterPath() {
        val keys = listOf(
            key(100L, x = 1.0),
            key(200L, x = 9.0)
        )
        assertEquals(1.0, ReplayCameraPath.sample(keys, 0L)!!.x, 0.0)
        assertEquals(9.0, ReplayCameraPath.sample(keys, 999L)!!.x, 0.0)
        val exact = ReplayCameraPath.sample(keys, 200L)!!
        assertEquals(9.0, exact.x, 0.0)
    }

    @Test
    fun linearInterpolationUsesSegmentFraction() {
        val keys = listOf(
            key(0L, x = 0.0, interpolation = CameraInterpolation.LINEAR),
            key(1000L, x = 10.0)
        )
        assertEquals(5.0, ReplayCameraPath.sample(keys, 500L)!!.x, 0.0001)
        assertEquals(2.5, ReplayCameraPath.sample(keys, 250L)!!.x, 0.0001)
    }

    @Test
    fun smoothstepHasHalfwayMidpointAndSlowEnds() {
        val keys = listOf(key(0L, x = 0.0), key(1000L, x = 10.0))
        assertEquals(5.0, ReplayCameraPath.sample(keys, 500L)!!.x, 0.0001)
        // Smoothstep starts slower than linear: at 10% of the segment it is only 2.8% of the way.
        assertEquals(0.28, ReplayCameraPath.sample(keys, 100L)!!.x, 0.0001)
        assertEquals(9.72, ReplayCameraPath.sample(keys, 900L)!!.x, 0.0001)
    }

    @Test
    fun yawUsesShortestArcAcrossWrapBoundary() {
        val keys = listOf(
            key(0L, yaw = 179.0, interpolation = CameraInterpolation.LINEAR),
            key(1000L, yaw = -179.0)
        )
        // Halfway between 179 and -179 along the short arc is 180 (or -180), never 0.
        val yaw = ReplayCameraPath.sample(keys, 500L)!!.yawDegrees
        assertTrue(kotlin.math.abs(kotlin.math.abs(yaw) - 180.0) < 0.001)
        // A quarter of the way is 179.5, not 90.
        val quarter = ReplayCameraPath.sample(keys, 250L)!!.yawDegrees
        assertEquals(179.5, quarter, 0.001)
    }

    @Test
    fun yawWrapsTheOtherWayToo() {
        val keys = listOf(
            key(0L, yaw = -170.0, interpolation = CameraInterpolation.LINEAR),
            key(1000L, yaw = 170.0)
        )
        val yaw = ReplayCameraPath.sample(keys, 500L)!!.yawDegrees
        assertTrue(kotlin.math.abs(kotlin.math.abs(yaw) - 180.0) < 0.001)
    }

    @Test
    fun unorderedKeyframesAreSortedBeforeSampling() {
        val keys = listOf(
            key(1000L, x = 10.0, interpolation = CameraInterpolation.LINEAR),
            key(0L, x = 0.0, interpolation = CameraInterpolation.LINEAR),
            key(500L, x = 4.0, interpolation = CameraInterpolation.LINEAR)
        )
        assertEquals(2.0, ReplayCameraPath.sample(keys, 250L)!!.x, 0.0001)
        val normalized = ReplayCameraPath.normalize(keys)
        assertEquals(listOf(0L, 500L, 1000L), normalized.map { it.timeMs })
    }

    @Test
    fun duplicateTimestampsKeepTheLastKeyframe() {
        val keys = listOf(
            key(500L, x = 1.0, interpolation = CameraInterpolation.LINEAR),
            key(500L, x = 7.0, interpolation = CameraInterpolation.LINEAR)
        )
        assertEquals(1, ReplayCameraPath.normalize(keys).size)
        assertEquals(7.0, ReplayCameraPath.sample(keys, 500L)!!.x, 0.0)
    }

    @Test
    fun pitchAndFovAreClamped() {
        val keys = listOf(
            CameraKeyframe(0L, 0.0, 0.0, 0.0, 0.0, -80.0, 25.0, CameraInterpolation.LINEAR),
            CameraKeyframe(1000L, 0.0, 0.0, 0.0, 0.0, 80.0, 200.0, CameraInterpolation.LINEAR)
        )
        val pose = ReplayCameraPath.sample(keys, 0L)!!
        assertEquals(-80.0, pose.pitchDegrees, 0.0001)
        assertEquals(ReplayCameraPath.MIN_FOV_DEGREES, pose.fovDegrees, 0.0001)
        val end = ReplayCameraPath.sample(keys, 1000L)!!
        assertEquals(80.0, end.pitchDegrees, 0.0001)
        assertEquals(ReplayCameraPath.MAX_FOV_DEGREES, end.fovDegrees, 0.0001)
    }

    @Test
    fun previewSamplesCoverWholeDuration() {
        val keys = listOf(
            key(0L, x = 0.0, interpolation = CameraInterpolation.LINEAR),
            key(1000L, x = 100.0)
        )
        val samples = ReplayCameraPath.previewSamples(keys, 1000L, 5)
        assertEquals(5, samples.size)
        assertEquals(0.0, samples.first().x, 0.0001)
        assertEquals(50.0, samples[2].x, 0.0001)
        assertEquals(100.0, samples.last().x, 0.0001)
    }

    private fun key(
        time: Long,
        x: Double = 0.0,
        yaw: Double = 0.0,
        interpolation: CameraInterpolation = CameraInterpolation.SMOOTHSTEP
    ) = CameraKeyframe(
        timeMs = time,
        x = x,
        y = 0.0,
        z = 0.0,
        yawDegrees = yaw,
        pitchDegrees = 0.0,
        interpolation = interpolation
    )
}
