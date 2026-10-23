package com.rrrcamera.app

import android.app.Application
import android.content.ComponentCallbacks2
import com.rrrcamera.app.data.datasource.MediaPublisher

class RRRCameraApplication : Application() {

    /** One object graph per process — see AppContainer. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Process start is the one moment no capture job can be running, so
        // pending photos/videos and temp files left by a process that died
        // mid-job are swept here (design doc 03 §3.4). Only items older than
        // this process are touched, so a capture started meanwhile is safe.
        val processStart = System.currentTimeMillis()
        Thread({ MediaPublisher.sweepIncomplete(this, processStart) }, "MediaSweep").start()
    }

    // UI_HIDDEN and above: the app is in the background, so the models can
    // go. A job still running keeps its model until its inference ends
    // (design doc 04 §3). From API 34 the RUNNING_* levels aren't delivered.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) container.evictModels()
    }
}
