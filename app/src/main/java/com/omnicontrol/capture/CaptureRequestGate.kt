package com.omnicontrol.capture

/**
 * Guards the screen-capture consent flow against repeated requests.
 *
 * Android gives one consent token per dialog and throws when a token is reused.
 * Rapid taps on the capture button used to open several dialogs and could crash
 * the app, so every request now passes through this gate. Android-free and unit
 * tested on the JVM.
 */
class CaptureRequestGate {
    enum class Action { LAUNCH, STOP, IGNORE }

    @Volatile
    private var requesting = false

    val isRequesting: Boolean get() = requesting

    /** Decides what the capture button should do right now. */
    fun onButtonPressed(running: Boolean): Action {
        if (running) return Action.STOP
        if (requesting) return Action.IGNORE
        requesting = true
        return Action.LAUNCH
    }

    /**
     * Records the consent dialog result. Returns true when the service may
     * start. A denied or cancelled dialog releases the gate so the user can try
     * again.
     */
    fun onConsentResult(granted: Boolean): Boolean {
        requesting = false
        return granted
    }

    /** Clears the gate when the consent dialog could not open at all. */
    fun onLaunchFailed() {
        requesting = false
    }

    /** Resets the gate without changing the running state. */
    fun reset() {
        requesting = false
    }
}
