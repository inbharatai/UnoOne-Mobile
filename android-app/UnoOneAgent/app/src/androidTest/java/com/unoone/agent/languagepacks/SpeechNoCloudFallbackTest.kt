package com.unoone.agent.languagepacks

import androidx.test.core.app.ApplicationProvider
import com.unoone.agent.core.model.Result
import com.unoone.agent.voice.stt.TinyAsrEngine
import com.unoone.agent.voice.VoiceLanguage
import com.unoone.agent.voice.tts.SherpaTtsEngine
import org.junit.Assert.assertTrue
import org.junit.Test

/** Missing verified models must fail locally without starting Android speech recognition. */
class SpeechNoCloudFallbackTest {

    private val missingDir = "/data/local/tmp/unoone-nonexistent-speech-models"

    @Test
    fun tinyAsrRejectsMissingModelsWithoutFallback() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (language in VoiceLanguage.SUPPORTED) {
            val engine = TinyAsrEngine(ctx, missingDir, VoiceLanguage.asrSpec(language.code))
            assertTrue(engine.initialize() is Result.Error)
            assertTrue(engine.transcribe(ByteArray(32000)) is Result.Error)
            assertTrue(engine.releaseChecked())
        }
    }

    @Test
    fun ttsRejectsMissingModelsNotCloudFallback() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val r = SherpaTtsEngine(ctx, missingDir).initialize()
        assertTrue("TTS must return Error (not Success/cloud fallback): $r", r is Result.Error)
    }
}
