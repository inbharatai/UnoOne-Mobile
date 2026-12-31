package com.unoone.agent.life

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.unoone.agent.di.DatabaseProvider
import com.unoone.agent.safety.OwnerAutonomy
import com.unoone.agent.safety.SelfSendLane
import com.unoone.agent.safety.AuditLogger
import com.unoone.agent.core.model.RiskLevel
import com.unoone.agent.core.model.Result as ActionResult
import com.unoone.agent.storage.entity.LocalReminderEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.TimeUnit

/**
 * 2026-12-27 owner directive: TWICE a day, morning and evening (08:00 and 20:00 local), UnoOne
 * sends the owner a self-update on their own WhatsApp — due reminders, the schedule and priority
 * items — and any PRIORITY item is also a popup with voice. Nothing leaves the phone except the
 * message to the owner's own number.
 *
 * Rules it keeps:
 *  - the owner must have armed the self lane (Settings, "Auto-send my updates to myself");
 *  - only self-destination messages auto-send — the number is the owner's own;
 *  - the send is the exact-draft verification path (PhoneControl.confirmSelfSend), so a mismatch
 *    stays an unsent draft and is reported, never faked;
 *  - the popup+voice runs through the one voice engine, with the mic barge-in rules handled there.
 */
class SelfDigestWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private fun record(outcome: String) = AuditLogger.log("self_digest", RiskLevel.CONFIRM, outcome, "")

    override suspend fun doWork(): Result = try {
        val at = inputData.getLong(SLOT_AT, -1L)
        if (!currentSlot(at, System.currentTimeMillis(), java.time.ZoneId.systemDefault())) {
            record("expired_or_rescheduled_slot")
            Result.success()
        } else deliver(at)
    } catch (e: CancellationException) {
        record("cancelled")
        throw e
    } catch (_: Exception) {
        record("digest_failed")
        Result.failure()
    } finally {
        runCatching { scheduleNext(applicationContext) }
    }

    private suspend fun deliver(at: Long): Result {
        currentCoroutineContext().ensureActive()
        val app = applicationContext as? com.unoone.agent.UnoOneApplication
            ?: return Result.failure()
        val generation = com.unoone.agent.core.runtime.GlobalTaskCancellation.generation
        val number = OwnerAutonomy.selfNumber(app)
        if (!SelfSendLane.authorizedRecipient(app, number)) {
            if (com.unoone.agent.privacy.OfflineOnly.isOn(app)) record("self_lane_blocked_by_offline_only")
            return Result.success()
        }
        val grant = DigestWindow.begin(app, at, generation) ?: run {
            record("slot_claimed_or_approval_changed")
            return Result.success()
        }
        fun expired(): Result {
            record("self_digest_window_expired")
            notifySendFallback(app, EXPIRED)
            return Result.success()
        }
        if (!DigestWindow.open(at, System.currentTimeMillis())) return expired()
        val power = app.getSystemService(android.os.PowerManager::class.java)
        val lock = app.getSystemService(android.app.KeyguardManager::class.java)
        fun readiness(): DigestReadiness = when {
            isStopped || generation != com.unoone.agent.core.runtime.GlobalTaskCancellation.generation ||
                !DigestWindow.current(app, at, grant, generation) ||
                !DigestWindow.open(at, System.currentTimeMillis()) ||
                !currentSlot(at, System.currentTimeMillis(), java.time.ZoneId.systemDefault()) ||
                !SelfSendLane.authorizedRecipient(app, number) -> DigestReadiness.BLOCKED
            !SelfSendLane.allowed(app, number) -> DigestReadiness.DISCONNECTED
            power?.isInteractive != true || lock?.isKeyguardLocked != false -> DigestReadiness.LOCKED
            else -> DigestReadiness.READY
        }
        fun skipped(state: DigestReadiness): Result {
            val now = System.currentTimeMillis()
            if (DigestWindow.retryable(state, at, now)) {
                record(if (state == DigestReadiness.LOCKED) "waiting_for_unlock" else "waiting_for_accessibility")
                return Result.retry()
            }
            if (!DigestWindow.open(at, now) && DigestWindow.current(app, at, grant, generation) &&
                SelfSendLane.authorizedRecipient(app, number)) return expired()
            when (state) {
                DigestReadiness.BLOCKED -> if (com.unoone.agent.privacy.OfflineOnly.isOn(app)) {
                    record("self_lane_blocked_by_offline_only")
                }
                DigestReadiness.DISCONNECTED -> {
                    record("self_lane_accessibility_disconnected")
                    notifySendFallback(app, com.unoone.agent.phonecontrol.ScreenAccess.DISCONNECTED, true)
                }
                DigestReadiness.LOCKED -> {
                    record("self_lane_phone_locked")
                    notifySendFallback(app, DigestReadiness.LOCKED_NOTICE)
                }
                DigestReadiness.READY -> error("Cannot skip a ready digest")
            }
            return Result.success()
        }

        // Allow time for the first service connection. Later preflights yield to
        // WorkManager so the device can sleep. Never request an unlock or wake lock.
        val initial = if (runAttemptCount == 0) awaitDigestReadiness(inspect = ::readiness) else readiness()
        if (initial != DigestReadiness.READY) return skipped(initial)
        val dao = DatabaseProvider.getDatabase(app).localReminderDao()
        val now = System.currentTimeMillis()
        val rows = selectDigestRows(dao.due(now + DIGEST_PERIOD, 500), now)
        val clock = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
        val lines = rows.map { r ->
            val what = r.title.ifBlank { "reminder" }
            val time = clock.format(java.util.Date(r.dueAt))
            if (r.dueAt <= now) "• Reminder \"$what\" was due at $time." else "• At $time: $what."
        } + dailyContextLines(app, now, clock)
        // Only reminder volume determines whether the priority popup is needed.
        val priority = rows.isNotEmpty() && rows.size > 4
        val morning = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).hour < 15
        val body = if (lines.isEmpty()) listOf("• Nothing due right now.") else lines
        val text = "UnoOne " + (if (morning) "morning" else "evening") + " update:\n" + body.joinToString("\n")
        currentCoroutineContext().ensureActive()
        val afterRead = readiness()
        if (afterRead != DigestReadiness.READY) return skipped(afterRead)

        if (SelfSendLane.alreadyAttempted(app, number, text)) {
            record("duplicate_skipped")
            return Result.success()
        }
        // Priority: popup + spoken (the owner asked for a popup reminder with voice on any priority update).
        if (generation != com.unoone.agent.core.runtime.GlobalTaskCancellation.generation) return Result.failure()
        if (priority) {
            val notification = NotificationCompat.Builder(app, "unoone_priority")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("UnoOne — priority update")
                .setContentText("Several reminders are due or coming up. Open Reminders to review.")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(true)
                .build()
            try {
                // Final review P1-3: the priority channel was referenced but never created —
                // modern Android silently drops notifications on an unknown channel.
                NotificationManagerCompat.from(app).createNotificationChannel(
                    android.app.NotificationChannel("unoone_priority", "UnoOne priority updates",
                        android.app.NotificationManager.IMPORTANCE_HIGH))
                if (android.os.Build.VERSION.SDK_INT < 33 || androidx.core.content.ContextCompat.checkSelfPermission(
                        app, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    NotificationManagerCompat.from(app).notify(47_111, notification)
                } else record("priority_notification_denied")
            } catch (_: SecurityException) {
                record("priority_notification_denied")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                record("priority_notification_failed")
            }
            currentCoroutineContext().ensureActive()
            try {
                if (app.sharedVoiceModule.speakAwait("You have a priority update from UnoOne.") is ActionResult.Error) {
                    record("priority_voice_failed")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                record("priority_voice_failed")
            }
        }

        val phone = com.unoone.agent.phonecontrol.PhoneControl(app)
        val beforeLaunch = readiness()
        if (beforeLaunch != DigestReadiness.READY) return skipped(beforeLaunch)
        return when (val sent = SelfSendLane.send(app, phone, number, text, generation,
            consentCurrent = { readiness() == DigestReadiness.READY },
            claimLaunch = { DigestWindow.claim(app, at, grant, generation) })) {
            is ActionResult.Success -> {
                record("self_whatsapp_send_pressed")
                Result.success()
            }
            is ActionResult.Error -> {
                // A draft or an uncertain click is not safe to replay, even if the
                // calendar or reminder text would change on a later attempt.
                if (canRetry(sent.message, runAttemptCount > 0 || inputData.getBoolean(RETRY, false)) &&
                    readiness() == DigestReadiness.READY) {
                    record("self_lane_busy_retry_scheduled")
                    return Result.retry()
                }
                record("self_whatsapp_unconfirmed")
                notifySendFallback(app, sent.message, sent.message == com.unoone.agent.phonecontrol.ScreenAccess.DISCONNECTED)
                Result.failure()
            }
        }
    }

    private fun notifySendFallback(app: Context, text: String, openSettings: Boolean = false) {
        // Final review P1-3: create the channel before its first use (idempotent).
        runCatching {
            NotificationManagerCompat.from(app).createNotificationChannel(
                android.app.NotificationChannel("unoone_priority", "UnoOne priority updates",
                    android.app.NotificationManager.IMPORTANCE_HIGH))
        }
        val shown = try {
            if (android.os.Build.VERSION.SDK_INT < 33 || androidx.core.content.ContextCompat.checkSelfPermission(
                    app, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                NotificationManagerCompat.from(app).notify(
                    47_112,
                    NotificationCompat.Builder(app, "unoone_priority")
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle("UnoOne couldn't send your WhatsApp update")
                        .setContentText(if (openSettings || text == DigestReadiness.LOCKED_NOTICE || text == EXPIRED) text else "Check WhatsApp before retrying.")
                        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                        .apply {
                            if (openSettings) {
                                val settings = android.app.PendingIntent.getActivity(app, 47112,
                                    android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS),
                                    android.app.PendingIntent.FLAG_IMMUTABLE)
                                setContentIntent(settings)
                                addAction(android.R.drawable.ic_menu_preferences,
                                    com.unoone.agent.phonecontrol.ScreenAccess.OPEN_SETTINGS, settings)
                            }
                        }
                        .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(1_000)))
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setAutoCancel(true)
                        .build())
                true
            } else false
        } catch (_: SecurityException) { false } catch (_: Exception) { false }
        if (!shown) record("fallback_notification_denied")
    }

    /** Calendar events and fresh arrivals for the next digest window — best-effort, data only.
     *  2026-12-22 daily-lane audit item 3: the digest previously carried only reminders while the
     *  directive said "today's schedule and priority items". */
    private suspend fun dailyContextLines(
        app: android.content.Context, now: Long,
        clock: java.text.SimpleDateFormat,
    ): List<String> {
        val lines = mutableListOf<String>()
        val db = try { DatabaseProvider.getDatabase(app) } catch (_: Exception) { null }
            ?: return lines
        val myDay = MyDayService(app, db)
        val calendarKnown = androidx.core.content.ContextCompat.checkSelfPermission(
            app, android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!calendarKnown) {
            lines.add("• Today's schedule: unknown (calendar read is off).")
        } else {
            try {
                val upcoming = myDay.eventsIn(now, now + DIGEST_PERIOD)?.take(3)
                val notice = calendarNotice(upcoming?.size)
                if (notice != null) lines.add(notice)
                else upcoming.orEmpty().forEach { e ->
                    lines.add("• Calendar ${clock.format(java.util.Date(e.start))}: ${e.title.ifBlank { "event" }}.")
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                lines.add("• Today's schedule: unreadable right now.")
            }
        }
        try {
            val since = now - DIGEST_PERIOD
            val fresh = db.notificationEventDao().recent(8)
                .filter { it.postedAt <= now && it.postedAt >= since }
                .joinToString(", ") { it.packageName.substringAfterLast('.') }
            if (fresh.isNotBlank()) lines.add("• New since your last update: ${fresh.take(120)}.")
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { }
        return lines.take(6)
    }

    companion object {
        private const val EXPIRED = "The two-hour update window ended. No WhatsApp draft was opened."
        const val SETUP_TEXT = "Enter your own WhatsApp number with country code. Turn on updates to approve reminder and calendar summaries at 8 AM and 8 PM local time. If locked or disconnected, UnoOne can retry for up to two hours before opening WhatsApp. Keep the phone unlocked for sending. Editing the number turns updates off. Requires Accessibility and a verified Message yourself chat. Check delivery in WhatsApp."
        const val MORNING_HOUR = 8
        const val EVENING_HOUR = 20
        private const val SLOT_WORK = "unoone_self_digest_slot"
        private const val SLOT_AT = "scheduled_at"
        private const val RETRY = "busy_retry"

        internal fun canRetry(reason: String, retried: Boolean) = !retried && reason == SelfSendLane.BUSY

        // WorkManager can deliver a very old job after Doze or a time-zone change.
        // Only the latest local slot may send, and it cannot run before its due time.
        internal fun currentSlot(at: Long, now: Long, zone: java.time.ZoneId): Boolean =
            at > 0 && at <= now && nextSlot(at - 1, zone) == at && now < nextSlot(at, zone)

        /** Next 08:00 or 20:00 strictly after [nowMs], in [zone]. Pure; unit-tested. */
        internal fun nextSlot(nowMs: Long, zone: java.time.ZoneId): Long {
            val now = java.time.Instant.ofEpochMilli(nowMs).atZone(zone)
            val morning = now.toLocalDate().atTime(MORNING_HOUR, 0).atZone(zone)
            val evening = now.toLocalDate().atTime(EVENING_HOUR, 0).atZone(zone)
            val next = when {
                now.isBefore(morning) -> morning
                now.isBefore(evening) -> evening
                else -> now.toLocalDate().plusDays(1).atTime(MORNING_HOUR, 0).atZone(zone)
            }
            return next.toInstant().toEpochMilli()
        }

        internal fun calendarNotice(count: Int?): String? = when (count) {
            null -> "• I couldn't read your calendar."
            0 -> "• Nothing on the calendar in the next 12 hours."
            else -> null
        }

        // A cold start at delivery time must not cancel the worker that woke the process.
        // Startup, the current worker and retries all request the same unique successor.
        internal fun slotName(at: Long) = "${SLOT_WORK}_$at"

        fun schedule(context: Context) {
            // Remove the retired every-2-hours periodic job so nobody gets double sends.
            val work = WorkManager.getInstance(context)
            work.cancelUniqueWork("unoone_self_digest_2h")
            work.cancelUniqueWork("unoone_self_digest_retry")
            work.cancelUniqueWork(SLOT_WORK) // retired single-name chain
            scheduleNext(context)
        }

        private fun scheduleNext(context: Context) {
            val now = System.currentTimeMillis()
            val at = nextSlot(now, java.time.ZoneId.systemDefault())
            val delay = at - now
            WorkManager.getInstance(context).enqueueUniqueWork(
                slotName(at),
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<SelfDigestWorker>()
                    .setInputData(androidx.work.workDataOf(SLOT_AT to at))
                    .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .build()
            )
        }
    }
}

private const val DIGEST_PERIOD = 12 * 60 * 60 * 1000L

internal fun selectDigestRows(rows: List<LocalReminderEntity>, now: Long): List<LocalReminderEntity> {
    val (due, upcoming) = rows.filter { it.state == "READY" && it.dueAt <= now + DIGEST_PERIOD }
        .distinctBy { it.id }.partition { it.dueAt <= now }
    return due.take(6) + upcoming.take(6)
}
