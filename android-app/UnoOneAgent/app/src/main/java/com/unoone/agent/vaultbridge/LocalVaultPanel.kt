package com.unoone.agent.vaultbridge

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** The vault's status. There is nothing to choose or type: it is made by itself and opens with the phone's own lock. */
@Composable
fun LocalVaultPanel() {
    val context = LocalContext.current
    val state by LocalVaultSetup.state.collectAsState()
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        LocalVaultSetup.refresh(context)
        // 2026-11-15 owner D1: rows in the side panel / Settings open this same dialog instead of
        // a duplicate vault surface. The count starts at 0, so the initial emission is a no-op.
        LocalVaultSetup.panelOpenRequests.collect { requests -> if (requests > 0) showing = true }
    }
    // A healthy, open vault takes no room on the screen; the strip appears only when there is something to know.
    if (LocalVaultWording.quiet(state) && !showing) return
    if (!LocalVaultWording.quiet(state)) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(LocalVaultWording.status(state), Modifier.weight(1f).padding(top = 12.dp, end = 8.dp))
        TextButton(onClick = { showing = true; LocalVaultSetup.refresh(context) }) { Text("Local vault") }
    }
    if (!showing) return
    AlertDialog(
        onDismissRequest = { showing = false; if (state.replacedNotice && state.unlocked) LocalVaultSetup.acknowledgeReplaced(context) },
        title = { Text("This phone's encrypted vault") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(LocalVaultWording.EXPLAIN)
                Spacer(Modifier.height(8.dp))
                Text(state.message ?: LocalVaultWording.status(state))
            }
        },
        confirmButton = {
            TextButton(onClick = { showing = false; if (state.replacedNotice && state.unlocked) LocalVaultSetup.acknowledgeReplaced(context) }) { Text("Done") }
        },
    )
}

/** Every vault state in words; each one is true to the state it names. */
object LocalVaultWording {
    const val EXPLAIN = "UnoOne has no password of its own. The vault is made on this phone and opens and locks with the phone's own screen lock. UnoOne never locks it by itself."

    /** True when the vault is simply open and has nothing to tell the owner. */
    fun quiet(state: LocalVaultSetup.State): Boolean = status(state) == "Vault open"

    /** The same state for a Settings row. */
    fun short(state: LocalVaultSetup.State): String = status(state).removePrefix("Vault: ").removePrefix("Vault ")

    fun status(state: LocalVaultSetup.State): String = when {
        state.unlocked && state.message == LocalVaultSetup.PAUSED -> "Vault open · not copying"
        state.unlocked && state.replacedNotice -> "Vault open · earlier vault replaced — tap Local vault"
        state.unlocked && state.noScreenLock -> "Vault open · this phone has no screen lock"
        state.unlocked -> "Vault open"
        state.busy || !state.checked -> "Vault: opening…"
        state.message == LocalVaultSetup.RECOVERY -> "Vault needs attention · tap Local vault"
        state.replacedNotice -> "Vault closed · earlier vault deleted — tap Local vault"
        !state.exists -> "Vault: not made yet"
        else -> "Vault closed"
    }
}
