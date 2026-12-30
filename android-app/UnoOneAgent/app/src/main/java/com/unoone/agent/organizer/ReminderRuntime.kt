package com.unoone.agent.organizer

import androidx.room.withTransaction
import com.unoone.agent.storage.db.UnoOneDatabase
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Build
import androidx.core.net.toUri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import com.unoone.agent.background.WakeQueue
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.unoone.agent.R
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.core.runtime.GlobalTaskCancellation
import com.unoone.agent.di.DatabaseProvider
import com.unoone.agent.storage.dao.LocalReminderDao
import com.unoone.agent.storage.entity.LocalReminderEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.concurrent.TimeUnit

/** The ONLY notification boundary. No orchestrator, model, command parser or provider is used.
 * Listen from startup so Stop can revoke pending delivery without disabling future reminders.
 * The in-process monitor linearizes Stop against notify(); an already-posted notification cannot
 * be un-seen. Database mutations serialize with delivery; revisions fence stale work across death.
 */
object ReminderRuntime {
    internal val mutations = Mutex()
    private val boundary = Any()
    private val deliveryEpoch = java.util.concurrent.atomic.AtomicLong()
    fun captureDeliveryGeneration(): Long = deliveryEpoch.get()
    private var app = java.lang.ref.WeakReference<Context>(null)
    private var stopRegistration: AutoCloseable? = null
    /** A new channel id so reminders arrive as heads-up alerts; the old default-importance channel is removed. */
    const val CHANNEL = "unoone_reminders"
    private const val OLD_CHANNEL = "unoone_local_reminders"
    private const val PREFS = "unoone_local_reminder_delivery"
    private const val PAUSED_BY_OWNER = "paused_by_owner"

    fun install(context: Context) = synchronized(boundary) {
        if (app.get() == null) {
            app = java.lang.ref.WeakReference(context.applicationContext)
            // Stop ends what is running. It does not switch the owner's reminders off: only an approval
            // that was mid-flight is revoked, and the reminder stays due.
            // Like before, Stop does not return ahead of a reminder change that is mid-commit.
            stopRegistration = GlobalTaskCancellation.register(this) { it.deliveryEpoch.incrementAndGet(); synchronized(it.boundary) { } }
            runCatching { ensureChannel(context.applicationContext) }
        }
    }

    /** Isolated host-test lifecycle teardown. Never bypasses pause, delivery checks or Room SQL.
     * Call only after all fixture work has drained; epochs are revoked, never rewound.
     */
    internal fun resetForTests() = synchronized(boundary) {
        check(!mutations.isLocked) { "Drain organizer mutations before resetting the fixture" }
        deliveryEpoch.incrementAndGet()
        stopRegistration?.close()
        stopRegistration = null
        app = java.lang.ref.WeakReference(null)
    }

