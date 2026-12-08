package dev.oxide.launcher

import android.content.Context
import android.widget.Switch
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The favourites sub-screen: order, handedness and search visibility. */
@RunWith(AndroidJUnit4::class)
class FavouritesSettingsActivityTest {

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
    fun carousel_ordering_and_handedness_are_stored() {
        ActivityScenario.launch(FavouritesSettingsActivity::class.java).use { scenario ->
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
        ActivityScenario.launch(FavouritesSettingsActivity::class.java).use { scenario ->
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
}
