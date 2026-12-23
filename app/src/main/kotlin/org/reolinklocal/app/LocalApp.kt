package org.reolinklocal.app

import android.app.Application

class LocalApp : Application() {
    lateinit var store: CameraStore
        private set
    val connections = CameraConnections()

    override fun onCreate() {
        super.onCreate()
        store = CameraStore(this)
    }
}
