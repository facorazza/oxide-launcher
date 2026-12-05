package dev.oxide.launcher

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract
import uniffi.launcher_core.Entry
import uniffi.launcher_core.Kind

/**
 * Enumerates contacts for search (plan.md sections 4 and 6).
 *
 * Read-only and opt-in: [load] must only run after the shell has checked
 * `READ_CONTACTS`. The core never persists these rows, so names are not copied
 * into the launcher's store, and contact launches are not recorded, so ids stay
 * out of the history file too.
 *
 * As with apps, the core only sees an opaque id and a sanitized label; the
 * mapping back to a provider entry lives here, so a row can never smuggle an
 * arbitrary URI into a raw `Intent`.
 */
class ContactsProvider(private val context: Context) {

    @Volatile
    private var targets: Map<String, Long> = emptyMap()

    /** Every named contact, keyed by the core's id scheme. */
    @SuppressLint("MissingPermission") // The caller checks READ_CONTACTS; the query is guarded below.
    fun load(): List<Entry> {
        val projection = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
        )
        // The permission can be revoked between the caller's check and here.
        val cursor = runCatching {
            context.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                projection,
                null,
                null,
                null,
            )
        }.getOrNull() ?: return emptyList()

        val entries = ArrayList<Entry>()
        val next = HashMap<String, Long>()
        cursor.use {
            val idColumn = it.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
            val nameColumn =
                it.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
            while (it.moveToNext()) {
                val label = LabelSanitizer.sanitize(it.getString(nameColumn).orEmpty())
                if (label.isEmpty()) continue
                val contactId = it.getLong(idColumn)
                val id = ContactKey.of(contactId)
                next[id] = contactId
                entries += Entry(
                    id = id,
                    label = label,
                    `package` = "",
                    user = 0u,
                    kind = Kind.CONTACT,
                )
            }
        }
        targets = next
        return entries
    }

    /** Open [id]'s contact card. Returns false when it is gone or refused. */
    fun open(id: String): Boolean {
        val contactId = targets[id] ?: return false
        val uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
