package com.unoone.agent.ui.viewmodel

import org.junit.Assert.*
import org.junit.Test

class SetupGuidanceTest {
    @Test fun rejectedChecksStayBlockedAndExplainNextSteps() {
        val unsupported = automaticSetupBlock(false, "RUNTIME_MISMATCH")!!
        assertTrue(unsupported.incompatible)
        assertTrue(unsupported.message.contains("64-bit ARM"))
        assertTrue(automaticSetupBlock(false, "NETWORK_POLICY")!!.message.contains("Wi-Fi"))
        assertTrue(automaticSetupBlock(false, "INSUFFICIENT_STORAGE")!!.message.contains("storage"))
        assertFalse(automaticSetupBlock(false, "MEMORY_PRESSURE")!!.incompatible)
        assertNotNull(automaticSetupBlock(false, "FUTURE_CODE"))
    }

    @Test fun automaticSetupAvoidsAComputedPermanentMisfitBeforeDownloading() {
        val note = "PERMANENT_MEMORY_MISFIT (download may stage)"
        val blocked = automaticSetupBlock(true, note, totalRam = 4000L, minimumRam = 8000L)!!
        assertNull(automaticSetupBlock(true, note, totalRam = 8000L, minimumRam = 8000L))
        assertNull(automaticSetupBlock(true, note, totalRam = null, minimumRam = 8000L))
        assertTrue(blocked.incompatible)
        assertTrue(blocked.message.contains("8 GB"))
        assertNull(automaticSetupBlock(true, "MEMORY_PRESSURE (download may stage)"))
        assertNull(automaticSetupBlock(true, "MANUAL_UNQUALIFIED_RISK_ACCEPTED_NOT_RECOMMENDED"))
    }
}
