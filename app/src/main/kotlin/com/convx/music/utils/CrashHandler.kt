/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.utils

import android.content.Context
import android.content.Intent
import android.os.Build
import com.hdemirbassmusic.music.BuildConfig
import com.hdemirbassmusic.music.ui.screens.CrashActivity
import timber.log.Timber
import java.io.PrintWriter
import java.io.File
import java.io.StringWriter
import kotlin.system.exitProcess

class CrashHandler private constructor(
    private val applicationContext: Context
) : Thread.UncaughtExceptionHandler {

    private val defaultHandler: Thread.UncaughtExceptionHandler? =
        Thread.getDefaultUncaughtExceptionHandler()

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        // Media3 promotes the service asynchronously, outside app-controlled code.
        // Ignore Android 12+ refusals; playback can retry when it starts in foreground.
        if (Build.VERSION.SDK_INT >= 31 &&
            throwable is android.app.ForegroundServiceStartNotAllowedException
        ) {
            Timber.tag("CrashHandler").w(throwable, "Foreground service start refused by platform — ignoring, not crashing")
            return
        }
        // Restore closes Room and exits after replacing the database file. Ignore queries
        // still in flight against the closed database. Room surfaces closed-pool access as
        // IllegalStateException ("Cannot perform this operation because the connection pool
        // has been closed") just as often as as SQLException; both must be swallowed or the
        // process dies between the database close and the file commit, and the restore
        // never completes.
        if (databaseCloseExpected && (throwable is android.database.SQLException || throwable is IllegalStateException)) {
            Timber.tag("CrashHandler").w(throwable, "Database access during expected restore close — ignoring, process is already exiting")
            return
        }
        try {
            val crashLog = buildCrashLog(throwable)
            Timber.e(throwable, "App crashed")
            // Reports can exceed Binder's transaction limit. The isolated recovery
            // process reads this private file after the failing process exits.
            File(applicationContext.filesDir, CRASH_REPORT_FILE).writeText(crashLog)
            
            val intent = Intent(applicationContext, CrashActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            applicationContext.startActivity(intent)
            
            android.os.Process.killProcess(android.os.Process.myPid())
            exitProcess(1)
        } catch (e: Exception) {
            Timber.e(e, "Error handling crash")
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun buildCrashLog(throwable: Throwable): String {
        val stackTrace = StringWriter().apply {
            throwable.printStackTrace(PrintWriter(this))
        }.toString()

        return buildString {
            appendLine("hdemirbassmusic Crash Report")
            appendLine("=".repeat(50))
            appendLine()
            appendLine("Manufacturer: ${Build.MANUFACTURER}")
            appendLine("Device: ${Build.MODEL}")
            appendLine("Android version: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("App version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine()
            appendLine("=".repeat(50))
            appendLine("Stacktrace:")
            appendLine("=".repeat(50))
            appendLine()
            append(stackTrace)
        }
    }

    companion object {
        const val EXTRA_CRASH_LOG = "crash_log"
        const val CRASH_REPORT_FILE = "last_crash_report.txt"

        /** Set by [com.hdemirbassmusic.music.viewmodels.BackupRestoreViewModel] right before it closes
         *  the shared database ahead of an intentional process exit. See the guard above. */
        @Volatile
        var databaseCloseExpected: Boolean = false

        fun install(context: Context) {
            val handler = CrashHandler(context.applicationContext)
            Thread.setDefaultUncaughtExceptionHandler(handler)
            Timber.d("CrashHandler installed")
        }
    }
}
