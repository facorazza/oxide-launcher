package dev.oxide.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUrlTest {

    @Test
    fun default_template_is_valid() {
        assertTrue(SearchUrl.isValid(SearchUrl.DEFAULT_TEMPLATE))
    }

    @Test
    fun built_in_engines_are_safe_and_include_the_default() {
        assertTrue(SearchUrl.engines.any { it.template == SearchUrl.DEFAULT_TEMPLATE })
        for (engine in SearchUrl.engines) {
            assertTrue(engine.label, SearchUrl.isValid(engine.template))
        }
    }

    @Test
    fun accepts_an_https_url_with_the_placeholder_anywhere() {
        assertTrue(SearchUrl.isValid("https://example.com/search/{query}/results"))
        assertTrue(SearchUrl.isValid("https://example.com/?q={query}&lang=en"))
        assertTrue(SearchUrl.isValid("https://sub.example.co.uk/?q={query}"))
    }

    @Test
    fun rejects_non_https_schemes() {
        assertFalse(SearchUrl.isValid("http://example.com/?q={query}"))
        assertFalse(SearchUrl.isValid("javascript:alert({query})"))
        assertFalse(SearchUrl.isValid("file:///sdcard/{query}"))
        assertFalse(SearchUrl.isValid("example.com/?q={query}"))
    }

    @Test
    fun rejects_a_missing_or_repeated_placeholder() {
        assertFalse(SearchUrl.isValid("https://example.com/search"))
        assertFalse(SearchUrl.isValid("https://example.com/?a={query}&b={query}"))
        assertFalse(SearchUrl.isValid(""))
    }

    @Test
    fun rejects_whitespace_and_control_characters() {
        assertFalse(SearchUrl.isValid("https://example.com/?q={query} with space"))
        assertFalse(SearchUrl.isValid("https://example.com/?q={query}\n"))
        assertFalse(SearchUrl.isValid("https://example.com/?q={\u0000query}"))
    }

    @Test
    fun rejects_a_url_without_a_host() {
        assertFalse(SearchUrl.isValid("https:///?q={query}"))
        assertFalse(SearchUrl.isValid("https://"))
    }

    @Test
    fun rejects_embedded_credentials() {
        // A userinfo segment is not needed for a search template and would show
        // up in the browser's address bar.
        assertFalse(SearchUrl.isValid("https://user:pass@example.com/?q={query}"))
    }

    @Test
    fun treats_a_full_http_or_https_url_as_a_direct_link() {
        assertEquals("https://example.com", SearchUrl.directLink("https://example.com"))
        assertEquals(
            "http://example.com/a?b=c#d",
            SearchUrl.directLink("http://example.com/a?b=c#d"),
        )
        assertEquals(
            "HTTPS://EXAMPLE.COM/x",
            SearchUrl.directLink("HTTPS://EXAMPLE.COM/x"),
        )
    }

    @Test
    fun does_not_treat_a_query_as_a_link() {
        // Bare hosts and words stay searches: deciding whether "example.com"
        // means a site would need a network lookup for the TLD.
        assertNull(SearchUrl.directLink("example.com"))
        assertNull(SearchUrl.directLink("hello world"))
        assertNull(SearchUrl.directLink("duckduckgo.com/?q=term"))
        assertNull(SearchUrl.directLink("https://"))
        assertNull(SearchUrl.directLink("https:///?q=term"))
        assertNull(SearchUrl.directLink("https://user:pass@example.com"))
    }

    @Test
    fun does_not_treat_other_schemes_as_links() {
        // `javascript:`, `file:`, `intent:` must never reach ACTION_VIEW.
        assertNull(SearchUrl.directLink("javascript:alert(1)"))
        assertNull(SearchUrl.directLink("file:///sdcard/x"))
        assertNull(SearchUrl.directLink("intent://example.com/#Intent;end"))
        assertNull(SearchUrl.directLink("market://details?id=x"))
    }

    @Test
    fun rejects_whitespace_and_control_characters_in_links() {
        assertNull(SearchUrl.directLink("https://example.com/a b"))
        assertNull(SearchUrl.directLink("https://example.com/\n"))
        assertNull(SearchUrl.directLink(" https://example.com"))
    }

    @Test
    fun applies_the_query_literally() {
        // `$` and `\` must not be treated as replacement escapes.
        assertEquals(
            "https://duckduckgo.com/?q=a%24b%5Cc",
            SearchUrl.apply(SearchUrl.DEFAULT_TEMPLATE, "a%24b%5Cc"),
        )
        assertEquals(
            "https://example.com/?q=term&lang=en",
            SearchUrl.apply("https://example.com/?q={query}&lang=en", "term"),
        )
    }
}