    /** Always on. Only the owner's own Pause (in Reminders) turns delivery off, and it stays off until they resume it. */
    fun optedIn(context: Context): Boolean = !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PAUSED_BY_OWNER, false)

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) == null) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply { description = "Reminders you asked UnoOne for" })
        if (manager.getNotificationChannel(OLD_CHANNEL) != null) manager.deleteNotificationChannel(OLD_CHANNEL)
    }

    /** A short, silent line that confirms what an answer on a reminder did ("I'll remind you again tomorrow at 9:00 AM"). */
    internal fun acknowledge(context: Context, text: String) {
        if (!notificationsAllowed(context)) return
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_unoone_mask).setContentTitle("UnoOne").setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setSilent(true).setTimeoutAfter(15_000).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true)
        context.getSystemService(NotificationManager::class.java).notify("reminder-ack", 0, n.build())
    }

    fun notificationsAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Saving reminder rows does not opt in. Call only from the explicit Enable delivery control. */
    // Consent must be durable before dispatch; KTX edit does not expose the commit Boolean.
    @android.annotation.SuppressLint("ApplySharedPref", "UseKtx")
    fun enable(context: Context, generation: Long, deliveryGeneration: Long) = synchronized(boundary) {
        install(context)
        check(AgentRuntimeGate.isEnabled() && generation == GlobalTaskCancellation.generation) { "UnoOne is disabled or this approval was stopped" }
        check(deliveryGeneration == deliveryEpoch.get()) { "Delivery approval was paused; enable again" }
        check(notificationsAllowed(context)) { "Notification permission or channel is disabled" }
        ensureChannel(context)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PAUSED_BY_OWNER, false).commit()) { "Could not save delivery consent" }
    }

    /** UnoOne itself was switched off: nothing is delivered while it is off, and nothing is remembered as "paused". */
    fun halt() {
        deliveryEpoch.incrementAndGet()
        synchronized(boundary) {
            app.get()?.let { context ->
                WorkManager.getInstance(context).cancelAllWorkByTag(ReminderScheduler.TAG)
                ReminderAlarmScheduler.cancel(context)
            }
        }
    }

    /** Used only by the owner's own Pause. Pending rows remain, never marked completed. */
    // Revocation must be persisted before returning, not queued by apply().
    @android.annotation.SuppressLint("ApplySharedPref", "UseKtx")
    fun pause() {
        // Revoke queued Enable BEFORE waiting on a database/notification winner.
        deliveryEpoch.incrementAndGet()
        synchronized(boundary) {
        app.get()?.let { context ->
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PAUSED_BY_OWNER, true).commit()
            WorkManager.getInstance(context).cancelAllWorkByTag(ReminderScheduler.TAG)
            ReminderAlarmScheduler.cancel(context)
        }
        }
    }

    /** Stop's synchronous callback and the entire Room commit share this monitor. The final
     * in-transaction validation is the winner boundary: Stop before it rolls SQL back; Stop
     * after it waits for the commit. Never post-check a committed save
     * and call it failed. No network/WorkManager/notification operation belongs in [block].
     *
     * Room owns its transaction executor; a blocking bridge on IO deliberately keeps the monitor
     * through withTransaction's endTransaction, not just through the suspending DAO invocation.
     * Stop can wait for an in-flight local SQLite transaction, but not a delivery/network job.
     */
    internal suspend fun <T> commitMutation(database: UnoOneDatabase, generation: Long,
        deliveryGeneration: Long? = null, reviewCheck: ()->Unit = {}, block: suspend () -> T): T {
        val owner = currentCoroutineContext()[Job]
        return withContext(Dispatchers.IO) {
            synchronized(boundary) {
                fun validate() {
                    reviewCheck()
                    owner?.ensureActive()
                    OrganizerReviewPolicy.requireCurrent(generation)
                    check(deliveryGeneration == null || deliveryGeneration == deliveryEpoch.get()) {
                        "Delivery approval was paused; enable again"
                    }
                }
                validate()
                runBlocking {
                    database.withTransaction {
                        validate() // Room's transaction executor can itself have been queued.
                        val value = block()
                        validate() // Throwing here rolls back insert/edit/decide/delete.
                        value
                    }
                }
            }
        }
    }

    internal fun canRun(context: Context, generation: Long): Boolean = ReminderPolicy.allowed(
        AgentRuntimeGate.isEnabled(), optedIn(context), notificationsAllowed(context), generation, GlobalTaskCancellation.generation)

    internal fun post(context: Context, row: LocalReminderEntity, generation: Long, note: String? = null): Boolean = synchronized(boundary) {
        if (!canRun(context, generation)) return false
        ensureChannel(context)
        val unoOne = androidx.core.app.Person.Builder().setName("UnoOne").setImportant(true).build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_unoone_mask)
            .setContentTitle("Reminder")
            .setContentText(row.title)
            // Shown the way a message from a person is: UnoOne tells you, and you can answer right there.
            .setStyle(NotificationCompat.MessagingStyle(androidx.core.app.Person.Builder().setName("You").build())
                .addMessage(row.title + (note?.let { "\n$it" } ?: ""), System.currentTimeMillis(), unoOne))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            it.putExtra(com.unoone.agent.MainActivity.EXTRA_ROUTE, "organizer")
            notification.setContentIntent(PendingIntent.getActivity(context, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        // Three answers, without opening the app. The typed answer is only ever read as "done" or a time
        // ("30 minutes", "tomorrow 9") — it is never run as a command. Marking done needs the phone unlocked.
        fun act(kind: String, mutable: Boolean): PendingIntent = PendingIntent.getBroadcast(context, (row.id + kind).hashCode(),
            Intent(context, ReminderActionReceiver::class.java).setPackage(context.packageName).setAction(kind)
                .setData("unoone-reminder://${row.id}".toUri()).putExtra(ReminderActionReceiver.ID, row.id),
            PendingIntent.FLAG_UPDATE_CURRENT or if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (mutable) 0 else PendingIntent.FLAG_IMMUTABLE)
        notification.addAction(NotificationCompat.Action.Builder(0, "Done", act(ReminderActionReceiver.DONE, false)).setAuthenticationRequired(true).build())
        notification.addAction(NotificationCompat.Action.Builder(0, "In 1 hour", act(ReminderActionReceiver.LATER, false)).build())
        notification.addAction(NotificationCompat.Action.Builder(0, "Answer", act(ReminderActionReceiver.REPLY, true))
            .addRemoteInput(androidx.core.app.RemoteInput.Builder(ReminderActionReceiver.TEXT).setLabel("done · 30 minutes · tomorrow 9").build())
            .setAuthenticationRequired(true).build())
        // Stable string tag avoids ID hash collisions.
        context.getSystemService(NotificationManager::class.java).notify("local-reminder:${row.id}", 0, notification.build())
        runCatching { (context.applicationContext as? com.unoone.agent.UnoOneApplication)?.announceReminder(row.title, generation) }
        true
    }

    internal fun <T> reviewedHandoff(context: Context, generation: Long, block: () -> T): T = synchronized(boundary) {
        install(context)
        check(AgentRuntimeGate.isEnabled() && generation == GlobalTaskCancellation.generation) { "Handoff stopped or disabled; review again" }
        block()
    }

    internal fun dismiss(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java).cancel("local-reminder:$id", 0)
    }
}

