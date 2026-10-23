package com.rrrcamera.app

import android.app.Application
import com.rrrcamera.app.data.datasource.MediaPublisher

class RRRCameraApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // Process start is the one moment no capture job can be running, so
        // pending photos/videos and temp files left by a process that died
        // mid-job are swept here (design doc 03 §3.4). Only items older than
        // this process are touched, so a capture started meanwhile is safe.
        val processStart = System.currentTimeMillis()
        Thread({ MediaPublisher.sweepIncomplete(this, processStart) }, "MediaSweep").start()
    }
}
