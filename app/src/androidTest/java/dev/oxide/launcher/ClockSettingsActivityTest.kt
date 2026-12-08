package dev.oxide.launcher

import android.content.Context
import android.widget.Switch
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClockSettingsActivityTest {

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
    fun clock_options_are_stored() {
        ActivityScenario.launch(ClockSettingsActivity::class.java).use { scenario ->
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
        assertEquals(ClockDateStyle.MEDIUM, initial.clockDateStyle)

        ActivityScenario.launch(ClockSettingsActivity::class.java).use {
            onView(withId(R.id.clock_text_size)).perform(click())
            onView(withText(R.string.clock_size_large)).perform(click())
            onView(withId(R.id.clock_colour)).perform(click())
            onView(withText(R.string.clock_colour_rust)).perform(click())
            onView(withId(R.id.clock_date_format)).perform(click())
            onView(withText(R.string.clock_date_full)).perform(click())
        }

        val stored = Settings(context)
        assertEquals(ClockTextSize.LARGE, stored.clockTextSize)
        assertEquals(ClockColour.RUST, stored.clockColour)
        assertEquals(ClockDateStyle.FULL, stored.clockDateStyle)
    }

    @Test
    fun every_locale_date_style_is_available() {
        ActivityScenario.launch(ClockSettingsActivity::class.java).use {
            for (style in enumValues<ClockDateStyle>()) {
                onView(withId(R.id.clock_date_format)).perform(click())
                onView(withText(style.label)).perform(click())
                assertEquals(style, Settings(context).clockDateStyle)
            }
        }
    }
}
