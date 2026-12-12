package com.haos.ctl

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class HaosApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RootShell.init(this)
        AppCompatDelegate.setDefaultNightMode(UiPrefs.nightMode(this))
    }
}
