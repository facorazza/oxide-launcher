package dev.oxide.launcher

import android.app.Activity
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri

/**
 * Web search is outbound only: the shell hands the query to the browser and
 * never opens a socket or holds `INTERNET` (plan.md section 6).
 *
 * `ACTION_WEB_SEARCH` first (respects the user's search app); if nothing
 * handles it, fall back to `ACTION_VIEW` on a configurable search URL.
 */
object WebSearch {

    fun open(activity: Activity, query: String) {
        val systemSearch = Intent(Intent.ACTION_WEB_SEARCH)
            .putExtra(SearchManager.QUERY, query)
        if (start(activity, systemSearch)) return

        val url = activity.getString(R.string.search_url, Uri.encode(query))
        start(activity, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    private fun start(activity: Activity, intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
