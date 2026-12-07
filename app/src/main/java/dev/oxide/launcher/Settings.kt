package dev.oxide.launcher

import android.content.Context

/**
 * Launcher preferences, stored in app-private `SharedPreferences`
 * (plan.md section 6).
 *
 * Backups are off (`allowBackup="false"`), so settings never leave the device.
 * Only validated values are written: an invalid search template is refused at
 * the boundary and can never reach an outbound intent.
 */
class Settings(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Whether the "Search the web" row is offered at all. */
    var webSearchEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEB_SEARCH, true)
        set(value) {
            prefs.edit().putBoolean(KEY_WEB_SEARCH, value).apply()
        }

    /** Whether an arithmetic query gets a calculator row. */
    var calculatorEnabled: Boolean
        get() = prefs.getBoolean(KEY_CALCULATOR, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CALCULATOR, value).apply()
        }

    /**
     * Whether contact names are searched. Off by default and never enabled
     * without `READ_CONTACTS` (plan.md section 4).
     */
    var contactsEnabled: Boolean
        get() = prefs.getBoolean(KEY_CONTACTS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_CONTACTS, value).apply()
        }

    /**
     * Whether the pinned carousel is ordered by usage instead of the order the
     * user dragged it into. Off by default, so pins stay where they are put.
     */
    var favouritesByUsage: Boolean
        get() = prefs.getBoolean(KEY_FAVOURITES_BY_USAGE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_FAVOURITES_BY_USAGE, value).apply()
        }

    /**
     * Whether the carousel is anchored to the right edge, so the first app sits
     * next to the right thumb. Right-handed is the default; turning it off
     * anchors the carousel to the left.
     */
    var rightHanded: Boolean
        get() = prefs.getBoolean(KEY_RIGHT_HANDED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_RIGHT_HANDED, value).apply()
        }

    /**
     * Whether the pinned carousel stays visible while a query is typed. Off by
     * default, so searching gives all the room to the results.
     */
    var showFavouritesWhileSearching: Boolean
        get() = prefs.getBoolean(KEY_SHOW_FAVOURITES_WHILE_SEARCHING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_FAVOURITES_WHILE_SEARCHING, value).apply()
        }

    /** The configured template, or the default when unset or (defensively) invalid. */
    val searchUrl: String
        get() = prefs.getString(KEY_SEARCH_URL, null)
            ?.takeIf(SearchUrl::isValid)
            ?: SearchUrl.DEFAULT_TEMPLATE

    /**
     * Store [template] when it validates. Returns false and writes nothing
     * otherwise, so the last good value stays active.
     */
    fun setSearchUrl(template: String): Boolean {
        if (!SearchUrl.isValid(template)) return false
        prefs.edit().putString(KEY_SEARCH_URL, template).apply()
        return true
    }

    private companion object {
        const val FILE = "settings"
        const val KEY_WEB_SEARCH = "web_search_enabled"
        const val KEY_CALCULATOR = "calculator_enabled"
        const val KEY_CONTACTS = "contacts_enabled"
        const val KEY_FAVOURITES_BY_USAGE = "favourites_by_usage"
        const val KEY_RIGHT_HANDED = "right_handed"
        const val KEY_SHOW_FAVOURITES_WHILE_SEARCHING = "show_favourites_while_searching"
        const val KEY_SEARCH_URL = "search_url"
    }
}
