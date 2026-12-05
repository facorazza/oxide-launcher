package dev.oxide.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.os.UserHandle
import uniffi.launcher_core.Entry
import uniffi.launcher_core.Kind

/**
 * Enumerates and launches apps through [LauncherApps].
 *
 * The core only ever sees an opaque id and a sanitized label; the mapping back
 * to a component lives here, so a spoofed id can never reach a raw `Intent`
 * (plan.md section 4).
 */
class AppRepository(context: Context) {

    private val launcherApps =
        context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps

    private val targets = HashMap<String, Target>()

    private data class Target(val component: ComponentName, val user: UserHandle)

    /** Every launchable activity across profiles, keyed by the core's id scheme. */
    fun load(): List<Entry> {
        val entries = ArrayList<Entry>()
        targets.clear()
        for ((index, profile) in launcherApps.profiles.withIndex()) {
            val user = profile.userHandle
            for (activity in launcherApps.getActivityList(null, user)) {
                val id = entryId(index, activity.componentName)
                targets[id] = Target(activity.componentName, user)
                entries += Entry(
                    id = id,
                    label = sanitize(activity.label?.toString().orEmpty()),
                    package = activity.componentName.packageName,
                    user = index.toUInt(),
                    kind = Kind.APP,
                )
            }
        }
        return entries
    }

    /** Launch the app for [id]. Returns false when the id is unknown or refused. */
    fun launch(id: String, sourceBounds: Rect? = null): Boolean {
        val target = targets[id] ?: return false
        return try {
            launcherApps.startMainActivity(target.component, target.user, sourceBounds, null)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun entryId(profileIndex: Int, component: ComponentName): String =
        "$profileIndex/${component.packageName}/${component.className}"

    /**
     * App labels are attacker-controlled. Strip control characters, collapse
     * whitespace and cap the length before the core ever sees them
     * (plan.md section 4).
     */
    private fun sanitize(label: String): String {
        val collapsed = label.filterNot { it.isISOControl() }.trim().replace(WHITESPACE, " ")
        return collapsed.take(MAX_LABEL)
    }

    private companion object {
        const val MAX_LABEL = 100
        val WHITESPACE = Regex("\\s+")
    }
}
