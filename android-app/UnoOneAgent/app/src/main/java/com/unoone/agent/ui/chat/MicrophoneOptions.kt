package com.unoone.agent.ui.chat

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.unoone.agent.ui.viewmodel.AgentViewModel
import com.unoone.agent.voice.SpeechReview
import com.unoone.agent.voice.VoiceVocabulary

internal object MicrophoneOptions {
    private const val PREFS = "unoone_agent"
    private const val LOCALE = "manual_offline_locale"
    private const val REVIEW = "manual_transcript_review"

    fun locale(context: Context): String? = runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(LOCALE, null)
            ?.takeIf { it.isNotBlank() && it in VoiceVocabulary.locales }
    }.getOrNull()

    fun setLocale(context: Context, value: String) {
        require(value in VoiceVocabulary.locales)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(LOCALE, value).apply()
    }

    fun review(context: Context): Boolean = runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(REVIEW, false)
    }.getOrDefault(false)

    fun setReview(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(REVIEW, value).apply()
    }
}

/** A suggestion can only populate an empty composer. The next Send is a separate user gesture. */
@Composable
internal fun ReviewMicrophoneInput(
    viewModel: AgentViewModel,
    thread: String?,
    hasDraft: Boolean,
    edit: (String) -> Unit
) {
    val owner = LocalLifecycleOwner.current
    var pending by remember(thread) { mutableStateOf<SpeechReview?>(null) }
    LaunchedEffect(owner, thread, viewModel) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                viewModel.speechReviews.collect { pending = it }
            } finally {
                pending = null
            }
        }
    }
    val review = pending ?: return
    AlertDialog(
        onDismissRequest = { pending = null },
        title = { Text("Check what I heard") },
        text = {
            androidx.compose.foundation.layout.Column {
                Text("Heard “" + review.heard.take(300) + "”")
                review.suggestion?.let { Text("Did you mean “" + it + "”?") }
                Text(if (hasDraft) "Your existing draft is safe. Clear it before trying again."
                    else "Review the text in chat before tapping Send.")
            }
        },
        confirmButton = {
            if (!hasDraft) TextButton(onClick = {
                pending = null
                edit(review.suggestion ?: review.heard)
            }) { Text(if (review.suggestion == null) "Edit in chat" else "Use suggestion") }
        },
        dismissButton = {
            if (!hasDraft && review.suggestion != null) TextButton(onClick = {
                pending = null
                edit(review.heard)
            }) { Text("Use original") }
            TextButton(onClick = { pending = null }) { Text("Dismiss") }
        }
    )
}
