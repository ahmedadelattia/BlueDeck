package com.bluedeck.data

import android.content.Context
import com.bluedeck.BuildConfig

/**
 * Keeps the last crash on the phone so it can be read and shared from Settings. Nothing is sent anywhere.
 * Vehicle identification numbers are blanked out of the text.
 */
object CrashLog {
    private const val FILE = "bluedeck_crash"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val text = "Version ${BuildConfig.VERSION_CODE}, thread ${thread.name}\n" +
                    error.stackTraceToString().replace(Regex("\\b[A-HJ-NPR-Z0-9]{17}\\b"), "[VIN]").take(6000)
                // commit, not apply: the process is about to die
                app.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("last", text).commit()
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun last(context: Context): String =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("last", "") ?: ""
}
