package dev.oxide.launcher

import android.content.Context
import android.view.View
import android.widget.Switch
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The settings landing screen: its rows, the calculator and the contacts toggle. */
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
    fun sub_screen_rows_carry_a_description_and_open_the_right_screen() {
        ActivityScenario.launch(SettingsActivity::class.java).use {
            onView(withText(R.string.settings_web_search_open_summary))
                .check(matches(isDisplayed()))
            onView(withText(R.string.settings_favourites_open_summary))
                .check(matches(isDisplayed()))
            onView(withText(R.string.settings_clock_open_summary))
                .perform(scrollTo())
                .check(matches(isDisplayed()))

            onView(withId(R.id.web_search_settings)).perform(scrollTo(), click())
            onView(withText(R.string.settings_search_engine)).check(matches(isDisplayed()))

            pressBack()
            onView(withId(R.id.favourites_settings)).perform(scrollTo(), click())
            onView(withText(R.string.settings_favourites_usage)).check(matches(isDisplayed()))

            pressBack()
            onView(withId(R.id.clock_settings)).perform(scrollTo(), click())
            onView(withText(R.string.settings_clock_group_display)).check(matches(isDisplayed()))
        }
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
}
