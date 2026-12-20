package org.levimc.launcher.core.replay

/**
 * Pure camera-path math. This does not move Minecraft's camera by itself.
 *
 * Keyframes may arrive in any order; they are ordered by time before sampling. Points
 * before the first or after the last keyframe clamp to the nearest keyframe. Two
 * keyframes at the same time keep the last one in the input list.
 */
object ReplayCameraPath {
    const val MIN_FOV_DEGREES = 30.0
    const val MAX_FOV_DEGREES = 120.0

    fun sample(keyframes: List<CameraKeyframe>, timeMs: Long): CameraPose? {
        if (keyframes.isEmpty()) return null
        val keys = normalize(keyframes)
        val first = keys.first()
        val last = keys.last()
        if (timeMs <= first.timeMs) return first.toPose()
        if (timeMs >= last.timeMs) return last.toPose()

        var rightIndex = -1
        for (i in 1 until keys.size) {
            if (keys[i].timeMs >= timeMs) {
                rightIndex = i
                break
            }
        }
        if (rightIndex <= 0) return first.toPose()
        val left = keys[rightIndex - 1]
        val right = keys[rightIndex]
        val span = (right.timeMs - left.timeMs).coerceAtLeast(1L)
        var t = ((timeMs - left.timeMs).toDouble() / span.toDouble()).coerceIn(0.0, 1.0)
        if (left.interpolation == CameraInterpolation.SMOOTHSTEP) {
            t = t * t * (3.0 - 2.0 * t)
        }

        return CameraPose(
            x = lerp(left.x, right.x, t),
            y = lerp(left.y, right.y, t),
            z = lerp(left.z, right.z, t),
            yawDegrees = lerpAngle(left.yawDegrees, right.yawDegrees, t),
            pitchDegrees = clampPitch(lerp(left.pitchDegrees, right.pitchDegrees, t)),
            fovDegrees = lerp(left.fovDegrees, right.fovDegrees, t)
                .coerceIn(MIN_FOV_DEGREES, MAX_FOV_DEGREES)
        )
    }

    /** Orders keyframes by time and drops duplicate timestamps (last one wins). */
    fun normalize(keyframes: List<CameraKeyframe>): List<CameraKeyframe> {
        if (keyframes.isEmpty()) return emptyList()
        val byTime = LinkedHashMap<Long, CameraKeyframe>()
        for (key in keyframes.sortedBy { it.timeMs }) {
            byTime[key.timeMs] = key
        }
        return byTime.values.sortedBy { it.timeMs }
    }

    /** Returns the editable keyframes in time order (used by the editor). */
    fun sort(keyframes: List<CameraKeyframe>): List<CameraKeyframe> = normalize(keyframes)

    /** Returns evenly spaced poses along the path, for drawing a preview. */
    fun previewSamples(keyframes: List<CameraKeyframe>, durationMs: Long, count: Int): List<CameraPose> {
        if (keyframes.isEmpty() || count <= 0) return emptyList()
        val total = durationMs.coerceAtLeast(0L)
        if (count == 1) return listOfNotNull(sample(keyframes, 0L))
        return (0 until count).mapNotNull { index ->
            val time = total * index / (count - 1)
            sample(keyframes, time)
        }
    }

    private fun CameraKeyframe.toPose() = CameraPose(
        x, y, z, clampYaw(yawDegrees), clampPitch(pitchDegrees),
        fovDegrees.coerceIn(MIN_FOV_DEGREES, MAX_FOV_DEGREES)
    )

    private fun lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t

    /** Uses the shortest arc so 179° -> -179° rotates by 2°, not 358°. */
    private fun lerpAngle(a: Double, b: Double, t: Double): Double {
        val delta = ((b - a + 540.0) % 360.0) - 180.0
        val value = a + delta * t
        return clampYaw(value)
    }

    private fun clampYaw(degrees: Double): Double {
        if (degrees.isNaN() || degrees.isInfinite()) return 0.0
        return ((degrees + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
    }

    private fun clampPitch(degrees: Double): Double {
        if (degrees.isNaN() || degrees.isInfinite()) return 0.0
        return degrees.coerceIn(-90.0, 90.0)
    }
}
