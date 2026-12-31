package com.unoone.agent.safety

import android.content.Context
import com.unoone.agent.core.model.Result
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.core.runtime.GlobalTaskCancellation
import com.unoone.agent.core.util.InputSanitizer
import com.unoone.agent.phonecontrol.LaunchAttempt
import com.unoone.agent.phonecontrol.PhoneControl
import com.unoone.agent.privacy.OfflineOnly
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Both manual and periodic self-sends share one foreground and a durable replay fence. */
internal object SelfSendLane {
    const val BUSY = "Another self-update is in progress."
    private val foreground = Mutex()
    private const val WINDOW_MS = 2 * 60 * 60 * 1000L

    fun authorizedRecipient(context: Context, number: String) = AgentRuntimeGate.isEnabled() &&
        com.unoone.agent.distribution.DistributionPolicy.allowsDeviceAutomation(context) &&
        !OfflineOnly.isOn(context) && OwnerAutonomy.selfSendArmed(context, number)

    fun allowed(context: Context, number: String) = authorizedRecipient(context, number) &&
        com.unoone.agent.accessibilitycontrol.UnoOneAccessibilityService.isEnabled()

    suspend fun alreadyAttempted(context: Context, number: String, message: String) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("unoone_self_attempts", Context.MODE_PRIVATE)
        recent(prefs.all[key(number, InputSanitizer.sanitize(message))] as? Long, System.currentTimeMillis())
    }

    suspend fun send(context: Context, phone: PhoneControl, number: String, message: String,
        generation: Long = GlobalTaskCancellation.generation,
        consentCurrent: () -> Boolean = { true },
        claimLaunch: () -> Boolean = { true },
        occurrenceCurrent: suspend () -> Boolean = { true }): Result<String> {
        val job = currentCoroutineContext()
        val approved = { job.ensureActive(); generation == GlobalTaskCancellation.generation && allowed(context, number) && consentCurrent() }
        if (!approved()) return Result.Error("Self-send not authorized.")
        val duplicate = alreadyAttempted(context, number, message)
        if (duplicate) return Result.Error("Recent self-send attempt. Check WhatsApp before retrying.")
        if (!occurrenceCurrent()) return Result.Error("Reminder changed. Nothing was sent.")
        return dispatch(message, approved,
            launch = {
                if (claimLaunch() && approved()) phone.sendWhatsAppMessage(number, message)
                else Result.Error("This update is no longer available.")
            },
            reserve = { approved() && occurrenceCurrent() },
            confirm = { draft -> withContext(Dispatchers.IO) {
                phone.confirmSelfSend(draft, number, approved) { reserve(context, number, draft.prefilledText) }
            } })
    }

    internal fun recent(previous: Long?, now: Long): Boolean = previous != null && previous > now - WINDOW_MS

    private fun key(number: String, text: String) = MessageDigest.getInstance("SHA-256").digest("$number\n$text".toByteArray())
            .joinToString("") { "%02x".format(it) }

    // Persist BEFORE attempting Send: even process death or an uncertain click must not replay.
    private fun reserve(context: Context, number: String, text: String): Boolean {
        val prefs = context.getSharedPreferences("unoone_self_attempts", Context.MODE_PRIVATE)
        val key = key(number, text)
        val now = System.currentTimeMillis()
        val attempts = prefs.all
        if (recent(attempts[key] as? Long, now)) return false
        // The Boolean result is mandatory: KTX edit(commit=true) discards it.
        return persistAttempt(prefs.edit(), key, now, attempts)
    }

    private fun persistAttempt(editor: android.content.SharedPreferences.Editor, key: String, now: Long,
                               attempts: Map<String, *>): Boolean {
        attempts.forEach { (id, at) -> if (!recent(at as? Long, now)) editor.remove(id) }
        return editor.putLong(key, now).commit()
    }

    internal suspend fun dispatch(
        message: String, approved: () -> Boolean, launch: () -> Result<LaunchAttempt>,
        reserve: suspend (String) -> Boolean, confirm: suspend (LaunchAttempt) -> Result<Unit>
    ): Result<String> {
        val generation = GlobalTaskCancellation.generation
        if (!foreground.tryLock()) return Result.Error(BUSY)
        try {
            currentCoroutineContext().ensureActive()
            if (!approved()) return Result.Error("Self-send not authorized.")
            val draft = when (val opened = launch()) {
                is Result.Error -> return opened
                is Result.Success -> opened.data
            }
            if (draft.prefilledText.isBlank() || draft.prefilledText != InputSanitizer.sanitize(message)) {
                return Result.Error("Unexpected draft. Review WhatsApp manually.")
            }
            delay(5_000)
            if (generation != GlobalTaskCancellation.generation) return Result.Error("Stopped. Check your WhatsApp draft.")
            if (!approved()) return Result.Error("Self-send approval changed. Review the draft manually.")
            if (!reserve(draft.prefilledText)) return Result.Error("Duplicate or unavailable send record. Check WhatsApp before retrying.")
            currentCoroutineContext().ensureActive()
            if (!approved()) return Result.Error("Self-send approval changed. Review the draft manually.")
            if (generation != GlobalTaskCancellation.generation) return Result.Error("Stopped. Check your WhatsApp draft.")
            return when (val sent = confirm(draft)) {
                is Result.Success -> Result.Success("UnoOne pressed Send in your verified self chat. Delivery is not confirmed. Check WhatsApp.")
                is Result.Error -> sent
            }
        } finally {
            foreground.unlock()
        }
    }
}
