package org.levimc.launcher.core.replay

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-flight guard for a UI action that must not start twice from a quick double tap.
 * Call [finish] when the action ends, including on cancel and on failure.
 */
class ReplayActionGate {
    private val inFlight = AtomicBoolean(false)

    /** Returns true only for the first caller until [finish] runs. */
    fun tryStart(): Boolean = inFlight.compareAndSet(false, true)

    fun finish() {
        inFlight.set(false)
    }

    val isInFlight: Boolean get() = inFlight.get()
}
