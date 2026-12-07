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

    var webSearchEnabled: Boolean
        get() = boolPref(KEY_WEB_SEARCH, true)
        set(value) = setBoolPref(KEY_WEB_SEARCH, value)

    var calculatorEnabled: Boolean
        get() = boolPref(KEY_CALCULATOR, true)
        set(value) = setBoolPref(KEY_CALCULATOR, value)

    /**
     * Whether contact names are searched. Off by default and never enabled
     * without `READ_CONTACTS` (plan.md section 4).
     */
    var contactsEnabled: Boolean
        get() = boolPref(KEY_CONTACTS, false)
        set(value) = setBoolPref(KEY_CONTACTS, value)

    /** Usage order is off by default, so pins stay where they were dragged. */
    var favouritesByUsage: Boolean
        get() = boolPref(KEY_FAVOURITES_BY_USAGE, false)
        set(value) = setBoolPref(KEY_FAVOURITES_BY_USAGE, value)

    /** Right-handed anchors slot 0 to the right thumb; left-handed to the left. */
    var rightHanded: Boolean
        get() = boolPref(KEY_RIGHT_HANDED, true)
        set(value) = setBoolPref(KEY_RIGHT_HANDED, value)

    /** Off by default, so searching gives all the room to the results. */
    var showFavouritesWhileSearching: Boolean
        get() = boolPref(KEY_SHOW_FAVOURITES_WHILE_SEARCHING, false)
        set(value) = setBoolPref(KEY_SHOW_FAVOURITES_WHILE_SEARCHING, value)

    var clockEnabled: Boolean
        get() = boolPref(KEY_CLOCK_ENABLED, true)
        set(value) = setBoolPref(KEY_CLOCK_ENABLED, value)

    var clock24Hour: Boolean
        get() = boolPref(KEY_CLOCK_24_HOUR, false)
        set(value) = setBoolPref(KEY_CLOCK_24_HOUR, value)

    var clockShowSeconds: Boolean
        get() = boolPref(KEY_CLOCK_SHOW_SECONDS, false)
        set(value) = setBoolPref(KEY_CLOCK_SHOW_SECONDS, value)

    var clockShowDate: Boolean
        get() = boolPref(KEY_CLOCK_SHOW_DATE, false)
        set(value) = setBoolPref(KEY_CLOCK_SHOW_DATE, value)

    var clockTextSize: ClockTextSize
        get() = enumPref(KEY_CLOCK_TEXT_SIZE, ClockTextSize.MEDIUM)
        set(value) = setEnumPref(KEY_CLOCK_TEXT_SIZE, value)

    var clockColour: ClockColour
        get() = enumPref(KEY_CLOCK_COLOUR, ClockColour.WHITE)
        set(value) = setEnumPref(KEY_CLOCK_COLOUR, value)

    var clockDateStyle: ClockDateStyle
        get() = enumPref(KEY_CLOCK_DATE_STYLE, ClockDateStyle.WEEKDAY)
        set(value) = setEnumPref(KEY_CLOCK_DATE_STYLE, value)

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

    private fun boolPref(key: String, default: Boolean): Boolean =
        prefs.getBoolean(key, default)

    private fun setBoolPref(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    /** A stale or hand-edited preference falls back to the default option. */
    private inline fun <reified T : Enum<T>> enumPref(key: String, default: T): T =
        prefs.getString(key, null)?.let { name ->
            enumValues<T>().firstOrNull { it.name == name }
        } ?: default

    private fun <T : Enum<T>> setEnumPref(key: String, value: T) {
        prefs.edit().putString(key, value.name).apply()
    }

    private companion object {
        const val FILE = "settings"
        const val KEY_WEB_SEARCH = "web_search_enabled"
        const val KEY_CALCULATOR = "calculator_enabled"
        const val KEY_CONTACTS = "contacts_enabled"
        const val KEY_FAVOURITES_BY_USAGE = "favourites_by_usage"
        const val KEY_RIGHT_HANDED = "right_handed"
        const val KEY_SHOW_FAVOURITES_WHILE_SEARCHING = "show_favourites_while_searching"
        const val KEY_CLOCK_ENABLED = "clock_enabled"
        const val KEY_CLOCK_24_HOUR = "clock_24_hour"
        const val KEY_CLOCK_SHOW_SECONDS = "clock_show_seconds"
        const val KEY_CLOCK_SHOW_DATE = "clock_show_date"
        const val KEY_CLOCK_TEXT_SIZE = "clock_text_size"
        const val KEY_CLOCK_COLOUR = "clock_colour"
        const val KEY_CLOCK_DATE_STYLE = "clock_date_style"
        const val KEY_SEARCH_URL = "search_url"
    }
}
