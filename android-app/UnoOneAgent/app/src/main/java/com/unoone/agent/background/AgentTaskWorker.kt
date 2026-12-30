package com.unoone.agent.background

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.PeriodicWorkRequestBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import com.unoone.agent.core.runtime.GlobalTaskCancellation
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.unoone.agent.R
import com.unoone.agent.TaskStopReceiver
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.di.DatabaseProvider
import java.util.concurrent.TimeUnit

/**
 * Background scheduled-task run. The engine behind the autonomous loop; work survives process
 * death and reboots (WorkManager persistence), the runner writes honest receipts, and the
 * notification carries the explicit task Stop so a scheduled run is always interruptible.
 */
class AgentTaskWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    // A legacy delayed request may still exist after upgrade. Serialize it with the new chain.
    override suspend fun doWork(): Result {
        // Capture before waiting on another worker or publishing the Stop notification.
        val generation = GlobalTaskCancellation.generation
        return withContext(Dispatchers.IO) {
            cycle.withLock { executeCycle(generation) }
        }
    }

    private suspend fun executeCycle(generation: Long): Result {
        if (!AgentRuntimeGate.isEnabled()) return Result.success(workDataOf(KEY_RAN to 0))
        return try {
            val dao = DatabaseProvider.getDatabase(applicationContext).agentTaskDao()
            // rearm cannot sweep while this worker owns cycle. Recover before the
            // empty check, including when the only row is a killed one-shot.
            val now = System.currentTimeMillis()
            AgentTaskRunner.recover(dao, now)
            if (generation != GlobalTaskCancellation.generation || dao.dueTasks(now, 1).isEmpty()) {
                AgentTaskScheduler.afterCycle(applicationContext, generation)
                return Result.success(workDataOf(KEY_RAN to 0))
            }
            // No visible Stop surface, no dispatch. A delayed signal, NOT a failed chain,
            // keeps this recoverable when the owner turns notifications back on.
            if (!stopAllowed()) return waitForNotifications()
            val foregrounded = try {
                setForeground(foregroundInfo())
                true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) { false }
            val ran = try {
                if (!foregrounded) postFallbackStopNotification()
                if (!stopAllowed()) return waitForNotifications()
                AgentTaskRunner.runPrepared(dao, System.currentTimeMillis(), generation, AgentTaskRuntime.executor)
            } finally {
                if (!foregrounded) runCatching { cancelFallbackStopNotification() }
            }
            AgentTaskScheduler.afterCycle(applicationContext, generation)
            Result.success(workDataOf(KEY_RAN to ran))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            // A cancelled parent can invalidate its appended work. Use an independent
            // timer for outstanding slots, not a successor on the cancelled chain.
            withContext(NonCancellable) {
                runCatching { AgentTaskScheduler.afterCycle(applicationContext, null) }
                    .onFailure { if (it !== cancelled) cancelled.addSuppressed(it) }
            }
            throw cancelled
        } catch (_: Exception) {
            // Re-read Room after WorkManager backoff. IN_FLIGHT slots are never replayed.
            Result.retry()
        }
    }

    private fun stopAllowed(): Boolean {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Scheduled task runs", NotificationManager.IMPORTANCE_LOW))
        return manager.areNotificationsEnabled() && (manager.getNotificationChannel(CHANNEL_ID)?.importance ?: 0) > NotificationManager.IMPORTANCE_NONE
    }

    private suspend fun waitForNotifications(): Result {
        AgentTaskScheduler.tryAgainIn(applicationContext, 30L * 60_000)
        return Result.success(workDataOf(KEY_RAN to 0, "blocked" to "Enable scheduled task notifications to run"))
    }

    /** Needed for a run started ahead of other work on Android 11 and older. */
    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo()

    private fun postFallbackStopNotification() {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_unoone_mask)
            .setContentTitle("UnoOne running your scheduled task")
            .addAction(0, "Stop", TaskStopReceiver.pendingIntent(applicationContext))
            .build()
        // Permission can change during promotion. Never silently dispatch without Stop.
        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(applicationContext,
                android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) throw SecurityException("Notifications disabled")
        androidx.core.app.NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_ID, notification)
    }

    private fun cancelFallbackStopNotification() {
        androidx.core.app.NotificationManagerCompat.from(applicationContext).cancel(NOTIFICATION_ID)
    }

    private fun foregroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL_ID, "Scheduled task runs", NotificationManager.IMPORTANCE_LOW))
        check(manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE) {
            "Scheduled task notification channel is disabled"
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_unoone_mask)
            .setContentTitle("UnoOne running your scheduled task")
            .setOngoing(true)
            .addAction(0, "Stop", TaskStopReceiver.pendingIntent(applicationContext))
            .build()
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        internal val cycle = Mutex()
        const val UNIQUE_NAME = "unoone-agent-task-cycle"
        const val KEY_RAN = "ran"
        private const val CHANNEL_ID = "unoone_task_channel"
        private const val NOTIFICATION_ID = 7113
    }
}

