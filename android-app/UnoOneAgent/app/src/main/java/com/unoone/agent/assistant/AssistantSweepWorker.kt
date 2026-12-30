package com.unoone.agent.assistant

import androidx.core.content.edit
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.unoone.agent.R
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.di.DatabaseProvider
import java.util.concurrent.TimeUnit

/**
 * The assistant sweep tick on Android: a WorkManager periodic run (the durable 15-minute
 * floor that survives process death, Doze and reboots — WorkManager enforces a 15-minute
 * minimum, so a true 90-second cadence is NOT promised here and the desktop's connector
 * tick does not carry over) plus an expedited wake the app and each finished task-cycle
 * use to get a fresh sweep immediately. Idempotent everywhere: the sweep consumes cursors,
 * inserts messages and posts at most one digest per decision.
 *
 * The master gate OFF (or notifications disabled) ends the attempt with SUCCESS — the
 * periodic chain survives so the next wake re-checks the gates, mirroring AgentTaskWorker.
 */
class AssistantSweepWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!AgentRuntimeGate.isEnabled()) {
            return Result.success(workDataOf(KEY_SWEPT to false, "note" to "agent master gate off"))
        }
        return try {
            val db = DatabaseProvider.getDatabase(applicationContext)
            // Round 1 (2026-11-16): tell the sweep whether an alert can really be shown, so it
            // never records a digest as delivered that Android would silently drop.
            val outcome = AssistantSweepEngine.sweepForDelivery(db, System.currentTimeMillis(), canPost = canPostAlerts())

            // Best-effort foreground visibility for this tick; Android 12+ can refuse a
            // foreground promotion for a background-scheduled worker — the sweep stays
            // a pure read/store lane, so a refusal must not fail the tick.
            if (NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()) {
                runCatching { setForeground(foregroundInfo()) }
            }
            // Post first; only alerts Android actually accepted are recorded as delivered. If
            // the process dies or a post is refused here, the receipt is never confirmed and the
            // next tick derives the same digest again (at-least-once, never silently lost).
            val posted = outcome.alerts.map { it to postAlert(it) }
            outcome.delivery?.let { receipt ->
                val digests = posted.filter { it.first is AssistantSweepEngine.SweepAlert.Digest }
                val digestShown = digests.all { it.second }      // true when there was no digest
                // Anything shown counts toward the hourly cap; markers move only with the digest.
                if (posted.any { it.second }) AssistantSweepEngine.confirmDelivered(db, receipt, digestPosted = digestShown)
            }
            runCatching { postMorningBriefIfDue(db) }
            Result.success(
                workDataOf(KEY_SWEPT to outcome.alerts.isNotEmpty(), "note" to outcome.note)
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed sweep must fail silently for the user (bounded store, honest note)
            // and leave the periodic chain alive for the next tick.
            Result.failure(workDataOf(KEY_SWEPT to false, "note" to "sweep unavailable this tick"))
        }
    }

    /**
     * 2026-11-16: the owner's day arrives by itself once each morning ("Your day"). Read-only:
     * it composes the same sourced brief the owner gets by asking, and posts it only when it has
     * something to say. Tapping opens UnoOne; no action button, nothing is executed.
     */
    private suspend fun postMorningBriefIfDue(db: com.unoone.agent.storage.db.UnoOneDatabase) {
        val prefs = applicationContext.getSharedPreferences(BRIEF_PREFS, Context.MODE_PRIVATE)
        val zone = java.time.ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val assistant = AssistantPrefs.decode(db.assistantRuntimeDao().get()?.prefsJson)
        val quiet = assistant.isQuietHour(AssistantSweepEngine.currentMinuteOfDay(now))
        val (briefDue, briefLate) = com.unoone.agent.life.MorningBrief.due(
                now, zone, prefs.getInt(BRIEF_DAY, 0), assistant.enabled, quiet,
                assistant.briefFromHour, assistant.briefUntilHour,
            )
        if (!briefDue) return
        if (!canPostAlerts()) return                       // not marked done: retried on the next tick
        val brief = com.unoone.agent.life.MyDayService(applicationContext, db).brief(com.unoone.agent.life.DayBrief.Kind.DAY, now, zone)
        // Nothing to say yet: NOT marked done, so a bill that arrives at 08:00 still makes the brief.
        if (!com.unoone.agent.life.MorningBrief.worthPosting(brief)) return
        val tap = android.app.PendingIntent.getActivity(
            applicationContext, BRIEF_REQUEST_CODE,
            android.content.Intent(applicationContext, com.unoone.agent.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "UnoOne assistant", NotificationManager.IMPORTANCE_DEFAULT))
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_unoone_mask)
            .setContentTitle("Your day")
            .setContentText(com.unoone.agent.life.MorningBrief.notificationText(brief, briefLate).take(400))
            .setStyle(NotificationCompat.BigTextStyle().bigText(brief.text.take(2_500)))
            .setContentIntent(tap)
            .setAutoCancel(true)
            // The brief carries amounts, names and messages: on a locked screen only the count shows.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_unoone_mask).setContentTitle("Your day")
                .setContentText(com.unoone.agent.life.MorningBrief.lockedText(brief)).build())
            .build()
        // Runtime-revocable on API 33+: checked again right at the post (canPostAlerts() ran before the brief was composed).
        if (android.os.Build.VERSION.SDK_INT >= 33 && applicationContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val posted = runCatching { NotificationManagerCompat.from(applicationContext).notify(BRIEF_NOTIFICATION_ID, notification) }.isSuccess
        // Marked done only after it was really handed to the system.
        if (posted) prefs.edit { putInt(BRIEF_DAY, com.unoone.agent.life.MorningBrief.dayStamp(now, zone)) }
        android.util.Log.i("UnoOneDay", "morning brief ${if (posted) "posted" else "NOT posted (will retry)"} lines=${brief.lines}")
    }

    /** The exact gates [postAlert] applies, evaluated BEFORE the sweep commits its state. */
    private fun canPostAlerts(): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            applicationContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return false
        if (!NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()) return false
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** @return true only when the notification was handed to the system without an error. */
    private fun postAlert(alert: AssistantSweepEngine.SweepAlert): Boolean {
        // Runtime-revocable on API 33+: explicitly refuse to post without the user-granted
        // permission. A suppressed alert is re-derivable by the next sweep; a granted runtime
        // security error must never turn a background sweep into a crash or a silent disable.
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            applicationContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL_ID, "UnoOne assistant", NotificationManager.IMPORTANCE_DEFAULT))
        if (manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val (title, text) = when (alert) {
            is AssistantSweepEngine.SweepAlert.Digest -> alert.heading to alert.body
            is AssistantSweepEngine.SweepAlert.ReminderDue -> "Reminder" to alert.title
        }
        val tap = android.app.PendingIntent.getActivity(
            applicationContext, 0,
            android.content.Intent(applicationContext, com.unoone.agent.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(com.unoone.agent.MainActivity.EXTRA_ROUTE, "notification-intake"),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_unoone_mask)
            .setContentTitle(title.take(80))
            .setContentText(text.take(400))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(2_000)))
            // 2026-11-14 cure (owner: tapping the WhatsApp alert showed nothing): open the
            // notification intake screen where the messages are stored and readable.
            .setContentIntent(tap)
            .setAutoCancel(true)
            .apply {
                // D3 (2026-11-15): a digest carrying unconfirmed commitments gets ONE
                // hand-off action that ONLY opens the Organizer screen (where reminders
                // are created through the existing explicit review + save). No tap here
                // ever creates or prefills-then-saves a reminder on its own.
                if (alert is AssistantSweepEngine.SweepAlert.Digest && alert.hasReminderAskBack) {
                    val organizer = android.app.PendingIntent.getActivity(
                        applicationContext, ASK_BACK_REQUEST_CODE,
                        android.content.Intent(applicationContext, com.unoone.agent.MainActivity::class.java)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            .putExtra(com.unoone.agent.MainActivity.EXTRA_ROUTE, "organizer"),
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                    addAction(0, "Set reminder", organizer)
                }
            }
            .build()
        return runCatching {
            NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_ID_BASE + (alertIndex++ % 8), notification)
        }.isSuccess
    }

    private fun foregroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(
            SWEEP_CHANNEL_ID, "UnoOne assistant sweeps", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(applicationContext, SWEEP_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_unoone_mask)
            .setContentTitle("UnoOne assistant checking in")
            .setOngoing(true)
            .build()
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ForegroundInfo(SWEEP_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(SWEEP_NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val SWEEP_NAME = "unoone-assistant-sweep"
        const val WAKE_NAME = "unoone-assistant-sweep-wake"
        const val KEY_SWEPT = "alerted"
        private const val CHANNEL_ID = "unoone_assistant_channel"
        private const val SWEEP_CHANNEL_ID = "unoone_assistant_sweep_channel"
        private const val NOTIFICATION_ID_BASE = 7120
        private const val SWEEP_NOTIFICATION_ID = 7119
        private const val ASK_BACK_REQUEST_CODE = 7121
        private const val BRIEF_REQUEST_CODE = 7122
        private const val BRIEF_NOTIFICATION_ID = 7130
        private const val BRIEF_PREFS = "unoone_morning_brief"
        private const val BRIEF_DAY = "last_day"
        /** Notification-id rollover counter (worker instances are short-lived; per-process is fine). */
        private var alertIndex: Int = 0
    }
}

/** Arms/wakes the sweep chain. Called from app startup; the periodic chain is durably armed once. */
object AssistantSweepScheduler {
    /** WorkManager's minimum periodic interval — the honest sweep cadence floor. */
    const val PERIOD_MINUTES = 15L

    suspend fun arm(context: Context) {
        val request = PeriodicWorkRequestBuilder<AssistantSweepWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(AssistantSweepWorker.SWEEP_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        // One immediate tick so a fresh install/first arm reports without waiting a period.
        wake(context)
    }

    /** Immediate one-shot sweep (app boot, after a task cycle). Replaces pending wakes. */
    fun wake(context: Context) {
        if (!AgentRuntimeGate.isEnabled()) return
        val request = OneTimeWorkRequestBuilder<AssistantSweepWorker>().build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(AssistantSweepWorker.WAKE_NAME, ExistingWorkPolicy.REPLACE, request)
    }
}

private fun workDataOf(vararg pairs: Pair<String, Any?>) = androidx.work.workDataOf(*pairs)