package dev.oxide.launcher

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uniffi.launcher_core.Core

/**
 * Process-wide handle to the Rust core.
 *
 * State lives in the core's own file, so process death is harmless: reopening
 * rebuilds from disk (plan.md section 6). The core's methods are synchronous
 * and cheap; the shell calls them directly, except for [flushAsync].
 */
object CoreHolder {
    private var instance: Core? = null

    /**
     * App-scoped, not activity-scoped: a flush must outlive the activity whose
     * `onStop` started it.
     */
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun init(dataDir: String) {
        if (instance == null) {
            instance = Core.open(dataDir)
        }
    }

    val core: Core
        get() = instance ?: error("CoreHolder.init() was not called")

    /** Persist the core to disk off the main thread. Best effort: a failure is not fatal. */
    fun flushAsync() {
        io.launch { runCatching { core.flush() } }
    }
}
