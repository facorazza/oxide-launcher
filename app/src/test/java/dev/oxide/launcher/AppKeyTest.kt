package dev.oxide.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AppKeyTest {

    @Test
    fun key_uses_the_user_id_not_the_profile_position() {
        val owner = AppKey.of(0L, "com.example", ".Main")
        val work = AppKey.of(10L, "com.example", ".Main")

        assertNotEquals(
            "the same component in two profiles must not share an id",
            owner,
            work,
        )
    }

    @Test
    fun key_is_stable_for_the_same_target() {
        assertEquals(AppKey.of(10L, "com.example", ".Main"), AppKey.of(10L, "com.example", ".Main"))
    }

    @Test
    fun key_has_the_documented_shape() {
        // Changing this format re-keys every user's frecency history.
        assertEquals("10/com.example/.Main", AppKey.of(10L, "com.example", ".Main"))
    }
}
