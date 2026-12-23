package org.reolinklocal.app

import android.app.Application

class LocalApp : Application() {
    lateinit var store: CameraStore
        private set
    val logins by lazy { LoginStore(this) }
    val connections = CameraConnections()
    val downloads by lazy { Downloads(this, connections) }

    override fun onCreate() {
        super.onCreate()
        store = CameraStore(this)
    }
}
