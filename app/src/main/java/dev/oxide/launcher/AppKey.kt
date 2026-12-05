package dev.oxide.launcher

/**
 * The stable id the core uses for a launchable.
 *
 * The key is derived from the Android user *serial number*, not from the
 * position of the profile in [android.content.pm.LauncherApps.getProfiles].
 * That list has no documented order and can be renumbered when a work profile
 * is added or removed; since the core keys frecency history by id (plan.md
 * section 4: "keep `UserHandle` in `Entry`, never mix"), a positional key would
 * move one profile's history onto another profile's app.
 *
 * `UserManager.getSerialNumberForUser` is device-unique and not reused when a
 * user is deleted; `UserHandle.getIdentifier()` would be the obvious choice but
 * is a hidden API.
 *
 * Package and class names cannot contain `/`, so the key stays unambiguous.
 */
internal object AppKey {
    fun of(userSerial: Long, packageName: String, className: String): String =
        "$userSerial/$packageName/$className"
}
