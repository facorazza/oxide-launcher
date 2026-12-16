package dev.oxide.launcher

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Window
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    /** [ActivityScenario.launch], once the window can receive injected touches. */
    fun <A : Activity> launch(activity: Class<A>): ActivityScenario<A> {
        val scenario = ActivityScenario.launch(activity)
        awaitDrawn(scenario)
        return scenario
    }

    /**
     * Waits for the next frame of the scenario's window.
     *
     * Espresso only waits for the window to take focus, which a cold start on a
     * loaded emulator grants before the first frame is drawn; a touch injected
     * in between is dropped by the input dispatcher because the window is not
     * touchable yet. Invalidating the window and waiting for its frame to land
     * closes that gap.
     */
    fun awaitDrawn(scenario: ActivityScenario<out Activity>) {
        val drawn = CountDownLatch(1)
        scenario.onActivity { activity ->
            val window = activity.window
            var removed = false
            lateinit var listener: Window.OnFrameMetricsAvailableListener
            listener = Window.OnFrameMetricsAvailableListener { _, _, _ ->
                // A second frame can already be queued when the first lands.
                if (!removed) {
                    removed = true
                    window.removeOnFrameMetricsAvailableListener(listener)
                }
                drawn.countDown()
            }
            window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
            window.decorView.invalidate()
        }
        check(drawn.await(10, TimeUnit.SECONDS)) { "the window never drew a frame" }
    }
}
