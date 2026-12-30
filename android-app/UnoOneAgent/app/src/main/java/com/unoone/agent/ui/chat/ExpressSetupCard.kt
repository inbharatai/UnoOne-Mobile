package com.unoone.agent.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.unoone.agent.ui.viewmodel.ModelStatusViewModel

/**
 * Express setup: the whole model lane as one honest card. Idle → one tap ("Set up
 * automatically") collects the single explicit consent, then the card walks through
 * checking → downloading (live percent) → sealing → activating, reusing the exact
 * admission, serialization and receipt machinery the Models screen drives manually.
 * After a deliberate Cancel or a failure, the card resumes the retained .part on the
 * next tap — it never auto-restarts by itself.
 */
@Composable
fun ExpressSetupCard(
    express: ModelStatusViewModel.ExpressState?,
    modelId: String,
    onExpress: (String) -> Unit,
    onConfirmMetered: () -> Unit,
    onDismiss: () -> Unit
) {
    val state = express ?: return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            when {
                // Idle offer lives in ChatScreen's NO_MODEL branch; every state here flows.
                state.running -> {
                    Text("SmartDeploy · Gemma 4 E2B", style = MaterialTheme.typography.titleSmall)
                    Text(
                        state.phase,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (state.percent > 0) {
                        LinearProgressIndicator(
                            progress = { state.percent / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .semantics {
                                    contentDescription = "Model download progress: ${state.percent} percent"
                                },
                        )
                        Text("${state.percent}%", style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(top = 2.dp))
                    }
                }
                state.meteredAsk -> {
                    Text("Confirm model download", style = MaterialTheme.typography.titleSmall)
                    Text(state.phase, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp))
                    Row(
                        modifier = Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = onConfirmMetered) {
                            Text("Transfer on mobile data")
                        }
                        TextButton(onClick = onDismiss) { Text("Wait for Wi-Fi") }
                    }
                }
                state.done -> {
                    Text(state.phase, style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = onDismiss, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Done")
                    }
                }
                state.failed -> {
                    Text(if (state.incompatible) "Automatic setup unavailable" else "Setup needs one more step",
                        style = MaterialTheme.typography.titleSmall)
                    Text(state.phase, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp))
                    Row(
                        modifier = Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!state.incompatible) Button(onClick = { onExpress(modelId) }) {
                            Text(if (state.phase.contains("fail", ignoreCase = true) ||
                                state.phase.contains("cancel", ignoreCase = true))
                                "Resume setup" else "Try again")
                        }
                        TextButton(onClick = onDismiss) { Text(if (state.incompatible) "Dismiss" else "Later") }
                    }
                }
            }
        }
    }
}

/** Idle offer card: shown while no local brain is installed and express has not started. */
@Composable
fun ExpressSetupIdleCard(
    modelId: String,
    onExpress: (String) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("SmartDeploy · Gemma 4 E2B", style = MaterialTheme.typography.titleSmall)
            Text(
                "Check this phone, download Gemma 4 E2B (2.59 GB) from Hugging Face, verify it and start it on this device. Use Wi-Fi.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { onExpress(modelId) },
                    modifier = Modifier.semantics {
                        contentDescription = "Set up the UnoOne brain automatically. Detects device, downloads once, activates."
                    },
                ) { Text("Set up automatically") }
            }
        }
    }
}