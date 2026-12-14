// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.mocharealm.bell.domain.repository.AppDebugLog
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.foundation.audio.AudioEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AndroidDiagnosticReporter(context: Context) : DiagnosticReporter {
    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, "diagnostics")
    private val currentLog = File(directory, "application-0.jsonl")
    private val lastCrashFile = File(directory, "last-crash.txt")
    private val version =
        runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }
            .getOrNull() ?: "unknown"

    fun initialize() {
        seedPreviousCrashLog()
        recordPreviousExit()
        installUncaughtExceptionHandler()
        record(DiagnosticCode.ApplicationStarted)
    }

    private fun seedPreviousCrashLog() {
        runCatching {
            if (!lastCrashFile.isFile) return
            val lines = lastCrashFile.readLines().filter { it.isNotBlank() }.take(40)
            lastCrashFile.delete()
            if (lines.isNotEmpty()) {
                AppDebugLog.seed(
                    listOf("0.000 E/Crash: === Previous Uncaught Crash ===") +
                        lines.map { "0.000 E/Crash: $it" } +
                        listOf("0.000 E/Crash: === End Previous Crash ===")
                )
            }
        }
    }

    private fun recordPreviousExit() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val manager = appContext.getSystemService(ActivityManager::class.java)
            manager.getHistoricalProcessExitReasons(appContext.packageName, 0, 1).firstOrNull()
        }
            .getOrNull()
            ?.let { exit ->
                val code =
                    when (exit.reason) {
                        ApplicationExitInfo.REASON_CRASH -> DiagnosticCode.PreviousExitJvmCrash
                        ApplicationExitInfo.REASON_CRASH_NATIVE ->
                            DiagnosticCode.PreviousExitNativeCrash
                        ApplicationExitInfo.REASON_ANR -> DiagnosticCode.PreviousExitAnr
                        ApplicationExitInfo.REASON_LOW_MEMORY,
                        ApplicationExitInfo.REASON_SIGNALED,
                        ApplicationExitInfo.REASON_FREEZER,
                        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ->
                            DiagnosticCode.PreviousExitSystemReclaimed
                        ApplicationExitInfo.REASON_USER_REQUESTED,
                        ApplicationExitInfo.REASON_EXIT_SELF -> DiagnosticCode.PreviousExitNormal
                        else -> DiagnosticCode.PreviousExitOther
                    }
                record(code)
            }
    }

    private fun installUncaughtExceptionHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                directory.mkdirs()
                val text =
                    buildString {
                        appendLine("thread=${thread.name} exception=${error.javaClass.name}")
                        append(error.stackTraceToString())
                    }
                lastCrashFile.writeText(text)
            }
            runCatching { record(DiagnosticCode.UncaughtJvmException, error.javaClass.name) }
            if (previous != null) previous.uncaughtException(thread, error)
            else
                synchronized(System.err) {
                    System.err.println(
                        "Exception in thread \"${thread.name}\" ${error.javaClass.name}"
                    )
                    error.printStackTrace(System.err)
                }
        }
    }

    override fun record(code: DiagnosticCode, exceptionType: String?) {
        runCatching {
            synchronized(this) {
                directory.mkdirs()
                val type = exceptionType?.let(::safeType)
                val line =
                    "{\"timestamp\":${System.currentTimeMillis()},\"code\":\"${code.id}\",\"exceptionType\":${type?.let { "\"$it\"" } ?: "null"}}\n"
                val bytes = line.toByteArray(Charsets.UTF_8)
                if (currentLog.length() + bytes.size > MAX_LOG_BYTES) rotateLogs()
                FileOutputStream(currentLog, true).use { stream ->
                    stream.write(bytes)
                    stream.fd.sync()
                }
            }
        }
    }

    override fun lastExitSummary(): String =
        recentLogFiles()
            .asReversed()
            .asSequence()
            .flatMap { it.readLines().asReversed() }
            .mapNotNull(::exitSummary)
            .firstOrNull() ?: "No previous exit information"

    override fun createArchive(): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.writeEntry(
                "manifest.json",
                """{"build":"${safeType(version)}","platform":"Android","lastExit":"${safeType(lastExitSummary())}"}""",
            )
            recentLogFiles().asReversed().forEach { file ->
                if (file.isFile) zip.writeEntry(file.name, file.readBytes())
            }
            zip.writeEntry("audio-engine.txt", safeAudioEngineDiagnostics())
        }
        return output.toByteArray()
    }

    private fun safeAudioEngineDiagnostics(): String {
        val allowed =
            setOf(
                "backend",
                "state",
                "queue_index",
                "position_ms",
                "current_frame",
                "sample_rate",
                "duration_ms",
                "is_paused",
                "playback_generation",
                "rms",
                "clock_read_calls",
                "clock_read_successes",
                "clock_last_position_ms",
                "clock_last_paused",
                "buffered_frames",
                "underruns",
                "last_error",
                "ai",
            )
        val source =
            runCatching { AudioEngine.getDiagnosticLog() }.getOrNull() ?: return "unavailable\n"
        return source
            .substringBefore("-- buffered music-foundation logs --")
            .lineSequence()
            .mapNotNull { line ->
                val separator = line.indexOf('=')
                if (separator <= 0) return@mapNotNull null
                val key = line.substring(0, separator)
                val value = line.substring(separator + 1)
                if (key !in allowed || value.length > 80 || !value.matches(SAFE_VALUE))
                    return@mapNotNull null
                "$key=$value"
            }
            .joinToString(separator = "\n", postfix = "\n")
            .ifEmpty { "unavailable\n" }
    }

    private fun rotateLogs() {
        File(directory, "application-2.jsonl").delete()
        File(directory, "application-1.jsonl").let { previous ->
            if (previous.exists()) previous.renameTo(File(directory, "application-2.jsonl"))
        }
        currentLog.renameTo(File(directory, "application-1.jsonl"))
    }

    private fun recentLogFiles() =
        (2 downTo 0).map { File(directory, "application-$it.jsonl") }.filter { it.isFile }

    private fun exitSummary(line: String): String? {
        val code = CODE_FIELD.find(line)?.groupValues?.getOrNull(1) ?: return null
        if (!code.startsWith("previous_exit_") && code != DiagnosticCode.PreviousRunAbnormal.id)
            return null
        val time = TIME_FIELD.find(line)?.groupValues?.getOrNull(1) ?: return code
        return "$code@$time"
    }

    private fun safeType(value: String) =
        value.filter { it.isLetterOrDigit() || it in "._$-@" }.take(100).ifEmpty { "unknown" }

    private fun ZipOutputStream.writeEntry(name: String, value: String) =
        writeEntry(name, value.toByteArray(Charsets.UTF_8))

    private fun ZipOutputStream.writeEntry(name: String, value: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(value)
        closeEntry()
    }

    private companion object {
        const val MAX_LOG_BYTES = 512 * 1024L
        val SAFE_VALUE = Regex("[A-Za-z0-9_.+ -]{1,80}")
        val CODE_FIELD = Regex("\\\"code\\\":\\\"([a-z0-9_]+)\\\"")
        val TIME_FIELD = Regex("\\\"timestamp\\\":([0-9]+)")
    }
}
