package com.unoone.agent.voice.stt

import android.content.Context
import com.unoone.agent.core.latency.*
import com.unoone.agent.core.model.Result
import com.unoone.agent.core.util.Logger
import com.unoone.agent.modelmanager.ModelType
import com.unoone.agent.voice.AsrSpec
import com.unoone.agent.voice.SpeechNativeSafety
import com.unoone.agent.voice.VoiceLatency
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private object TinyAsrNative {
    init { System.loadLibrary("unoone_tinyasr") }

    external fun open(modelPath: String, vadPath: String): Long
    external fun decode(handle: Long, language: String, samples: FloatArray): ByteArray
    external fun close(handle: Long)
}

/** One verified model per active language. Each utterance owns a fresh native stream. */
class TinyAsrEngine(
    private val context: Context,
    private val modelDir: String,
    private val spec: AsrSpec
) {
    private val closeLatch = NativeCloseLatch()
    private var closed = false
    @Volatile private var handle = 0L
    @Volatile var lastConfidence = 0f
        private set

    @Synchronized
    fun initialize(): Result<Unit> {
        if (closed) return Result.Error("TinyASR is closed")
        if (isInitialized()) return Result.Success(Unit)
        return try {
            SpeechModelIntegrity.requireVerified(context, modelDir, ModelType.asr, spec.id)
            handle = TinyAsrNative.open(File(modelDir, spec.modelFile).absolutePath,
                File(modelDir, "silero_vad.onnx").absolutePath)
            check(handle != 0L)
            Result.Success(Unit)
        } catch (failure: Throwable) {
            Logger.e("TinyASR initialization failed for ${spec.language}", failure)
            releaseChecked()
            Result.Error("TinyASR unavailable. Check the offline voice pack.")
        }
    }

    fun transcribe(pcmBytes: ByteArray, trace: LatencyToken? = null): Result<String> {
        val recorder = VoiceLatency.recorder
        recorder.mark(trace, LatencyStage.STT_SUBMIT)
        recorder.mark(trace, LatencyStage.STT_LOCK_REQUEST)
        return synchronized(this) {
            recorder.mark(trace, LatencyStage.STT_LOCK_ACQUIRED, profile = LatencyProfile.TINY_ASR,
                cold = if (isInitialized()) LatencyCold.LOADED_WARM else LatencyCold.MODEL_COLD)
            lastConfidence = 0f
            if (!isInitialized() || !SpeechNativeSafety.isSafe()) return Result.Error("TinyASR unavailable")
            if (pcmBytes.isEmpty() || pcmBytes.size % 2 != 0) return Result.Error("Invalid PCM audio")
            recorder.mark(trace, LatencyStage.PCM_CONVERSION_BEGIN)
            val samples = pcmToFloat(pcmBytes)
            recorder.mark(trace, LatencyStage.PCM_CONVERSION_END)
            recorder.mark(trace, LatencyStage.DECODE_BEGIN)
            try {
                val words = TinyAsrNative.decode(handle, spec.language, samples)
                val text = transcript(words.toString(Charsets.UTF_8))
                lastConfidence = TranscriptQuality.score(text, samples.size)
                recorder.mark(trace, LatencyStage.DECODE_END)
                recorder.mark(trace, LatencyStage.FINAL_TRANSCRIPT_READY)
                Result.Success(text)
            } catch (failure: Throwable) {
                recorder.mark(trace, LatencyStage.DECODE_END, reason = LatencyReason.ERROR)
                Logger.e("TinyASR decoding failed for ${spec.language}", failure)
                Result.Error("TinyASR transcription failed")
            }
        }
    }

    fun isInitialized(): Boolean = handle != 0L

    fun release() { releaseChecked() }

    @Synchronized
    fun releaseChecked(): Boolean {
        closed = true
        val current = handle
        handle = 0L
        val ack = closeLatch.close {
            if (current != 0L) TinyAsrNative.close(current)
            true
        }
        SpeechNativeSafety.closed(this, ack)
        return ack
    }

    companion object {
        internal fun pcmToFloat(pcmBytes: ByteArray): FloatArray {
            val buffer = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(pcmBytes.size / 2) { buffer.short / 32768f }
        }

        internal fun transcript(json: String): String = buildString {
            for (piece in Json.parseToJsonElement(json).jsonArray) {
                for (entry in piece.jsonArray) {
                    val word = entry.jsonObject
                    if (isNotEmpty() && word["join"]?.jsonPrimitive?.booleanOrNull != true) append(' ')
                    append(word.getValue("text").jsonPrimitive.content)
                }
            }
        }.trim()
    }
}
