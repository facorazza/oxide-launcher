package dev.oxide.launcher

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.longClick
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
import androidx.test.espresso.matcher.ViewMatchers.Visibility
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.containsString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        // Favourites live in the core store, so clear whatever a previous test
        // or run left pinned before the activity lists them.
        CoreHolder.core.favourites().forEach { CoreHolder.core.setFavourite(it, false) }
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
    fun the_empty_query_lists_every_launchable_app() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        val expected = launcherApps.profiles.sumOf { launcherApps.getActivityList(null, it).size }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForList(scenario) { rows -> rows.size == expected }
            scenario.onActivity { activity ->
                val rows = (activity.findViewById<RecyclerView>(R.id.results)
                    .adapter as SearchAdapter).currentList
                assertTrue("the empty query is an app list", rows.all { it is SearchRow.App })
            }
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
    fun content_is_edge_to_edge_and_the_bars_are_inset_once() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForRows(scenario, minimum = 1)
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                val root = activity.findViewById<View>(R.id.root)
                val bars = checkNotNull(ViewCompat.getRootWindowInsets(root)) {
                    "the activity must have window insets"
                }.getInsets(WindowInsetsCompat.Type.systemBars())
                val location = IntArray(2).also(root::getLocationOnScreen)

                // If the decor already fits the bars, the root starts below the
                // status bar and the manual inset would be applied twice.
                assertEquals("the content must span the screen", 0, location[1])
                assertEquals("the status bar inset must be applied once", bars.top, root.paddingTop)
            }
        }
    }

    @Test
    fun the_ime_inset_lifts_the_bottom_of_the_content() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.findViewById<View>(R.id.root)
                val bars = Insets.of(0, 40, 0, 30)
                val keyboard = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), bars)
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 200))
                    .setVisible(WindowInsetsCompat.Type.systemBars(), true)
                    .setVisible(WindowInsetsCompat.Type.ime(), true)
                    .build()
                ViewCompat.dispatchApplyWindowInsets(root, keyboard)
                assertEquals("the keyboard must win over the navigation bar", 200, root.paddingBottom)
                assertEquals("the top inset must survive the keyboard", 40, root.paddingTop)

                val hiddenKeyboard = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), bars)
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 0))
                    .setVisible(WindowInsetsCompat.Type.systemBars(), true)
                    .setVisible(WindowInsetsCompat.Type.ime(), false)
                    .build()
                ViewCompat.dispatchApplyWindowInsets(root, hiddenKeyboard)
                assertEquals("the navigation bar inset returns", 30, root.paddingBottom)
            }
        }
    }

    @Test
    fun the_calculator_is_nearest_and_the_web_row_is_farthest() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withId(R.id.search)).perform(replaceText("2*(3+4)"))
            waitForRows(scenario, minimum = 2)
            waitForList(scenario) { rows ->
                rows.firstOrNull() is SearchRow.Calc && rows.lastOrNull() is SearchRow.WebSearch
            }
            scenario.onActivity { activity ->
                val rows = (activity.findViewById<RecyclerView>(R.id.results)
                    .adapter as SearchAdapter).currentList
                val calc = rows.first() as SearchRow.Calc
                assertEquals("2*(3+4)", calc.query)
                assertEquals("14", calc.result)
                assertTrue("the web row must be last", rows.last() is SearchRow.WebSearch)
            }
        }
    }

    @Test
    fun an_app_can_be_pinned_to_the_carousel_and_unpinned() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForRows(scenario, minimum = 2)
            val label = firstAppLabel(scenario)

            // Long-press the row to open the only favourite affordance.
            onView(withText(label)).perform(longClick())
            onView(withText(R.string.add_favourite)).perform(click())
            waitForCarousel(scenario, count = 1)
            onView(withId(R.id.favourites)).check(matches(isDisplayed()))
            onView(withContentDescription(label)).check(matches(isDisplayed()))

            // The carousel is a home dock, not a search header.
            onView(withId(R.id.search)).perform(replaceText("a"))
            onView(withId(R.id.favourites))
                .check(matches(withEffectiveVisibility(Visibility.GONE)))
            onView(withId(R.id.search)).perform(replaceText(""))
            onView(withId(R.id.favourites)).check(matches(isDisplayed()))

            onView(withContentDescription(label)).perform(longClick())
            onView(withText(R.string.remove_favourite)).perform(click())
            waitForCarousel(scenario, count = 0)
            onView(withId(R.id.favourites))
                .check(matches(withEffectiveVisibility(Visibility.GONE)))
        }
    }

    @Test
    fun the_keyboard_does_not_cover_the_app_list_on_arrival() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val state = activity.window.attributes.softInputMode and
                    WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE
                assertEquals(
                    "the IME must wait for a tap on the search box",
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN,
                    state,
                )
            }
        }
    }

    @Test
    fun the_app_list_scrolls_top_to_bottom_but_results_stack_upward() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForRows(scenario, minimum = 2)
            scenario.onActivity { activity ->
                val manager = activity.findViewById<RecyclerView>(R.id.results)
                    .layoutManager as LinearLayoutManager
                assertFalse("the app list must read top to bottom", manager.reverseLayout)
            }
            onView(withId(R.id.search)).perform(replaceText("a"))
            waitForReverseLayout(scenario, stacked = true)
            onView(withId(R.id.search)).perform(replaceText(""))
            waitForReverseLayout(scenario, stacked = false)
        }
    }

    @Test
    fun search_box_sits_below_the_results_and_the_best_row_is_nearest() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForRows(scenario, minimum = 2)
            onView(withId(R.id.search)).perform(replaceText("a"))
            waitForStackedResults(scenario)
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
                val detail = "listAt=${listLocation[1]} h=${list.height} " +
                    "pad=${list.paddingBottom} reverse=${manager.reverseLayout} " +
                    "row=${best.top}..${best.bottom} screen=${bestLocation[1]}"
                assertEquals(
                    "position 0 must sit against the search box: $detail",
                    (listLocation[1] + list.height - list.paddingBottom).toDouble(),
                    (bestLocation[1] + best.height).toDouble(),
                    16.0,
                )
            }
        }
    }

    /** Waits until the adapter has settled on the expected order. */
    private fun waitForList(
        scenario: ActivityScenario<MainActivity>,
        predicate: (List<SearchRow>) -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var rows: List<SearchRow> = emptyList()
            scenario.onActivity { activity ->
                rows = (activity.findViewById<RecyclerView>(R.id.results)
                    .adapter as SearchAdapter).currentList
            }
            if (predicate(rows)) return
            Thread.sleep(100)
        }
        fail("the result list did not reach the expected order")
    }

    /** Waits for the adapter count, then for the row to be laid out. */
    private fun waitForLaidOutRow(scenario: ActivityScenario<MainActivity>, position: Int = 0) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var laidOut = false
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.results)
                laidOut = (list.layoutManager as LinearLayoutManager)
                    .findViewByPosition(position) != null
            }
            if (laidOut) return
            Thread.sleep(50)
        }
        fail("row $position was not laid out")
    }

    /** Waits until the list direction matches the query and the layout settled. */
    private fun waitForReverseLayout(
        scenario: ActivityScenario<MainActivity>,
        stacked: Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var settled = false
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.results)
                val manager = list.layoutManager as LinearLayoutManager
                settled = manager.reverseLayout == stacked && !list.isLayoutRequested
            }
            if (settled) return
            Thread.sleep(50)
        }
        fail("the list never settled into the expected direction")
    }

    /**
     * Waits until the ranked results have flipped upward and row 0 rests on the
     * search box. The flip and the diff both settle a frame or two after the
     * text change, so reading the geometry too early sees the old app list.
     */
    private fun waitForStackedResults(scenario: ActivityScenario<MainActivity>) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var settled = false
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.results)
                val manager = list.layoutManager as LinearLayoutManager
                val row = manager.findViewByPosition(0)
                settled = manager.reverseLayout &&
                    !list.isLayoutRequested &&
                    row != null &&
                    row.height > 0 &&
                    kotlin.math.abs(row.bottom - (list.height - list.paddingBottom)) <= 16
            }
            if (settled) return
            Thread.sleep(50)
        }
        var detail = ""
        scenario.onActivity { activity ->
            val list = activity.findViewById<RecyclerView>(R.id.results)
            val manager = list.layoutManager as LinearLayoutManager
            val row = manager.findViewByPosition(0)
            detail = "height=${list.height} paddingBottom=${list.paddingBottom} " +
                "reverse=${manager.reverseLayout} requested=${list.isLayoutRequested} " +
                "row=${row?.let { "${it.top}..${it.bottom}" }}"
        }
        fail("the results never stacked onto the search box: $detail")
    }

    /** The label of the first launchable row, once the list has settled. */
    private fun firstAppLabel(scenario: ActivityScenario<MainActivity>): String {
        var label = ""
        scenario.onActivity { activity ->
            val rows = (activity.findViewById<RecyclerView>(R.id.results)
                .adapter as SearchAdapter).currentList
            label = rows.filterIsInstance<SearchRow.App>().first().entry.label
        }
        return label
    }

    /** Waits until the pinned carousel holds [count] rows. */
    private fun waitForCarousel(scenario: ActivityScenario<MainActivity>, count: Int) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var actual = -1
            scenario.onActivity { activity ->
                actual = activity.findViewById<RecyclerView>(R.id.favourites)
                    .adapter?.itemCount ?: 0
            }
            if (actual == count) return
            Thread.sleep(50)
        }
        fail("the favourite carousel did not settle at $count rows")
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
