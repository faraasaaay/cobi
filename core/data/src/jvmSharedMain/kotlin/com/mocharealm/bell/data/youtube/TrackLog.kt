// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.asContextElement

internal fun redactSensitive(message: String): String {
    var out = message
    for (pattern in REDACTIONS) out = pattern.replace(out, "$1<redacted>")
    return out
}

private val REDACTIONS = listOf(
    Regex(
        """(?i)([?&](?:access_token|token|sig|lsig|signature|api_?key|key|auth|proof|cookie|pot|session|secret|code|password)=)[^&\s]+""",
    ),
    Regex("""(?i)(authorization:\s*(?:bearer|token|basic)\s+)[^\s,]+"""),
    Regex("""(?i)((?:set-)?cookie:\s*)[^\r\n]+"""),
)

/**
 * Support stub for BitChord's per-track logger, forwarding redacted lines to [DebugLog].
 */
object TrackLog {
    private val working = ThreadLocal<String?>()

    fun about(id: String?): CoroutineContext = working.asContextElement(id)

    fun d(tag: String, message: String, about: String? = working.get()) {
        DebugLog.d(tag, format(message, about))
    }

    fun i(tag: String, message: String, about: String? = working.get()) {
        DebugLog.i(tag, format(message, about))
    }

    fun w(tag: String, message: String, about: String? = working.get()) {
        DebugLog.w(tag, format(message, about))
    }

    fun w(tag: String, message: String, error: Throwable, about: String? = working.get()) {
        DebugLog.w(tag, format(message, about), error)
    }

    fun e(tag: String, message: String, about: String? = working.get()) {
        DebugLog.e(tag, format(message, about))
    }

    fun e(tag: String, message: String, error: Throwable, about: String? = working.get()) {
        DebugLog.e(tag, format(message, about), error)
    }

    private fun format(message: String, about: String?): String {
        val safe = redactSensitive(message)
        return if (about.isNullOrBlank()) safe else "[$about] $safe"
    }
}
