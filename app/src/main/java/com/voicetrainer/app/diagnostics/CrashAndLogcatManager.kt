package com.voicetrainer.app.diagnostics

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import com.voicetrainer.app.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * Captures uncaught exceptions and recent process logcat output, persists them locally,
 * exports a copy to Downloads when possible, and launches [CrashActivity] in a separate process.
 */
object CrashAndLogcatManager {
    private const val TAG = "VoiceTrainerDiag"
    private const val LOG_DIR = "logs"
    private const val LATEST_CRASH_FILE = "latest_crash.txt"

    @Volatile
    private var installed = false

    fun install(application: Application) {
        if (installed || isCrashProcess(application)) return
        installed = true

        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                handleUncaughtException(application, thread, throwable)
            }.onFailure { internalErr ->
                Log.e(TAG, "Failed while writing crash report", internalErr)
            }

            if (defaultHandler != null && !launchCrashScreen(application)) {
                defaultHandler.uncaughtException(thread, throwable)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
        Log.i(TAG, "CrashAndLogcatManager installed for ${application.packageName}")
    }

    fun getLatestCrashFile(context: Context): File {
        val dir = File(context.filesDir, LOG_DIR).apply { mkdirs() }
        return File(dir, LATEST_CRASH_FILE)
    }

    fun readLatestCrash(context: Context): String? {
        val file = getLatestCrashFile(context)
        return if (file.exists()) file.readText() else null
    }

    fun captureLogcat(maxLines: Int = 350): String {
        return try {
            val process = ProcessBuilder(
                "logcat",
                "-d",
                "-v",
                "time",
                "-t",
                maxLines.toString()
            )
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            output.ifBlank { "(logcat returned empty output for this process)" }
        } catch (t: Throwable) {
            "Failed to read logcat: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    fun exportToDownloads(context: Context, prefix: String, content: String): String? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "${prefix}_$timestamp.txt"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                resolver.openOutputStream(uri)?.use { stream ->
                    stream.write(content.toByteArray(Charsets.UTF_8))
                    stream.flush()
                }
                "/sdcard/Download/$fileName"
            } else {
                @Suppress("DEPRECATION")
                val downloads = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS
                )
                downloads.mkdirs()
                val outFile = File(downloads, fileName)
                outFile.writeText(content, Charsets.UTF_8)
                outFile.absolutePath
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not export log to Downloads: ${t.message}")
            null
        }
    }

    private fun handleUncaughtException(
        context: Context,
        thread: Thread,
        throwable: Throwable
    ) {
        val report = buildCrashReport(thread, throwable)
        getLatestCrashFile(context).writeText(report, Charsets.UTF_8)
        exportToDownloads(context, "VoiceTrainer_crash", report)
    }

    private fun buildCrashReport(thread: Thread, throwable: Throwable): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())
        val stackTrace = Log.getStackTraceString(throwable)
        val logcatTail = captureLogcat(350)

        return buildString {
            appendLine("=== Voice Trainer Crash Report ===")
            appendLine("Time: $timestamp")
            appendLine("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Thread: ${thread.name} (priority=${thread.priority})")
            appendLine()
            appendLine("--- Exception Stack Trace ---")
            appendLine(stackTrace)
            appendLine()
            appendLine("--- Process Logcat (last 350 lines) ---")
            appendLine(logcatTail)
        }
    }

    private fun launchCrashScreen(context: Context): Boolean {
        return try {
            val intent = Intent(context, CrashActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
                putExtra(
                    CrashActivity.EXTRA_CRASH_FILE_PATH,
                    getLatestCrashFile(context).absolutePath
                )
            }
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to launch CrashActivity", t)
            false
        }
    }

    private fun isCrashProcess(context: Context): Boolean {
        val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            runCatching {
                File("/proc/self/cmdline").readText().trim('\u0000')
            }.getOrDefault(context.packageName)
        }
        return processName.endsWith(":crash")
    }
}
