// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.time.monotonicMillis
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** In-memory ring buffer capturing redacted playback and YouTube resolver logs for UI inspection. */
object AppDebugLog {
    private const val MAX_LINES = 500
    private val REDACTIONS =
        listOf(
            Regex(
                """(?i)([?&](?:access_token|token|sig|lsig|signature|api_?key|key|auth|proof|cookie|pot|session|secret|code|password)=)[^&\s]+"""
            ),
            Regex("""(?i)(authorization:\s*(?:bearer|token|basic)\s+)[^\s,]+"""),
            Regex("""(?i)((?:set-)?cookie:\s*)[^\r\n]+"""),
        )

    private val entries = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = entries.asStateFlow()

    fun log(level: Char, tag: String, message: String, error: Throwable? = null) {
        val elapsedMs = monotonicMillis()
        val secs = elapsedMs / 1000
        val millis = (elapsedMs % 1000).toString().padStart(3, '0')
        val cleanMessage = redact(message).replace('\n', ' ').take(400)
        val suffix =
            error?.let { err ->
                val msg = err.message?.let { ": ${redact(it).take(160)}" }.orEmpty()
                " (${err::class.simpleName ?: "Exception"}$msg)"
            }.orEmpty()
        val line = "${secs}.$millis $level/$tag: $cleanMessage$suffix"
        entries.update { current ->
            if (current.size >= MAX_LINES) {
                current.drop(current.size - MAX_LINES + 1) + line
            } else {
                current + line
            }
        }
    }

    fun d(tag: String, message: String) = log('D', tag, message)

    fun i(tag: String, message: String) = log('I', tag, message)

    fun w(tag: String, message: String, error: Throwable? = null) = log('W', tag, message, error)

    fun e(tag: String, message: String, error: Throwable? = null) = log('E', tag, message, error)

    fun dump(): String = entries.value.joinToString("\n")

    fun seed(initialLines: List<String>) {
        if (initialLines.isEmpty()) return
        val clean = initialLines.map { redact(it).replace('\n', ' ').take(400) }
        entries.update { current -> (clean + current).takeLast(MAX_LINES) }
    }

    fun clear() {
        entries.value = emptyList()
    }

    private fun redact(value: String): String {
        var out = value
        for (pattern in REDACTIONS) out = pattern.replace(out, "$1<redacted>")
        return out
    }
}
