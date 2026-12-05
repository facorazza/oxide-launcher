package dev.oxide.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.UserHandle
import android.os.UserManager
import androidx.core.graphics.drawable.toBitmap
import uniffi.launcher_core.Entry
import uniffi.launcher_core.Kind

/**
 * Enumerates, launches and observes apps through [LauncherApps].
 *
 * The core only ever sees an opaque id and a sanitized label; the mapping back
 * to a component lives here, so a spoofed id can never reach a raw `Intent`
 * (plan.md section 4).
 */
class AppRepository(private val context: Context) {

    private val launcherApps =
        context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
    private val userManager =
        context.getSystemService(Context.USER_SERVICE) as UserManager
    private val densityDpi = context.resources.displayMetrics.densityDpi

    /**
     * Replaced wholesale at the end of [load], so [launch] and [icon] on the
     * main thread never see a half-rebuilt map.
     */
    @Volatile
    private var targets: Map<String, Target> = emptyMap()

    private data class Target(
        val component: ComponentName,
        val user: UserHandle,
        val info: LauncherActivityInfo,
    )

    /** Every launchable activity across profiles, keyed by the core's id scheme. */
    fun load(): List<Entry> {
        val entries = ArrayList<Entry>()
        val next = HashMap<String, Target>()
        for (user in launcherApps.profiles) {
            // The serial number is stable across reboots and profile-list
            // reordering, unlike the profile's index (see AppKey). It is -1
            // when the profile has gone away, in which case there are no
            // activities to key.
            val userSerial = userManager.getSerialNumberForUser(user)
            for (activity in launcherApps.getActivityList(null, user)) {
                val component = activity.componentName
                val id = AppKey.of(userSerial, component.packageName, component.className)
                next[id] = Target(component, user, activity)
                entries += Entry(
                    id = id,
                    label = LabelSanitizer.sanitize(activity.label?.toString().orEmpty()),
                    // `package` is a Kotlin keyword, so the generated field needs escaping.
                    `package` = component.packageName,
                    // Serial numbers are small, non-negative device counters.
                    user = userSerial.toUInt(),
                    kind = Kind.APP,
                )
            }
        }
        targets = next
        return entries
    }

    /** Launch the app for [id]. Returns false when the id is unknown or refused. */
    fun launch(id: String, sourceBounds: Rect? = null): Boolean {
        val target = targets[id] ?: return false
        return try {
            launcherApps.startMainActivity(target.component, target.user, sourceBounds, null)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
    }

    /** Decode the badged icon for [id]. Call from a background thread. */
    fun icon(id: String, sizePx: Int): Bitmap? {
        val target = targets[id] ?: return null
        return runCatching {
            target.info.getBadgedIcon(densityDpi).toBitmap(sizePx, sizePx)
        }.getOrNull()
    }

    /**
     * Watch for installs, uninstalls and updates. Callbacks are delivered on
     * [handler]'s thread. Returns false when the launcher role is not held, in
     * which case the system refuses the registration.
     */
    fun observe(callback: LauncherApps.Callback, handler: Handler): Boolean =
        runCatching { launcherApps.registerCallback(callback, handler) }.isSuccess

    fun stopObserving(callback: LauncherApps.Callback) {
        runCatching { launcherApps.unregisterCallback(callback) }
    }
}
