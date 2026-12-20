package com.tubepilot.tv

import android.app.Application
import android.webkit.CookieManager

/**
 * Application entry point initializing shared cookie storage for YouTube and WebAI tabs.
 */
class TubePilotApp : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching {
            CookieManager.getInstance().setAcceptCookie(true)
        }
    }
}
