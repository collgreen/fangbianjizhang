package com.example.fangbianjizhang.ui.settings

import com.example.fangbianjizhang.BuildConfig
import com.example.fangbianjizhang.util.UpdateSupport.ReleaseInfo
import com.example.fangbianjizhang.worker.shouldRetryUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UpdateDecisionTest {
    @Test fun unavailableIsDifferentFromCurrentAndNewReleaseKeepsVerificationFields() {
        val release = ReleaseInfo("2.4.0", "unused", "a".repeat(64), 1234L)
        assertEquals(UpdateUiState.Unavailable, updateStatus(null, "2.3.0"))
        assertEquals(UpdateUiState.Current, updateStatus(release, "2.4.0"))
        assertEquals(UpdateUiState.Current, updateStatus(release, "2.5.0"))
        assertSame(release, (updateStatus(release, "2.3.0") as UpdateUiState.Available).release)
    }

    @Test fun automaticCheckSkipsNetworkWhenDisabledAndRechecksBeforeNotifying() = runBlocking {
        var enabled = false
        var requests = 0
        val notifications = mutableListOf<String>()
        suspend fun check(disableDuringRequest: Boolean) = shouldRetryUpdate(0, { enabled }, {
            requests++
            if (disableDuringRequest) enabled = false
            "999.0.0"
        }, { notifications += it })
        assertFalse(check(false))
        assertEquals(0, requests)
        enabled = true
        assertFalse(check(true))
        assertEquals(1, requests)
        assertTrue(notifications.isEmpty())
        enabled = true
        assertFalse(check(false))
        assertEquals(listOf("999.0.0"), notifications)
        assertFalse(shouldRetryUpdate(0, { true }, { BuildConfig.VERSION_NAME }, { fail() }))
    }

    @Test fun networkFailuresStopRetryingAfterThirdAttempt() = runBlocking {
        for (attempt in 0..3) {
            assertEquals(attempt < 2, shouldRetryUpdate(attempt, { true }, { null }, { fail() }))
            assertEquals(attempt < 2, shouldRetryUpdate(attempt, { true }, { error("offline") }, { fail() }))
        }
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotRetried() = runBlocking {
        shouldRetryUpdate(0, { true }, { throw CancellationException() }, { fail() })
        Unit
    }
}
