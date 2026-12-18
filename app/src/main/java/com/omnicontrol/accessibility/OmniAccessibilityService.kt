package com.omnicontrol.accessibility

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * User-enabled accessibility bridge. Interaction commands will be implemented in a
 * later execution layer; this service currently exposes no automatic actions.
 */
class OmniAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally passive until a validated MCP action is received.
    }

    override fun onInterrupt() = Unit
}
