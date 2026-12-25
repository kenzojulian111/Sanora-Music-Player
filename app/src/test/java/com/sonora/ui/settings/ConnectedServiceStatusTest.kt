package com.sonora.ui.settings

import com.sonora.qobuz.QobuzAuthState
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectedServiceStatusTest {
    @Test fun qobuzBadgeReflectsPersistedAuthenticationState() {
        assertEquals(ServiceConnectionStatus.NotConnected, qobuzConnectionStatus(QobuzAuthState.SIGNED_OUT))
        assertEquals(ServiceConnectionStatus.Connected, qobuzConnectionStatus(QobuzAuthState.ACTIVE))
        assertEquals(ServiceConnectionStatus.Expired, qobuzConnectionStatus(QobuzAuthState.EXPIRED))
        assertEquals(ServiceConnectionStatus.Checking, qobuzConnectionStatus(null))
    }

    @Test fun youtubeMusicRequiresTheSelectedSavedAccount() {
        assertEquals(ServiceConnectionStatus.NotConnected, youtubeMusicConnectionStatus(null, listOf("a")))
        assertEquals(ServiceConnectionStatus.NotConnected, youtubeMusicConnectionStatus("b", listOf("a")))
        assertEquals(ServiceConnectionStatus.Connected, youtubeMusicConnectionStatus("a", listOf("a", "b")))
    }
}
