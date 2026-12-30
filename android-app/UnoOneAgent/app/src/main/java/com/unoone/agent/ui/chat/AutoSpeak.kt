package com.unoone.agent.ui.chat

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.unoone.agent.ReadAloudReply
import com.unoone.agent.core.runtime.GlobalTaskCancellation
import com.unoone.agent.ui.viewmodel.AgentViewModel

private const val AUTO_SPEAK_KEY = "speak_replies_auto"
internal const val AUTO_SPEAK_DEFAULT = true

internal fun ReadAloudReply.playbackChunks(
    enabled: Boolean, chatVisible: Boolean, thread: String?, generation: Long
): List<String> {
    if (!enabled || !chatVisible || thread.isNullOrBlank()) return emptyList()
    val reply = forThread(thread, generation) ?: return emptyList()
    return speechChunks(spokenText(reply))
}

/** Home and Conversations share a saved preference. History is never a source of playback events. */
@Composable
internal fun rememberAutoSpeak(
    viewModel: AgentViewModel,
    activeThreadId: String?,
    threadProvider: () -> String?,
    chatVisible: Boolean
): Pair<Boolean, (Boolean) -> Unit> {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { context.getSharedPreferences("unoone_agent", Context.MODE_PRIVATE) }
    var enabled by remember(prefs) { mutableStateOf(prefs.getBoolean(AUTO_SPEAK_KEY, AUTO_SPEAK_DEFAULT)) }
    val visible by rememberUpdatedState(chatVisible)
    DisposableEffect(owner, viewModel, prefs) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> enabled = prefs.getBoolean(AUTO_SPEAK_KEY, AUTO_SPEAK_DEFAULT)
                Lifecycle.Event.ON_PAUSE -> viewModel.stopReadAloud()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(activeThreadId, viewModel) {
        // The first submission may assign a new thread synchronously before recomposition.
        onDispose { if (activeThreadId != null && viewModel.isReadingReply.value) viewModel.stopReadAloud() }
    }
    LaunchedEffect(chatVisible) {
        if (!chatVisible && viewModel.isReadingReply.value) viewModel.stopReadAloud()
    }
    LaunchedEffect(owner, viewModel, threadProvider) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.readAloudReplies.collect { event ->
                val chunks = event.playbackChunks(
                    enabled, visible && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
                    threadProvider(), GlobalTaskCancellation.generation
                )
                if (chunks.isNotEmpty()) viewModel.readReplyAloud(chunks)
            }
        }
    }
    return enabled to { next: Boolean ->
        enabled = next
        prefs.edit { putBoolean(AUTO_SPEAK_KEY, next) }
        if (!next) viewModel.stopReadAloud()
    }
}
