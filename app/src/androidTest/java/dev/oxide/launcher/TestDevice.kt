package dev.oxide.launcher

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Device state the tests need but cannot ask an activity for.
 *
 * A device that timed out during a previous run cannot resume an activity, and
 * Espresso then fails with "No activities in stage RESUMED" before the test
 * starts. Wake it, drop a non-secure keyguard, and keep the screen on for the
 * duration of the run.
 */
internal object TestDevice {

    fun wake() {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        listOf(
            "input keyevent KEYCODE_WAKEUP",
            "wm dismiss-keyguard",
            "svc power stayon true",
        ).forEach { command ->
            ui.executeShellCommand(command).use { }
        }

        val power = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(PowerManager::class.java)
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (!power.isInteractive) {
            if (SystemClock.uptimeMillis() > deadline) {
                error("device did not wake")
            }
            Thread.sleep(50)
        }
    }
}
