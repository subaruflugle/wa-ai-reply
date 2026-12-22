package com.subaruflugle.waaireply

import android.app.Application
import java.util.Locale

/** The app is Arabic only; keep the process locale Arabic whatever the phone uses. */
class App : Application() {

    override fun onCreate() {
        super.onCreate()
        Locale.setDefault(Locale.forLanguageTag("ar"))
    }
}
