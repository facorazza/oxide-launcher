package dev.oxide.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactKeyTest {

    @Test
    fun key_is_stable_for_the_same_contact() {
        assertEquals(ContactKey.of(42L), ContactKey.of(42L))
    }

    @Test
    fun key_cannot_collide_with_an_app_key() {
        // App ids start with a user serial and therefore contain a '/'.
        assertNotEquals(ContactKey.of(42L), AppKey.of(42L, "com.example", ".Main"))
        assertTrue(ContactKey.of(42L).startsWith("contact/"))
    }
}
