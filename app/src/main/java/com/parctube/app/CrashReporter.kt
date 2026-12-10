package com.parctube.app

import android.content.Context
import android.os.Build
import android.util.Log
import io.reactivex.exceptions.UndeliverableException
import io.reactivex.plugins.RxJavaPlugins
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves the stack trace of a crash so the next launch can show it on the TV:
 * no ADB / logcat needed to find out what went wrong.
 */
object CrashReporter {
    private const val FILE = "last_crash.txt"

    fun install(context: Context) {
        val file = File(context.filesDir, FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                file.writeText(
                    "ParcTube ${BuildConfig.VERSION_NAME} · ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n" +
                        "$time · thread ${thread.name}\n\n" + Log.getStackTraceString(error),
                )
            }
            previous?.uncaughtException(thread, error)
        }

        // RxJava 2 rethrows errors that arrive after a subscriber is gone (e.g. a cancelled
        // screen) as fatal crashes; the library uses RxJava everywhere, so log those instead.
        RxJavaPlugins.setErrorHandler { e ->
            val cause = if (e is UndeliverableException) e.cause ?: e else e
            Log.w("ParcTube", "Undeliverable Rx error", cause)
        }
    }

    fun lastCrash(context: Context): String? =
        File(context.filesDir, FILE).takeIf { it.exists() }?.readText()

    fun clear(context: Context) {
        File(context.filesDir, FILE).delete()
    }
}
