package com.unoone.agent.distribution

import com.unoone.agent.core.task.*
import com.unoone.agent.core.runtime.AgentRuntimeGate
import org.junit.Assert.*
import org.junit.Test

/** Run in BOTH debug and release source sets. No mutable preference can authorize release UI scopes. */
class DistributionPolicyTest {
    @Test fun localAndConversationScopesRemainAvailable() {
        assertTrue(DistributionPolicy.admits(TaskScope(setOf(TaskCapability.MODEL, TaskCapability.LOCAL_READ, TaskCapability.LOCAL_WRITE, TaskCapability.AUDIO))))
    }
    @Test fun everyUiScopeRequiresDevelopmentDistribution() {
        for (cap in listOf(TaskCapability.UI_READ, TaskCapability.UI_WRITE)) {
            assertEquals(DistributionBuild.DEVELOPMENT, DistributionPolicy.admits(TaskScope(setOf(cap))))
            assertEquals(DistributionBuild.DEVELOPMENT, DistributionPolicy.admits(TaskScope(setOf(cap, TaskCapability.MODEL), setOf("example.app"))))
        }
    }
    @Test fun masterEnableDoesNotUnlockRestrictedDistribution() {
        val before = AgentRuntimeGate.isEnabled()
        try {
            for (enabled in listOf(false, true)) {
                AgentRuntimeGate.setEnabled(enabled)
                assertEquals(DistributionBuild.DEVELOPMENT, DistributionPolicy.allowsDeviceAutomation())
            }
        } finally { AgentRuntimeGate.setEnabled(before) }
    }
    @Test fun labelsDoNotClaimApprovalOrAppFunctionsAvailability() {
        if (DistributionBuild.DEVELOPMENT) {
            assertEquals("Optional Accessibility controls · Android permission required · no Google Play approval",
                DistributionPolicy.label)
        } else {
            assertTrue(DistributionPolicy.label.contains("not Google Play approved"))
            assertTrue(DistributionPolicy.label.contains("automation and Owl planning are unavailable"))
        }
        assertTrue(DistributionPolicy.APP_FUNCTIONS_STATUS.contains("not integrated"))
        assertTrue(DistributionPolicy.APP_FUNCTIONS_STATUS.contains("permission-gated"))
    }
}
