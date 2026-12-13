// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.session

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.usecase.ManageServerConnections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Coordinates only lifecycle reactions to active-session changes across feature owners. */
class AccountSessionCoordinator(
    private val scope: CoroutineScope,
    private val sessions: ActiveSessionRepository,
    private val onIdentityChanged: (Session?) -> Unit,
    private val connectListening: suspend (Session?) -> Unit,
    private val onSessionReady: suspend (Session) -> Unit,
    private val beforeLogout: suspend () -> Unit = {},
    connections: ManageServerConnections? = null,
) {
    private var logoutJob: Job? = null
    private val assistJob = connections?.let { scope.launch { it.watch() } }
    private val collectorJob: Job = scope.launch {
        var previousIdentity: Triple<String, String, String>? = null
        sessions.current.collect { current ->
            val identity = current?.let { Triple(it.server, it.token, it.user.id) }
            if (identity != previousIdentity) {
                onIdentityChanged(current)
                connectListening(current)
                if (current != null) onSessionReady(current)
            }
            previousIdentity = identity
        }
    }

    fun logout(): Job {
        logoutJob
            ?.takeIf { it.isActive }
            ?.let {
                return it
            }
        return scope
            .launch {
                try {
                    beforeLogout()
                } finally {
                    sessions.setCurrent(null)
                }
            }
            .also { logoutJob = it }
    }

    suspend fun switchServer(expected: Session?, replacement: Session) {
        if (sessions.current.value != expected || logoutJob?.isActive == true) return
        if (expected != null) {
            try {
                beforeLogout()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed report for the old connection must not prevent switching.
            }
        }
        if (sessions.current.value == expected) sessions.setCurrent(replacement)
    }

    fun close() {
        assistJob?.cancel()
        collectorJob.cancel()
        logoutJob?.cancel()
    }
}
