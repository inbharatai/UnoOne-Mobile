package com.unoone.agent.life

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.unoone.agent.R
import com.unoone.agent.background.AgentTaskScheduler
import com.unoone.agent.background.ScheduledRunReceipt
import com.unoone.agent.di.DatabaseProvider
import com.unoone.agent.storage.entity.ScheduledTaskEntity
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * Saves, lists and ends standing orders said or typed in one sentence, on top of the existing
 * scheduled-task engine (same storage, same background worker, same Stop notification), and
 * shows each run's answer as a notification — before this a background run left its result
 * only on the Scheduled tasks screen.
 */
class StandingOrders(context: Context,
    /** True when a fixed rule (calendar, weather, your day, memory…) answers this sentence without the brain. */
    private val answeredByRule: (String) -> Boolean = { true }) {
    private val context = context.applicationContext
    /** An order read back and waiting for "save it". Dropped after [WAIT_MS] or when another one is read back. */
    @Volatile private var waiting: Pair<String, Long>? = null

    /** Any sentence other than "save it" drops an order that was read back. Called for every command, whichever lane takes it. */
    fun conversationMoved(said: String) {
        if (waiting != null && waiting?.first != said && StandingOrder.parse(said) !is StandingOrder.Ask.Confirm) waiting = null
    }

    suspend fun handle(said: String): QuickAnswers.Answer? {
        val now = LocalDateTime.now()
        val ask = StandingOrder.parse(said, now) ?: return null
        fun reply(text: String, ok: Boolean = true) = QuickAnswers.Answer(text, text, "standing_order", ok)
        // A standing order running by itself may not make, stop or list standing orders.
        if (com.unoone.agent.background.AgentTaskRuntime.isUnattended()) {
            return reply("Standing orders are only changed when you ask yourself, so nothing was changed.", false)
        }
        val dao = DatabaseProvider.getDatabase(context).agentTaskDao()
        val zone = ZoneId.systemDefault()
        // Only orders made by a sentence. Tasks made on the Scheduled tasks screen are never listed, counted or stopped here.
        val live = dao.all().filter { it.enabled && it.id.startsWith(StandingOrder.ID_PREFIX) }
        // Re-planning replaces the background job, which would cut a run that is in progress; that run re-plans when it ends.
        suspend fun replan() = AgentTaskScheduler.rearm(context) // never replaces a cycle that is running
        val confirmed = ask is StandingOrder.Ask.Confirm
        val make: StandingOrder.Ask.Make? = when (ask) {
            is StandingOrder.Ask.Make -> ask
            // "save it" means something only while an order is waiting; otherwise the sentence is not ours.
            // The waiting sentence is read again NOW, so the first run is counted from the moment it is saved.
            StandingOrder.Ask.Confirm -> waiting?.takeIf { android.os.SystemClock.elapsedRealtime() - it.second < WAIT_MS }
                ?.let { StandingOrder.parse(it.first, now) as? StandingOrder.Ask.Make } ?: run { waiting = null; return null }
            else -> null
        }
        waiting = null
        return when (ask) {
            is StandingOrder.Ask.CannotTell -> reply(ask.why, false)
            is StandingOrder.Ask.Make, StandingOrder.Ask.Confirm -> {
                val ask = make ?: return null
                val firstMs = ask.first.atZone(zone).toInstant().toEpochMilli()
                // The same order at the same time of day; for "every N hours" the same order at all.
                if (live.any { it.instruction.equals(ask.instruction, ignoreCase = true) && it.intervalMillis == ask.everyMs &&
                        (ask.everyMs < StandingOrder.DAY || Math.floorMod(it.nextRunAt - firstMs, ask.everyMs) == 0L) }) {
                    return reply("You already have that standing order. Say \"list my standing orders\" to hear them.", false)
                }
                if (live.size >= MAX) return reply("You have $MAX standing orders already. End one first: say \"list my standing orders\".", false)
                // Every order is read back and kept only on "save it".
                if (!confirmed) {
                    waiting = said to android.os.SystemClock.elapsedRealtime()
                    Log.i(TAG, "read back, waiting for save it")
                    return reply(StandingOrder.sayConfirm(ask, now), false)
                }
                // What the order will need when it runs with nobody there is asked for now.
                if (Build.VERSION.SDK_INT >= 33 && !PermissionAsk.has(context, Manifest.permission.POST_NOTIFICATIONS)) {
                    PermissionAsk.request(context, Manifest.permission.POST_NOTIFICATIONS)
                }
                val readsCalendar = CalendarAsk.parse(com.unoone.agent.core.voice.SpokenCommand.clean(ask.instruction)) != null
                val calendarShut = readsCalendar && PermissionAsk.request(context, Manifest.permission.READ_CALENDAR) != PermissionAsk.Outcome.GRANTED
                dao.insert(ScheduledTaskEntity(
                    id = StandingOrder.ID_PREFIX + UUID.randomUUID(), title = ask.instruction.take(60), instruction = ask.instruction,
                    nextRunAt = firstMs, intervalMillis = ask.everyMs, createdAt = System.currentTimeMillis()))
                replan()
                Log.i(TAG, "saved: every=${ask.everyMs / 60_000}min chars=${ask.instruction.length}")
                val byBrain = if (StandingOrder.byRule(ask.instruction, now) || answeredByRule(ask.instruction)) "" else
                    " This one is answered by the on-phone brain each time, so the wording may vary."
                val noCalendar = if (!calendarShut) "" else " UnoOne is not allowed to read your calendar yet, so until you allow it the answer will say so."
                // Said only when true: on this phone the battery manager is still allowed to hold UnoOne back.
                val held = if (com.unoone.agent.PermissionManager.isIgnoringBatteryOptimizations(context)) "" else
                    " Your phone's battery saver can still delay or stop this: in Settings, Apps, UnoOne, set Battery saver to \"No restrictions\" and turn Autostart on."
                reply(StandingOrder.saySaved(ask, now, canNotify(context)) + byBrain + noCalendar + held)
            }
            StandingOrder.Ask.ListAll -> {
                if (live.isEmpty()) return reply("You have no standing orders. Make one by saying, for example, \"every morning at 8 tell me my meetings\".")
                val lines = live.map { task ->
                    val next = if (task.nextRunAt <= System.currentTimeMillis()) "due now"
                        else "next about " + WhenParser.say(Instant.ofEpochMilli(task.nextRunAt).atZone(zone).toLocalDateTime(), now)
                    val every = when {
                        task.intervalMillis == StandingOrder.DAY -> "every day"
                        task.intervalMillis == 7 * StandingOrder.DAY -> "every week"
                        task.intervalMillis == StandingOrder.HOUR -> "every hour"
                        else -> "every ${task.intervalMillis / StandingOrder.HOUR} hours"
                    }
                    val last = when (task.lastRunStatus) {
                        null -> "not run yet"
                        "RESPONDED", "VERIFIED", "ACTION_VERIFIED" -> "last run answered"
                        "IN_FLIGHT" -> "running now"
                        "NEEDS_USER" -> "last run needed you"
                        "UNVERIFIED" -> "last run could not be confirmed"
                        else -> "last run did not work"
                    }
                    "\"${task.instruction}\", $every, $next, $last."
                }
                val off = if (canNotify(context)) "" else "\nNotifications are switched off for UnoOne, so none of these can run or show an answer until you turn them on."
                val text = (if (live.size == 1) "1 standing order:" else "${live.size} standing orders:") + "\n" + lines.joinToString("\n") + off
                QuickAnswers.Answer(text, text.replace("\n", " "), "standing_order", true)
            }
            is StandingOrder.Ask.Stop -> {
                if (live.isEmpty()) return reply("You have no standing orders in UnoOne to stop.", false)
                val hits = when {
                    ask.what == "all" -> live
                    ask.what.isBlank() -> if (live.size == 1) live else emptyList()
                    else -> live.filter { StandingOrder.matches(ask.what, it.instruction) }
                }
                when {
                    hits.isEmpty() -> reply("I could not tell which one. You have: " + live.joinToString("; ") { "\"${it.instruction}\"" } + ". Say \"stop the standing order for …\" with a few of its words.", false)
                    hits.size > 1 && ask.what != "all" -> reply("That fits ${hits.size} of them: " + hits.joinToString("; ") { "\"${it.instruction}\"" } + ". Say more of its words, or \"stop all standing orders\".", false)
                    else -> {
                        // Removed, not just switched off: a stopped order should not pile up on the Scheduled tasks screen.
                        hits.forEach { if (dao.delete(it.id) == 0) dao.disable(it.id) }
                        replan()
                        Log.i(TAG, "stopped: ${hits.size}")
                        reply(if (hits.size == 1) "Stopped: \"${hits[0].instruction}\". It will not run again." else "Stopped all ${hits.size} standing orders.")
                    }
                }
            }
        }
    }

    companion object {
        const val TAG = "UnoOneOrders"
        const val MAX = 12
        /** How long a read-back order waits for "save it". */
        const val WAIT_MS = 120_000L
        private const val NOTE_ON_LOCK_SCREEN = 7114
        private const val CHANNEL = "unoone_standing_orders"

        fun canNotify(context: Context): Boolean {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
            val channel = (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).getNotificationChannel(CHANNEL)
            return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
        }

        /**
         * What the notification says for a finished run, by what the run really was: answered,
         * needs the owner, ran but unconfirmed, or did not work. Never "done" for the last three.
         */
        fun resultText(receipt: ScheduledRunReceipt): Pair<Boolean, String> {
            val raw = receipt.summary.trim()
            val notRun = raw.startsWith("Command was not admitted") || raw.startsWith("No agent runtime") || raw.endsWith("nothing was run.")
            val body = raw.takeUnless { it.isBlank() || it.startsWith("Run finished (outcome") || notRun }
            return when {
                // Never started: said as that, not as "needs you".
                notRun -> false to "This did not run this time: UnoOne was busy or not ready at that moment. It runs again at its next time."
                receipt.status in setOf("RESPONDED", "VERIFIED", "ACTION_VERIFIED") -> true to (body ?: "It ran, but there was no answer to show.")
                receipt.status == "NEEDS_USER" -> false to ("This needs you. " + (body ?: "It ran but could not finish by itself. Open UnoOne and ask it again to see why."))
                receipt.status == "UNVERIFIED" -> false to ("This ran, but I could not confirm the result. " + (body ?: ""))
                else -> false to ("This did not work this time. " + (body ?: "No reason was recorded."))
            }.let { (ok, text) -> ok to text.trim().let { if (it.length >= 880) it.take(860).substringBeforeLast(' ') + "… (open UnoOne for the rest)" else it } }
        }

        /** Shows the answer of one background run. A tap opens UnoOne. On a locked screen only that there is an answer is shown. */
        fun show(context: Context, task: ScheduledTaskEntity, receipt: ScheduledRunReceipt) {
            try {
                if (!task.id.startsWith(StandingOrder.ID_PREFIX)) return // tasks from the Scheduled tasks screen keep their own behaviour
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Standing order answers", NotificationManager.IMPORTANCE_DEFAULT))
                if (!canNotify(context)) { Log.i(TAG, "result not shown: notifications off"); return }
                val (worked, text) = resultText(receipt)
                val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                    PendingIntent.getActivity(context, task.id.hashCode(), it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                }
                val locked = (context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)?.isKeyguardLocked == true
                val onLockScreen = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_unoone_mask)
                    .setContentTitle("UnoOne")
                    .setContentText("A standing order has an answer.")
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setSilent(true)
                    .setAutoCancel(true)
                    .apply { if (open != null) setContentIntent(open) }
                    .build()
                val notification = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_unoone_mask)
                    .setContentTitle(if (worked) task.title else "Not answered: ${task.title}")
                    .setContentText(text.lineSequence().firstOrNull().orEmpty())
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    // On a locked phone the answer is kept off the lock screen whatever the phone's own setting is;
                    // a line with no content says there is one. Unlocked, it shows as usual.
                    .setVisibility(if (locked) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(onLockScreen)
                    .setAutoCancel(true)
                    .apply { if (open != null) setContentIntent(open) }
                    .build()
                @Suppress("MissingPermission")
                NotificationManagerCompat.from(context).notify(task.id.hashCode(), notification)
                @Suppress("MissingPermission")
                if (locked) NotificationManagerCompat.from(context).notify(NOTE_ON_LOCK_SCREEN, onLockScreen)
                Log.i(TAG, "result posted: worked=$worked chars=${text.length} afterDue=${(System.currentTimeMillis() - task.nextRunAt) / 1000}s")
            } catch (e: Exception) {
                Log.w(TAG, "result not shown: ${e.javaClass.simpleName}")
            }
        }
    }
}
