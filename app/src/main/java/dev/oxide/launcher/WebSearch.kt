package dev.oxide.launcher

import android.app.Activity
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Web search is outbound only: the shell hands the query to the browser and
 * never opens a socket or holds `INTERNET` (plan.md section 6).
 *
 * `ACTION_VIEW` on the configured template first, so the engine chosen in
 * Settings is actually used; if no browser handles it, fall back to
 * `ACTION_WEB_SEARCH` with the query.
 */
object WebSearch {

    /**
     * Whether any installed app can take a search. Both intents are declared in
     * the manifest `<queries>`, so the package manager can answer without
     * `QUERY_ALL_PACKAGES`. When this is false the row is not shown at all.
     */
    fun available(context: Context): Boolean {
        val packageManager = context.packageManager
        if (packageManager.queryIntentActivities(Intent(Intent.ACTION_WEB_SEARCH), 0).isNotEmpty()) {
            return true
        }
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/"))
        return packageManager.queryIntentActivities(probe, 0).isNotEmpty()
    }

    /** Returns false when nothing handled the intent. */
    fun open(activity: Activity, query: String, template: String): Boolean {
        val url = SearchUrl.apply(template, Uri.encode(query))
        if (start(activity, Intent(Intent.ACTION_VIEW, Uri.parse(url)))) return true

        val systemSearch = Intent(Intent.ACTION_WEB_SEARCH)
            .putExtra(SearchManager.QUERY, query)
        return start(activity, systemSearch)
    }

    /** Opens a full URL typed into the box directly, without the template. */
    fun openUrl(activity: Activity, url: String): Boolean =
        start(activity, Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun start(activity: Activity, intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
