package com.antiprocrast.moveblock.logging

class CrashHandler private constructor(
    private val defaultHandler: Thread.UncaughtExceptionHandler?
) : Thread.UncaughtExceptionHandler {

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        runCatching {
            AppLogger.eSync(
                "CrashHandler",
                "Необработанное исключение в потоке '${thread.name}'",
                throwable
            )
        }
        defaultHandler?.uncaughtException(thread, throwable)
    }

    companion object {
        @Volatile
        private var installed = false

        fun install() {
            if (installed) return
            val existing = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler(CrashHandler(existing))
            installed = true
        }
    }
}
