package com.unoone.agent

import com.unoone.agent.ModelStartPolicy.Mode
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelStartPolicyTest {
    private fun mode(exempt: Boolean = false, resumed: Boolean = true, unlocked: Boolean = true,
                     interactive: Boolean = true, e2b: Boolean = true, passed: Long? = 12, consumed: Long = 0) =
        ModelStartPolicy.decide(exempt, resumed, unlocked, interactive, e2b, passed, consumed)

    @Test fun testedE2bInOpenAppDoesNotNeedBatteryExemption() =
        assertEquals(Mode.FOREGROUND, mode())

    @Test fun noAutomaticFirstLoadWithoutEvidence() {
        assertEquals(Mode.DEFER, mode(passed = null))
        assertEquals(Mode.DEFER, mode(passed = 0))
    }

    @Test fun noBackgroundOrLockedOrScreenOffLoad() {
        assertEquals(Mode.DEFER, mode(resumed = false))
        assertEquals(Mode.DEFER, mode(unlocked = false))
        assertEquals(Mode.DEFER, mode(interactive = false))
    }

    @Test fun owlCannotBorrowTheE2bException() = assertEquals(Mode.DEFER, mode(e2b = false))

    @Test fun previousExemptLaneStillWorks() {
        assertEquals(Mode.EXEMPT, mode(exempt = true, resumed = false, passed = null))
        assertEquals(Mode.EXEMPT, mode(exempt = true, e2b = false, consumed = 22, passed = null))
    }

    @Test fun interruptedStartCannotRepeatUntilANewerSuccess() {
        assertEquals(Mode.DEFER, mode(consumed = 12))
        assertEquals(Mode.DEFER, mode(consumed = 12, passed = null, exempt = true))
        assertEquals(Mode.DEFER, mode(consumed = 12, passed = 11))
        assertEquals(Mode.FOREGROUND, mode(consumed = 12, passed = 13))
    }
}