/** Serialize DB snapshot -> alarm + durable timer publication, never execution. */
object AgentTaskScheduler {
    private val planning = Mutex()
    const val RETRY_MS = 5L * 60_000
    private const val REPAIR = "unoone-task-repair"

    suspend fun rearm(context: Context) = afterCycle(context, GlobalTaskCancellation.generation)

    internal suspend fun afterCycle(context: Context, generation: Long?) = withContext(Dispatchers.IO) {
        planning.withLock {
            if (!AgentRuntimeGate.isEnabled()) {
                AgentTaskAlarm.arm(context, null)
                return@withLock
            }
            val wm = WorkManager.getInstance(context)
            val dao = DatabaseProvider.getDatabase(context).agentTaskDao()
            // Do not sweep a live cycle, even if the wall clock jumps forward.
            if (AgentTaskWorker.cycle.tryLock()) {
                try {
                    AgentTaskRunner.recover(dao, System.currentTimeMillis())
                } finally { AgentTaskWorker.cycle.unlock() }
            }
            val earliest = dao.nextEnabledTime()
            val now = System.currentTimeMillis()
            val due = earliest != null && earliest <= now && dao.dueTasks(now, 1).isNotEmpty()
            val pending = if (earliest != null && earliest <= now && !due) dao.all()
                .filter { it.enabled && it.lastRunStatus !in setOf("IN_FLIGHT", "INTERRUPTED") }
                .minOfOrNull { it.nextRunAt } else null
            val next = WakePolicy.nextTask(now, earliest, due, pending, RETRY_MS)
            val at = if (due && generation != GlobalTaskCancellation.generation) {
                now + RETRY_MS
            } else next
            // The watchdog also sweeps a killed one-shot invisible to nextEnabledTime().
            val needsRepair = earliest != null || dao.inFlight() > 0
            if (needsRepair) {
                wm.enqueueUniquePeriodicWork(REPAIR, ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<TaskRepairWorker>(15, TimeUnit.MINUTES)
                        .setInitialDelay(15, TimeUnit.MINUTES).build()).result.get()
            }
            AgentTaskAlarm.arm(context, at?.takeIf { it > now })
            WakeQueue.TASK.plan(context, at)
            // Repair can be the caller. Finish publishing before cancelling it.
            if (!needsRepair) wm.cancelUniqueWork(REPAIR).result.get()
            Unit
        }
    }

    internal suspend fun tryAgainIn(context: Context, delayMs: Long) = planning.withLock {
        val at = System.currentTimeMillis() + delayMs
        AgentTaskAlarm.arm(context, at)
        WakeQueue.TASK.plan(context, at)
    }
}

/** Non-executing safety net for process death between a durable claim and the next rearm. */
class TaskRepairWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        AgentTaskScheduler.rearm(applicationContext)
        Result.success()
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (_: Exception) { Result.retry() }
}
