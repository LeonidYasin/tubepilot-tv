package com.tubepilot.tv

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration

/**
 * Reliable Android TV hardware detection (matching TunXBox TvDeviceUtil pattern).
 */
object TvDeviceUtil {
    fun isTvDevice(context: Context): Boolean {
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true
        }
        val configMode = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        return configMode == Configuration.UI_MODE_TYPE_TELEVISION
    }
}
