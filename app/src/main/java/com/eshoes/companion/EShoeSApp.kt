package com.eshoes.companion

import android.app.Application
import org.osmdroid.config.Configuration

class EShoeSApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val config = Configuration.getInstance()
        config.load(this, getSharedPreferences("osmdroid_prefs", MODE_PRIVATE))
        config.userAgentValue = packageName
    }
}
