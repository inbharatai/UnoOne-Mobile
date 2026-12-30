package com.unoone.agent.ui.components

import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.unoone.agent.voice.VoiceAgentState

/**
 * The living UnoOne eye — the vertical-oval identity (owner law, 2026-11-24) as ONE ambient state
 * indicator, the pattern world-class assistants share (Siri/Assistant): one glanceable object that
 * breathes at idle, blinks open on listen, shimmers a thinking arc while the agent works, pulses
 * sound waves while speaking. Everything springs; nothing blinks abruptly.
 */
enum class UnoEyeMood { IDLE, LISTENING, THINKING, SPEAKING, ASLEEP }

fun VoiceAgentState.toMood(): UnoEyeMood = when (this) {
    VoiceAgentState.WAKE_LISTENING, VoiceAgentState.WAKE_DETECTED, VoiceAgentState.COMMAND_LISTENING -> UnoEyeMood.LISTENING
    VoiceAgentState.PROCESSING, VoiceAgentState.EXECUTING, VoiceAgentState.VERIFYING,
    VoiceAgentState.WAITING_FOR_CONFIRMATION -> UnoEyeMood.THINKING
    VoiceAgentState.SPEAKING -> UnoEyeMood.SPEAKING
    VoiceAgentState.INITIALISING -> UnoEyeMood.LISTENING
    VoiceAgentState.DISABLED, VoiceAgentState.PAUSED, VoiceAgentState.ERROR_RECOVERY -> UnoEyeMood.ASLEEP
}

@Composable
fun UnoEyeAgentStateView(
    mood: UnoEyeMood,
    modifier: Modifier = Modifier,
    eyeColor: Color,
    backgroundColor: Color,
) {
    val transition = rememberInfiniteTransition(label = "unoEye")
    val breathing by transition.animateFloat(
        label = "breathing",
        initialValue = 0.94f, targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(2400, easing = EaseInOutSine), RepeatMode.Reverse)
    )
    val ringPhase by transition.animateFloat(
        label = "ringPhase",
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing))
    )
    val wave by transition.animateFloat(
        label = "wave",
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing))
    )
    val shimmerPhase by transition.animateFloat(
        label = "shimmer",
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Reverse)
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val ovalW = w * 0.56f
        val ovalH = h * 0.786f * breathing
        val topLeft = Offset(cx - ovalW / 2f, cy - ovalH / 2f)

        when (mood) {
            UnoEyeMood.SPEAKING -> {
                // Sound waves: two rings expanding outward, alpha fading with distance.
                for (i in 0..1) {
                    val t = (wave + i * 0.5f) % 1f
                    val radius = (ovalH * 0.42f) + t * (w * 0.30f)
                    drawCircle(
                        color = eyeColor.copy(alpha = (1f - t) * 0.5f),
                        radius = radius,
                        center = Offset(cx,cy),
                        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
            UnoEyeMood.THINKING -> {
                // A sweeping arc — the agent visibly working.
                val sweepStart = shimmerPhase * 300f
                rotate(degrees = ringPhase * 0.4f, pivot = Offset(cx, cy)) {
                    drawArc(
                        color = eyeColor.copy(alpha = 0.85f),
                        startAngle = sweepStart, sweepAngle = 70f, useCenter = false,
                        topLeft = topLeft - Offset(ovalW * 0.28f, ovalH * 0.28f),
                        size = Size(ovalW * 1.56f, ovalH * 1.56f),
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
            UnoEyeMood.ASLEEP -> Unit
            else -> Unit
        }

        // The vertical oval itself — always the identity.
        drawOval(
            color = backgroundColor,
            topLeft = topLeft, size = Size(ovalW, ovalH)
        )
        // The pupil: open when awake, a calm line when asleep.
        if (mood == UnoEyeMood.ASLEEP) {
            drawLine(
                color = eyeColor.copy(alpha = 0.55f),
                start = Offset(cx - ovalW * 0.28f, cy),
                end = Offset(cx + ovalW * 0.28f, cy),
                strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round
            )
        } else {
            drawOval(
                color = Color(0xFF8B5CF6),
                topLeft = Offset(cx - ovalW * 0.336f, cy - ovalH * 0.195f),
                size = Size(ovalW * 0.361f, ovalH * 0.407f)
            )
            drawOval(
                color = Color(0xFFEAE3FF),
                topLeft = Offset(cx - ovalW * 0.239f, cy - ovalH * 0.104f),
                size = Size(ovalW * 0.057f, ovalH * 0.071f)
            )
        }
    }
}
