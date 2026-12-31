package com.unoone.agent.life

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.unoone.agent.safety.OwnerAutonomy
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DigestWindowTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val at = 8 * 60 * 60_000L

    @Before fun arm() {
        OwnerAutonomy.setSelfNumber(app, "+12025550142")
        OwnerAutonomy.setSelfUpdatesEnabled(app, true)
    }

    @Test fun lockedAtEightThenUnlockedAtNineOpensOnlyOneDraft() {
        val grant = requireNotNull(DigestWindow.begin(app, at, 0))
        for (minutes in listOf(4, 5, 7, 10, 14, 19, 25, 32, 40, 49)) {
            assertTrue(DigestWindow.retryable(DigestReadiness.LOCKED, at, at + minutes * 60_000L))
            assertEquals(grant, DigestWindow.begin(app, at, 0))
        }
        assertTrue(DigestWindow.open(at, at + 60 * 60_000L))
        assertTrue(DigestWindow.claim(app, at, grant, 0))
        assertTrue(DigestWindow.current(app, at, grant, 0))
        assertFalse(DigestWindow.claim(app, at, grant, 0))
        assertNull(DigestWindow.begin(app, at, 0))
        assertNotNull(DigestWindow.begin(app, at + 12 * 60 * 60_000L, 0))
        assertNull(DigestWindow.begin(app, at, 0))
    }

    @Test fun twoHourLimitAndNoRetriesForPolicyOrSuccess() {
        for (slot in listOf(at, at + 12 * 60 * 60_000L)) {
            for (state in listOf(DigestReadiness.LOCKED, DigestReadiness.DISCONNECTED)) {
                assertFalse(DigestWindow.retryable(state, slot, slot - 1))
                assertTrue(DigestWindow.retryable(state, slot, slot + 7_199_999))
                assertFalse(DigestWindow.retryable(state, slot, slot + 7_200_000))
            }
            assertFalse(DigestWindow.retryable(DigestReadiness.READY, slot, slot))
            assertFalse(DigestWindow.retryable(DigestReadiness.BLOCKED, slot, slot))
        }
    }

    @Test fun reapprovalNeverRestoresAnOldSummary() {
        val grant = requireNotNull(DigestWindow.begin(app, at, 0))
        OwnerAutonomy.setSelfUpdatesEnabled(app, false)
        assertNull(DigestWindow.begin(app, at, 0))
        OwnerAutonomy.setSelfUpdatesEnabled(app, true)
        assertNotEquals(grant, OwnerAutonomy.digestGrant(app))
        assertNull(DigestWindow.begin(app, at, 0))
        assertFalse(DigestWindow.claim(app, at, grant, 0))
    }

    @Test fun changingNumberAndStoppingInvalidateRetries() {
        val grant = requireNotNull(DigestWindow.begin(app, at, 0))
        assertNull(DigestWindow.begin(app, at, 1))
        assertFalse(DigestWindow.claim(app, at, grant, 1))
        OwnerAutonomy.setSelfNumber(app, "+12025550143")
        assertNull(OwnerAutonomy.digestGrant(app))
        OwnerAutonomy.setSelfUpdatesEnabled(app, true)
        assertFalse(DigestWindow.claim(app, at, grant, 0))
        assertNull(DigestWindow.begin(app, at, 0))
    }
}
