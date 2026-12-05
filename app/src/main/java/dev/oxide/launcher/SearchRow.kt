package dev.oxide.launcher

import uniffi.launcher_core.Entry

/** One line in the result list. */
sealed interface SearchRow {
    /** A launchable ranked by the core. */
    data class App(val entry: Entry) : SearchRow

    /** The arithmetic result for [query]; tapping the row copies [result]. */
    data class Calc(val query: String, val result: String) : SearchRow

    /** The always-present web-search row for a non-empty query. */
    data class WebSearch(val query: String) : SearchRow
}
