package com.kinetrace.mocap

import android.app.Application
import com.kinetrace.mocap.data.AppSettings
import com.kinetrace.mocap.data.ProjectRepository
import com.kinetrace.mocap.vision.DeviceCapabilities

class KineTraceApp : Application() {
    lateinit var projects: ProjectRepository
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var device: DeviceCapabilities
        private set

    override fun onCreate() {
        super.onCreate()
        projects = ProjectRepository(this)
        settings = AppSettings(this)
        device = DeviceCapabilities.detect(this)
    }
}
