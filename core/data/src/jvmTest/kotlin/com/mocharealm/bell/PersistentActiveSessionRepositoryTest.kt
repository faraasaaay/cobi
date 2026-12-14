// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.storage.PersistentActiveSessionRepository
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SessionStore
import com.mocharealm.bell.domain.model.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PersistentActiveSessionRepositoryTest {
    private class MemorySessionStore(var saved: Session?) : SessionStore {
        override val deviceId = "test-device"

        override fun load() = saved

        override fun save(session: Session?) {
            saved = session
        }
    }

    @Test
    fun exposesPersistedSessionAndPublishesUpdatesAfterSaving() {
        val original = Session("https://music.example", "first-token", User("first"), "device")
        val replacement = Session("https://music.example", "second-token", User("second"), "device")
        val store = MemorySessionStore(original)
        val repository = PersistentActiveSessionRepository(store)

        assertEquals(original, repository.current.value)

        repository.setCurrent(replacement)
        assertEquals(replacement, store.saved)
        assertEquals(replacement, repository.current.value)

        repository.setCurrent(null)
        assertNull(store.saved)
        assertNull(repository.current.value)
    }

    @Test
    fun retainsSignedInYouTubeAccountsAcrossGuestSignOutAndRemoval() {
        val accountOne =
            Session(
                server = "https://music.youtube.com",
                token = "SAPISID=abc",
                user = User("yt:user:one@example.com", "Account One"),
                deviceId = "device",
                serverName = "YouTube Music",
                serverId = "youtube-music",
            )
        val accountTwo =
            Session(
                server = "https://music.youtube.com",
                token = "SAPISID=def",
                user = User("yt:user:two@example.com", "Account Two"),
                deviceId = "device",
                serverName = "YouTube Music",
                serverId = "youtube-music",
            )
        val guest =
            Session(
                server = "https://music.youtube.com",
                token = "guest",
                user = User("yt:user:guest", "Guest"),
                deviceId = "device",
                serverName = "YouTube Music",
                serverId = "youtube-music",
            )
        val store = MemorySessionStore(accountOne)
        val repository = PersistentActiveSessionRepository(store)

        // Switching to Guest keeps Account One saved in inactive.
        repository.setCurrent(guest)
        assertEquals(listOf(accountOne), repository.inactive.value)

        // Switching to Account Two does not store Guest in inactive and preserves Account One.
        repository.setCurrent(accountTwo)
        assertEquals(listOf(accountOne), repository.inactive.value)

        // Signing out keeps both Account Two and Account One available for 1-tap sign-in.
        repository.setCurrent(null)
        assertEquals(2, repository.inactive.value.size)
        assertEquals(setOf("yt:user:one@example.com", "yt:user:two@example.com"), repository.inactive.value.map { it.user.id }.toSet())

        // Explicitly removing a saved account drops only that entry.
        repository.removeSaved(accountOne)
        assertEquals(listOf(accountTwo), repository.inactive.value)
    }
}
