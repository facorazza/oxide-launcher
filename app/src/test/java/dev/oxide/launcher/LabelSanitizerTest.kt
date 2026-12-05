package dev.oxide.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class LabelSanitizerTest {

    @Test
    fun keeps_an_ordinary_label() {
        assertEquals("Chrome", LabelSanitizer.sanitize("Chrome"))
    }

    @Test
    fun strips_control_characters() {
        assertEquals("Settings", LabelSanitizer.sanitize("Set\u0000tings\u0007"))
    }

    @Test
    fun strips_bidi_overrides_that_could_disguise_a_label() {
        assertEquals(
            "Settingsgnp.exe",
            LabelSanitizer.sanitize("Settings\u202Egnp.exe\u202C"),
        )
    }

    @Test
    fun strips_zero_width_characters() {
        assertEquals("Maps", LabelSanitizer.sanitize("Ma\u200Bp\uFEFFs"))
    }

    @Test
    fun strips_unpaired_surrogates() {
        assertEquals("App", LabelSanitizer.sanitize("App\uD83C"))
    }

    @Test
    fun folds_whitespace_and_trims() {
        assertEquals(
            "Long App Name",
            LabelSanitizer.sanitize("  Long \t\n App   Name  "),
        )
    }

    @Test
    fun truncates_on_code_point_boundaries() {
        val music = "\uD83C\uDFB5" // 🎵, one code point, two UTF-16 units.

        val result = LabelSanitizer.sanitize(music.repeat(150))

        // Also proves the cut is not at 100 UTF-16 units (which would split it).
        assertEquals(music.repeat(LabelSanitizer.MAX_CODE_POINTS), result)
    }

    @Test
    fun empty_label_stays_empty() {
        assertEquals("", LabelSanitizer.sanitize(""))
    }
}
