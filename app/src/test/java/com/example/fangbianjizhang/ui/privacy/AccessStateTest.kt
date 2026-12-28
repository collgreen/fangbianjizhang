package com.example.fangbianjizhang.ui.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessStateTest {
    private val locked = AccessState(Protection(lock = true))

    @Test fun unavailableSettingsNeverExposeLedger() {
        val unreadable = AccessState(null)
        assertEquals(AccessPage.UNAVAILABLE, unreadable.page)
        assertEquals(unreadable, unreadable.togglePrivacy())
        assertEquals(unreadable, unreadable.begin(AuthAction.UNLOCK).complete(true, true))
    }

    @Test fun enablingRequiresDeviceSecurityAndAConfirmedRequest() {
        val off = AccessState(Protection())
        val request = off.begin(AuthAction.ENABLE)
        assertEquals(off, request.complete(false, true))
        assertEquals(off, request.complete(true, false))
        val on = request.background().complete(true, true)
        assertTrue(on.protection!!.lock)
        assertEquals(AccessPage.LEDGER, on.page)
        assertEquals(AccessPage.LOCKED, on.background().page)
        assertEquals(AccessPage.LOCKED, AccessState(on.protection).page)
    }

    @Test fun canceledUnavailableAndStaleResultsCannotUnlock() {
        val request = locked.begin(AuthAction.UNLOCK)
        assertEquals(locked, request.complete(false, true))
        assertEquals(locked, request.complete(true, false))
        assertEquals(locked, locked.complete(true, true))
        assertEquals(locked, request.complete(false, true).complete(true, true))
        assertEquals(locked, AccessState(request.protection).complete(true, true))
        assertNull(locked.begin(AuthAction.DISABLE).pending)
    }

    @Test fun disablingRequiresFreshConfirmationAndCannotChangeThePendingAction() {
        val open = locked.begin(AuthAction.UNLOCK).complete(true, true)
        val request = open.begin(AuthAction.DISABLE).background()
        assertEquals(request, request.begin(AuthAction.UNLOCK))
        assertEquals(locked, request.complete(false, true))
        assertEquals(locked, request.complete(true, false))
        val disabled = request.complete(true, true)
        assertFalse(disabled.protection!!.lock)
        assertEquals(AccessPage.LEDGER, disabled.background().page)
    }

    @Test fun privacySurvivesRestartAndUnlockWithoutExposingLedger() {
        val hidden = locked.begin(AuthAction.UNLOCK).complete(true, true).togglePrivacy()
        assertEquals(AccessPage.PRIVATE, hidden.page)
        val restarted = AccessState(hidden.protection)
        assertEquals(AccessPage.LOCKED, restarted.page)
        assertEquals(restarted, restarted.togglePrivacy())
        val unlocked = restarted.begin(AuthAction.UNLOCK).complete(true, true)
        assertEquals(AccessPage.PRIVATE, unlocked.page)
        assertEquals(AccessPage.LEDGER, unlocked.togglePrivacy().page)
        assertEquals(AccessPage.LOCKED, unlocked.togglePrivacy().background().page)
    }

    @Test fun privacyAloneDoesNotRequireCredentialsOrTurnOnLock() {
        val hidden = AccessState(Protection()).togglePrivacy()
        val fresh = AccessState(hidden.protection)
        assertEquals(AccessPage.PRIVATE, fresh.page)
        assertEquals(Protection(), fresh.togglePrivacy().protection)
    }
}
