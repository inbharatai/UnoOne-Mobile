package com.unoone.agent.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceInputStatusTest {
    @Test fun engineReadinessCannotStandInForMicrophoneAccess() {
        assertEquals("Model ready · mic off", VoiceInputStatus.loadedLabel(false))
        assertEquals("Offline model + voice ready", VoiceInputStatus.loadedLabel(true))
    }

    @Test fun denialExplainsSettingsAndKeepsTextAvailable() {
        assertTrue(VoiceInputStatus.explanation(false).contains("tap the microphone"))
        assertTrue(VoiceInputStatus.explanation(true).contains("Permissions → Microphone"))
        assertTrue(VoiceInputStatus.explanation(true).contains("typing"))
    }
}
