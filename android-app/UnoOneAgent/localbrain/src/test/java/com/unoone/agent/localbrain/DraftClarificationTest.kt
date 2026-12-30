package com.unoone.agent.localbrain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftClarificationTest {
    @Test fun missingRecipientAsksForAddressWithoutEchoingBody() {
        for (command in listOf("Draft an email with subject status and body the build is ready",
            "Compose an e-mail", "write mail to Priya")) {
            assertTrue(PlannerToolRouter.speechOnly(command))
            val reply = PlannerToolRouter.safeFallbackText(command)
            assertTrue(reply.contains("email address"))
            assertFalse(reply.contains("build") || reply.contains('@') || reply.contains("Priya"))
        }
    }

    @Test fun hindiDraftRequestsAnAddressInHindi() {
        assertTrue(PlannerToolRouter.safeFallbackText("ईमेल लिखो").contains("ईमेल पता"))
    }

    @Test fun completeAddressKeepsTheReviewableDraftTool() {
        val command = "Draft an email to sample@example.com"
        assertTrue(PlannerToolRouter.schemasFor(command).any { it.name == "draft_email" })
        assertFalse(PlannerToolRouter.safeFallbackText(command).contains("recipient"))
    }

    @Test fun sensitiveCommandsAndUnrelatedMailNeverSolicitARecipient() {
        for (command in listOf("Send an email with my OTP", "draft email containing password",
            "Read my emails", "Open Gmail", "Write a note", "Send a payment by mail")) {
            assertFalse(PlannerToolRouter.safeFallbackText(command).contains("recipient"))
        }
    }
}
