package com.rcj811.walkie

import android.app.Application
import com.rcj811.walkie.core.Backend

class WalkieApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Backend.init(this)
    }
}
