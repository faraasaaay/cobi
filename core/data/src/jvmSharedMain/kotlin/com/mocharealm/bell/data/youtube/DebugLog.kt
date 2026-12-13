// SPDX-License-Identifier: GPL-3.0-or-later
package com.mocharealm.bell.data.youtube

import com.mocharealm.bell.domain.repository.AppDebugLog

/**
 * Debug logging for code both applications run.
 *
 * Always records into [AppDebugLog] for in-app inspection, and forwards to [sink] when installed.
 */
object DebugLog {
    fun interface Sink {
        fun log(level: Char, tag: String, message: String, error: Throwable?)
    }

    @Volatile
    var sink: Sink? = null

    fun d(tag: String, message: String) = emit('D', tag, message, null)

    fun i(tag: String, message: String) = emit('I', tag, message, null)

    fun w(tag: String, message: String) = emit('W', tag, message, null)

    fun w(tag: String, message: String, error: Throwable) = emit('W', tag, message, error)

    fun e(tag: String, message: String) = emit('E', tag, message, null)

    fun e(tag: String, message: String, error: Throwable) = emit('E', tag, message, error)

    private fun emit(level: Char, tag: String, message: String, error: Throwable?) {
        AppDebugLog.log(level, tag, message, error)
        sink?.log(level, tag, message, error)
    }
}
