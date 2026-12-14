// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The app's current authenticated account, independent from feature and screen state. */
interface ActiveSessionRepository {
    val current: StateFlow<Session?>

    val inactive: StateFlow<List<Session>>
        get() = noSavedSessions

    fun setCurrent(session: Session?)

    fun removeSaved(session: Session) {}
}

private val noSavedSessions = MutableStateFlow(emptyList<Session>())
