package dev.oxide.launcher

import android.app.Activity
import android.app.AlertDialog
import android.app.Instrumentation.ActivityResult
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.util.TypedValue
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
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
import androidx.test.espresso.matcher.ViewMatchers.Visibility
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matcher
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
import uniffi.launcher_core.Entry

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
            showAppList(scenario, minimum = 1)
        }
    }

    @Test
    fun the_app_list_appears_only_while_typing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        val expected = launcherApps.profiles.sumOf { launcherApps.getActivityList(null, it).size }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val deadline = SystemClock.uptimeMillis() + 10_000
            while (SystemClock.uptimeMillis() < deadline &&
                CoreHolder.core.search("", expected.toUInt()).size != expected
            ) {
                Thread.sleep(100)
            }
            assertEquals(expected, CoreHolder.core.search("", expected.toUInt()).size)

            scenario.onActivity { activity ->
                val rows = (activity.findViewById<RecyclerView>(R.id.results)
                    .adapter as SearchAdapter).currentList
                assertTrue("the home screen must not list apps", rows.isEmpty())
            }

            showAppList(scenario, minimum = 1)
            scenario.onActivity { activity ->
                val rows = (activity.findViewById<RecyclerView>(R.id.results)
                    .adapter as SearchAdapter).currentList
                assertTrue("typing must reveal apps", rows.any { it is SearchRow.App })
            }
        }
    }

    @Test
    fun calculator_row_shows_the_result() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withId(R.id.search)).perform(typeText("2*(3+4)"))
            waitForRenderedRow(
                scenario,
                expectedText = "2*(3+4) = 14",
            ) { it == SearchRow.Calc("2*(3+4)", "14") }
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
        val row = ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.search_web, "hello")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withId(R.id.search)).perform(typeText("hello"))
            // The row appears with the refresh that follows the keystroke, so
            // wait for it to be laid out and bound to the typed query.
            waitForRenderedRow(scenario, expectedText = row) {
                it == SearchRow.WebSearch("hello")
            }
            onView(withText(row)).check(matches(isDisplayed()))
        }
    }

    @Test
    fun web_search_uses_the_configured_engine() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bing = SearchUrl.engines.first { it.label == "Bing" }
        assertTrue(Settings(context).setSearchUrl(bing.template))
        // Too short to match every app, so the web row is the only result and
        // no scrolling is needed.
        val query = "qzx"
        intending(hasAction(Intent.ACTION_VIEW))
            .respondWith(ActivityResult(Activity.RESULT_OK, null))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // replaceText, not typeText: an IME may autocorrect a short typed
            // query after the row check, and the fired intent must carry it
            // verbatim. Hide the IME too, so the click is not racing the
            // keyboard window appearing over the result row.
            onView(withId(R.id.search))
                .perform(replaceText(query), closeSoftKeyboard())
            val row = context.getString(R.string.search_web, query)
            waitForRenderedRow(scenario, expectedText = row) {
                it == SearchRow.WebSearch(query)
            }
            onView(withText(row)).perform(click())
        }

        intended(
            allOf(
                hasAction(Intent.ACTION_VIEW),
                hasData(Uri.parse(SearchUrl.apply(bing.template, Uri.encode(query)))),
            ),
        )
    }

    @Test
    fun web_search_falls_back_to_the_system_app_when_no_browser_handles_the_url() {
        val query = "qzx"
        intending(hasAction(Intent.ACTION_VIEW)).respondWithFunction {
            throw ActivityNotFoundException("no browser installed")
        }
        intending(hasAction(Intent.ACTION_WEB_SEARCH))
            .respondWith(ActivityResult(Activity.RESULT_OK, null))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withId(R.id.search))
                .perform(replaceText(query), closeSoftKeyboard())
            val row = ApplicationProvider.getApplicationContext<Context>()
                .getString(R.string.search_web, query)
            waitForRenderedRow(scenario, expectedText = row) {
                it == SearchRow.WebSearch(query)
            }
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
    fun a_typed_url_opens_directly_instead_of_searching() {
        val url = "https://example.com/path?x=1"
        intending(hasAction(Intent.ACTION_VIEW))
            .respondWith(ActivityResult(Activity.RESULT_OK, null))

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withId(R.id.search))
                .perform(replaceText(url), closeSoftKeyboard())
            val context = ApplicationProvider.getApplicationContext<Context>()
            val row = context.getString(R.string.open_link, url)
            waitForRenderedRow(scenario, expectedText = row) {
                it == SearchRow.OpenUrl(url)
            }
            // The search row is replaced, not added: the browser gets the
            // address itself rather than a search URL containing it.
            onView(withText(context.getString(R.string.search_web, url)))
                .check(doesNotExist())
            onView(withText(row)).check(matches(isDisplayed())).perform(click())
        }

        intended(
            allOf(
                hasAction(Intent.ACTION_VIEW),
                hasData(Uri.parse(url)),
            ),
        )
    }

    @Test
    fun content_is_edge_to_edge_and_the_bars_are_inset_once() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForIndex()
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
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    // Below Android 11 the IME is not an inset type of its own:
                    // the platform resizes the window (`adjustResize`) and
                    // androidx cannot synthesise an IME inset either.
                    val adjust = activity.window.attributes.softInputMode and
                        WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
                    assertEquals(
                        "the IME must resize the window below API 30",
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
                        adjust,
                    )
                    return@onActivity
                }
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
            showAppList(scenario)
            val label = firstAppLabel(scenario)

            // Long-press the row to open the only favourite affordance.
            onView(withText(label)).perform(LongPressAction)
            chooseFavouriteAction(scenario, R.string.add_favourite)
            onView(withId(R.id.search)).perform(replaceText(""))
            waitForCarousel(scenario, count = 1)
            onView(withId(R.id.favourites)).check(matches(isDisplayed()))
            onView(withContentDescription(label)).check(matches(isDisplayed()))

            // The carousel is a home dock, not a search header.
            showAppList(scenario, minimum = 1)
            onView(withId(R.id.favourites))
                .check(matches(withEffectiveVisibility(Visibility.GONE)))
            onView(withId(R.id.search)).perform(replaceText(""))
            onView(withId(R.id.favourites)).check(matches(isDisplayed()))

            // The carousel long-press now starts a drag, so unpin from the
            // list row, disambiguated from the pinned icon by its parent.
            showAppList(scenario)
            onView(allOf(withText(label), isDescendantOfA(withId(R.id.results))))
                .perform(LongPressAction)
            chooseFavouriteAction(scenario, R.string.remove_favourite)
            onView(withId(R.id.search)).perform(replaceText(""))
            waitForCarousel(scenario, count = 0)
            onView(withId(R.id.favourites))
                .check(matches(withEffectiveVisibility(Visibility.GONE)))
        }
    }

    @Test
    fun an_open_favourite_dialog_is_dismissed_with_the_activity() {
        var dialog: AlertDialog? = null
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showAppList(scenario)
            val label = firstAppLabel(scenario)
            onView(withText(label)).perform(LongPressAction)
            scenario.onActivity { activity -> dialog = activity.favouriteDialog }
            assertTrue("the favourite dialog must be showing", dialog?.isShowing == true)
        }
        assertFalse("the favourite dialog must close with the activity", dialog?.isShowing == true)
    }

    @Test
    fun pinned_apps_can_be_reordered_by_dragging() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showAppList(scenario)
            val labels = firstAppLabels(scenario, count = 2)
            labels.forEach { pin(scenario, it) }
            onView(withId(R.id.search)).perform(replaceText(""))
            waitForCarousel(scenario, count = 2)
            assertEquals(labels, carouselLabels(scenario))

            // Right-handed is the default, so slot 0 is on the right; drag it
            // left over the next icon.
            onView(withContentDescription(labels[0]))
                .perform(DragFavouriteAction(dxDp = -96f, dyDp = 0f))

            val expected = listOf(labels[1], labels[0])
            waitForCarouselOrder(scenario, expected)
            // The reorder shows before the system delivers ACTION_DRAG_ENDED,
            // which is what persists it, so wait for the store too.
            waitForStoredOrder(carouselIds(scenario))
            assertEquals(expected, carouselLabels(scenario))
            assertEquals(
                "the store must keep the dragged order",
                carouselIds(scenario),
                CoreHolder.core.favourites(),
            )
        }
    }

    @Test
    fun a_pinned_app_is_removed_when_dropped_outside_the_carousel() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showAppList(scenario, minimum = 1)
            val label = firstAppLabel(scenario)
            pin(scenario, label)
            onView(withId(R.id.search)).perform(replaceText(""))
            waitForCarousel(scenario, count = 1)

            // Drop onto the search box, well below the carousel.
            onView(withContentDescription(label))
                .perform(DragFavouriteAction(dxDp = 0f, dyDp = 96f))

            waitForCarousel(scenario, count = 0)
            onView(withId(R.id.favourites))
                .check(matches(withEffectiveVisibility(Visibility.GONE)))
            assertTrue(CoreHolder.core.favourites().isEmpty())
        }
    }

    @Test
    fun usage_order_puts_the_most_used_favourite_nearest_the_thumb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showAppList(scenario)
            val apps = firstAppEntries(scenario, count = 2)
            apps.forEach { pin(scenario, it.label) }
            onView(withId(R.id.search)).perform(replaceText(""))
            waitForCarousel(scenario, count = 2)

            // A dominant history for the second app, so usage order is not a
            // tie broken by label.
            repeat(5_000) { CoreHolder.core.recordLaunch(apps[1].id) }
            Settings(context).favouritesByUsage = true
            Settings(context).rightHanded = true
            scenario.recreate()
            waitForCarousel(scenario, count = 2)

            assertEquals(
                "the most-used app must be first",
                listOf(apps[1].label, apps[0].label),
                carouselLabels(scenario),
            )
            scenario.onActivity { activity ->
                val manager = activity.findViewById<RecyclerView>(R.id.favourites)
                    .layoutManager as LinearLayoutManager
                assertTrue("right-handed must anchor at the right", manager.reverseLayout)
            }

            // Usage order is not draggable.
            onView(withContentDescription(apps[1].label))
                .perform(DragFavouriteAction(dxDp = 96f, dyDp = 0f))
            assertEquals(
                "usage order must not be draggable",
                listOf(apps[1].label, apps[0].label),
                carouselLabels(scenario),
            )

            // Switching hands mirrors the anchor but keeps the sequence.
            Settings(context).rightHanded = false
            scenario.recreate()
            waitForCarousel(scenario, count = 2)
            assertEquals(
                listOf(apps[1].label, apps[0].label),
                carouselLabels(scenario),
            )
            scenario.onActivity { activity ->
                val manager = activity.findViewById<RecyclerView>(R.id.favourites)
                    .layoutManager as LinearLayoutManager
                assertFalse("left-handed must anchor at the left", manager.reverseLayout)
            }
        }
    }

    @Test
    fun the_carousel_can_stay_visible_while_searching() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showAppList(scenario)
            val apps = firstAppEntries(scenario, count = 2)
            apps.forEach { pin(scenario, it.label) }
            onView(withId(R.id.search)).perform(replaceText(""))
            waitForCarousel(scenario, count = 2)

            // Give the second app a clear usage lead, then leave the carousel
            // visible while a query hides every app from the results. It must
            // keep the home order instead of following the (empty) matches.
            repeat(5_000) { CoreHolder.core.recordLaunch(apps[1].id) }
            Settings(context).favouritesByUsage = true
            Settings(context).showFavouritesWhileSearching = true
            scenario.recreate()
            waitForCarousel(scenario, count = 2)

            onView(withId(R.id.search)).perform(replaceText("qqqzzzxx"))
            onView(withId(R.id.favourites)).check(matches(isDisplayed()))
            assertEquals(
                "a visible carousel keeps its home order",
                listOf(apps[1].label, apps[0].label),
                carouselLabels(scenario),
            )

            // With the switch off again a search hides the dock as before.
            Settings(context).showFavouritesWhileSearching = false
            onView(withId(R.id.search)).perform(replaceText("qqqzzzxy"))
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
    fun back_clears_the_query_and_stays_home() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showAppList(scenario, minimum = 1)
            pressBack()
            onView(withId(R.id.search)).check(matches(withText("")))
            // A second back on the empty query must still not leave the home
            // screen: the launcher never finishes on back.
            pressBack()
            scenario.onActivity { activity ->
                assertFalse("back must not finish the launcher", activity.isFinishing)
            }
        }
    }

    @Test
    fun results_stack_upward_while_typing_and_clear_when_emptied() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForIndex()
            waitForReverseLayout(scenario, stacked = false)
            scenario.onActivity { activity ->
                val manager = activity.findViewById<RecyclerView>(R.id.results)
                    .layoutManager as LinearLayoutManager
                assertFalse("the home list has nothing to stack", manager.reverseLayout)
            }
            showAppList(scenario)
            waitForReverseLayout(scenario, stacked = true)
            onView(withId(R.id.search)).perform(replaceText(""))
            waitForReverseLayout(scenario, stacked = false)
            scenario.onActivity { activity ->
                val rows = (activity.findViewById<RecyclerView>(R.id.results)
                    .adapter as SearchAdapter).currentList
                assertTrue("clearing the query must clear the list", rows.isEmpty())
            }
        }
    }

    @Test
    fun clock_shows_on_the_home_screen_and_hides_while_typing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForIndex()
            onView(withId(R.id.clock)).check(matches(isDisplayed()))
            showAppList(scenario, minimum = 1)
            onView(withId(R.id.clock))
                .check(matches(withEffectiveVisibility(Visibility.GONE)))
            onView(withId(R.id.search)).perform(replaceText(""))
            onView(withId(R.id.clock)).check(matches(isDisplayed()))
        }
    }

    @Test
    fun clock_can_be_hidden_and_formatted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings(context).clock24Hour = true
        Settings(context).clockShowSeconds = true
        Settings(context).clockShowDate = true
        Settings(context).clockTextSize = ClockTextSize.LARGE
        Settings(context).clockColour = ClockColour.RUST
        Settings(context).clockDateStyle = ClockDateStyle.FULL
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForIndex()
            var text = ""
            scenario.onActivity { activity ->
                val clock = activity.findViewById<TextView>(R.id.clock)
                text = clock.text.toString()
                assertEquals(
                    "the large text size must be applied",
                    TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_SP,
                        ClockTextSize.LARGE.sp.toFloat(),
                        activity.resources.displayMetrics,
                    ),
                    clock.textSize,
                    1f,
                )
                assertEquals(
                    "the chosen colour must be applied",
                    ContextCompat.getColor(activity, R.color.brand_rust),
                    clock.currentTextColor,
                )
            }
            assertTrue(
                "24-hour time must not use AM/PM: $text",
                !text.contains("AM") && !text.contains("PM"),
            )
            assertTrue(
                "seconds must be shown: $text",
                Regex("\\d{2}:\\d{2}:\\d{2}").containsMatchIn(text),
            )
            assertTrue("the date must be shown: $text", text.contains("\n"))
        }

        Settings(context).clockEnabled = false
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                assertEquals(View.GONE, it.findViewById<View>(R.id.clock).visibility)
            }
        }
    }

    @Test
    fun search_box_sits_below_the_results_and_the_best_row_is_nearest() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showAppList(scenario, minimum = 2)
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

    @Test
    fun typing_again_puts_the_best_row_back_at_the_thumb() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showAppList(scenario, minimum = 2)
            waitForStackedResults(scenario)
            var query = ""
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.results)
                list.scrollToPosition((list.adapter?.itemCount ?: 0) - 1)
                query = activity.findViewById<TextView>(R.id.search).text.toString()
            }
            onView(withId(R.id.search)).perform(replaceText(query))
            waitForStackedResults(scenario)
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

    /**
     * Waits until the first row matching [predicate] is laid out and its bound
     * label shows [expectedText]. The adapter's list updates before the diff
     * rebinds the child, so checking the rendered text avoids racing the bind.
     */
    private fun waitForRenderedRow(
        scenario: ActivityScenario<MainActivity>,
        expectedText: String,
        predicate: (SearchRow) -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var rendered = false
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.results)
                val rows = (list.adapter as SearchAdapter).currentList
                val position = rows.indexOfFirst(predicate)
                val child = if (position >= 0) {
                    (list.layoutManager as LinearLayoutManager).findViewByPosition(position)
                } else {
                    null
                }
                rendered = child != null &&
                    !list.isLayoutRequested &&
                    child.findViewById<TextView>(R.id.label)?.text?.toString() == expectedText
            }
            if (rendered) return
            Thread.sleep(50)
        }
        fail("the expected row was never rendered with text: $expectedText")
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
                "row=${row?.let { "${it.top}..${it.bottom}" }} " +
                "items=${list.adapter?.itemCount} children=${list.childCount} " +
                "shown=${list.isShown} query=${activity.findViewById<TextView>(R.id.search).text}"
        }
        fail("the results never stacked onto the search box: $detail")
    }

    /**
     * The app rows laid out in the results list, best match first.
     *
     * Only laid-out rows can be clicked: a longer list keeps its first rows
     * below the visible window, so reading them off the adapter would hand the
     * tests labels no view carries.
     */
    private fun renderedApps(scenario: ActivityScenario<MainActivity>): List<Entry> {
        var entries = emptyList<Entry>()
        scenario.onActivity { activity ->
            val list = activity.findViewById<RecyclerView>(R.id.results)
            val rows = (list.adapter as SearchAdapter).currentList
            entries = (0 until list.childCount).mapNotNull { index ->
                val position = list.getChildAdapterPosition(list.getChildAt(index))
                (rows.getOrNull(position) as? SearchRow.App)?.entry
            }
        }
        return entries
    }

    /** The label of the first launchable row, once the list has settled. */
    private fun firstAppLabel(scenario: ActivityScenario<MainActivity>): String =
        renderedApps(scenario).first().label

    /** The first [count] launchable rows, so a test can pin and launch them. */
    private fun firstAppEntries(
        scenario: ActivityScenario<MainActivity>,
        count: Int,
    ): List<Entry> = renderedApps(scenario).take(count)

    /** The labels of the first [count] launchable rows. */
    private fun firstAppLabels(
        scenario: ActivityScenario<MainActivity>,
        count: Int,
    ): List<String> = renderedApps(scenario).take(count).map { it.label }

    /** Pins [label] through the results-row dialog. */
    private fun pin(scenario: ActivityScenario<MainActivity>, label: String) {
        onView(withText(label)).perform(LongPressAction)
        chooseFavouriteAction(scenario, R.string.add_favourite)
    }

    /**
     * Clicks the dialog button directly. Injecting a touch would race the new
     * dialog window: the release can land on the activity underneath.
     */
    private fun chooseFavouriteAction(
        scenario: ActivityScenario<MainActivity>,
        label: Int,
    ) {
        val expected = ApplicationProvider.getApplicationContext<Context>().getString(label)
        scenario.onActivity { activity ->
            val dialog = activity.favouriteDialog
                ?: throw AssertionError("the favourite dialog was not open")
            val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            assertEquals(expected, button.text.toString())
            assertTrue("the favourite action must be clickable", button.performClick())
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var open = true
            scenario.onActivity { open = it.favouriteDialog != null }
            if (!open) return
            Thread.sleep(50)
        }
        fail("the favourite dialog did not close")
    }

    private fun carouselLabels(scenario: ActivityScenario<MainActivity>): List<String> {
        var labels = emptyList<String>()
        scenario.onActivity { activity ->
            labels = favouriteAdapter(activity).entries().map { it.label }
        }
        return labels
    }

    private fun carouselIds(scenario: ActivityScenario<MainActivity>): List<String> {
        var ids = emptyList<String>()
        scenario.onActivity { activity ->
            ids = favouriteAdapter(activity).entries().map { it.id }
        }
        return ids
    }

    private fun favouriteAdapter(activity: Activity): FavouriteAdapter =
        activity.findViewById<RecyclerView>(R.id.favourites).adapter as FavouriteAdapter

    /** Waits until the carousel shows [expected] in that order. */
    private fun waitForCarouselOrder(
        scenario: ActivityScenario<MainActivity>,
        expected: List<String>,
    ) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (carouselLabels(scenario) == expected) return
            Thread.sleep(50)
        }
        fail("the carousel showed ${carouselLabels(scenario)}, expected $expected")
    }

    /** Waits until the core store holds [ids] as the favourite order. */
    private fun waitForStoredOrder(ids: List<String>) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (CoreHolder.core.favourites() == ids) return
            Thread.sleep(50)
        }
        fail("the store held ${CoreHolder.core.favourites()}, expected $ids")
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

    /** Waits until the activity has handed the installed apps to the core. */
    private fun waitForIndex() {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (CoreHolder.core.search("", 1u).isNotEmpty()) return
            Thread.sleep(50)
        }
        fail("the core index never received the installed apps")
    }

    /**
     * The app list is a search result now: type a letter that matches enough
     * installed apps so a test can reach their rows.
     */
    private fun showAppList(
        scenario: ActivityScenario<MainActivity>,
        minimum: Int = 2,
    ) {
        waitForIndex()
        val query = listOf("a", "e", "i", "o", "s", "t", "n", "r").first { q ->
            CoreHolder.core.search(q, 100u).size >= minimum
        }
        onView(withId(R.id.search)).perform(replaceText(query))
        waitForAppRows(scenario, minimum = minimum)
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

    /** Waits until [minimum] launchable app rows are laid out in the results. */
    private fun waitForAppRows(scenario: ActivityScenario<MainActivity>, minimum: Int) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (renderedApps(scenario).size >= minimum) return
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

/**
 * Runs the row's long-click listener without holding a live pointer gesture.
 * Espresso's real long press shows the dialog while the pointer is still down,
 * so the release can race the new dialog window and lose its focus.
 */
private object LongPressAction : ViewAction {
    override fun getConstraints(): Matcher<View> = isDisplayingAtLeast(90)

    override fun getDescription(): String = "perform a long click"

    override fun perform(uiController: UiController, view: View) {
        var target: View? = view
        while (target != null) {
            if (target.performLongClick()) {
                uiController.loopMainThreadUntilIdle()
                return
            }
            target = target.parent as? View
        }
        throw AssertionError("no view in the hierarchy handled the long click")
    }
}

/**
 * Holds a press long enough to start a carousel drag, then moves by the given
 * number of dp and releases. Espresso's own swipe is too quick: it lifts before
 * the long-press timeout, so [View.startDragAndDrop] never runs.
 *
 * The moves go through [android.app.UiAutomation] because once the row starts a
 * drag the pointer belongs to the system's drag window, which rejects events
 * injected by the app process (API 29 does exactly that and the drag then never
 * ends).
 */
private class DragFavouriteAction(
    private val dxDp: Float,
    private val dyDp: Float,
) : ViewAction {

    override fun getConstraints(): Matcher<View> = isDisplayingAtLeast(50)

    override fun getDescription(): String = "drag a pinned icon by ($dxDp, $dyDp) dp"

    override fun perform(uiController: UiController, view: View) {
        val density = view.resources.displayMetrics.density
        val dx = dxDp * density
        val dy = dyDp * density
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val x = location[0] + view.width / 2f
        val y = location[1] + view.height / 2f
        val downTime = SystemClock.uptimeMillis()

        fun inject(action: Int, atX: Float, atY: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, atX, atY, 0)
            // [MotionEvent.obtain] leaves the source unset, and API 29's
            // dispatcher only routes an injected event by position when it
            // claims to come from a touchscreen.
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                // Asynchronous: this action runs on the main thread, so waiting
                // for the target to process the event would deadlock.
                InstrumentationRegistry.getInstrumentation().uiAutomation
                    .injectInputEvent(event, false)
            } finally {
                event.recycle()
            }
        }

        inject(MotionEvent.ACTION_DOWN, x, y)
        uiController.loopMainThreadForAtLeast(50L)

        // The long-press recogniser hands the row to startDragAndDrop and dims
        // it; waiting for that beats a fixed timeout on a loaded emulator.
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (view.alpha >= 1f && SystemClock.uptimeMillis() < deadline) {
            uiController.loopMainThreadForAtLeast(25L)
        }
        if (view.alpha >= 1f) {
            // A locked carousel (usage order) refuses the drag; lift the
            // finger so the gesture does not leak into the next action.
            inject(MotionEvent.ACTION_UP, x, y)
            uiController.loopMainThreadUntilIdle()
            return
        }

        val steps = 16
        for (step in 1..steps) {
            inject(
                MotionEvent.ACTION_MOVE,
                x + dx * step / steps,
                y + dy * step / steps,
            )
            uiController.loopMainThreadForAtLeast(24L)
        }

        inject(MotionEvent.ACTION_UP, x + dx, y + dy)
        uiController.loopMainThreadUntilIdle()
    }
}
