package com.kaaldhwani.antar

import android.app.Application
import android.content.ComponentCallbacks2

class AntarApp : Application() {
    lateinit var core: Core
        private set

    override fun onCreate() {
        super.onCreate()
        core = Core(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Android is about to pick background apps to close: give the 4 GB back before it does.
        core.onTrim(level, release = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
    }
}
