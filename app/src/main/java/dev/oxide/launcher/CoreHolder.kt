package dev.oxide.launcher

import uniffi.launcher_core.Core

/**
 * Process-wide handle to the Rust core.
 *
 * State lives in the core's own file, so process death is harmless: reopening
 * rebuilds from disk (plan.md section 6). The core's methods are synchronous
 * and cheap; the shell calls them directly.
 */
object CoreHolder {
    private var instance: Core? = null

    fun init(dataDir: String) {
        if (instance == null) {
            instance = Core.open(dataDir)
        }
    }

    val core: Core
        get() = instance ?: error("CoreHolder.init() was not called")
}
