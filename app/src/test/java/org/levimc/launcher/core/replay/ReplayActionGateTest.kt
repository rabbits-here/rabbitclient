package org.levimc.launcher.core.replay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayActionGateTest {
    @Test
    fun doubleTapStartsOnlyOnceUntilTheActionFinishes() {
        val gate = ReplayActionGate()
        assertFalse(gate.isInFlight)
        assertTrue(gate.tryStart())
        assertTrue(gate.isInFlight)
        assertFalse("a second tap while the picker is open must be ignored", gate.tryStart())
        gate.finish()
        assertFalse(gate.isInFlight)
        assertTrue("the action can start again after cancel or completion", gate.tryStart())
        gate.finish()
    }
}
