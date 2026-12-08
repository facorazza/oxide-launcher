package dev.oxide.launcher

import java.net.URI

/**
 * Validation and formatting for the user-configurable web-search URL template
 * (plan.md sections 4 and 6).
 *
 * The template must be an absolute `https` URL with exactly one `{query}`
 * placeholder, into which the percent-encoded query is substituted. Anything
 * else is refused: a stored template can never smuggle in another scheme
 * (`javascript:`, `file:`), unescaped input, or a value the shell would have to
 * interpret. Substitution is a literal string replacement, so characters in the
 * encoded query (`$`, `\`, `%`) are never treated as a pattern.
 *
 * This object is deliberately Android-free so it is unit-testable on the JVM.
 */
internal object SearchUrl {

    /** DuckDuckGo: a privacy-respecting default that needs no configuration. */
    const val DEFAULT_TEMPLATE = "https://duckduckgo.com/?q={query}"

    /** The token replaced by the encoded query. */
    const val PLACEHOLDER = "{query}"

    /** One built-in engine offered in settings. */
    data class Engine(val label: String, val template: String)

    /**
     * The engines the settings screen offers. The first one is the default;
     * every template is https and contains exactly one placeholder (asserted in
     * tests). A user can still pick "Custom" and type any valid template.
     */
    val engines: List<Engine> = listOf(
        Engine("DuckDuckGo", DEFAULT_TEMPLATE),
        Engine("Google", "https://www.google.com/search?q={query}"),
        Engine("Bing", "https://www.bing.com/search?q={query}"),
        Engine("Brave Search", "https://search.brave.com/search?q={query}"),
        Engine("Startpage", "https://www.startpage.com/sp/search?query={query}"),
    )

    /** Whether [template] can safely receive a query. */
    fun isValid(template: String): Boolean {
        if (template.isEmpty()) return false
        // Exactly one placeholder, not zero and not two.
        val first = template.indexOf(PLACEHOLDER)
        if (first < 0 || first != template.lastIndexOf(PLACEHOLDER)) return false
        // Whitespace and control characters have no place in a URL; `Uri`
        // would otherwise silently encode them.
        if (template.any { it <= ' ' || it == '\u007f' }) return false
        // Parse a stand-in for the placeholder, which `URI` would reject as an
        // illegal escape. The stand-in keeps the surrounding URL intact.
        val probe = template.replace(PLACEHOLDER, "x")
        val uri = runCatching { URI(probe) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrEmpty() &&
            uri.rawUserInfo == null
    }

    /**
     * Substitute an already percent-encoded [encodedQuery] into [template].
     * Only call this with a template that passed [isValid].
     */
    fun apply(template: String, encodedQuery: String): String =
        template.replace(PLACEHOLDER, encodedQuery)

    /**
     * [query] itself when it is a full `http`/`https` URL, so a typed address
     * can bypass the search engine. Null for anything else: a bare host, a
     * non-web scheme, whitespace, embedded credentials or a missing host.
     */
    fun directLink(query: String): String? {
        if (query.any { it <= ' ' || it == '\u007f' }) return null
        val uri = runCatching { URI(query) }.getOrNull() ?: return null
        val scheme = uri.scheme ?: return null
        val web = scheme.equals("http", ignoreCase = true) ||
            scheme.equals("https", ignoreCase = true)
        if (!web) return null
        // A userinfo segment hides the real host in the address bar, so it is
        // refused here just as it is in the search template.
        if (uri.rawUserInfo != null) return null
        return if (!uri.host.isNullOrEmpty()) query else null
    }
}
