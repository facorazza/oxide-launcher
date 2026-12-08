package dev.oxide.launcher

import android.content.Context
import android.widget.Switch
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onData
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.pressImeActionButton
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.Visibility
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.hamcrest.Matchers.anything
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The web-search sub-screen: engine picker, custom URL and the row switch. */
@RunWith(AndroidJUnit4::class)
class WebSearchSettingsActivityTest {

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
    fun the_web_row_is_on_by_default() {
        ActivityScenario.launch(WebSearchSettingsActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertTrue(
                    "a fresh install must offer web search",
                    activity.findViewById<Switch>(R.id.web_search).isChecked,
                )
            }
        }
    }

    @Test
    fun choosing_an_engine_stores_it_and_hides_the_custom_field() {
        ActivityScenario.launch(WebSearchSettingsActivity::class.java).use {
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
        ActivityScenario.launch(WebSearchSettingsActivity::class.java).use {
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
