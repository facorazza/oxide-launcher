package dev.oxide.launcher

import android.app.Instrumentation.ActivityResult
import android.app.role.RoleManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intended
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.intent.matcher.IntentMatchers.hasExtra
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.allOf
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The first-run role request.
 *
 * Every other class holds `ROLE_HOME` before it starts; this one drops it and
 * stubs the system dialog, so the test sees exactly what the launcher asks the
 * permission controller for.
 */
@RunWith(AndroidJUnit4::class)
class RoleRequestTest {

    // RoleManager's intent constants are hidden from the SDK stubs; these are
    // the platform values used by createRequestRoleIntent().
    private val requestAction = "android.app.role.action.REQUEST_ROLE"
    private val extraRoleName = "android.intent.extra.ROLE_NAME"

    @Before
    fun prepare() {
        TestDevice.wake()
        shell("cmd role remove-role-holder ${RoleManager.ROLE_HOME} ${contextPackage()}")
        awaitRole(held = false)
        Intents.init()
    }

    @After
    fun restore() {
        Intents.release()
        shell("cmd role add-role-holder ${RoleManager.ROLE_HOME} ${contextPackage()}")
        awaitRole(held = true)
    }

    @Test
    fun first_run_asks_for_the_home_role() {
        intending(hasAction(requestAction))
            .respondWith(ActivityResult(android.app.Activity.RESULT_CANCELED, null))

        ActivityScenario.launch(MainActivity::class.java).use { }

        intended(
            allOf(
                hasAction(requestAction),
                hasExtra(extraRoleName, RoleManager.ROLE_HOME),
            ),
        )
    }

    private fun shell(command: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
            .use { }
    }

    private fun contextPackage(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun awaitRole(held: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val roles = context.getSystemService(RoleManager::class.java)
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (roles.isRoleHeld(RoleManager.ROLE_HOME) != held) {
            if (SystemClock.uptimeMillis() > deadline) {
                fail("could not ${if (held) "grant" else "drop"} the HOME role")
            }
            Thread.sleep(100)
        }
    }
}
