package dev.oxide.launcher

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * The optional accessibility service behind double-tap-to-lock (plan.md
 * section 4).
 *
 * It is disabled until the user turns it on in system Accessibility settings,
 * declares `canRetrieveWindowContent="false"`, listens only to its own package,
 * and performs exactly one global action: `GLOBAL_ACTION_LOCK_SCREEN`. Nothing
 * it sees leaves the device (it sees nothing).
 */
class LockService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: LockService? = null

        /** Whether the user has enabled and bound the service. */
        val isConnected: Boolean
            get() = instance != null

        /** Lock the device. Returns false when the service is not enabled. */
        fun lockScreen(): Boolean =
            instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) ?: false
    }
}
