package com.antiprocrast.moveblock

import android.app.Application
import android.os.Build
import com.antiprocrast.moveblock.logging.AppLogger
import com.antiprocrast.moveblock.logging.CrashHandler

class MoveBlockApp : Application() {

    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
        CrashHandler.install()
        AppLogger.i(
            "MoveBlockApp",
            "Старт приложения v${BuildConfig.VERSION_NAME} | " +
                "Устройство: ${Build.MANUFACTURER} ${Build.MODEL} | " +
                "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
        )
    }
}
