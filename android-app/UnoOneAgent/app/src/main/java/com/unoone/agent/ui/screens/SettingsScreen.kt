package com.unoone.agent.ui.screens

import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.unoone.agent.safety.SecurityLevel
import com.unoone.agent.ui.viewmodel.SettingsViewModel
import com.unoone.agent.voice.VoiceLanguage

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onNavigateToLatency: () -> Unit = {},
    onNavigateToPrivacy: () -> Unit = {},
    onNavigateToModels: () -> Unit = {},
    onNavigateToLanguagePacks: () -> Unit = {},
    onNavigateToVoiceTest: () -> Unit = {},
    onNavigateToAudit: () -> Unit = {},
    // 2026-11-15 owner D1: per-app access and the vault dialog open from Settings too.
    onNavigateToAppManager: () -> Unit = {},
    onOpenVault: () -> Unit = {}
) {
    val storageUsageMb by viewModel.storageUsageMb.collectAsState()
    val darkMode by viewModel.darkMode.collectAsState()
    val voiceLanguage by viewModel.voiceLanguage.collectAsState()
    val securityLevel by viewModel.securityLevel.collectAsState()
    val isAgentEnabled by viewModel.isAgentEnabled.collectAsState()
    var showClearConfirmation by remember { mutableStateOf(false) }
    var showDisableConfirmation by remember { mutableStateOf(false) }
    // Legacy OFF is a development posture, not permission to bypass native authority.
    // Long-pressing this section's title reveals it for development use. If the app is already
    // in prototype mode the option always stays listed so the user can switch back to Standard.
    var prototypeRevealed by remember { mutableStateOf(false) }
    val autoStartEnabled by viewModel.autoStartEnabled.collectAsState()
    val context = LocalContext.current
    val developerBuild = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    var showDiagnostics by remember { mutableStateOf(false) }
    // Advanced disclosure: tuning and development surfaces only. Safeguards have named groups
    // above (D1 2026-11-15) — nothing was deleted, only rehomed or deep-linked.
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    if (showDiagnostics) {
        DeveloperDiagnosticsScreen(viewModel, onClose = { showDiagnostics = false },
            interpretImage = { state, envelope, question ->
                val app = context.applicationContext as com.unoone.agent.UnoOneApplication
                app.orchestrator.analyzeReviewedScreen(state, envelope, question)
            })
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)

        // 2026-11-15 owner D1: Settings is organized into calm named groups. Every safeguard
        // control keeps exactly ONE home (captions/titles come from SettingsSafeguardIndex);
        // navigations deep-link to the same screen the side-panel rows use.
        SettingsSection(title = "UnoOne status") {
            Text(
                if (isAgentEnabled) "UnoOne is enabled" else "UnoOne is disabled",
                style = MaterialTheme.typography.titleMedium,
                color = if (isAgentEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold
            )
            Text(
                if (isAgentEnabled) {
                    "Local chat and voice depend on installed models and permissions. You can pause UnoOne here."
                } else {
                    "Privacy confirmed: microphone, speech recognition, TTS, model inference, accessibility actions, browser automation and network activity are inactive."
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 8.dp)
            )
            Button(
                onClick = {
                    if (isAgentEnabled) showDisableConfirmation = true else viewModel.enableAgent()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isAgentEnabled) "Disable UnoOne" else "Enable UnoOne")
            }
        }

        Text(
            if (com.unoone.agent.distribution.DistributionPolicy.allowsDeviceAutomation(context))
                "Screen actions need Android Accessibility. You can revoke access in Android Settings."
            else "This version can prepare drafts. You review and send them in the destination app.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            modifier = Modifier.padding(top = 8.dp)
        )

        // ---- SAFETY & APPROVALS ------------------------------------------------------
        Spacer(modifier = Modifier.height(16.dp))
        SettingsSection(
            title = "Safety & approvals",
            // E2: long-press the section title to reveal the prototype level. Never shown by
            // long-press when the app is already in prototype mode (the option is then always
            // present so the user can switch back to Standard).
            onTitleLongPress = if (!developerBuild || securityLevel == SecurityLevel.OFF || prototypeRevealed) {
                null
            } else {
                {
                    prototypeRevealed = true
                    Toast.makeText(
                        context,
                        "Prototype level unlocked — it now appears in the safety list.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        ) {
            val levelLabel = when (securityLevel) {
                SecurityLevel.STANDARD -> "Standard — full safety"
                SecurityLevel.RELAXED -> "Relaxed — optional judge off"
                SecurityLevel.OFF -> "Legacy Off — development only"
            }
            DropdownPicker(
                label = SettingsSafeguardIndex.safetyLevel.title,
                selectedLabel = levelLabel,
                options = listOf(
                    SecurityLevel.STANDARD to "Standard — full safety",
                    SecurityLevel.RELAXED to "Relaxed — optional judge off"
                ) + if ((developerBuild && prototypeRevealed) || securityLevel == SecurityLevel.OFF) {
                    listOf(SecurityLevel.OFF to "Legacy Off — development only")
                } else {
                    emptyList()
                },
                onSelect = { level -> if (level != SecurityLevel.OFF || developerBuild) viewModel.setSecurityLevel(level) }
            )
            Text(
                when (securityLevel) {
                    SecurityLevel.STANDARD -> SettingsSafeguardIndex.safetyLevel.caption
                    SecurityLevel.RELAXED ->
                        "Optional judge off. Native blocks and sensitive-action confirmations still apply."
                    SecurityLevel.OFF ->
                        "Development only. Device safety blocks still apply — use Standard for normal use."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(top = 6.dp)
            )
            if (securityLevel == SecurityLevel.OFF) {
                Text(
                    "⚠ Legacy development setting active — switch back to Standard.",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(10.dp))
            // 2026-12-12 owner decision (single-owner local tool): a durable Full-autonomy switch.
            // Frees every routine single-confirm action; irreversible/money/data-loss tiers stay gated.
            val autonomyContext = LocalContext.current
            val autonomyState = remember { androidx.compose.runtime.mutableStateOf(
                com.unoone.agent.safety.OwnerAutonomy.enabled(autonomyContext)) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Full autonomy (this device)")
                Switch(checked = autonomyState.value, onCheckedChange = {
                    autonomyState.value = it
                    com.unoone.agent.safety.OwnerAutonomy.setEnabled(autonomyContext, it)
                })
            }
            Text(
                "Allow supported everyday actions to run without asking each time. Android permissions and safety checks still apply.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))
            val selfSupported = remember(autonomyContext) { com.unoone.agent.distribution.DistributionPolicy.allowsDeviceAutomation(autonomyContext) }
            if (selfSupported) {
                var selfNumber by remember { androidx.compose.runtime.mutableStateOf(
                    com.unoone.agent.safety.OwnerAutonomy.selfNumber(autonomyContext)) }
                var selfEnabled by remember { androidx.compose.runtime.mutableStateOf(
                    com.unoone.agent.safety.OwnerAutonomy.selfUpdatesEnabled(autonomyContext)) }
                var dueEnabled by remember(autonomyContext) { mutableStateOf(
                    com.unoone.agent.safety.OwnerAutonomy.dueConsent(autonomyContext) != null) }
                val connected by androidx.compose.runtime.produceState(false, autonomyContext) {
                    while (true) {
                        value = com.unoone.agent.accessibilitycontrol.UnoOneAccessibilityService.isEnabled()
                        kotlinx.coroutines.delay(1500)
                    }
                }
                val valid = com.unoone.agent.accessibilitycontrol.SelfRecipient.normalize(selfNumber) != null
                Text("WhatsApp · Message yourself", style = MaterialTheme.typography.titleMedium)
                Text(com.unoone.agent.life.SelfDigestWorker.SETUP_TEXT, style = MaterialTheme.typography.bodySmall)
                Text(if (connected) "Accessibility connected. Delivery still requires a matching self-chat."
                    else "Accessibility is disconnected. It lets UnoOne read screen content and operate other apps. Enable it only if you want this access.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                if (!connected) {
                    TextButton(onClick = {
                        runCatching { autonomyContext.startActivity(com.unoone.agent.PermissionManager.getAccessibilitySettingsIntent()) }
                            .onFailure { android.widget.Toast.makeText(autonomyContext, "Open Android Settings → Accessibility.", android.widget.Toast.LENGTH_LONG).show() }
                    }) { Text("Review Android Accessibility") }
                }
                OutlinedTextField(
                    value = selfNumber,
                    onValueChange = {
                        selfNumber = it
                        if (selfEnabled) com.unoone.agent.safety.OwnerAutonomy.setSelfUpdatesEnabled(autonomyContext, false)
                        selfEnabled = false
                        dueEnabled = false
                        if (it.isBlank()) com.unoone.agent.safety.OwnerAutonomy.setSelfNumber(autonomyContext, "")
                    },
                    label = { Text("My WhatsApp number") },
                    isError = selfNumber.isNotBlank() && !valid,
                    supportingText = { Text(if (valid) "Check that this is your own WhatsApp number."
                        else "Include your country code and 10–15 digits in total.") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-send my updates to myself", modifier = Modifier.weight(1f))
                    Switch(checked = selfEnabled,
                        enabled = selfEnabled || valid,
                        onCheckedChange = { approved ->
                            if (approved) com.unoone.agent.safety.OwnerAutonomy.setSelfNumber(autonomyContext, selfNumber)
                            com.unoone.agent.safety.OwnerAutonomy.setSelfUpdatesEnabled(autonomyContext, approved)
                            selfEnabled = com.unoone.agent.safety.OwnerAutonomy.selfUpdatesEnabled(autonomyContext)
                            if (!selfEnabled) dueEnabled = false
                        })
                }
                if (selfEnabled && !connected) {
                    Text("Preference saved. Delivery is paused until Accessibility connects.",
                        style = MaterialTheme.typography.bodySmall)
                }
                val testScope = androidx.compose.runtime.rememberCoroutineScope()
                var confirmTest by remember(selfNumber, selfEnabled) { mutableStateOf(false) }
                var testBusy by remember { mutableStateOf(false) }
                var testStatus by remember(selfNumber) { mutableStateOf<String?>(null) }
                val offlineOnly = com.unoone.agent.privacy.OfflineOnly.isOn(autonomyContext)
                if (offlineOnly) Text("Offline only is on. WhatsApp delivery is paused.", style = MaterialTheme.typography.bodySmall)
                if (selfEnabled) {
                    TextButton(enabled = connected && !offlineOnly && !testBusy && valid,
                        onClick = { confirmTest = true }) {
                        Text(if (testBusy) "Verifying self-chat…" else "Test my WhatsApp setup")
                    }
                    testStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                if (confirmTest && selfEnabled && valid) {
                    val number = com.unoone.agent.accessibilitycontrol.SelfRecipient.normalize(selfNumber).orEmpty()
                    val message = "UnoOne beta self-test"
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { confirmTest = false },
                        title = { Text("Send one test to yourself?") },
                        text = { Text("Open WhatsApp for the number ending in " + number.takeLast(4) +
                            " and send “" + message + "” once. Leave WhatsApp open and wait five seconds. UnoOne checks Message yourself and the exact draft, then presses Send for you.") },
                        confirmButton = {
                            TextButton(enabled = connected && !testBusy && !offlineOnly, onClick = {
                                confirmTest = false
                                if (!testBusy) {
                                    testBusy = true
                                    testStatus = null
                                    val app = autonomyContext.applicationContext
                                    testScope.launch {
                                        try {
                                            val result = com.unoone.agent.safety.SelfSendLane.send(app,
                                                com.unoone.agent.phonecontrol.PhoneControl(app), number, message)
                                            testStatus = when (result) {
                                                is com.unoone.agent.core.model.Result.Success -> result.data
                                                is com.unoone.agent.core.model.Result.Error -> result.message
                                            }
                                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                                            throw cancel
                                        } catch (_: Exception) {
                                            testStatus = "Could not verify the result. Check WhatsApp before retrying."
                                        } finally { testBusy = false }
                                    }
                                }
                            }) { Text("Send one test") }
                        },
                        dismissButton = { TextButton(onClick = { confirmTest = false }) { Text("Cancel") } }
                    )
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(com.unoone.agent.life.DueReminderWorker.LABEL, Modifier.weight(1f))
                    Switch(checked = selfEnabled && dueEnabled, enabled = selfEnabled,
                        onCheckedChange = {
                            com.unoone.agent.safety.OwnerAutonomy.setDueUpdates(autonomyContext, it)
                            dueEnabled = com.unoone.agent.safety.OwnerAutonomy.dueConsent(autonomyContext) != null
                        })
                }
                Text(com.unoone.agent.life.DueReminderWorker.DISCLOSURE, style = MaterialTheme.typography.bodySmall)
            }
            if (!selfSupported) Text(
                "WhatsApp uses manual drafts. For automatic reminders, open Reminders and turn on notifications.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(10.dp))
            Button(onClick = onNavigateToAudit, modifier = Modifier.fillMaxWidth()) {
                Text(SettingsSafeguardIndex.auditLog.title)
            }
            Text(
                SettingsSafeguardIndex.auditLog.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // ---- SECURITY & VAULT ---------------------------------------------------------
        Spacer(modifier = Modifier.height(16.dp))
        val vaultState by com.unoone.agent.vaultbridge.LocalVaultSetup.state.collectAsState()
        SettingsSection(title = "Security & vault") {
            Button(onClick = onOpenVault, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Local file vault — " + com.unoone.agent.vaultbridge.LocalVaultWording.short(vaultState)
                )
            }
            Text(
                SettingsSafeguardIndex.vault.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // ---- PERMISSIONS & APPS ---------------------------------------------------------
        Spacer(modifier = Modifier.height(16.dp))
        SettingsSection(title = "Permissions & apps") {
            var phoneSetup by remember { androidx.compose.runtime.mutableStateOf(false) }
            TextButton(onClick = { phoneSetup = !phoneSetup }) { Text(if (phoneSetup) "Hide phone setup" else "Phone setup · optional access") }
            if (phoneSetup) {
                fun openSetting(intent: android.content.Intent) {
                    runCatching { context.startActivity(intent) }.onFailure {
                        android.widget.Toast.makeText(context, "Open UnoOne in your phone’s app settings.", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
                Text("Start by typing or tapping Talk. Microphone and camera access are requested when needed. Notifications let reminders appear when you leave UnoOne.")
                TextButton(onClick = { openSetting(com.unoone.agent.PermissionManager.getAppSettingsIntent(context)) }) { Text("App permissions and notifications") }
                TextButton(onClick = { openSetting(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)) }) { Text("Reminder notifications") }
                Text("Automatic model loading requires Android’s battery exemption. It may increase battery use. On Xiaomi, app battery settings and Android’s exemption can differ. Background start can help scheduled checks.")
                TextButton(onClick = { openSetting(com.unoone.agent.PermissionManager.getBatteryOptimizationIntent(context)) }) { Text("Battery optimization") }
                com.unoone.agent.PermissionManager.getAutostartIntent(context)?.let { target ->
                    TextButton(onClick = { openSetting(target) }) { Text("Allow background start") }
                }
                // 2026-12-27 universality: say what THIS phone calls it (MIUI, One UI, ColorOS, …).
                Text(
                    com.unoone.agent.PermissionManager.vendorGuidance(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
                if (com.unoone.agent.distribution.DistributionPolicy.allowsDeviceAutomation(context)) {
                    TextButton(onClick = { openSetting(com.unoone.agent.PermissionManager.getAccessibilitySettingsIntent()) }) { Text("Accessibility for screen checks") }
                }
            }
            Button(onClick = onNavigateToAppManager, modifier = Modifier.fillMaxWidth()) {
                Text(SettingsSafeguardIndex.yourApps.title)
            }
            Text(
                SettingsSafeguardIndex.yourApps.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(10.dp))
            // Offline only (owner Round 3): the one switch that keeps UnoOne from going online at all.
            run {
                val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
                var offlineOnly by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(com.unoone.agent.privacy.OfflineOnly.isOn(appContext))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(com.unoone.agent.privacy.OfflineOnly.TITLE, modifier = Modifier.weight(1f))
                    Switch(checked = offlineOnly, onCheckedChange = { on ->
                        com.unoone.agent.privacy.OfflineOnly.set(appContext, on); offlineOnly = on
                    })
                }
                Text(
                    com.unoone.agent.privacy.OfflineOnly.CAPTION + " Searches open Google in Chrome. Chrome may remember them. News uses Google News.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                    modifier = Modifier.padding(top = 4.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(10.dp))
            }
            run {
                val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
                var voiceLock by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.unoone.agent.privacy.VoiceLock.isOn(appContext)) }
                var cards by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.unoone.agent.notifications.MessageCards.isOn(appContext)) }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(com.unoone.agent.privacy.VoiceLock.TITLE, modifier = Modifier.weight(1f))
                    Switch(checked = voiceLock, onCheckedChange = { on -> com.unoone.agent.privacy.VoiceLock.set(appContext, on); voiceLock = on })
                }
                Text(com.unoone.agent.privacy.VoiceLock.CAPTION, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), modifier = Modifier.padding(top = 4.dp))
                Spacer(modifier = Modifier.height(10.dp)); HorizontalDivider(); Spacer(modifier = Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(com.unoone.agent.notifications.MessageCardPolicy.TITLE, modifier = Modifier.weight(1f))
                    Switch(checked = cards, onCheckedChange = { on -> com.unoone.agent.notifications.MessageCards.set(appContext, on); cards = on })
                }
                Text(com.unoone.agent.notifications.MessageCardPolicy.CAPTION, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f), modifier = Modifier.padding(top = 4.dp))
                Spacer(modifier = Modifier.height(10.dp)); HorizontalDivider(); Spacer(modifier = Modifier.height(10.dp))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(SettingsSafeguardIndex.startOnBoot.title, modifier = Modifier.weight(1f))
                Switch(checked = autoStartEnabled, onCheckedChange = viewModel::setAutoStart)
            }
            Text(
                SettingsSafeguardIndex.startOnBoot.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // ---- PRIVACY & ONLINE SERVICES ---------------------------------------------------
        Spacer(modifier = Modifier.height(16.dp))
        SettingsSection(title = "Privacy & online services") {
            Button(onClick = onNavigateToPrivacy, modifier = Modifier.fillMaxWidth()) {
                Text(SettingsSafeguardIndex.privacySettings.title)
            }
            Text(
                SettingsSafeguardIndex.privacySettings.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // ---- APPEARANCE & VOICE -----------------------------------------------------------
        Spacer(modifier = Modifier.height(16.dp))
        SettingsSection(title = "Appearance & voice") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(SettingsSafeguardIndex.darkMode.title)
                Switch(
                    checked = darkMode,
                    onCheckedChange = { enabled ->
                        viewModel.setDarkMode(enabled)
                        AppCompatDelegate.setDefaultNightMode(
                            if (enabled) AppCompatDelegate.MODE_NIGHT_YES
                            else AppCompatDelegate.MODE_NIGHT_NO
                        )
                    }
                )
            }
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))
            val micOptions = com.unoone.agent.ui.chat.MicrophoneOptions
            var inputLocale by remember { mutableStateOf(micOptions.locale(context).orEmpty()) }
            var reviewInput by remember { mutableStateOf(micOptions.review(context)) }
            val locales = com.unoone.agent.voice.VoiceVocabulary.locales
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                DropdownPicker(
                    label = "Microphone",
                    selectedLabel = locales.getValue(inputLocale),
                    options = locales.toList(),
                    onSelect = { micOptions.setLocale(context, it); inputLocale = it }
                )
                Text("Choose an English region to use Android’s on-device recognizer for the mic button. It needs a supported offline language on this phone. Choose UnoOne offline to return to your voice pack. Hey Uno uses its own pack.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Review voice before sending", Modifier.weight(1f))
                Switch(checked = reviewInput, onCheckedChange = {
                    micOptions.setReview(context, it)
                    reviewInput = it
                }, modifier = Modifier.semantics { contentDescription = "Review voice before sending" })
            }
            Text("For the mic button, edit the transcript first. Stop and active approval prompts keep their usual behavior.",
                style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            val langLabel = VoiceLanguage.SUPPORTED.firstOrNull { it.code == voiceLanguage }?.display
                ?: VoiceLanguage.displayName(voiceLanguage)
            DropdownPicker(
                label = SettingsSafeguardIndex.replyVoice.title,
                selectedLabel = langLabel,
                options = VoiceLanguage.SUPPORTED.map { it.code to it.display },
                onSelect = { code -> viewModel.setVoiceLanguage(code) }
            )
            Text(
                SettingsSafeguardIndex.replyVoice.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            // 2026-12-12 owner UX directive: the voice path must be one tap for a lay user, not a
            // hunt through Advanced. English is the default language; the brain auto-loads; additional
            // language packs are installed only when this one screen says so.
            Button(onClick = onNavigateToLanguagePacks, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Language, contentDescription = null)
                Text("Manage offline languages", Modifier.padding(start = 6.dp))
            }
            ManageButton("Test hearing and speech", Icons.Default.Mic, onNavigateToVoiceTest)
        }

        // ---- DATA & BACKUP -----------------------------------------------------------------
        Spacer(modifier = Modifier.height(16.dp))
        SettingsSection(title = "Data & backup") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Local storage usage")
                Text("$storageUsageMb MB", fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = { showClearConfirmation = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Clear Local Logs")
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = { viewModel.exportLogs(context) }, modifier = Modifier.fillMaxWidth()) {
                Text("Export Logs")
            }
            Text(
                SettingsSafeguardIndex.storage.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // ---- YOUR DAY: the push morning-brief window (owner request 2026-11-26) ----
        // Loads the stored window from the assistant runtime row and writes it back through
        // AssistantSweepEngine.setBriefWindow, which preserves every other runtime field
        // (WhatsApp cursor, digest marks, sweep counters). Defaults: 07:00-12:00.
        Spacer(modifier = Modifier.height(16.dp))
        SettingsSection(title = "Your day (morning brief)") {
            val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            var briefFrom by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(7) }
            var briefUntil by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(12) }
            var briefNote by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                runCatching {
                    val db = com.unoone.agent.di.DatabaseProvider.getDatabase(appCtx)
                    val p = com.unoone.agent.assistant.AssistantPrefs.decode(
                        db.assistantRuntimeDao().get()?.prefsJson)
                    briefFrom = p.briefFromHour
                    briefUntil = p.briefUntilHour
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Morning brief window", modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.TextButton(onClick = {
                        if (briefUntil > briefFrom + 1) briefUntil -= 1
                    }) { Text(" − ") }
                    Text(
                        "%02d:00 until %02d:00".format(briefFrom.coerceIn(0, 23), briefUntil.coerceIn(1, 24)),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    androidx.compose.material3.TextButton(onClick = {
                        if (briefUntil < 24) briefUntil += 1
                    }) { Text(" + ") }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Start hour", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.TextButton(onClick = {
                        if (briefFrom > 0) briefFrom -= 1
                    }) { Text(" − ") }
                    Text("%02d:00".format(briefFrom.coerceIn(0, 23)), style = MaterialTheme.typography.bodyMedium)
                    androidx.compose.material3.TextButton(onClick = {
                        if (briefFrom < briefUntil - 1) briefFrom += 1
                    }) { Text(" + ") }
                }
            }
            Text(
                "The once-a-day \"Your day\" push arrives only inside this local-time window. " +
                    "Quiet hours still silence it; it stays once per day and never pushes when empty.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                modifier = Modifier.padding(top = 4.dp)
            )
            androidx.compose.material3.TextButton(onClick = {
                scope.launch {
                    val ok = com.unoone.agent.assistant.AssistantSweepEngine.setBriefWindow(
                        com.unoone.agent.di.DatabaseProvider.getDatabase(appCtx),
                        briefFrom.coerceIn(0, 23), briefUntil.coerceIn(1, 24))
                    briefNote = if (ok)
                        "Saved — from %02d:00 until %02d:00.".format(briefFrom, briefUntil)
                    else "Invalid window: the end hour must be after the start hour."
                }
            }) { Text("Save window") }
            if (briefNote.isNotEmpty()) {
                Text(briefNote, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        // Advanced holds only tuning and development surfaces now — every safeguard has a named
        // group above, and nothing here is required for daily use.
        SettingsSection(title = "Advanced") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (advancedOpen) "Advanced options" else "Diagnostics, timing and models",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                TextButton(onClick = { advancedOpen = !advancedOpen },
                    modifier = Modifier.semantics {
                        contentDescription = if (advancedOpen) "Hide advanced settings"
                        else "Show advanced settings. Nothing here is required for daily use."
                    }) {
                    Text(if (advancedOpen) "Hide" else "Show")
                }
            }
            if (advancedOpen) {
                var reader by remember { androidx.compose.runtime.mutableStateOf(com.unoone.agent.privacy.OfflineOnly.readerEnabled(context)) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Optional in-app research reader", Modifier.weight(1f))
                    Switch(checked = reader, onCheckedChange = {
                        com.unoone.agent.privacy.OfflineOnly.setReader(context, it)
                        reader = com.unoone.agent.privacy.OfflineOnly.readerEnabled(context)
                    })
                }
                Text("On by default. “Who is” and “Who was” can send a name to Wikipedia, including a personal name. The reader can also use DuckDuckGo and public pages. Turn this off to stop automatic name lookups. Explicit research uses Google News and Wikipedia. Offline only blocks web requests.", style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onNavigateToLatency) { Text("Latency diagnostics and listening cue") }
                SettingsSection(title = "Developer (opt-in)") {
                    Button(onClick = { showDiagnostics = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Open runtime and screen diagnostics")
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                SettingsSection(title = "Manage") {
                    ManageButton("Model Status & Install", Icons.Default.Memory, onNavigateToModels)
                    ManageButton("Offline Languages", Icons.Default.Language, onNavigateToLanguagePacks)
                    
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            "UnoOne V3 development alpha · Not device-qualified",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
        )
    }

    if (showClearConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearConfirmation = false },
            title = { Text("Clear All Logs?") },
            text = { Text("This permanently deletes local action logs and cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearLogs()
                        showClearConfirmation = false
                        Toast.makeText(context, "Logs cleared", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmation = false }) { Text("Cancel") }
            }
        )
    }

    if (showDisableConfirmation) {
        AlertDialog(
            onDismissRequest = { showDisableConfirmation = false },
            title = { Text("Disable UnoOne?") },
            text = {
                Text("All listening, speech, inference, camera reading, browser automation and pending agent work will stop immediately.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.disableAgent()
                        showDisableConfirmation = false
                    }
                ) { Text("Disable", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDisableConfirmation = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ManageButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = label)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
    Spacer(modifier = Modifier.height(8.dp))
}

/** Compact label and dropdown picker used by security-level and voice-language settings. */
@Composable
private fun <T> DropdownPicker(
    label: String,
    selectedLabel: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontWeight = FontWeight.Medium)
        Box {
            Row(
                modifier = Modifier.clickable { expanded = true },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(selectedLabel, style = MaterialTheme.typography.bodyMedium)
                Icon(Icons.Default.ArrowDropDown, contentDescription = label)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (value, display) ->
                    DropdownMenuItem(
                        text = { Text(display) },
                        onClick = {
                            onSelect(value)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SettingsSection(
    title: String,
    action: @Composable (() -> Unit)? = null,
    onTitleLongPress: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = if (onTitleLongPress != null) {
                        Modifier.combinedClickable(onClick = {}, onLongClick = onTitleLongPress)
                    } else {
                        Modifier
                    }
                )
                action?.invoke()
            }
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

