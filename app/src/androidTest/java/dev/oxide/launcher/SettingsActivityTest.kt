package dev.oxide.launcher

import android.content.Context
import android.view.View
import android.widget.Switch
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onData
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.pressImeActionButton
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.Visibility
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.hamcrest.Matchers.anything
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The settings screen on a device: sections, the engine picker and autosave.
 *
 * Each test starts from empty preferences, so it can assert exact stored
 * values rather than whatever a previous run left behind.
 */
@RunWith(AndroidJUnit4::class)
class SettingsActivityTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPreferences() {
        TestDevice.wake()
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun sections_are_visible() {
        ActivityScenario.launch(SettingsActivity::class.java).use {
            onView(withText(R.string.settings_section_search)).check(matches(isDisplayed()))
            onView(withText(R.string.settings_section_results)).check(matches(isDisplayed()))
            onView(withText(R.string.settings_section_favourites)).check(matches(isDisplayed()))
            onView(withText(R.string.settings_section_clock)).check(matches(isDisplayed()))
        }
    }

    @Test
    fun carousel_ordering_and_handedness_are_stored() {
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertFalse(
                    "pins must start in the dragged order",
                    activity.findViewById<Switch>(R.id.favourites_by_usage).isChecked,
                )
                assertTrue(
                    "right-handed is the default",
                    activity.findViewById<Switch>(R.id.right_handed).isChecked,
                )
            }

            onView(withId(R.id.favourites_by_usage)).perform(click())
            onView(withId(R.id.right_handed)).perform(click())
        }

        assertTrue(Settings(context).favouritesByUsage)
        assertFalse(Settings(context).rightHanded)
    }

    @Test
    fun showing_favourites_while_searching_is_off_by_default_and_stored() {
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertFalse(
                    "searching must give all the room to results by default",
                    activity.findViewById<Switch>(R.id.favourites_while_searching).isChecked,
                )
            }

            onView(withId(R.id.favourites_while_searching)).perform(click())
        }

        assertTrue(Settings(context).showFavouritesWhileSearching)
    }

    @Test
    fun clock_options_are_stored() {
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertTrue(
                    "the clock is on by default",
                    activity.findViewById<Switch>(R.id.clock_enabled).isChecked,
                )
                assertFalse(
                    "12-hour time is the default",
                    activity.findViewById<Switch>(R.id.clock_24_hour).isChecked,
                )
                assertFalse(
                    "seconds are off by default",
                    activity.findViewById<Switch>(R.id.clock_show_seconds).isChecked,
                )
                assertFalse(
                    "the date is off by default",
                    activity.findViewById<Switch>(R.id.clock_show_date).isChecked,
                )
            }

            onView(withId(R.id.clock_24_hour)).perform(click())
            onView(withId(R.id.clock_show_seconds)).perform(click())
            onView(withId(R.id.clock_show_date)).perform(click())
            onView(withId(R.id.clock_enabled)).perform(click())
        }

        val settings = Settings(context)
        assertTrue(settings.clock24Hour)
        assertTrue(settings.clockShowSeconds)
        assertTrue(settings.clockShowDate)
        assertFalse(settings.clockEnabled)
    }

    @Test
    fun clock_appearance_options_are_stored() {
        val initial = Settings(context)
        assertEquals(ClockTextSize.MEDIUM, initial.clockTextSize)
        assertEquals(ClockColour.WHITE, initial.clockColour)
        assertEquals(ClockDateStyle.WEEKDAY, initial.clockDateStyle)

        ActivityScenario.launch(SettingsActivity::class.java).use {
            onView(withId(R.id.clock_text_size)).perform(click())
            onView(withText(R.string.clock_size_large)).perform(click())
            onView(withId(R.id.clock_colour)).perform(click())
            onView(withText(R.string.clock_colour_rust)).perform(click())
            onView(withId(R.id.clock_date_format)).perform(click())
            onView(withText(R.string.clock_date_iso)).perform(click())
        }

        val stored = Settings(context)
        assertEquals(ClockTextSize.LARGE, stored.clockTextSize)
        assertEquals(ClockColour.RUST, stored.clockColour)
        assertEquals(ClockDateStyle.ISO, stored.clockDateStyle)
    }

    @Test
    fun clock_day_month_date_format_is_stored() {
        ActivityScenario.launch(SettingsActivity::class.java).use {
            onView(withId(R.id.clock_date_format)).perform(click())
            onView(withText(R.string.clock_date_day_month)).perform(click())
        }

        assertEquals(ClockDateStyle.DAY_MONTH, Settings(context).clockDateStyle)
    }

    @Test
    fun the_calculator_is_on_by_default() {
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val calculator = activity.findViewById<Switch>(R.id.calculator)
                assertTrue("a fresh install must offer the calculator", calculator.isChecked)
            }
        }
    }

    @Test
    fun turning_the_calculator_off_is_stored() {
        ActivityScenario.launch(SettingsActivity::class.java).use {
            onView(withId(R.id.calculator)).perform(click())
            assertFalse(Settings(context).calculatorEnabled)
        }
    }

    @Test
    fun the_content_draws_edge_to_edge_and_insets_itself_once() {
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            onView(withText(R.string.settings)).check(matches(isDisplayed()))
            scenario.onActivity { activity ->
                val scroll = activity.findViewById<View>(R.id.settings_scroll)
                val location = IntArray(2).also(scroll::getLocationOnScreen)

                assertEquals("the content must span the screen", 0, location[1])
                assertTrue("the status bar inset must be applied", scroll.paddingTop > 0)
            }
        }
    }

    @Test
    fun choosing_an_engine_stores_it_and_hides_the_custom_field() {
        ActivityScenario.launch(SettingsActivity::class.java).use {
            onView(withId(R.id.search_engine)).perform(click())
            // 0 is DuckDuckGo, 1 Google, 2 Bing.
            onData(anything()).atPosition(2).perform(click())

            assertEquals(
                "https://www.bing.com/search?q={query}",
                Settings(context).searchUrl,
            )
            onView(withId(R.id.search_url_group))
                .check(matches(withEffectiveVisibility(Visibility.GONE)))
        }
    }

    @Test
    fun custom_url_is_rejected_then_autosaved() {
        ActivityScenario.launch(SettingsActivity::class.java).use {
            onView(withId(R.id.search_engine)).perform(click())
            onData(anything()).atPosition(SearchUrl.engines.size).perform(click())

            onView(withId(R.id.search_url))
                .perform(replaceText("http://example.com/?q={query}"), pressImeActionButton())
            onView(withId(R.id.search_url_error)).check(matches(isDisplayed()))
            assertEquals(SearchUrl.DEFAULT_TEMPLATE, Settings(context).searchUrl)

            onView(withId(R.id.search_url))
                .perform(replaceText("https://example.com/?q={query}"), pressImeActionButton())
            assertEquals("https://example.com/?q={query}", Settings(context).searchUrl)
        }
    }
}
