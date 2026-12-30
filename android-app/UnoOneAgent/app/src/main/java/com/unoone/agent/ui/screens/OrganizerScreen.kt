package com.unoone.agent.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.core.runtime.GlobalTaskCancellation
import com.unoone.agent.notifications.NotificationIntake
import com.unoone.agent.organizer.LocalOrganizer
import com.unoone.agent.organizer.OrganizerContact
import com.unoone.agent.organizer.OrganizerContacts
import com.unoone.agent.organizer.OrganizerHandoffs
import com.unoone.agent.organizer.OrganizerSnapshots
import com.unoone.agent.organizer.ReminderRuntime
import com.unoone.agent.organizer.ReminderScheduler
import com.unoone.agent.storage.db.UnoOneDatabase
import com.unoone.agent.storage.entity.LocalReminderEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** Additive native destination. Pass DatabaseProvider.getDatabase(context), never a parallel DB.
 * Existing chat/navigation are untouched. onOpenProviders may route to the existing native panel;
 * without it no account-connection capability is claimed. No implicit commands or handoff effects.
 */
@Composable
fun OrganizerScreen(onBack: () -> Unit, database: UnoOneDatabase, onOpenProviders: (() -> Unit)? = null) {
    val context = LocalContext.current
    val service = remember(database, context) { LocalOrganizer(context, database) }
    val source = remember(database, context) { OrganizerSnapshots(context, database) }
    val rows by remember(service) { service.reminders.observe() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var optedIn by remember { mutableStateOf(ReminderRuntime.optedIn(context)) }
    var allowed by remember { mutableStateOf(ReminderRuntime.notificationsAllowed(context)) }
    var enabled by remember { mutableStateOf(AgentRuntimeGate.isEnabled()) }
    var briefing by remember { mutableStateOf<String?>(null) }
    var formGeneration by remember { androidx.compose.runtime.mutableLongStateOf(GlobalTaskCancellation.generation) }
    var form by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<LocalReminderEntity?>(null) }
    var contactName by remember { mutableStateOf("") }
    var contacts by remember { mutableStateOf<OrganizerContacts?>(null) }
    var reviewedContact by remember { mutableStateOf<OrganizerContact?>(null) }
    var followUpContact by remember { mutableStateOf<OrganizerContact?>(null) }
    var deleteRow by remember { mutableStateOf<LocalReminderEntity?>(null) }
    val keeper = remember(context) { (context.applicationContext as? com.unoone.agent.UnoOneApplication)?.keeper }
    var waiting by remember { mutableStateOf(emptyList<com.unoone.agent.life.KeeperService.Waiting>()) }
    var showFinished by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf("") }
    var formTitle by remember { mutableStateOf("") }
    var quickText by remember { mutableStateOf("") }
    val zoneNow = remember { java.time.ZoneId.systemDefault() }
    var notificationApprovalDeliveryGeneration by remember { mutableStateOf<Long?>(null) }
    var notificationApprovalGeneration by remember { mutableStateOf<Long?>(null) }
    val mailApps = remember(context) { runCatching { OrganizerHandoffs.mailApps(context) }.getOrDefault(emptyList()) }

    fun refresh() {
        optedIn = ReminderRuntime.optedIn(context)
        allowed = ReminderRuntime.notificationsAllowed(context)
        enabled = AgentRuntimeGate.isEnabled()
        // No stale authorized content is silently presented after return from permission settings.
        briefing = null
        contacts = null
    }
    fun action(block: suspend (Long) -> String) {
        val generation = GlobalTaskCancellation.generation
        scope.launch {
            busy = true
            try {
                check(enabled && AgentRuntimeGate.isEnabled() && generation == GlobalTaskCancellation.generation) { "UnoOne is disabled or stopped" }
                val result = block(generation)
                if (generation == GlobalTaskCancellation.generation) message = result
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Unavailable; no completion inferred" }
            finally { busy = false; optedIn = ReminderRuntime.optedIn(context); allowed = ReminderRuntime.notificationsAllowed(context) }
        }
    }
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = ReminderRuntime.notificationsAllowed(context)
        val approval = notificationApprovalGeneration
        val deliveryApproval = notificationApprovalDeliveryGeneration
        notificationApprovalGeneration = null; notificationApprovalDeliveryGeneration = null
        if (granted && approval == GlobalTaskCancellation.generation && deliveryApproval == ReminderRuntime.captureDeliveryGeneration())
            action { service.enableDelivery(checkNotNull(approval), checkNotNull(deliveryApproval)) }
        else message = "Notification permission declined or approval interrupted by Stop. Local reminders remain saved; explicitly enable delivery to continue."
    }
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        briefing = null
        message = if (granted) "Calendar read granted. Generate an agenda explicitly." else "Calendar access declined; calendar availability stays unknown."
    }
    val contactsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        contacts = null
        message = if (granted) "Contacts read granted. Search explicitly." else "Contacts permission declined; no lookup performed."
    }
    val lifecycle = LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(service) {
        val token = GlobalTaskCancellation.register(service) {
            scope.launch { briefing = null; contacts = null; reviewedContact = null; form = false; followUpContact = null; deleteRow = null; enabled = AgentRuntimeGate.isEnabled(); optedIn = ReminderRuntime.optedIn(context); message = "Stopped. Your reminders stay on." }
        }
        onDispose { token.close() }
    }
    LaunchedEffect(rows, message) { waiting = keeper?.let { k -> runCatching { withContext(Dispatchers.IO) { k.waiting() } }.getOrNull() } ?: emptyList() }
    LaunchedEffect(service) {
        try { ReminderScheduler.reconcile(context, service.reminders) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "Could not set the alarm just now. Your reminders are saved; UnoOne tries again by itself." }
    }

    val nowMs = remember(rows, message, busy) { System.currentTimeMillis() }
    val sections = remember(rows, nowMs) { com.unoone.agent.organizer.ReminderBoard.sections(rows, nowMs, zoneNow) }
    val actions = remember(service, keeper) { ReminderActions(
        done = { row -> action { service.done(row, expectedGeneration = it); "Done: \"${row.title}\"." } },
        snooze = { row, minutes -> action { service.snooze(row, minutes, expectedGeneration = it); "I'll remind you again later: \"${row.title}\"." } },
        edit = { row -> formGeneration = GlobalTaskCancellation.generation; editing = row; formError = ""; form = true },
        delete = { row -> deleteRow = row },
        cancelWaiting = { w -> action { keeper?.cancelWaiting(w.id) ?: "Unavailable" } },
    ) }
    val exact = remember(nowMs) { com.unoone.agent.organizer.ReminderAlarmScheduler.exactAllowed(context) }
    val healthy = enabled && allowed && optedIn && exact
    LazyColumn(Modifier.safeDrawingPadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "top") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← Back") }
                Text("Reminders", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(8.dp).weight(1f))
                TextButton(enabled = enabled && !busy, onClick = { formGeneration = GlobalTaskCancellation.generation; editing = null; formTitle = ""; formError = ""; form = true }) { Text("New") }
            }
            ReminderStatus(com.unoone.agent.organizer.ReminderBoard.status(enabled, allowed, !optedIn, exact), healthy,
                actionLabel = when { !enabled -> null; !allowed -> "Turn on"; !optedIn -> "Resume"; !exact -> "Allow"; else -> null }) {
                if (allowed && optedIn && !exact) {
                    runCatching { context.startActivity(Intent(if (Build.VERSION.SDK_INT >= 31) Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM else Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", context.packageName, null))) }
                        .onFailure { message = "Open the phone's settings → Apps → UnoOne → Alarms & reminders, and allow it." }
                } else if (!allowed && Build.VERSION.SDK_INT >= 33) {
                    notificationApprovalGeneration = GlobalTaskCancellation.generation
                    notificationApprovalDeliveryGeneration = ReminderRuntime.captureDeliveryGeneration()
                    notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else if (!allowed) {
                    runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                        .onFailure { message = "Open the phone's settings and allow notifications for UnoOne." }
                } else {
                    val deliveryApproval = ReminderRuntime.captureDeliveryGeneration()
                    action { generation -> service.enableDelivery(generation, deliveryApproval); "Reminders are on again." }
                }
            }
            androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 10.dp))
            QuickAdd(quickText, { quickText = it }, enabled = enabled && !busy && keeper != null) {
                val typed = quickText.trim()
                // Already a whole sentence ("remind me …", "done"), or the answer to "When?": sent as it is. Otherwise it is what to remember.
                val sentence = if (com.unoone.agent.life.Keeper.parse(typed) != null || com.unoone.agent.life.Keeper.isBareTime(typed)) typed else "remind me $typed"
                action {
                    val reply = keeper?.handle(sentence) ?: "Say what to remember and when — for example \"call the bank tomorrow at 5\"."
                    if (reply.startsWith("I'll remind you")) quickText = ""
                    reply
                }
            }
            if (message.isNotBlank()) Text(message, modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
        remindersBoard(if (enabled) sections else emptyList(), if (enabled) waiting else emptyList(), enabled && !busy, showFinished, { showFinished = !showFinished }, actions, unoOneOff = !enabled)
        item(key = "pause") {
            // Offered only when there is something to pause.
            if (enabled && optedIn && (sections.any { it.first != com.unoone.agent.organizer.ReminderBoard.Section.FINISHED } || waiting.isNotEmpty())) TextButton(onClick = { ReminderRuntime.pause(); refresh(); message = "Paused by you. Nothing is shown until you resume." }) { Text("Pause all reminders") }
        }
        item(key = "more") { MoreTools(moreOpen) { moreOpen = !moreOpen } }
        if (moreOpen) item {
            HorizontalDivider()
            Text("Manual daily briefings", style = MaterialTheme.typography.titleLarge)
            Text("Reads today's device calendar, up to 100 captured notification rows, and your local reminders. Unavailable sources stay unknown. No automatic carryover, email access or completion inference.")
            Row {
                TextButton(enabled = enabled && !busy, onClick = { action { generation -> briefing = source.daily(false, generation = generation).text(); "Morning snapshot generated from the labeled sources" } }) { Text("Morning agenda") }
                TextButton(enabled = enabled && !busy, onClick = { action { generation -> briefing = source.daily(true, generation = generation).text(); "Evening snapshot generated; nothing moved or completed" } }) { Text("Evening review") }
            }
            TextButton(enabled = enabled, onClick = { calendarPermission.launch(Manifest.permission.READ_CALENDAR) }) { Text("Allow calendar read") }
            TextButton(enabled = enabled, onClick = { runCatching { NotificationIntake.openGrantSettings(context) }.onFailure { message = "Notification access settings unavailable" } }) { Text("Notification read access (system settings)") }
            briefing?.let { Text(it) }
        }
        if (moreOpen) item {
            HorizontalDivider()
            Text("Contact → reviewed dialer", style = MaterialTheme.typography.titleLarge)
            Text("Search is bounded to 20 device phone rows. A dialer handoff does not place or verify a call.")
            OutlinedTextField(value = contactName, onValueChange = { contactName = it }, label = { Text("Contact name") }, modifier = Modifier.fillMaxWidth())
            Row {
                TextButton(enabled = enabled && !busy, onClick = { contactsPermission.launch(Manifest.permission.READ_CONTACTS) }) { Text("Allow contacts") }
                TextButton(enabled = enabled && !busy, onClick = { action { generation ->
                    val result = withContext(Dispatchers.IO) { OrganizerHandoffs.lookup(context, contactName) }
                    check(generation == GlobalTaskCancellation.generation) { "Contact lookup stopped" }
                    contacts = result
                    "Contact lookup finished; select a real row to review"
                } }) { Text("Search") }
            }
            contacts?.let { result ->
                Text(result.availability)
                result.choices.forEach { contact ->
                    TextButton(enabled = enabled && !busy, onClick = { reviewedContact = contact }) { Text("Review ${contact.name} · ${contact.number}") }
                }
            }
            followUpContact?.let { contact ->
                TextButton(enabled = enabled && !busy, onClick = { formGeneration = GlobalTaskCancellation.generation; editing = null; formTitle = "Follow up with ${contact.name}".take(160); formError = ""; form = true }) { Text("Set a reminder to follow up") }
                Text("Only the dialer was opened. A follow-up reminder is saved only after you pick its day and time.", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (moreOpen) item {
            HorizontalDivider()
            Text("Mail connection methods", style = MaterialTheme.typography.titleLarge)
            Text("Installed composer handlers below are resolved from this device. They do not grant inbox or all-history access. Sending remains in the mail app.")
            if (mailApps.isEmpty()) Text("No visible mailto composer handler found; installed apps outside package visibility are unknown.")
            mailApps.forEach { app ->
                TextButton(enabled = enabled && !busy, onClick = { action { generation -> OrganizerHandoffs.openMail(context, app, generation) } }) { Text("Open ${app.label} composer · ${app.packageName}") }
            }
            if (onOpenProviders != null) TextButton(enabled = enabled && !busy, onClick = onOpenProviders) { Text("Review native Google connection / scopes") }
            Text("No mail account connection, read, send, call completion or reminder visibility is asserted by this panel.", modifier = Modifier.padding(bottom = 24.dp), style = MaterialTheme.typography.bodySmall)
        }
    }

    if (form) ReminderEditor(editing, zoneNow, busy, formError, initialTitle = formTitle,
        onSave = { text, day, clock, repeat, whenChanged ->
            val generation = formGeneration
            scope.launch {
                busy = true
                try {
                    val row = editing
                    if (row != null && !whenChanged) service.rename(row, text, expectedGeneration = generation)
                    else service.save(text, com.unoone.agent.organizer.ReminderSchedule(day, clock, zoneNow, repeat), row, expectedGeneration = generation)
                    message = "Saved: \"$text\"."
                    form = false
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { formError = e.message ?: "Could not save. Nothing was changed." }
                finally { busy = false }
            }
        },
        onDismiss = { form = false })
    reviewedContact?.let { contact ->
        AlertDialog(onDismissRequest = { reviewedContact = null }, title = { Text("Review dialer handoff") },
            text = { Text("${contact.name}\n${contact.number}\nOnly opens your dialer. You decide whether to call. No call outcome is inferred.") },
            confirmButton = { TextButton(enabled = enabled && !busy, onClick = { action { generation ->
                val result = OrganizerHandoffs.openDialer(context, contact, generation)
                reviewedContact = null; followUpContact = contact; result
            } }) { Text("Open dialer") } },
            dismissButton = { TextButton(onClick = { reviewedContact = null }) { Text("Cancel") } })
    }
    deleteRow?.let { row ->
        AlertDialog(onDismissRequest = { deleteRow = null }, title = { Text("Delete local reminder?") }, text = { Text(row.title) },
            confirmButton = { TextButton(enabled = enabled && !busy, onClick = { action { val result = service.delete(row, expectedGeneration = it); deleteRow = null; result } }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleteRow = null }) { Text("Keep") } })
    }
}
