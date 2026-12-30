package com.unoone.agent.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.unoone.agent.di.DatabaseProvider
import com.unoone.agent.ui.chat.ChatScreen
import com.unoone.agent.ui.screens.AgentScreen
import com.unoone.agent.ui.screens.AppManagerScreen
import com.unoone.agent.ui.screens.AuditViewerScreen
import com.unoone.agent.ui.screens.LanguagePacksScreen
import com.unoone.agent.ui.screens.LogsScreen
import com.unoone.agent.ui.screens.ModelStatusScreen
import com.unoone.agent.ui.screens.NotesScreen
import com.unoone.agent.ui.screens.PrivacySettingsScreen
import com.unoone.agent.ui.screens.SettingsScreen
import com.unoone.agent.ui.screens.SkillsScreen
import com.unoone.agent.ui.screens.VoiceTestScreen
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

@Composable
fun UnoOneNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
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
    // 2026-11-14 cure (owner: WhatsApp alert tap did nothing): a notification deep-link arrives
    // as a nav-route extra on MainActivity. Consume it once and land there before any UI settles.
    val pendingRoute = com.unoone.agent.MainActivity.consumePendingRoute()
    androidx.compose.runtime.LaunchedEffect(pendingRoute) {
        if (pendingRoute != null) {
            navController.navigate(pendingRoute)
        }
    }
    com.unoone.agent.ui.screens.ModelConsentDialog(modelStatusViewModel)
    NavHost(
        navController = navController,
        // Stage 5 (owner direction 2026-10-26): the OLD advanced documents-and-work panel is the
        // single home surface — it carries the agentic functions, the assistants lane and the
        // express setup. The chat route stays available for comparison until live-verified.
        startDestination = Screen.Agent.route,
        modifier = modifier
    ) {
        composable(Screen.Chat.route) {
            val voiceLanguage by settingsViewModel.voiceLanguage.collectAsState()
            // Same DatabaseProvider singleton the app wires everywhere; the chat reads settled
            // turns/threads straight from the Room source the orchestrator writes through.
            val conversationDao = DatabaseProvider.getDatabase(LocalContext.current).conversationTurnDao()
            ChatScreen(
                viewModel = agentViewModel,
                conversationDao = conversationDao,
                modelStatusViewModel = modelStatusViewModel,
                voiceLanguage = voiceLanguage,
                onVoiceLanguageSelected = settingsViewModel::setVoiceLanguage,
                onNavigateToModels = { navController.navigate(Screen.Models.route) },
                onNavigateToPersonalAgent = { navController.navigate("personal-agent") },
                onNavigateToOrganizer = { navController.navigate(Screen.Organizer.route) },
                onNavigateToAppManager = { navController.navigate("app-manager") },
            )
        }
        // Advanced documents-and-work panel (the old main screen): document EDIT + fill + review
        // live only here until Stage 5; every old route/callback is preserved.
        composable(Screen.Agent.route) {
            val voiceLanguage by settingsViewModel.voiceLanguage.collectAsState()
            val skills by skillsViewModel.skills.collectAsState()
            AgentScreen(
                viewModel = agentViewModel,
                modelStatusViewModel = modelStatusViewModel,
                conversationDao = DatabaseProvider.getDatabase(LocalContext.current).conversationTurnDao(),
                voiceLanguage = voiceLanguage,
                onVoiceLanguageSelected = settingsViewModel::setVoiceLanguage,
                skillCount = skills.size,
                onNavigateToSkills = { navController.navigate(Screen.Skills.route) },
                onNavigateToTasks = { navController.navigate("tasks") },
                onNavigateToLogs = { navController.navigate(Screen.Logs.route) },
                // U1: let the Agent screen's NO MODEL badge jump straight to model install.
                onNavigateToModels = { navController.navigate(Screen.Models.route) },
                // 2026-11-14 owner: the collapsible library panel — every destination, one tap.
                onNavigateToConversations = { navController.navigate(Screen.Chat.route) },
                onNavigateToNotes = { navController.navigate(Screen.Notes.route) },
                // 2026-12-22 panel audit: Memory is a drawer row, one tap from home.
                onNavigateToMemory = { navController.navigate(Screen.Memory.route) },
                onNavigateToOrganizer = { navController.navigate(Screen.Organizer.route) },
                onNavigateToScheduled = { navController.navigate("scheduled") },
                onNavigateToMailAccount = { navController.navigate("mail-account") },
                onNavigateToNotificationIntake = { navController.navigate("notification-intake") },
                onNavigateToConnectedApps = { navController.navigate(Screen.ConnectedApps.route) },
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) },
                onNavigateToPersonalAgent = { navController.navigate("personal-agent") },
                onNavigateToPeerSync = { navController.navigate("peer-sync") },
                // 2026-12-12 owner UX directive: voice setup is one tap from home when missing.
                onNavigateToLanguagePacks = { navController.navigate(Screen.LanguagePacks.route) },
                onNavigateToAppManager = { navController.navigate("app-manager") },
                // 2026-11-15 owner: hidden functions get side-panel rows.
                onNavigateToPrivacy = { navController.navigate(Screen.PrivacySettings.route) },
                onNavigateToAudit = { navController.navigate(Screen.Audit.route) },
                // D1 (2026-11-15): safeguard surfaces 1-tap from the side panel. The vault dialog
                // lives above the NavHost, so a panel row raises a request instead of a route.
                onNavigateToVault = { com.unoone.agent.vaultbridge.LocalVaultSetup.requestPanelOpen() }
            )
        }
        composable(Screen.ConnectedApps.route) {
            com.unoone.agent.ui.screens.ConnectedAppsScreen(
                agentViewModel.conversation(LocalContext.current), agentViewModel.connectedAppsWorkflowId,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.Organizer.route) {
            com.unoone.agent.ui.screens.OrganizerScreen(
                onBack = { navController.popBackStack() },
                database = DatabaseProvider.getDatabase(LocalContext.current)
            )
        }
        composable("peer-sync") {
            com.unoone.agent.peersync.PeerSyncScreen(onBack = { navController.popBackStack() })
        }
        composable("app-manager") {
            com.unoone.agent.ui.screens.AppManagerScreen(onBack = { navController.popBackStack() })
        }
        composable("personal-agent") {
            com.unoone.agent.personal.PersonalAgentScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.Notes.route) { NotesScreen(viewModel = notesViewModel) }
        // 2026-12-22: what UnoOne was told to remember — view and forget (vault-mirrored lane).
        composable(Screen.Memory.route) {
            com.unoone.agent.ui.screens.MemoryScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.Skills.route) {
            SkillsScreen(viewModel = skillsViewModel, onReviewedWorkflows = { navController.navigate("skills-v2") })
        }
        composable("tasks") {
            val application = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.unoone.agent.UnoOneApplication
            com.unoone.agent.ui.screens.TaskBoardScreen(
                onBack = { navController.popBackStack() }, agentViewModel = agentViewModel,
                onPrepareResearchDraft = { query, prompt -> application.taskRuntime.submitPreparation(query, prompt) },
                onOwlTask = { navController.navigate("owl-task") }
            )
        }
        composable("owl-task") {
            if (LocalContext.current.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                com.unoone.agent.owl.OwlTaskScreen(onBack = { navController.popBackStack() })
            } else {
                androidx.compose.foundation.layout.Column(Modifier.padding(androidx.compose.ui.unit.Dp(20f))) {
                    androidx.compose.material3.Text("General autonomous accessibility navigation is development-only. User-directed accessibility assistance remains available. Native release admission must also be gated before distribution.")
                    androidx.compose.material3.TextButton(onClick = { navController.popBackStack() }) { androidx.compose.material3.Text("Back") }
                }
            }
        }
        composable("scheduled") {
            val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.unoone.agent.UnoOneApplication
            // The db handle is the same DatabaseProvider singleton the whole app runs through.
            com.unoone.agent.ui.screens.ScheduledTasksScreen(
                onBack = { navController.popBackStack() },
                dao = com.unoone.agent.di.DatabaseProvider.getDatabase(app).agentTaskDao(),
            )
        }
        composable("mail-account") {
            val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.unoone.agent.UnoOneApplication
            com.unoone.agent.ui.screens.MailAccountScreen(desk = app.mailDesk, onBack = { navController.popBackStack() })
        }
        composable("notification-intake") {
            val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.unoone.agent.UnoOneApplication
            com.unoone.agent.ui.screens.NotificationIntakeScreen(
                onBack = { navController.popBackStack() },
                dao = com.unoone.agent.di.DatabaseProvider.getDatabase(app).notificationEventDao(),
                runtimeDao = com.unoone.agent.di.DatabaseProvider.getDatabase(app).assistantRuntimeDao(),
            )
        }
        composable("skills-v2") {
            com.unoone.agent.ui.screens.SkillsV2Screen(onBack = { navController.popBackStack() })
        }
        composable(Screen.Logs.route) { LogsScreen(viewModel = logsViewModel) }
        composable("latency-diagnostics") {
            com.unoone.agent.ui.screens.LatencyDiagnosticsScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.Settings.route) {
            SettingsScreen(
                viewModel = settingsViewModel,
                onNavigateToLatency = { navController.navigate("latency-diagnostics") },
                onNavigateToPrivacy = { navController.navigate(Screen.PrivacySettings.route) },
                onNavigateToModels = { navController.navigate(Screen.Models.route) },
                onNavigateToLanguagePacks = { navController.navigate(Screen.LanguagePacks.route) },
                onNavigateToVoiceTest = { navController.navigate(Screen.VoiceTest.route) },
                onNavigateToAudit = { navController.navigate(Screen.Audit.route) },
                // D1 (2026-11-15): per-app access and the vault dialog reach Settings too.
                onNavigateToAppManager = { navController.navigate("app-manager") },
                onOpenVault = { com.unoone.agent.vaultbridge.LocalVaultSetup.requestPanelOpen() }
            )
        }
        composable(Screen.PrivacySettings.route) {
            PrivacySettingsScreen(viewModel = privacySettingsViewModel, onBack = { navController.popBackStack() })
        }
        composable(Screen.Models.route) {
            ModelStatusScreen(viewModel = modelStatusViewModel, onBack = { navController.popBackStack() })
        }
        composable(Screen.LanguagePacks.route) {
            LanguagePacksScreen(viewModel = languagePacksViewModel, onBack = { navController.popBackStack() })
        }
        composable(Screen.VoiceTest.route) {
            VoiceTestScreen(viewModel = voiceTestViewModel, onBack = { navController.popBackStack() })
        }
        composable(Screen.Audit.route) {
            AuditViewerScreen(viewModel = auditViewerViewModel, onBack = { navController.popBackStack() })
        }
    }
}