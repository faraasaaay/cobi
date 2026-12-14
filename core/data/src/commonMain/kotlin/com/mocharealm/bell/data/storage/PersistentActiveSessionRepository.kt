// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SessionStore
import com.mocharealm.bell.domain.model.StoredSessions
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keeps the active session observable while using the platform's existing encrypted store. */
class PersistentActiveSessionRepository(private val store: SessionStore) : ActiveSessionRepository {
    private val initial = store.loadSessions()
    private val mutable = MutableStateFlow(initial.active)
    private val saved = MutableStateFlow(initial.inactive)

    override val current = mutable.asStateFlow()
    override val inactive = saved.asStateFlow()

    override fun setCurrent(session: Session?) {
        val previous = mutable.value
        val accounts = saved.value.filterNot { it.isYouTubeGuest() }
        val existing = session?.let { candidate ->
            (listOfNotNull(previous) + accounts).firstOrNull(candidate::sameAccount)
        }
        val active =
            if (
                session != null &&
                    existing != null &&
                    session.token != existing.token &&
                    session.user.id == existing.user.id
            ) {
                session.copy(
                    addresses = (existing.addresses + session.addresses).distinct(),
                    addressAssist = existing.addressAssist,
                    storageServer = existing.storageServer,
                )
            } else session
        val inactive =
            if (active == null) {
                if (previous != null && previous.isYouTubeSignedIn()) {
                    listOf(previous) + accounts.filterNot(previous::sameAccount)
                } else {
                    accounts
                }
            } else {
                val keptPrevious =
                    previous?.takeIf { !it.isYouTubeGuest() && !it.sameAccount(active) }
                listOfNotNull(keptPrevious) +
                    accounts.filterNot { it.sameAccount(active) || keptPrevious?.sameAccount(it) == true }
            }
        store.saveSessions(StoredSessions(active, inactive))
        saved.value = inactive
        mutable.value = active
    }

    override fun removeSaved(session: Session) {
        val accounts = saved.value.filterNot { it.sameAccount(session) }
        if (accounts == saved.value) return
        store.saveSessions(StoredSessions(mutable.value, accounts))
        saved.value = accounts
    }

    private fun Session.isYouTubeGuest(): Boolean =
        serverId == "youtube-music" && (token.isBlank() || token == "guest")

    private fun Session.isYouTubeSignedIn(): Boolean =
        serverId == "youtube-music" && token.isNotBlank() && token != "guest"
}
