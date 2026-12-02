package com.lieqijun.smscodetontfy

import android.app.Application
import com.lieqijun.smscodetontfy.data.AppSettings

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AppSettings.appContext = this
    }
}
