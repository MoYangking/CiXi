package com.moyang.e4

import android.app.Application
import android.content.Context

class CiXiApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.startup.start()
    }
}

fun Context.appContainer(): AppContainer =
    (applicationContext as CiXiApplication).container
