package dev.oxide.launcher

/**
 * The stable id the core uses for a contact row.
 *
 * Contact ids are provider-assigned and stable per user. The `contact/` prefix
 * is fixed, and app ids always contain a `/` after their user serial, so the two
 * schemes can never collide or be mistaken for each other.
 *
 * Contact rows are deliberately never persisted by the core (plan.md section
 * 4), so this scheme only has to be stable for the lifetime of the process.
 */
internal object ContactKey {
    private const val PREFIX = "contact/"

    fun of(contactId: Long): String = "$PREFIX$contactId"
}
