package com.unoone.agent.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.unoone.agent.brain.BrainSelfTestResult
import com.unoone.agent.core.model.BrainCapability
import com.unoone.agent.core.model.BrainModelRegistry
import com.unoone.agent.ui.theme.DoneGreen
import com.unoone.agent.ui.theme.FailedRed
import com.unoone.agent.ui.viewmodel.ModelStatusViewModel

/** Model health, installation and selected-brain qualification screen. */
@Composable
fun ModelStatusScreen(viewModel: ModelStatusViewModel, onBack: () -> Unit) {
    val rows by viewModel.rows.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val storageUsageMb by viewModel.storageUsageMb.collectAsState()
    val resultMessage by viewModel.resultMessage.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val profiles by viewModel.profiles.collectAsState()
    val brainStatus by viewModel.brainStatus.collectAsState()
    val selfTest by viewModel.selfTest.collectAsState()
    val brainBusy by viewModel.brainBusy.collectAsState()
    val verifying by viewModel.verifying.collectAsState()
    val pendingExperimentalSelection by viewModel.pendingExperimentalSelection.collectAsState()
    pendingExperimentalSelection?.let { selectedId ->
        // Consent copy comes from the profile contract, so a new experimental brain needs no UI edit.
        val spec = BrainModelRegistry.byManifestId(selectedId)
        val selectedName = spec?.displayName
            ?: profiles.firstOrNull { it.manifestId == selectedId }?.displayName ?: selectedId
        AlertDialog(
            onDismissRequest = viewModel::dismissExperimentalSelection,
            title = { Text("Opt in to experimental $selectedName?") },
            text = { Text((spec?.description ?: "This profile is experimental.") +
                "\n\nOpting in selects it as the resident brain; only one model is resident at once. Other profiles remain installed. There is no automatic fallback, and this consent is not screenshot approval.") },
            confirmButton = { Button(onClick = viewModel::confirmExperimentalSelection) { Text("Opt in and select") } },
            dismissButton = { TextButton(onClick = viewModel::dismissExperimentalSelection) { Text("Cancel") } }
        )
    }
    val pendingMeteredInstall by viewModel.pendingMeteredInstall.collectAsState()
    val activation by viewModel.activation.collectAsState()

    pendingMeteredInstall?.let { modelId ->
        AlertDialog(
            onDismissRequest = viewModel::dismissMeteredInstall,
            title = { Text("Use mobile data?") },
            text = {
                Text("$modelId is a large offline model. Wi-Fi is recommended. Continue on this metered connection only if you approve the data use.")
            },
            confirmButton = {
                Button(onClick = viewModel::confirmMeteredInstall) { Text("Use mobile data") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissMeteredInstall) { Text("Wait for Wi-Fi") }
            }
        )
    }

    LaunchedEffect(resultMessage) {
        val msg = resultMessage
        // Failures stay until dismissed by the next user action (a download tap clears them);
        // transient successes still auto-clear.
        if (msg != null && !msg.startsWith("Install failed") && !msg.startsWith("Device Check denied")) {
            kotlinx.coroutines.delay(3500)
            viewModel.consumeResultMessage()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to settings")
            }
            Text(
                text = "Local Models",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp)
            )
            Spacer(modifier = Modifier.weight(1f))
            IconButton(onClick = viewModel::refresh, enabled = !busy && !brainBusy) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
            }
        }

        Text(
            text = "Storage used: $storageUsageMb MB",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
        )
        Spacer(modifier = Modifier.height(12.dp))

        resultMessage?.let { message ->
            Text(
                text = message,
                color = if (message.contains("failed", ignoreCase = true)) FailedRed else DoneGreen,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }

        progress?.let { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(item.message, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { item.percent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(onClick = viewModel::cancelInstall) { Text("Cancel download") }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        activation?.let { state ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val phases = listOf("Download", "Staged", "Verifying", "Active")
                    val reached = when (state.phase) {
                        com.unoone.agent.model.StagedActivation.Phase.STAGED -> 1
                        com.unoone.agent.model.StagedActivation.Phase.VERIFYING -> 2
                        com.unoone.agent.model.StagedActivation.Phase.ACTIVE -> 3
                        com.unoone.agent.model.StagedActivation.Phase.FAILED -> 2
                    }
                    Text("${state.modelId}: " + phases.mapIndexed { i, name ->
                        if (i < reached || (i == reached && state.phase != com.unoone.agent.model.StagedActivation.Phase.FAILED)) "✓ $name" else name
                    }.joinToString(" → "), fontWeight = FontWeight.SemiBold)
                    if (state.phase == com.unoone.agent.model.StagedActivation.Phase.FAILED) {
                        Text("Activation failed — previous active model retained.", color = FailedRed)
                    }
                    Text(state.detail, style = MaterialTheme.typography.bodySmall)
                    if (state.phase == com.unoone.agent.model.StagedActivation.Phase.VERIFYING) {
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        TextButton(onClick = viewModel::dismissActivation) { Text("Dismiss") }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        Text("Planning profile", style = MaterialTheme.typography.titleMedium)
        Text("E2B (Gemma 4) is the default planner. GUI-Owl is an independently experimental, opt-in alternative brain — you can switch between the two at any time; only one model is resident at once. Selecting or downloading never deletes other profiles.",
            style = MaterialTheme.typography.bodySmall)
        Text(
            text = "Resident brain: " + (profiles.firstOrNull { it.isLoaded }
                ?.let { "${it.displayName} — ${it.backend}" } ?: "none loaded"),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold
        )
        profiles.forEach { profile ->
            val selected = profile.manifestId == brainStatus?.manifestId
            OutlinedButton(
                onClick = { viewModel.selectBrain(profile.manifestId) },
                enabled = !selected && !brainBusy && !verifying && !busy
            ) {
                Text("${if (selected) "Selected: " else "Select "}${profile.displayName} — ${if (profile.installed) "installed" else "not installed"}")
            }
        }
        if (brainStatus?.installed == false) {
            Text("Selected profile is not installed or failed integrity verification. Use Install on its card below, or explicitly select an installed profile above. No automatic fallback.",
                style = MaterialTheme.typography.bodySmall)
        }
        Spacer(modifier = Modifier.height(12.dp))
        brainStatus?.let { brain ->
            BrainCard(
                row = brain,
                selfTest = selfTest,
                busy = brainBusy || verifying,
                verifying = verifying,
                onLoad = viewModel::loadBrain,
                onSelfTest = viewModel::runBrainSelfTest,
                onVerify = viewModel::verifyBrainArtifact,
                onInstall = { viewModel.installModel(brain.manifestId) }
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Advanced Model Diagnostics",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Technical artifacts are shown here for installation, repair and integrity checks. Use Offline Languages to install or activate speech packs.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
        )
        Spacer(modifier = Modifier.height(8.dp))

        if (rows.isEmpty()) {
            Text("No models declared in the bundled manifest.")
        } else {
            rows.forEach { row ->
                ModelRowCard(row, busy || brainBusy, viewModel::installModel, viewModel::uninstallModel, viewModel::activateStaged)
            }
        }
    }
}

private fun capabilityLabel(capability: BrainCapability): String = when (capability) {
    BrainCapability.CHAT -> "Chat"
    BrainCapability.TOOL_PLANNING -> "Tool planning"
    BrainCapability.DRAFTING -> "Drafting"
    BrainCapability.VISION -> "Vision"
    BrainCapability.DEVICE_CONTROL -> "Device control"
}

@Composable
private fun BrainCard(
    row: ModelStatusViewModel.BrainStatusRow,
    selfTest: BrainSelfTestResult?,
    busy: Boolean,
    verifying: Boolean,
    onLoad: () -> Unit,
    onSelfTest: () -> Unit,
    onVerify: () -> Unit,
    onInstall: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            val spec = BrainModelRegistry.byManifestId(row.manifestId)
            Text("UnoOne Brain", style = MaterialTheme.typography.labelLarge)
            Text(row.displayName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(row.description, style = MaterialTheme.typography.bodySmall)
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            DetailLine("Runtime", row.runtime)
            DetailLine("Artifact set", row.artifactSummary)
            DetailLine("Runtime status", row.runtimeStatus)
            DetailLine(
                "Capabilities",
                spec?.capabilities?.sortedBy { it.ordinal }
                    ?.joinToString(" · ") { capabilityLabel(it) } ?: "Unknown"
            )
            DetailLine(
                "Vision",
                when {
                    spec?.supports(BrainCapability.VISION) != true -> "Not supported by this profile"
                    row.isLoaded -> "Available — image runtime loaded"
                    else -> "Supported by this profile; load it to use"
                }
            )
            DetailLine("Installed", if (row.installed) "Yes" else "No")
            DetailLine(
                "Evidence",
                when {
                    row.installed && row.isDeviceVerified -> "Qualified — signed physical-device record"
                    row.installed -> row.evidenceLabel
                    else -> "Unknown — not installed"
                }
            )
            if (row.lastReceipt.isNotBlank()) DetailLine("Last native receipt", row.lastReceipt)
            DetailLine(
                "Memory gate",
                "${row.minimumRamMb} MB minimum · ${row.recommendedRamMb} MB recommended (policy, not measured qualification)"
            )
            DetailLine(
                "Loaded",
                when {
                    row.isLoaded -> "Yes — ${row.backend}"
                    row.installed -> "No"
                    else -> "No (artifact not installed)"
                }
            )
            if (row.lastLoadError.isNotBlank()) DetailLine("Last load error", row.lastLoadError)

            selfTest?.takeIf { it.manifestId == row.manifestId }?.let { result ->
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                DetailLine(
                    "Self-test",
                    when {
                        spec?.supports(BrainCapability.DEVICE_CONTROL) == true -> result.message
                        !result.installed -> "Artifact not installed"
                        !result.loaded -> "Load failed: ${result.loadError}"
                        result.toolAccepted -> "Passed on ${result.backend} in ${result.elapsedMs} ms · ${result.probes.size} checks"
                        else -> result.probes.filterNot { it.passed }.joinToString("\n") { probe ->
                            "${probe.id} failed · expected ${probe.expectedTool}, got " +
                                (probe.actualTool ?: "no proposal") +
                                if (probe.actualTool == probe.expectedTool) " with unexpected arguments" else ""
                        }.ifEmpty { "Loaded, but the active model or backend changed. Retry the check." }
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.height(24.dp), strokeWidth = 2.dp)
                    Text(if (verifying) "Hashing the complete artifact…" else "Working…")
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onLoad, enabled = row.installed) { Text("Load Brain") }
                        Button(onClick = onSelfTest, enabled = row.installed) { Text(if (spec?.supports(BrainCapability.DEVICE_CONTROL) == true) "Run Screen-Engine Self-Test" else "Run Self-Test") }
                    }
                    OutlinedButton(onClick = onVerify, enabled = row.installed) {
                        Text("Verify complete SHA-256")
                    }
                    if (!row.installed) {
                        OutlinedButton(onClick = onInstall) { Text("Download " + row.displayName) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelRowCard(
    row: ModelStatusViewModel.ModelRow,
    busy: Boolean,
    onInstall: (String) -> Unit,
    onUninstall: (String) -> Unit,
    onActivate: (String) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(row.id, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        row.folder,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                }
                Icon(
                    imageVector = if (row.healthy) Icons.Default.CheckCircle else Icons.Default.Error,
                    contentDescription = if (row.healthy) "Healthy" else "Missing or unhealthy",
                    tint = if (row.healthy) DoneGreen else FailedRed
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            DetailLine("Type", row.type.uppercase())
            DetailLine("Version", row.version.ifBlank { "—" })
            DetailLine("Language", row.language)
            DetailLine(
                "Status",
                when {
                    row.verified -> "Present and hash-verified"
                    row.healthy -> "Present but not hash-verified"
                    row.present -> "Present; repair required"
                    else -> "Not installed"
                }
            )
            DetailLine("Size", if (row.sizeMb > 0) "${row.sizeMb} MB" else "—")
            DetailLine("Backend", row.backend)
            DetailLine("Minimum RAM", if (row.minRamMb > 0) "${row.minRamMb} MB" else "—")
            DetailLine("SHA-256", row.sha256Preview, mono = true)
            DetailLine("Evidence", row.evidenceLabel)
            if (row.staged) DetailLine("Bundle", "Staged — not yet Active (previous bundle still routed)")
            if (!row.verified) DetailLine("Health", row.healthMessage)

            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.height(24.dp), strokeWidth = 2.dp)
                } else if (!row.healthy) {
                    Button(onClick = { onInstall(row.id) }) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null)
                        Text(if (row.present) "Repair" else "Install", modifier = Modifier.padding(start = 6.dp))
                    }
                }
                if (row.staged && !busy) {
                    Button(onClick = { onActivate(row.id) }) {
                        Text("Verify & activate")
                    }
                }
                if (row.present && !busy) {
                    OutlinedButton(onClick = { onUninstall(row.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Text("Uninstall", modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String, mono: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            modifier = Modifier.weight(0.35f)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.weight(0.65f)
        )
    }
}

/** One approval surface for SmartDeploy, chat and manual model management. */
@Composable
internal fun ModelConsentDialog(viewModel: ModelStatusViewModel) {
    val pending by viewModel.pendingDeviceCheck.collectAsState()
    val check = pending ?: return
    val loading = viewModel.pendingLoadCheck
    val gate = if (loading) check.physicalPreview else check.downloadPreview
    AlertDialog(
        onDismissRequest = viewModel::dismissDeviceCheck,
        title = { Text(if (loading) "Review local model startup" else "Review model download") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(check.profile.modelId, style = MaterialTheme.typography.titleSmall)
                Text(if (loading) "Use the copy on this phone. Startup checks memory and runs a short local test."
                    else "Download to this phone. The model needs a separate startup check before use.")
                Text("Approval lasts up to 24 hours for this profile and its storage limits. Model terms still apply.")
                if (!gate.allowed) Text(com.unoone.agent.ui.viewmodel.setupGuidance(gate.reason).message)
                Text(check.summary(), modifier = Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = viewModel::confirmDeviceCheck, enabled = gate.allowed) {
                Text(if (loading) "Approve startup" else "Approve download")
            }
        },
        dismissButton = { TextButton(onClick = viewModel::dismissDeviceCheck) { Text("Pause") } }
    )
}
