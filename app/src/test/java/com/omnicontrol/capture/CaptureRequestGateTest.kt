package com.omnicontrol.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screen-capture consent flow tests. These do not touch MediaProjection; they
 * verify the guard that prevents repeated dialogs and stuck states.
 */
class CaptureRequestGateTest {
    private val gate = CaptureRequestGate()

    @Test
    fun `first press asks for consent`() {
        assertEquals(CaptureRequestGate.Action.LAUNCH, gate.onButtonPressed(running = false))
        assertTrue(gate.isRequesting)
    }

    @Test
    fun `repeated press while the dialog is open is ignored`() {
        gate.onButtonPressed(running = false)
        assertEquals(CaptureRequestGate.Action.IGNORE, gate.onButtonPressed(running = false))
        assertEquals(CaptureRequestGate.Action.IGNORE, gate.onButtonPressed(running = false))
    }

    @Test
    fun `granted consent starts the service`() {
        gate.onButtonPressed(running = false)
        assertTrue(gate.onConsentResult(granted = true))
        assertFalse(gate.isRequesting)
    }

    @Test
    fun `denied consent can be retried`() {
        gate.onButtonPressed(running = false)
        assertFalse(gate.onConsentResult(granted = false))
        assertFalse(gate.isRequesting)
        assertEquals(CaptureRequestGate.Action.LAUNCH, gate.onButtonPressed(running = false))
    }

    @Test
    fun `cancelled dialog can be retried`() {
        gate.onButtonPressed(running = false)
        // The launcher maps a cancelled dialog to granted = false.
        assertFalse(gate.onConsentResult(granted = false))
        assertEquals(CaptureRequestGate.Action.LAUNCH, gate.onButtonPressed(running = false))
    }

    @Test
    fun `a failed launch does not leave the gate stuck`() {
        gate.onButtonPressed(running = false)
        gate.onLaunchFailed()
        assertFalse(gate.isRequesting)
        assertEquals(CaptureRequestGate.Action.LAUNCH, gate.onButtonPressed(running = false))
    }

    @Test
    fun `press while running stops the capture`() {
        assertEquals(CaptureRequestGate.Action.STOP, gate.onButtonPressed(running = true))
        assertFalse(gate.isRequesting)
    }

    @Test
    fun `after a stop the user can start again`() {
        gate.onButtonPressed(running = false)
        gate.onConsentResult(true)
        assertEquals(CaptureRequestGate.Action.STOP, gate.onButtonPressed(running = true))
        assertEquals(CaptureRequestGate.Action.LAUNCH, gate.onButtonPressed(running = false))
    }
}
