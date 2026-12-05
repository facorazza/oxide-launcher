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
     * Whether a background double-tap locks the screen. Only effective once the
     * user has enabled the optional accessibility service; off by default.
     */
    var doubleTapLock: Boolean
        get() = prefs.getBoolean(KEY_DOUBLE_TAP_LOCK, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DOUBLE_TAP_LOCK, value).apply()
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
        const val KEY_DOUBLE_TAP_LOCK = "double_tap_lock"
        const val KEY_SEARCH_URL = "search_url"
    }
}
