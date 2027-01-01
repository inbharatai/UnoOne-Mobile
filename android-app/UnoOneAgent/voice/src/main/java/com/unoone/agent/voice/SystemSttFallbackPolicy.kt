package com.unoone.agent.voice

import android.content.Context
import androidx.core.content.edit

/**
 * TinyASR handles UnoOne offline speech. When that engine is unavailable, the
 * announced fallback can use Android's on-device recognizer on supported API 31+
 * phones. The preference defaults to enabled and respects the user's choice.
 */
object SystemSttFallbackPolicy {
    private const val PREFS = "voice_fallback"
    private const val KEY = "system_stt"

    /** Emergency recognizer runs only when the offline engine is missing and this is on. */
    fun enabled(context: Context): Boolean = runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)
    }.getOrDefault(true)

    fun setEnabled(context: Context, value: Boolean) {
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY, value) }
        }
    }

    /** Honest, spoken once per listen, exactly when the system recognizer takes over. */
    const val NOTICE =
        "Fully offline voice model is not installed on this phone, so your phone's built-in on-device recognition is listening. Say one command."
}
