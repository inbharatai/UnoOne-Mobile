package com.unoone.agent

import com.unoone.agent.ui.viewmodel.OfflineMode
import com.unoone.agent.ui.viewmodel.OfflineModeLadder
import com.unoone.agent.voice.VoiceRuntimeState
import org.junit.Assert.*
import org.junit.Test

/**
 * Regression for the two 2026-11-14 chip defects:
 * layer 1 — "NO MODEL while the brain is resident" (fall-through mislabel);
 * layer 2 (owner) — "when model is loaded it should be green and say loaded": a live brain is
 * MODEL_LOADED (green) whatever the voice stack does; voice degradation never colours the
 * model chip amber.
 */
class OfflineModeLadderTest {

    @Test fun residentBrainNeverReportsNoModelOrLimited() {
        // The phone today: empty sherpa stubs (UNAVAILABLE) + boot-loaded brain.
        for (stt in VoiceRuntimeState.entries) {
            for (tts in VoiceRuntimeState.entries) {
                val mode = OfflineModeLadder.derive(stt, tts, llm = true)
                assertNotEquals("stt=$stt tts=$tts", OfflineMode.NO_MODEL, mode)
                if (stt == VoiceRuntimeState.OFFLINE && tts == VoiceRuntimeState.OFFLINE) {
                    assertEquals("stt=$stt tts=$tts", OfflineMode.OFFLINE, mode)
                } else {
                    assertEquals("stt=$stt tts=$tts", OfflineMode.MODEL_LOADED, mode)
                }
            }
        }
    }

    @Test fun noBrainNoVoiceIsNoModel() {
        assertEquals(OfflineMode.NO_MODEL,
            OfflineModeLadder.derive(VoiceRuntimeState.UNAVAILABLE, VoiceRuntimeState.UNAVAILABLE, llm = false))
    }

    @Test fun sherpaAndBrainIsFullyOffline() {
        assertEquals(OfflineMode.OFFLINE,
            OfflineModeLadder.derive(VoiceRuntimeState.OFFLINE, VoiceRuntimeState.OFFLINE, llm = true))
    }

    @Test fun brainWithSystemFallbackVoiceIsStillGreenLoaded() {
        // Owner rule: system-fallback TTS/STT is a normal phone condition, not a model problem.
        assertEquals(OfflineMode.MODEL_LOADED,
            OfflineModeLadder.derive(VoiceRuntimeState.SYSTEM_FALLBACK, VoiceRuntimeState.SYSTEM_FALLBACK, llm = true))
        assertEquals(OfflineMode.MODEL_LOADED,
            OfflineModeLadder.derive(VoiceRuntimeState.SYSTEM_FALLBACK, VoiceRuntimeState.OFFLINE, llm = true))
    }

    @Test fun voiceWithoutBrainIsLimitedNotNoModel() {
        assertEquals(OfflineMode.LIMITED,
            OfflineModeLadder.derive(VoiceRuntimeState.OFFLINE, VoiceRuntimeState.OFFLINE, llm = false))
        assertEquals(OfflineMode.LIMITED,
            OfflineModeLadder.derive(VoiceRuntimeState.OFFLINE, VoiceRuntimeState.SYSTEM_FALLBACK, llm = false))
        assertEquals(OfflineMode.LIMITED,
            OfflineModeLadder.derive(VoiceRuntimeState.SYSTEM_FALLBACK, VoiceRuntimeState.SYSTEM_FALLBACK, llm = false))
    }

    /** 2026-11-15 owner cure layer 3: cold boot flashed "NO MODEL" while the brain mid-loaded. */
    @Test fun inFlightBrainReportsLoadingNotNoModelAndOverridesVoiceLegs() {
        // Cold boot exactly as witnessed: empty sherpa stubs + brain verifying/loading.
        assertEquals(OfflineMode.MODEL_LOADING,
            OfflineModeLadder.derive(VoiceRuntimeState.UNAVAILABLE, VoiceRuntimeState.UNAVAILABLE,
                llm = false, brainBusy = true))
        // The busy-brain leg outranks a voice-only LIMITED derivation.
        assertEquals(OfflineMode.MODEL_LOADING,
            OfflineModeLadder.derive(VoiceRuntimeState.SYSTEM_FALLBACK, VoiceRuntimeState.SYSTEM_FALLBACK,
                llm = false, brainBusy = true))
        // A resident (or loading-completed) brain is never downgraded to LOADING.
        assertEquals(OfflineMode.MODEL_LOADED,
            OfflineModeLadder.derive(VoiceRuntimeState.UNAVAILABLE, VoiceRuntimeState.UNAVAILABLE,
                llm = true, brainBusy = true))
    }
}
