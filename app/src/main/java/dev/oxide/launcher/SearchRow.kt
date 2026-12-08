package dev.oxide.launcher

import uniffi.launcher_core.Entry

/** One line in the result list. */
sealed interface SearchRow {
    /** A launchable app ranked by the core. */
    data class App(val entry: Entry) : SearchRow

    /** A contact ranked by the core; tapping opens the system contact card. */
    data class Contact(val entry: Entry) : SearchRow

    /** The arithmetic result for [query]; tapping the row copies [result]. */
    data class Calc(val query: String, val result: String) : SearchRow

    /** The always-present web-search row for a non-empty query. */
    data class WebSearch(val query: String) : SearchRow

    /** A full http(s) URL typed in the box; tapping opens it directly. */
    data class OpenUrl(val url: String) : SearchRow
}
