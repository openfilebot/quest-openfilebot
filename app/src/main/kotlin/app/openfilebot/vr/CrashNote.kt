package app.openfilebot.vr

import android.content.Context
import java.io.File

/**
 * Keeps the last crash, on the headset, so it can be read on the next start. Nothing is sent
 * anywhere: this app has no crash reporting.
 */
object CrashNote {
    private const val FILE_NAME = "last-crash.txt"
    private const val MAX_CHARS = 16_000

    fun install(context: Context) {
        val file = fileIn(context)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                file.writeText(
                    buildString {
                        append("OpenFileBot VR ").append(BuildConfig.VERSION_NAME).append('\n')
                        append("Thread: ").append(thread.name).append('\n')
                        append(error.stackTraceToString())
                    }.take(MAX_CHARS),
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The saved crash, or null when the last run ended normally. */
    fun read(context: Context): String? =
        runCatching { fileIn(context).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() } }.getOrNull()

    fun clear(context: Context) {
        runCatching { fileIn(context).delete() }
    }

    private fun fileIn(context: Context): File = File(context.noBackupFilesDir, FILE_NAME)
}
