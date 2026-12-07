package dev.oxide.launcher

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.typeText
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intended
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.intent.matcher.IntentMatchers.hasData
import androidx.test.espresso.intent.matcher.IntentMatchers.hasExtra
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.containsString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The HOME activity on a device: enumeration, the calculator row and the
 * web-search row.
 *
 * The role is granted through the shell before the class runs, so a fresh
 * emulator never shows the system role dialog over the activity under test.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityTest {

    @Before
    fun wakeDevice() {
        TestDevice.wake()
        // Each test starts from default settings, so the web row and the
        // search template do not depend on whichever test ran before.
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        Intents.init()
    }

    @After
    fun releaseIntents() {
        Intents.release()
    }

    @Test
    fun apps_are_enumerated() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForRows(scenario, minimum = 1)
        }
    }

    @Test
    fun calculator_row_shows_the_result() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.search)).perform(typeText("2*(3+4)"))
            onView(withText("2*(3+4) = 14")).check(matches(isDisplayed()))
        }
    }

    @Test
    fun division_by_zero_has_no_calculator_row() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.search)).perform(typeText("1/0"))
            onView(withText(containsString(" = "))).check(doesNotExist())
        }
    }

    @Test
    fun web_search_row_uses_the_typed_query() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.search)).perform(typeText("hello"))
            val row = ApplicationProvider.getApplicationContext<Context>()
                .getString(R.string.search_web, "hello")
            onView(withText(row)).check(matches(isDisplayed()))
        }
    }

    @Test
    fun web_search_intent_carries_the_query() {
        // Too short to match every app, so the web row is the only result and
        // no scrolling is needed.
        val query = "qzx"
        intending(hasAction(Intent.ACTION_WEB_SEARCH))
            .respondWith(ActivityResult(Activity.RESULT_OK, null))

        ActivityScenario.launch(MainActivity::class.java).use {
            // replaceText, not typeText: an IME may autocorrect a short typed
            // query after the row check, and the fired intent must carry it
            // verbatim. Hide the IME too, so the click is not racing the
            // keyboard window appearing over the result row.
            onView(withId(R.id.search))
                .perform(replaceText(query), closeSoftKeyboard())
            val row = ApplicationProvider.getApplicationContext<Context>()
                .getString(R.string.search_web, query)
            onView(withText(row)).perform(click())
        }

        intended(
            allOf(
                hasAction(Intent.ACTION_WEB_SEARCH),
                hasExtra(SearchManager.QUERY, query),
            ),
        )
    }

    @Test
    fun web_search_falls_back_to_view_when_nothing_handles_the_search() {
        val query = "qzx"
        intending(hasAction(Intent.ACTION_WEB_SEARCH)).respondWithFunction {
            throw ActivityNotFoundException("no search app installed")
        }
        intending(hasAction(Intent.ACTION_VIEW))
            .respondWith(ActivityResult(Activity.RESULT_OK, null))

        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.search))
                .perform(replaceText(query), closeSoftKeyboard())
            val row = ApplicationProvider.getApplicationContext<Context>()
                .getString(R.string.search_web, query)
            onView(withText(row)).perform(click())
        }

        val settings = Settings(ApplicationProvider.getApplicationContext<Context>())
        intended(
            allOf(
                hasAction(Intent.ACTION_VIEW),
                hasData(Uri.parse(SearchUrl.apply(settings.searchUrl, Uri.encode(query)))),
            ),
        )
    }

    @Test
    fun search_box_sits_below_the_results_and_the_best_row_is_nearest() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForRows(scenario, minimum = 2)
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.results)
                val field = activity.findViewById<View>(R.id.search)
                val manager = list.layoutManager as LinearLayoutManager
                assertTrue("rows must stack upward", manager.reverseLayout)

                val listLocation = IntArray(2).also(list::getLocationOnScreen)
                val fieldLocation = IntArray(2).also(field::getLocationOnScreen)
                assertTrue(
                    "the search box must sit below the list",
                    fieldLocation[1] >= listLocation[1] + list.height,
                )

                val best = checkNotNull(manager.findViewByPosition(0)) {
                    "the best row must be laid out"
                }
                val bestLocation = IntArray(2).also(best::getLocationOnScreen)
                assertEquals(
                    "position 0 must sit against the search box",
                    (listLocation[1] + list.height - list.paddingBottom).toDouble(),
                    (bestLocation[1] + best.height).toDouble(),
                    16.0,
                )
            }
        }
    }

    private fun waitForRows(scenario: ActivityScenario<MainActivity>, minimum: Int) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var count = 0
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.results)
                count = list.adapter?.itemCount ?: 0
            }
            if (count >= minimum) return
            Thread.sleep(100)
        }
        fail("the app list stayed empty")
    }

    private companion object {
        @BeforeClass
        @JvmStatic
        fun holdHomeRole() {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("cmd role add-role-holder android.app.role.HOME dev.oxide.launcher")
                .use { }
            val context = ApplicationProvider.getApplicationContext<Context>()
            val roles = context.getSystemService(RoleManager::class.java)
            val deadline = SystemClock.uptimeMillis() + 10_000
            while (!roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                if (SystemClock.uptimeMillis() > deadline) {
                    fail("could not grant the HOME role")
                }
                Thread.sleep(100)
            }
        }
    }
}
