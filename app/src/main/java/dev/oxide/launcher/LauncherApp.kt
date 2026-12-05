package dev.oxide.launcher

import android.app.Application

class LauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CoreHolder.init(filesDir.absolutePath)
    }
}
