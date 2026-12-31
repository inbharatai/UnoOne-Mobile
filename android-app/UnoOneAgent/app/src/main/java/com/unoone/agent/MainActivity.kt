package com.unoone.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.compose.rememberNavController
import com.unoone.agent.accessibilitycontrol.UnoOneAccessibilityService
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.di.DatabaseProvider
import kotlinx.coroutines.launch
import com.unoone.agent.ui.navigation.UnoOneNavHost
import com.unoone.agent.ui.theme.UnoOneTheme
import com.unoone.agent.ui.viewmodel.AgentViewModel
import com.unoone.agent.ui.viewmodel.AuditViewerViewModel
import com.unoone.agent.ui.viewmodel.LanguagePacksViewModel
import com.unoone.agent.ui.viewmodel.LogsViewModel
import com.unoone.agent.ui.viewmodel.ModelStatusViewModel
import com.unoone.agent.ui.viewmodel.NotesViewModel
import com.unoone.agent.ui.viewmodel.PrivacySettingsViewModel
import com.unoone.agent.ui.viewmodel.SettingsViewModel
import com.unoone.agent.ui.viewmodel.SkillsViewModel
import com.unoone.agent.ui.viewmodel.VoiceTestViewModel

class MainActivity : AppCompatActivity() {

    private lateinit var agentOrchestrator: AgentOrchestrator
    companion object {
        private const val PREFS_NAME = "unoone_permissions"
        private const val KEY_PROMPTED_VERSION = "permissions_prompted_version"
        private const val CURRENT_PERMISSIONS_VERSION = 2
        // 2026-11-14 cure (owner: WhatsApp alert tap did nothing): notifications deep-link into a
        // screen by nav route. The Compose NavHost consumes this once; consumed routes are dropped.
        const val EXTRA_ROUTE = "unoone_open_route"
        private var pendingRouteValue: String? = null
        fun queuePendingRoute(route: String?) {
            if (route != null) pendingRouteValue = route
        }
        fun consumePendingRoute(): String? { val r = pendingRouteValue; pendingRouteValue = null; return r }
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.all { it.value }
        if (allGranted) {
            agentOrchestrator.clearPendingAndReExecute()
            markPermissionsPrompted()
        } else {
            val permanentlyDenied = PermissionManager.getPermanentlyDeniedPermissions(this)
            if (permanentlyDenied.isNotEmpty()) {
                Toast.makeText(
                    this,
                    "Some permissions were permanently denied. Please enable them in Settings.",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(PermissionManager.getAppSettingsIntent(this))
            } else {
                Toast.makeText(this, "Expert features require the requested permissions.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        maybeQueuePendingRoute(intent)
        val recovery = (application as UnoOneApplication).databaseRecoveryMessage
        if (recovery != null) {
            setContent {
                UnoOneTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.padding(24.dp)) {
                            Text("Local data recovery required", style = MaterialTheme.typography.headlineSmall)
                            Text(recovery)
                            Text("Do not uninstall, clear storage, replace keys, or downgrade. Keep this installation and its database sidecars. Supported standalone databases can be encrypted through the approval dialog while retaining recovery copies. Ambiguous or damaged files need assisted recovery. After a successful upgrade, force stop and reopen the app.")
                            Button(onClick = { finish() }) { Text("Close safely") }
                        }
                    }
                }
            }
            return
        }

        enableEdgeToEdge()

        val app = application as UnoOneApplication
        agentOrchestrator = app.orchestrator
        val database = DatabaseProvider.getDatabase(this)
        val voiceModule = app.sharedVoiceModule

        agentOrchestrator.onPermissionRequired = { missing ->
            requestPermissionLauncher.launch(missing.toTypedArray())
        }

        // System permissions (Accessibility / MediaProjection / Overlay) cannot be granted via the
        // runtime-permission dialog — they each need their own settings/consent screen. Surface the
        // first still-missing one as a one-tap deep-link, stash the command in the orchestrator
        // (it sets pendingCommand itself before invoking this callback). Return never replays it.
        agentOrchestrator.onSystemPermissionRequired = { missing ->
            val intent = missing.firstNotNullOfOrNull { req ->
                PermissionManager.getRequirementIntent(this, req)
            }
            if (intent != null) {
                try {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                    Toast.makeText(
                        this,
                        "Grant system access, then return to your task and explicitly Continue.",
                        Toast.LENGTH_LONG
                    ).show()
                } catch (_: Exception) {
                    Toast.makeText(this, "Unable to open system settings.", Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(this, "System access is required for that action.", Toast.LENGTH_LONG).show()
            }
        }

        // Keep the AgentViewModel across configuration changes. Constructing it manually here
        // recreated disable collectors and transient state on every Activity recreation.
        val agentViewModel = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(AgentViewModel::class.java)) {
                        return AgentViewModel(agentOrchestrator, voiceModule, app) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
        )[AgentViewModel::class.java]
        // Single app-scoped mirror (constructed in UnoOneApplication before
        // the orchestrator, so executor/memory writes canonicalise too).
        val vaultMirror = app.vaultMirror
        val notesViewModel = NotesViewModel(database.noteDao(), vaultMirror)
        val logsViewModel = LogsViewModel(database.actionLogDao())
        val skillsViewModel = SkillsViewModel(agentOrchestrator.skillsModule)
        val settingsViewModel = SettingsViewModel(this)
        val privacySettingsViewModel = PrivacySettingsViewModel(this)
        // Activity ViewModelStore retains one load owner across recreation and clears its scope
        // on final destruction. Never construct an orphan with an unbounded viewModelScope.
        val modelStatusViewModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(ModelStatusViewModel::class.java))
                return ModelStatusViewModel(app, database.modelMetadataDao(), agentOrchestrator) as T
            }
        })[ModelStatusViewModel::class.java]
        val languagePacksViewModel = LanguagePacksViewModel(this)
        val voiceTestViewModel = VoiceTestViewModel(voiceModule)
        val auditViewerViewModel = AuditViewerViewModel(database.actionLogDao())
        setContent {
            UnoOneTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Column {
                        com.unoone.agent.vaultbridge.LocalVaultPanel()
                        Box(Modifier.weight(1f)) {
                            UnoOneApp(
                                agentViewModel = agentViewModel,
                                notesViewModel = notesViewModel,
                                logsViewModel = logsViewModel,
                                skillsViewModel = skillsViewModel,
                                settingsViewModel = settingsViewModel,
                                privacySettingsViewModel = privacySettingsViewModel,
                                modelStatusViewModel = modelStatusViewModel,
                                languagePacksViewModel = languagePacksViewModel,
                                voiceTestViewModel = voiceTestViewModel,
                                auditViewerViewModel = auditViewerViewModel,
                            )
                        }
                    }
                }
            }
        }

    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if ((application as UnoOneApplication).databaseRecoveryMessage != null) return
        setIntent(intent)
        maybeQueuePendingRoute(intent)
    }

    /** 2026-11-14 cure (owner: WhatsApp alert tap did nothing): notifications deep-link into a
     * screen by nav route. The Compose NavHost consumes it once; consumed routes are dropped. */
    private fun maybeQueuePendingRoute(intent: Intent?) {
        com.unoone.agent.MainActivity.queuePendingRoute(intent?.getStringExtra(EXTRA_ROUTE))
    }

    override fun onStart() {
        super.onStart()
        if ((application as UnoOneApplication).databaseRecoveryMessage == null) {
            com.unoone.agent.smartdeploy.SmartDeployMobile.autoInstallRequiredPacks(applicationContext)
        }
        // The vault follows the phone's own lock: if the phone was locked since, it opens again here.
        com.unoone.agent.vaultbridge.LocalVaultSetup.refresh(this)
    }

    // Home requests the microphone/camera from their actual controls. Background permissions
    // live under Phone setup in Settings. Never stack prompts from onCreate and onResume.
    private fun markPermissionsPrompted() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit {
            putInt(KEY_PROMPTED_VERSION, CURRENT_PERMISSIONS_VERSION)
        }
    }

    // A token avoids retaining the Activity or letting a stale pause clear its successor.
    private val modelWindow = Any()

    override fun onPause() {
        (application as UnoOneApplication).modelWindowPaused(modelWindow)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        val app = application as UnoOneApplication
        if (app.databaseRecoveryMessage != null) return
        app.modelWindowResumed(modelWindow)
        // A cycle that could not run (notifications were off) plans nothing after itself: plan again whenever the app is opened.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            try { com.unoone.agent.background.AgentTaskScheduler.rearm(applicationContext) } catch (_: Exception) { }
        }
        if (AgentRuntimeGate.isEnabled() && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            runCatching { com.unoone.agent.voice.VoiceService.start(this) }
                .onFailure { com.unoone.agent.core.util.Logger.e("MainActivity: failed to resume voice activation", it) }
        }
        // Phone setup and Settings let the owner review battery use. Resume never
        // leaves the app or replays an action just because a permission changed.
        if (AgentRuntimeGate.isEnabled()) agentOrchestrator.clearPendingAndReExecute()
    }

}

@Composable
fun UnoOneApp(
    agentViewModel: AgentViewModel,
    notesViewModel: NotesViewModel,
    logsViewModel: LogsViewModel,
    skillsViewModel: SkillsViewModel,
    settingsViewModel: SettingsViewModel,
    privacySettingsViewModel: PrivacySettingsViewModel,
    modelStatusViewModel: ModelStatusViewModel,
    languagePacksViewModel: LanguagePacksViewModel,
    voiceTestViewModel: VoiceTestViewModel,
    auditViewerViewModel: AuditViewerViewModel,
) {
    val navController = rememberNavController()

    Box(modifier = Modifier.fillMaxSize()) {
        UnoOneNavHost(
            navController = navController,
            agentViewModel = agentViewModel,
            notesViewModel = notesViewModel,
            logsViewModel = logsViewModel,
            skillsViewModel = skillsViewModel,
            settingsViewModel = settingsViewModel,
            privacySettingsViewModel = privacySettingsViewModel,
            modelStatusViewModel = modelStatusViewModel,
            languagePacksViewModel = languagePacksViewModel,
            voiceTestViewModel = voiceTestViewModel,
            auditViewerViewModel = auditViewerViewModel,
        )
    }
}