object ReminderScheduler {
    const val TAG = "unoone-local-reminders"
    private const val PERIODIC = "$TAG-reconcile"

    private val planning = Mutex()

    /** Periodic reconciliation closes DB-commit / enqueue crash windows. Serialize publication so an
     * older read cannot overwrite a new plan. Keep the timer independent of alarm registration.
     */
    suspend fun reconcile(context: Context, dao: LocalReminderDao) = withContext(Dispatchers.IO) {
        planning.withLock {
            if (!AgentRuntimeGate.isEnabled() || !ReminderRuntime.optedIn(context)) return@withLock
            val wm = WorkManager.getInstance(context)
            wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ReminderDeliveryWorker>(15, TimeUnit.MINUTES)
                    .setInitialDelay(15, TimeUnit.MINUTES).addTag(TAG).build()).result.get()
            if (ReminderRuntime.notificationsAllowed(context)) dao.resumeBlocked(System.currentTimeMillis())
            val at = dao.earliest()?.dueAt
            // For overdue rows a single ready signal replaces the old triple wake (timer, shot,
            // alarm in the past). A further batch arriving during a run gets one serial successor.
            try {
                WakeQueue.REMINDER.plan(context, at)
            } finally {
                ReminderAlarmScheduler.schedule(context, at)
            }
        }
    }
}

/** Android constructs this worker by class reference; no receiver or model factory is required. */
class ReminderDeliveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val generation = GlobalTaskCancellation.generation
        ReminderRuntime.install(context)
        if (!AgentRuntimeGate.isEnabled() || !ReminderRuntime.optedIn(context)) return@withContext Result.success()
        try {
            val dao = DatabaseProvider.getDatabase(context).localReminderDao()
            ReminderRuntime.mutations.withLock {
                val now = System.currentTimeMillis()
                dao.markInterrupted(now - TimeUnit.MINUTES.toMillis(10), now)
                for (row in dao.due(now, 32)) {
                    if (isStopped || !AgentRuntimeGate.isEnabled() || !ReminderRuntime.optedIn(context) || generation != GlobalTaskCancellation.generation) break
                    if (dao.claim(row.id, row.revision, now) != 1) continue
                    if (isStopped || !ReminderRuntime.canRun(context, generation)) {
                        dao.finishClaim(row.id, row.revision, "BLOCKED", row.dueAt, now, row.notifiedAt,
                            "Delivery blocked by Stop, master disable or notification permission. Explicitly enable delivery to retry.")
                        continue
                    }
                    try {
                        // Claim is durable BEFORE touching the OS. Crash now => UNKNOWN, never retry.
                        val posted = ReminderRuntime.post(context, row, generation)
                        if (!posted) {
                            dao.finishClaim(row.id, row.revision, "BLOCKED", row.dueAt, now, row.notifiedAt, "Delivery paused before notification boundary")
                            continue
                        }
                        val submitted = System.currentTimeMillis()
                        val next = ReminderPolicy.next(row.schedule(), Instant.ofEpochMilli(maxOf(submitted, row.dueAt)))
                        val finished = dao.finishClaim(row.id, row.revision, if (next == null) "NOTIFIED" else "READY",
                            next ?: row.dueAt, submitted, submitted,
                            "Notification submitted to Android; visibility/reading unknown." + if (next != null) " Next occurrence scheduled; missed occurrences skipped." else "")
                        // A notification reply or a re-render is not a new due occurrence.
                        // WhatsApp work cannot change the committed phone receipt.
                        if (finished == 1) {
                            try {
                                com.unoone.agent.life.DueReminderWorker.schedule(context, row, submitted, generation)
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) {
                                android.util.Log.w("UnoOne", "WhatsApp copy unavailable. Local reminder posted.")
                            }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) {
                        // Even a throwing notify may have crossed the binder boundary. No automatic retry.
                        dao.finishClaim(row.id, row.revision, "UNKNOWN", row.dueAt, now, row.notifiedAt,
                            "Notification outcome unknown. Review and explicitly snooze/edit to retry.")
                    }
                }
            }
            ReminderScheduler.reconcile(context, dao)
            Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            // Safe only because CLAIMED rows are excluded from subsequent attempts. Unclaimed rows
            // may be retried after storage recovers. Never destructive-open or bypass encryption.
            Result.retry()
        }
    }
}

internal fun LocalReminderEntity.schedule(): ReminderSchedule = ReminderPolicy.parse(anchorDate, localTime, zoneId, recurrence)
