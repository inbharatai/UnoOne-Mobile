package com.unoone.agent.languagepacks

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.unoone.agent.core.model.Result
import com.unoone.agent.modelmanager.ModelManager
import com.unoone.agent.voice.VoiceLanguage
import com.unoone.agent.voice.stt.TinyAsrEngine
import com.unoone.agent.voice.tts.SherpaTtsEngine
import com.unoone.agent.voice.tts.SynthesizedSpeech
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Functional bilingual speech gate. Synthesizes fixed English and Hindi sentences with installed
 * offline TTS, resamples them to the recognizer's 16 kHz input, feeds them into TinyASR STT,
 * and verifies the expected script. This catches wrong-language routing, empty PCM, and an
 * initialized-but-nonfunctional recognizer without needing network or microphone fixtures.
 */
class IndicSpeechRoundTripTest {

    private data class Case(
        val code: String,
        val phrase: String,
        val script: CharRange
    )

    private val cases = listOf(
        Case("en", VoiceLanguage.testPhrase("en"), '\u0041'..'\u007A'),
        Case("hi", VoiceLanguage.testPhrase("hi"), '\u0900'..'\u097F')
    )

    @Test
    fun englishAndHindiRoundTripThroughTinyAsr() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = ModelManager(context)
        val failures = mutableListOf<String>()
        cases.forEach { case ->
            val ttsId = if (case.code == "hi") "sherpa-tts-hin" else "sherpa-tts-en"
            val tts = SherpaTtsEngine(context, requireNotNull(manager.resolvedSpeechFolder(ttsId)).absolutePath)
            val ttsInit = tts.initialize()
            if (ttsInit !is Result.Success) {
                failures += "${case.code}: TTS init failed"
                return@forEach
            }
            val speech = tts.synthesize(case.phrase)
            if (speech !is Result.Success) {
                failures += "${case.code}: TTS synthesis failed"
                tts.release()
                return@forEach
            }
            val audio = (speech as Result.Success).data

            val spec = VoiceLanguage.asrSpec(case.code)
            val stt = TinyAsrEngine(context, requireNotNull(manager.resolvedSpeechFolder(spec.id)).absolutePath, spec)
            val sttInit = stt.initialize()
            if (sttInit !is Result.Success) {
                failures += "${case.code}: TinyASR init failed"
                tts.release()
                return@forEach
            }
            val transcript = stt.transcribe(audio.toPcm16At16Khz())
            if (transcript !is Result.Success) {
                failures += "${case.code}: STT failed"
                stt.release()
                tts.release()
                return@forEach
            }
            val text = (transcript as Result.Success).data
            Log.i("UnoOneSpeech", "round-trip ${case.code}: chars=${text.length}")
            val letters = text.count(Char::isLetter)
            val expectedScriptLetters = text.count { it.isLetter() && it in case.script }
            val scriptRatio = if (letters == 0) 0.0 else expectedScriptLetters.toDouble() / letters
            if (text.isBlank()) failures += "${case.code}: empty transcript"
            else if (scriptRatio < 0.6) {
                // The input is a fixed, non-private test fixture; include its decoded result so a
                // script-routing failure can be diagnosed without ever logging user speech.
                failures += "${case.code}: wrong script ratio=$scriptRatio (fixture transcript=$text)"
            }
            stt.release()
            tts.release()
        }
        assertTrue("Bilingual speech round-trip failures: ${failures.joinToString()}", failures.isEmpty())
    }

    /** Deterministic linear resampling is sufficient for a fixed speech-engine qualification clip. */
    private fun SynthesizedSpeech.toPcm16At16Khz(): ByteArray {
        if (sampleRate == 16_000) return toPcm16()
        val targetSize = (samples.size.toLong() * 16_000L / sampleRate).toInt().coerceAtLeast(1)
        val output = FloatArray(targetSize)
        val scale = sampleRate.toDouble() / 16_000.0
        for (index in output.indices) {
            val source = index * scale
            val left = source.toInt().coerceIn(0, samples.lastIndex)
            val right = (left + 1).coerceAtMost(samples.lastIndex)
            val fraction = (source - left).toFloat()
            output[index] = samples[left] + (samples[right] - samples[left]) * fraction
        }
        return ByteBuffer.allocate(output.size * 2)
            .order(ByteOrder.LITTLE_ENDIAN)
            .apply {
                output.forEach { sample ->
                    putShort((sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort())
                }
            }
            .array()
    }
}
