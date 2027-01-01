package com.unoone.agent.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Description
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.unoone.agent.ui.components.VoiceLens
import com.unoone.agent.ui.components.UnoEyeMood
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.unoone.agent.ui.viewmodel.OfflineMode
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.unoone.agent.core.model.AgentStatus
import com.unoone.agent.core.model.TimelineStep
import com.unoone.agent.ui.components.ConfirmationDialog
import com.unoone.agent.ui.components.toMood
import com.unoone.agent.ui.components.WaveformVisualizer
import com.unoone.agent.ui.theme.DoneGreen
import com.unoone.agent.ui.theme.ExecutingCyan
import com.unoone.agent.ui.theme.FailedRed
import com.unoone.agent.ui.theme.ListeningRed
import com.unoone.agent.ui.theme.SafetyOrange
import com.unoone.agent.ui.theme.SpeakingGreen
import com.unoone.agent.ui.theme.TranscribingYellow
import com.unoone.agent.ui.theme.UnderstandingBlue
import com.unoone.agent.ui.theme.VerifyingTeal
import com.unoone.agent.ui.viewmodel.AgentViewModel
import com.unoone.agent.voice.VoiceLanguage
import kotlinx.coroutines.launch

@Composable
fun AgentScreen(
    viewModel: AgentViewModel,
    modelStatusViewModel: com.unoone.agent.ui.viewmodel.ModelStatusViewModel? = null,
    conversationDao: com.unoone.agent.storage.dao.ConversationTurnDao? = null,
    voiceLanguage: String = VoiceLanguage.DEFAULT,
    onVoiceLanguageSelected: (String) -> Unit = {},
    skillCount: Int = 0,
    onNavigateToSkills: () -> Unit = {},
    onNavigateToTasks: () -> Unit = {},
    onNavigateToLogs: () -> Unit = {},
    onNavigateToModels: () -> Unit = {},
    // 2026-11-14 owner: "I can't see what all we had before" — the library existed only inside
    // the chat drawer. Surface every destination directly on home.
    onNavigateToConversations: () -> Unit = {},
    onNavigateToNotes: () -> Unit = {},
    onNavigateToMemory: () -> Unit = {},
    onNavigateToOrganizer: () -> Unit = {},
    onNavigateToScheduled: () -> Unit = {},
    onNavigateToMailAccount: () -> Unit = {},
    onNavigateToNotificationIntake: () -> Unit = {},
    onNavigateToConnectedApps: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onNavigateToPersonalAgent: () -> Unit = {},
    onNavigateToPeerSync: () -> Unit = {},
    // 2026-12-12 owner UX directive: no treasure hunts — the voice-setup card sits ON home when
    // the offline speech pack is missing, one tap into Offline Languages.
    onNavigateToLanguagePacks: () -> Unit = {},
    onNavigateToAppManager: () -> Unit = {},
    // 2026-11-15 owner: hidden functions belong IN the side panel as rows — no bare gear.
    onNavigateToPrivacy: () -> Unit = {},
    onNavigateToAudit: () -> Unit = {},
    // D1 (2026-11-15): safeguard surfaces 1-tap from the panel. The vault dialog lives in the
    // MainActivity sheet above the NavHost, so its row raises a LocalVaultSetup request.
    onNavigateToVault: () -> Unit = {}
) {
    // Do not persist drafts across a lifecycle stop.
    var textInput by remember { mutableStateOf("") }
    // U-sidepanel 2026-11-14: one collapsible library panel — the old UnoOne surface, modernized.
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val panelScope = rememberCoroutineScope()
    val panelContext = LocalContext.current

    var personalMode by remember { mutableStateOf(false) } // 2026-11-14 owner: assistant must ACT by default; personal lane is opt-in
    var reviewedPersonalDraft by remember { mutableStateOf<com.unoone.agent.personal.ReviewedPersonalDraft?>(null) }
    val timeline by viewModel.timelineSteps.collectAsState()
    val manualProcessing by viewModel.isProcessing.collectAsState()
    val personalProcessing by viewModel.personalProcessing.collectAsState()
    val personalResponse by viewModel.personalResponse.collectAsState()
    val isProcessing = manualProcessing || personalProcessing
    val queueNotice by viewModel.queueNotice.collectAsState()
    val canSubmitText = !personalProcessing && (!personalMode || !isProcessing)
    val amplitude by viewModel.amplitude.collectAsState()
    val pendingConfirmation by viewModel.pendingConfirmation.collectAsState()
    val isListening by viewModel.isListening.collectAsState()
    val hearingNotice by viewModel.hearingNotice.collectAsState()
    val isHandsFree by viewModel.isHandsFree.collectAsState()
    val offlineMode by viewModel.offlineMode.collectAsState()
    val isAgentEnabled by viewModel.isAgentEnabled.collectAsState()
    var showDisabledDialog by remember { mutableStateOf(false) }
    // C8: loaded document + loading flag.
    val loadedDocument by viewModel.loadedDocument.collectAsState()
    val documentSummary by viewModel.documentSummary.collectAsState()
    val documentStatus by viewModel.documentStatus.collectAsState()
    val isLoadingDocument by viewModel.isLoadingDocument.collectAsState()
    val editableDocument by viewModel.editableDocument.collectAsState()
    val isFillingDocument by viewModel.isFillingDocument.collectAsState()
    val documentFillMessage by viewModel.documentFillMessage.collectAsState()
    val documentFillPickerRequest by viewModel.documentFillPickerRequest.collectAsState()
    val context = LocalContext.current

    // Consolidated home (Stage 5): this old advanced panel also hosts the persistent
    // conversation lane and the express setup, on ChatScreen's exact semantics. The same shared
    // AgentViewModel instance drives both, so the execution feed and personal lane stay one story.
    val expressState = modelStatusViewModel?.express?.collectAsState()?.value
    val expressModelId = modelStatusViewModel?.expressDefault?.collectAsState()?.value ?: "gemma-4-e2b"
    var activeThreadId by rememberSaveable { mutableStateOf<String?>(null) }
    val conversationThreads = com.unoone.agent.ui.chat.collectConversationThreads(
        dao = conversationDao, activeThreadId = activeThreadId
    )
    // Same single-thread wiring the chat lane uses: the conversation flow records turns against
    // whatever thread this screen has active; the Room history card below reads the same rows.
    val conversation = remember(viewModel) { viewModel.conversation(context) }
    val workflows by conversation.states.collectAsState()
    val workflowError by conversation.recoveryError.collectAsState()
    LaunchedEffect(activeThreadId) { conversation.attachThread(activeThreadId) }
    val threadRef = remember { java.util.concurrent.atomic.AtomicReference<String?>(null) }
    threadRef.set(activeThreadId)
    val threadProvider: () -> String? = remember { { threadRef.get() } }
    if (isAgentEnabled && !personalMode) {
        com.unoone.agent.ui.chat.ReviewMicrophoneInput(viewModel, activeThreadId, textInput.isNotEmpty()) { corrected ->
            if (textInput.isEmpty()) textInput = corrected
        }
    }
    DisposableEffect(Unit) {
        viewModel.wireActiveThread(threadProvider)
        onDispose { viewModel.unwireActiveThread(threadProvider) }
    }
    // Continuity (2026-11-16): the home screen resumes the latest conversation, exactly as the
    // chat screen does. It used to stay threadless until the first typed command and then mint
    // a NEW thread, splitting it from the voice/bubble turns that had adopted the latest one.
    LaunchedEffect(conversationThreads.threads.isEmpty(), activeThreadId) {
        if (activeThreadId == null) com.unoone.agent.ui.chat.ThreadContinuity.latest(conversationThreads.threads)?.let { activeThreadId = it }
    }

    var cameraReadOpen by rememberSaveable { mutableStateOf(false) }
    val isReadingReply by viewModel.isReadingReply.collectAsState()
    val (autoSpeak, setAutoSpeak) = com.unoone.agent.ui.chat.rememberAutoSpeak(
        viewModel, activeThreadId, threadProvider,
        isAgentEnabled && !isListening && !isHandsFree && !personalMode && !cameraReadOpen && drawerState.isClosed
    )
    var cameraStopped by rememberSaveable { mutableStateOf(false) }
    // Engine readiness and microphone permission are independent. Recheck on
    // return from Android settings, including one-time permission revocation.
    fun canRecord() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    var micGranted by remember(context) { mutableStateOf(canRecord()) }
    var micDenied by rememberSaveable { mutableStateOf(false) }
    val personalLifecycle = LocalLifecycleOwner.current
    DisposableEffect(personalLifecycle, context) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                micGranted = canRecord()
                if (micGranted) micDenied = false
            }
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) { viewModel.clearPersonalResponse(); textInput = "" }
        }
        personalLifecycle.lifecycle.addObserver(observer)
        onDispose { personalLifecycle.lifecycle.removeObserver(observer); viewModel.clearPersonalResponse() }
    }
    LaunchedEffect(Unit) {
        while (true) {
            if (!com.unoone.agent.vaultbridge.VaultConnection.isBridgeAllowed()) viewModel.clearPersonalResponse()
            kotlinx.coroutines.delay(200)
        }
    }
    var checkedModel by remember { mutableStateOf(false) }
    // Keep the offline-mode chip live: VoiceModule exposes @Volatile state (not a Flow), so poll
    // it on a cadence and on first composition.
    LaunchedEffect(Unit) {
        while (true) {
            viewModel.refreshOfflineMode()
            checkedModel = true
            kotlinx.coroutines.delay(2000)
        }
    }

    var handsFreeRequested by rememberSaveable { mutableStateOf(false) }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        micGranted = isGranted
        micDenied = !isGranted
        if (isGranted && viewModel.isAgentEnabled.value && !isProcessing && !isListening && !isHandsFree) {
            if (handsFreeRequested) viewModel.toggleHandsFreeSession(context)
            else viewModel.startListening(context)
        }
    }

            // Camera reading is a direct UI toggle (not a text command through the agent
            // pipeline). The reader needs only CAMERA — request it here, then open on grant.
            val cameraPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { isGranted ->
                if (isGranted) cameraReadOpen = true
            }

    // C8: Storage Access Framework picker — load a PDF / image / Excel / HTML / text / CSV file for
    // the on-device brain to read and work on. OpenDocument grants a temporary read grant on the
    // returned content:// uri; we resolve the mime from the ContentResolver and hand both to the
    // ViewModel's DocumentLoader (real parsers, no dummies).
    val documentPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            viewModel.loadDocument(context, uri, mime)
        }
    }

    // Offline Document Agent input/output pickers. OpenDocument is read-only; CreateDocument
    // always asks for a new destination, so the original PDF/DOCX is never overwritten.
    val documentFillPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            viewModel.inspectDocumentForFilling(uri, mime)
        }
    }
    var pendingDocumentValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val pdfOutputLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(com.unoone.agent.phonecontrol.document.DocumentFillEngine.PDF_MIME)
    ) { uri -> if (uri != null) viewModel.fillDocumentCopy(uri, pendingDocumentValues) }
    val docxOutputLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(com.unoone.agent.phonecontrol.document.DocumentFillEngine.DOCX_MIME)
    ) { uri -> if (uri != null) viewModel.fillDocumentCopy(uri, pendingDocumentValues) }

    LaunchedEffect(documentFillPickerRequest) {
        val format = documentFillPickerRequest ?: return@LaunchedEffect
        val types = if (format == "docx") {
            arrayOf(com.unoone.agent.phonecontrol.document.DocumentFillEngine.DOCX_MIME)
        } else {
            arrayOf(com.unoone.agent.phonecontrol.document.DocumentFillEngine.PDF_MIME)
        }
        viewModel.consumeDocumentFillPickerRequest()
        documentFillPickerLauncher.launch(types)
    }

    // C8: the question/instruction the user wants the brain to answer about the loaded document.
    var documentQuestion by rememberSaveable { mutableStateOf("") }

    // Confirmation dialog
    pendingConfirmation?.let { (message, level) ->
        ConfirmationDialog(
            message = message,
            level = level,
            onResult = { allowed ->
                viewModel.respondToConfirmation(allowed)
            }
        )
    }

    if (showDisabledDialog) {
        AlertDialog(
            onDismissRequest = { showDisabledDialog = false },
            title = { Text("UnoOne is disabled") },
            text = { Text("Enable UnoOne before listening, observing, processing, speaking or automating.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.enableAgent()
                    showDisabledDialog = false
                }) { Text("Enable") }
            },
            dismissButton = {
                TextButton(onClick = { showDisabledDialog = false }) { Text("Cancel") }
            }
        )
    }

    val readDocument: () -> Unit = {
        if (!isAgentEnabled) showDisabledDialog = true
        else if (!isProcessing && !isLoadingDocument) documentPickerLauncher.launch(
                arrayOf(
                    "application/pdf",
                    "image/*",
                    "text/plain",
                    "text/html",
                    "text/csv",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.ms-excel"
                )
            )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            UnoOneSidePanel(
                onConversations = onNavigateToConversations,
                onNotes = onNavigateToNotes,
                onMemory = onNavigateToMemory,
                onTasks = onNavigateToTasks,
                onSkills = onNavigateToSkills,
                onReminders = onNavigateToOrganizer,
                onScheduled = onNavigateToScheduled,
                onMailAccount = onNavigateToMailAccount,
                onPersonalAgent = onNavigateToPersonalAgent,
                onNotificationIntake = onNavigateToNotificationIntake,
                onPeerSync = onNavigateToPeerSync,
                onLogs = onNavigateToLogs,
                onSettings = onNavigateToSettings,
                onModels = onNavigateToModels,
                onPrivacy = onNavigateToPrivacy,
                onAudit = onNavigateToAudit,
                onVault = onNavigateToVault,
                onAppManager = onNavigateToAppManager,
                onReadDocument = {
                    panelScope.launch { drawerState.close() }
                    readDocument()
                },
                onFillDocument = {
                    panelScope.launch { drawerState.close() }
                    if (!isFillingDocument && !isProcessing) documentFillPickerLauncher.launch(arrayOf(
                        com.unoone.agent.phonecontrol.document.DocumentFillEngine.PDF_MIME,
                        com.unoone.agent.phonecontrol.document.DocumentFillEngine.DOCX_MIME))
                },
                launchOrConnect = { pkgs: List<String> ->
                    // Probe candidate package ids (WhatsApp ships as com.whatsapp and
                    // com.whatsapp.w4b on different phones); first resident launch intent wins.
                    val intent = pkgs.firstNotNullOfOrNull { pkg -> runCatching { panelContext.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull() }
                    if (intent == null) onNavigateToAppManager()
                    else runCatching { panelContext.startActivity(intent) }.onFailure { onNavigateToAppManager() }
                }
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                // Keep the command dock above the keyboard in edge-to-edge mode.
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val colors = MaterialTheme.colorScheme
            val viewport = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
            val shortScreen = viewport.height / LocalDensity.current.density < 620
            val focus = LocalFocusManager.current
            val feed = rememberScrollState()
            val fillValues = remember(editableDocument) {
                mutableStateMapOf<String, String>().apply {
                    editableDocument?.fields?.forEach { field -> put(field.id, field.currentValue) }
                }
            }
            val turns = conversationThreads.settledTurns
            var historyOpen by rememberSaveable { mutableStateOf(true) }
            var advanced by rememberSaveable { mutableStateOf(false) }
            // The initial NO_MODEL value is a placeholder. A runtime snapshot reports
            // whether the model is loaded, not whether its files are installed.
            val status = when {
                !isAgentEnabled -> "UnoOne off"
                !checkedModel -> "Checking model…"
                else -> when (offlineMode) {
                    OfflineMode.OFFLINE -> VoiceInputStatus.loadedLabel(micGranted)
                    OfflineMode.MODEL_LOADED -> "Model loaded"
                    OfflineMode.MODEL_LOADING -> "Model loading…"
                    OfflineMode.LIMITED -> "Limited · model off"
                    OfflineMode.NO_MODEL -> "Model not loaded"
                }
            }
            var askResearch by remember { mutableStateOf(false) }
            val stop: () -> Unit = {
                viewModel.stopReadAloud()
                askResearch = false
                if (isListening || isHandsFree) viewModel.stopHandsFreeSession(announce = false)
                viewModel.cancelCommand()
            }
                    val voiceAction = when {
                        isHandsFree -> "Stop listening"
                        isProcessing -> "Cancel command"
                        isListening -> "Finish recording"
                        else -> "Talk to UnoOne"
                    }
            val listen: (Boolean) -> Unit = { handsFree ->
                when {
                    !isAgentEnabled -> showDisabledDialog = true
                    isHandsFree -> viewModel.stopHandsFreeSession()
                    isProcessing -> viewModel.cancelCommand()
                    isListening -> viewModel.stopListening()
                    !canRecord() -> {
                        micGranted = false
                        handsFreeRequested = handsFree
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    handsFree -> viewModel.toggleHandsFreeSession(context)
                    else -> viewModel.startListening(context)
                }
            }
            LaunchedEffect(isProcessing, cameraReadOpen, isAgentEnabled) {
                if (isProcessing || cameraReadOpen || !isAgentEnabled) askResearch = false
                if (cameraReadOpen) cameraStopped = false
            }
            val send: () -> Unit = {
                if (!isAgentEnabled) showDisabledDialog = true
                else if (canSubmitText && textInput.isNotBlank()) {
                    // Stage 5 parity with the chat lane: every command rides a persistent
                    // thread so the history card above shows the turn from Room.
                    if (activeThreadId == null) activeThreadId =
                        com.unoone.agent.ui.chat.ThreadContinuity.resumeOrNew(conversationThreads.threads)
                    threadRef.set(activeThreadId)   // synchronous: no composition delay
                    viewModel.wireActiveThread(threadProvider)
                    if (personalMode) viewModel.onPersonalTextCommand(context, textInput, reviewedPersonalDraft) else viewModel.onTextCommand(textInput)
                    textInput = ""

                    focus.clearFocus()
                    historyOpen = true
                    panelScope.launch { feed.scrollTo(0) }
                }
            }
            LaunchedEffect(isProcessing, activeThreadId) {
                if (isProcessing) historyOpen = true
                if (isProcessing || (editableDocument == null && loadedDocument == null)) feed.scrollTo(0)
            }
            LaunchedEffect(editableDocument, loadedDocument) {
                if (editableDocument != null || loadedDocument != null) feed.scrollTo(0)
            }

            // The drawer, live model status, history, new thread and emergency stop never scroll.
            // 2026-12-19 owner cure: edge-to-edge put the strip inside the status-bar band — the
            // logo chip and Stop sat at the extreme top and taps landed under the bar. Consume the
            // top system-bar inset here so the pinned controls start below it on every device.
            Row(Modifier.widthIn(max = 800.dp).fillMaxWidth().statusBarsPadding()
                .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { panelScope.launch { drawerState.open() } }) {
                    Icon(Icons.Default.Menu, "Open library and settings")
                }
                Surface(
                    onClick = { if (!isAgentEnabled) showDisabledDialog = true else onNavigateToModels() },
                    color = Color.Transparent, contentColor = colors.onSurface,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = if (!isAgentEnabled) "UnoOne off. Enable UnoOne" else "$status. Open model status"
                    }
                ) {
                    Column(verticalArrangement = Arrangement.Center, modifier = Modifier.padding(horizontal = 4.dp).clearAndSetSemantics {}) {
                        if (LocalDensity.current.fontScale <= 1.3f && viewport.width / LocalDensity.current.density >= 338) {
                            Text("UnoOne", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                        Text(status, style = MaterialTheme.typography.labelMedium,
                            color = if (isAgentEnabled) colors.secondary else colors.error,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onNavigateToConversations) { Icon(Icons.Default.History, "Conversation history") }
                IconButton(onClick = {
                    activeThreadId = java.util.UUID.randomUUID().toString()
                    threadRef.set(activeThreadId)
                    viewModel.wireActiveThread(threadProvider)

                    historyOpen = true
                    viewModel.clearPersonalResponse()
                }, enabled = !isProcessing && !cameraReadOpen) { Icon(Icons.Default.Add, "Start a new conversation") }
                Surface(onClick = stop, shape = CircleShape, modifier = Modifier.size(48.dp),
                    color = colors.errorContainer, contentColor = colors.onErrorContainer) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Stop, "Stop and cancel")
                    }
                }
            }
            if (isAgentEnabled && !cameraReadOpen && !personalMode && !isListening && !isHandsFree) {
                Row(
                    Modifier.widthIn(max = 800.dp).fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto-speak", style = MaterialTheme.typography.labelLarge)
                        Text(if (autoSpeak) "On · Typed replies play aloud" else "Off · Tap to hear a reply", style = MaterialTheme.typography.bodySmall)
                    }
                    if (isReadingReply) TextButton(onClick = { viewModel.stopReadAloud() }) { Text("Stop reading") }
                    androidx.compose.material3.Switch(
                        checked = autoSpeak, onCheckedChange = setAutoSpeak,
                        modifier = Modifier.semantics { contentDescription = "Auto-speak new typed replies" }
                    )
                }
            }
            if (askResearch && !cameraReadOpen && !isProcessing && isAgentEnabled) {
                Box(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding()) {
            ResearchSheet(onClose = { focus.clearFocus(); askResearch = false }, onCommand = { request ->
                focus.clearFocus(); askResearch = false
                if (!isAgentEnabled) showDisabledDialog = true else if (!isProcessing) {
                    if (activeThreadId == null) activeThreadId = com.unoone.agent.ui.chat.ThreadContinuity.resumeOrNew(conversationThreads.threads)
                    threadRef.set(activeThreadId)
                    viewModel.wireActiveThread(threadProvider)
                    historyOpen = true
                    viewModel.onTextCommand(request)
                }
            })
                }
            } else if (cameraReadOpen) {
                Box(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding()) {
                    CameraReadScreen(
                        voiceModule = viewModel.voiceModuleInstance,
                        onBackground = { cameraStopped = true },
                        onClose = { cameraReadOpen = false }
                    )
                }
            } else {
                Column(Modifier.widthIn(max = 800.dp).fillMaxWidth().weight(1f).verticalScroll(feed)
                    .padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!isAgentEnabled) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                                .semantics {
                                    liveRegion = LiveRegionMode.Assertive
                                    contentDescription = "UnoOne is disabled. All agent activity is inactive."
                                }
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    "UnoOne is disabled",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    "Mic · Speech · TTS · Model · Accessibility · Browser · Network: inactive",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Button(
                                    onClick = viewModel::enableAgent,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp)
                                ) { Text("Enable UnoOne") }
                            }
                        }
                    }

                    if (cameraStopped) {
                        Text("Camera reading stopped when you left. Tap Read text to restart it.",
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    MailPreviewCard()
                    val runtimeMood = com.unoone.agent.voice.VoiceAgentRuntime.diagnostics
                        .collectAsState().value.state.toMood()
                    VoiceLens(
                        mood = when {
                            !isAgentEnabled -> UnoEyeMood.ASLEEP
                            isListening -> UnoEyeMood.LISTENING
                            runtimeMood == UnoEyeMood.SPEAKING -> runtimeMood
                            isProcessing -> UnoEyeMood.THINKING
                            else -> runtimeMood
                        },
                        action = voiceAction, listening = isListening, handsFree = isHandsFree,
                        working = isProcessing, agentEnabled = isAgentEnabled,
                        compact = shortScreen || turns.isNotEmpty() || isProcessing || loadedDocument != null,
                        onClick = { listen(true) }
                    )
                    if (isAgentEnabled && !micGranted && !isProcessing && !isListening && !isHandsFree) {
                        Text(VoiceInputStatus.explanation(micDenied), style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        if (micDenied) {
                            TextButton(onClick = {
                                runCatching {
                                    context.startActivity(com.unoone.agent.PermissionManager.getAppSettingsIntent(context))
                                }.onFailure { onNavigateToSettings() }
                            }) { Text("Review microphone permission") }
                        }
                    }
                    if (hearingNotice.isNotBlank() && !isListening) {
                        Text(hearingNotice, color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    if (isListening) WaveformVisualizer(amplitude, true, Modifier.height(30.dp), barColor = colors.onSurface)
                    if (isProcessing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    // 2026-12-12 owner UX directive (one tap, lay user): when the offline voice engine is
                    // not ready, say so HERE and hand exactly one action. Never hidden, never silent.
                    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
                    val batteryExempt by androidx.compose.runtime.produceState<Boolean?>(initialValue = null) {
                        while (true) {
                            value = try {
                                val pm = appContext.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
                                pm.isIgnoringBatteryOptimizations(appContext.packageName)
                            } catch (_: Throwable) { null }
                            kotlinx.coroutines.delay(6_000)
                        }
                    }
                    val selected = modelStatusViewModel?.brainStatus?.collectAsState()?.value
                    val transfer = modelStatusViewModel?.busy?.collectAsState()?.value == true
                    val transferId = modelStatusViewModel?.progress?.collectAsState()?.value?.modelId
                    val staged = modelStatusViewModel?.rows?.collectAsState()?.value?.any { it.id == expressModelId && it.staged } == true
                    val loading = modelStatusViewModel?.brainBusy?.collectAsState()?.value == true
                    val modelMissing = offlineMode == OfflineMode.NO_MODEL || offlineMode == OfflineMode.LIMITED
                    if (expressState != null) {
                        com.unoone.agent.ui.chat.ExpressSetupCard(
                            express = expressState,
                            modelId = expressModelId,
                            onExpress = { id -> modelStatusViewModel?.startExpressSetup(id) },
                            onConfirmMetered = { modelStatusViewModel?.confirmExpressMetered() },
                            onDismiss = { modelStatusViewModel?.dismissExpressSetup() },
                        )
                    } else if (modelStatusViewModel != null && checkedModel && isAgentEnabled &&
                        !isProcessing && modelMissing && !isListening && !isHandsFree) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("SmartDeploy", style = MaterialTheme.typography.titleMedium)
                                when {
                                    transfer -> {
                                        if (transferId == expressModelId) {
                                            Text("Gemma 4 E2B is downloading. Finish setup to verify and start it automatically when the transfer completes.")
                                            Button(onClick = modelStatusViewModel::finishRunningSetup) { Text("Finish setup automatically") }
                                        } else Text("A download is in progress.")
                                        TextButton(onClick = onNavigateToModels) { Text("View progress") }
                                    }
                                    loading -> Text("Starting your local model…")
                                    staged -> {
                                        Text("Gemma 4 E2B is on this phone. Finish setup without downloading it again.")
                                        Button(onClick = { modelStatusViewModel.startExpressSetup(expressModelId) }) { Text("Finish setup") }
                                    }
                                    selected?.installed == true -> {
                                        Text("Your model is on this phone. Check memory and load it without another download.")
                                        Button(onClick = onNavigateToModels) { Text("Open Model status") }
                                    }
                                    else -> {
                                        Text("Gemma 4 E2B · 2.59 GB from Hugging Face. Check this phone, download, verify and start the model. Use Wi-Fi.")
                                        Button(onClick = { modelStatusViewModel.startExpressSetup(expressModelId) },
                                            modifier = Modifier.fillMaxWidth()) { Text("Automatic model setup") }
                                    }
                                }
                            }
                        }
                    }
                    if (isAgentEnabled && batteryExempt == false && modelMissing && selected?.installed == true) {
                        Text("After a successful check, Gemma 4 E2B can reload when you open UnoOne. If startup was interrupted, load it once in Model status. Allowing background use is optional and may use more battery.",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            runCatching {
                                panelContext.startActivity(com.unoone.agent.PermissionManager.getBatteryOptimizationIntent(appContext))
                            }.onFailure { onNavigateToSettings() }
                        }) { Text("Review battery use") }
                    }
                    // sttSetupState checks live readiness first. Keep all directory and hash work off Main.
                    val sttSetupState by androidx.compose.runtime.produceState<String?>(null, appContext) {
                        while (true) {
                            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching {
                                    (appContext as com.unoone.agent.UnoOneApplication).sharedVoiceModule.sttSetupState()
                                }.getOrNull()
                            }
                            kotlinx.coroutines.delay(4_000)
                        }
                    }
                    if (sttSetupState == "LOADING") {
                        Text(
                            text = "Voice is warming up…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    if (sttSetupState == "MISSING") {
                        Button(onClick = onNavigateToLanguagePacks, modifier = Modifier.fillMaxWidth()) {
                            Text("Set up offline voice")
                        }
                    }
                    if (personalResponse.isNotBlank()) {
                        Text(personalResponse, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    // 2026-11-17: the two document buttons moved to the side panel ("Read a document", "Fill a PDF or DOCX")
                    // so the pinned dock leaves room for the conversation. While one is working, that is said here.
                    if (isLoadingDocument || isFillingDocument) Text(if (isLoadingDocument) "Reading document…" else "Working on document…",
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })

                    if (!isLoadingDocument && isAgentEnabled && documentStatus.isNotBlank()) {
                        Text(documentStatus, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    editableDocument?.let { template ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Offline Document Agent", fontWeight = FontWeight.Bold)
                                        Text(template.displayName, style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            "${template.fields.size} field(s) · saves a verified new copy",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                    IconButton(onClick = viewModel::clearEditableDocument) {
                                        Icon(Icons.Default.Close, contentDescription = "Close Document Agent")
                                    }
                                }
                                template.fields.forEach { field ->
                                    when (field.type) {
                                        com.unoone.agent.phonecontrol.document.DocumentFieldType.BOOLEAN -> {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Checkbox(
                                                    checked = fillValues[field.id].orEmpty().lowercase() in
                                                        setOf("true", "yes", "1", "on", "checked"),
                                                    onCheckedChange = { fillValues[field.id] = it.toString() },
                                                    enabled = !isFillingDocument
                                                )
                                                Text(field.label)
                                            }
                                        }
                                        else -> OutlinedTextField(
                                            value = fillValues[field.id].orEmpty(),
                                            onValueChange = { fillValues[field.id] = it },
                                            label = { Text(field.label) },
                                            supportingText = if (field.options.isNotEmpty()) {
                                                { Text("Options: ${field.options.joinToString().take(180)}") }
                                            } else null,
                                            enabled = !isFillingDocument,
                                            singleLine = field.type != com.unoone.agent.phonecontrol.document.DocumentFieldType.TEXT,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                                Button(
                                    onClick = {
                                        pendingDocumentValues = fillValues.toMap()
                                        val name = template.displayName
                                        val dot = name.lastIndexOf('.')
                                        val completed = if (dot > 0) {
                                            "${name.substring(0, dot)}-completed${name.substring(dot)}"
                                        } else "$name-completed"
                                        if (template.kind == com.unoone.agent.phonecontrol.document.DocumentFillKind.FILLABLE_PDF) {
                                            pdfOutputLauncher.launch(completed)
                                        } else {
                                            docxOutputLauncher.launch(completed)
                                        }
                                    },
                                    enabled = !isFillingDocument && fillValues.values.any { it.isNotBlank() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Save Verified Copy")
                                }
                                if (documentFillMessage.isNotBlank()) {
                                    Text(
                                        documentFillMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                    )
                                }
                            }
                        }
                    }

                    // C8: loaded-document card — shows what was loaded and lets the user ask the brain about it.
                    loadedDocument?.let { doc ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            elevation = CardDefaults.cardElevation(4.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = doc.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = {
                                        viewModel.clearDocument()
                                        documentQuestion = ""
                                    }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove loaded document"
                                        )
                                    }
                                }
                                val kindWord = when (doc.kind) {
                                    com.unoone.agent.core.document.DocKind.PDF -> "PDF, ${doc.pagesOrSheets} page(s)"
                                    com.unoone.agent.core.document.DocKind.IMAGE -> "image (OCR)"
                                    com.unoone.agent.core.document.DocKind.XLSX -> "Excel spreadsheet"
                                    com.unoone.agent.core.document.DocKind.DOCX -> "Word document"
                                    com.unoone.agent.core.document.DocKind.HTML -> "web page"
                                    com.unoone.agent.core.document.DocKind.CSV -> "CSV"
                                    else -> "text"
                                }
                                Text(
                                    text = "$kindWord · ${doc.text.length} characters" +
                                        if (doc.truncated) " · first part only" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = documentQuestion,
                                        onValueChange = { documentQuestion = it },
                                        label = { Text("Ask about this document") },
                                        placeholder = { Text("Summarize this document") },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        enabled = !isProcessing
                                    )
                                    Button(
                                        onClick = {
                                            viewModel.askAboutDocument(documentQuestion)
                                            documentQuestion = ""
                                        },
                                        enabled = !isProcessing && !isLoadingDocument && isAgentEnabled
                                    ) {
                                        Text("Ask")
                                    }
                                }
                                if (isAgentEnabled && !isLoadingDocument) {
                                    documentSummary?.let { extract ->
                                        Text("Document summary", style = MaterialTheme.typography.titleMedium,
                                            modifier = Modifier.padding(top = 12.dp).semantics { heading() })
                                        Text(extract.notice, style = MaterialTheme.typography.bodySmall)
                                        Text(extract.text, style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                    }

                    val accessibilityReady by androidx.compose.runtime.produceState<Boolean?>(initialValue = null) {
                        while (true) {
                            value = try {
                                com.unoone.agent.accessibilitycontrol.UnoOneAccessibilityService.isEnabled()
                            } catch (_: Throwable) { null }
                            kotlinx.coroutines.delay(4_000)
                        }
                    }

                    val canVerify = remember(appContext) { com.unoone.agent.distribution.DistributionPolicy.allowsDeviceAutomation(appContext) }
                    if (canVerify && isAgentEnabled && accessibilityReady == false) {
                        Text("Optional device control is off. Accessibility lets UnoOne read screens and operate other apps for approved actions. You can use local chat without it.",
                            style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = {
                            runCatching {
                                panelContext.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            }.onFailure { onNavigateToSettings() }
                        }) { Text(com.unoone.agent.phonecontrol.ScreenAccess.OPEN_SETTINGS) }
                    }
                    // Home accepts the same reviewed actions as Chat. Never consume a
                    // calendar, mail, note or linked reminder request behind an invisible card.
                    workflowError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (isAgentEnabled && !personalMode && !isProcessing) {
                        workflows.values.lastOrNull { it.threadId == activeThreadId }?.let { state ->
                            androidx.compose.runtime.key(state.id) {
                                var expanded by remember { mutableStateOf(true) }
                                TextButton(onClick = { expanded = !expanded }) {
                                    Text(if (expanded) "Hide request details" else "Show request details")
                                }
                                if (expanded) {
                                    com.unoone.agent.ui.chat.ConversationTaskCard(
                                        state, conversation, onStop = viewModel::cancelCommand,
                                        onPersonalAgent = onNavigateToPersonalAgent,
                                        onConnectedApps = { id ->
                                            viewModel.connectedAppsWorkflowId = id
                                            onNavigateToAppManager()
                                        }
                                    )
                                }
                            }
                        }
                    }
                    if (turns.isNotEmpty() || conversationThreads.threads.isNotEmpty() || isProcessing) {
                        ThreadPreview(conversationThreads, activeThreadId, timeline, isProcessing, historyOpen,
                            onToggle = { historyOpen = !historyOpen },
                            onSelect = { activeThreadId = it; threadRef.set(it); historyOpen = true },
                            onSpeak = { viewModel.readReplyAloud(com.unoone.agent.ui.chat.speechChunks(it)) })
                    }
                    val askDay: () -> Unit = {
                        if (!isAgentEnabled) showDisabledDialog = true else {
                            if (activeThreadId == null) activeThreadId = com.unoone.agent.ui.chat.ThreadContinuity.resumeOrNew(conversationThreads.threads)
                            threadRef.set(activeThreadId)
                            viewModel.wireActiveThread(threadProvider)
                            viewModel.onTextCommand("what's on today")
                        }
                    }
                    if (!isProcessing && !isListening && !isHandsFree && !isLoadingDocument && !isFillingDocument && isAgentEnabled) {
                        if (turns.isEmpty() && loadedDocument == null && editableDocument == null && personalResponse.isBlank()) {
                            Text("How can I help?", style = MaterialTheme.typography.headlineSmall,
                                modifier = Modifier.padding(top = 6.dp).semantics { heading() })
                        }
                        val reply = turns.lastOrNull()?.takeIf { it.role == "assistant" }?.content
                        val suggestions = when {
                            loadedDocument != null -> listOf(
                                HomeShortcut("Summarize", Icons.Default.Description, {
                                    viewModel.askAboutDocument("Summarize this document")
                                }),
                                HomeShortcut("Open notes", Icons.Default.EditNote, onNavigateToNotes)
                            )
                            editableDocument != null -> emptyList()
                            personalMode -> listOf(HomeShortcut("Open notes", Icons.Default.EditNote, onNavigateToNotes))
                            !reply.isNullOrBlank() -> listOf(
                                HomeShortcut("Read last reply", Icons.AutoMirrored.Filled.VolumeUp, {
                                    viewModel.readReplyAloud(com.unoone.agent.ui.chat.speechChunks(reply))
                                }),
                                HomeShortcut("Research", Icons.Default.OpenInBrowser, { askResearch = true })
                            )
                            else -> listOf(
                                HomeShortcut("Research", Icons.Default.OpenInBrowser, { askResearch = true }),
                                HomeShortcut("Read a file", Icons.Default.Description, readDocument)
                            )
                        }
                        if (suggestions.isNotEmpty()) SuggestionStrip(suggestions)
                    }
                    if (isProcessing) {
                        AgentWorkPanel(
                            timeline = timeline,
                            isProcessing = isProcessing,
                            skillCount = skillCount,
                            onNavigateToSkills = onNavigateToSkills
                        )
                    }
                    Text("Shortcuts", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 6.dp).semantics { heading() })
                    HomeShortcuts(
                        busy = isProcessing,
                        onCameraRead = {
                            if (!isAgentEnabled) {
                                showDisabledDialog = true
                            } else if (cameraReadOpen) {
                                cameraReadOpen = false
                            } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                                == PackageManager.PERMISSION_GRANTED
                            ) {
                                cameraReadOpen = true
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        onMessages = {
                            // Use Android's default messaging app, without composing or sending.
                            runCatching {
                                context.startActivity(android.content.Intent.makeMainSelectorActivity(
                                    android.content.Intent.ACTION_MAIN, android.content.Intent.CATEGORY_APP_MESSAGING))
                            }.onFailure { onNavigateToNotificationIntake() }
                        },
                        onEmail = onNavigateToMailAccount,
                        onReminders = onNavigateToOrganizer,
                        onApplications = onNavigateToAppManager,
                        onPower = onNavigateToPeerSync,
                        onReadScreen = {
                            if (!isAgentEnabled) showDisabledDialog = true
                            else viewModel.readScreenViaMediaProjection(context)
                        },
                        onDay = askDay
                    )
                    // Mobile SmartDeploy: the autonomous voice-pack installer speaks HERE, never silently.
                    val sdStatus by com.unoone.agent.smartdeploy.SmartDeployMobile.status
                        .collectAsState(initial = null)
                    val sdPhase by com.unoone.agent.smartdeploy.SmartDeployMobile.phase
                        .collectAsState(initial = com.unoone.agent.smartdeploy.SmartDeployMobile.Phase.IDLE)
                    if (sttSetupState == "READY" && micGranted) {
                        Text("TinyASR is ready for offline speech recognition.", style = MaterialTheme.typography.bodySmall)
                    } else if (sdPhase == com.unoone.agent.smartdeploy.SmartDeployMobile.Phase.INSTALLING ||
                        sdPhase == com.unoone.agent.smartdeploy.SmartDeployMobile.Phase.DEFERRED) {
                        sdStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    } else if (sttSetupState == "LOADING" && sdPhase in setOf(
                        com.unoone.agent.smartdeploy.SmartDeployMobile.Phase.FAILED,
                        com.unoone.agent.smartdeploy.SmartDeployMobile.Phase.REVIEW)) {
                        OutlinedButton(onClick = onNavigateToLanguagePacks) { Text("Review offline voice") }
                    }
                    // 2026-12-12 owner: use the phone's own accessibility settings. UnoOne honors the
                    // system font scale (all text is sp), the system language (news edition, voice),
                    // and now defers screen reading to TalkBack/Select-to-Speak when they are active —
                    // so the phone never reads the screen twice with two different voices.
                    val accessibilityManager = androidx.compose.ui.platform.LocalContext.current
                        .getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                    val touchExploration = accessibilityManager?.isTouchExplorationEnabled == true
                    if (touchExploration) {
                        Text(
                            text = "TalkBack is on — UnoOne keeps replies short and lets TalkBack read the screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }

                    if (!isProcessing && timeline.isNotEmpty()) {
                        AgentWorkPanel(timeline, isProcessing, skillCount, onNavigateToSkills)
                    }
                    HomeDisclosure(if (personalMode) "Advanced · personal text on" else "Advanced controls", advanced) {
                        advanced = !advanced
                    }
                    if (advanced) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = personalMode, enabled = !isProcessing,
                                modifier = Modifier.semantics { contentDescription = "Personal text conversation" },
                                onCheckedChange = { personalMode = it; viewModel.clearPersonalResponse() })
                            Text("Personal text conversation")
                        }
                        if (personalMode) {
                            Text("One local-model reply. Voice still uses device commands.", style = MaterialTheme.typography.bodySmall)
                            DisposableEffect(Unit) { onDispose { reviewedPersonalDraft = null } }
                            com.unoone.agent.personal.PersonalExecutionControls(isProcessing) { reviewedPersonalDraft = it }
                        }
                        if (timeline.isEmpty() && !isProcessing) {
                            AgentWorkPanel(
                                timeline = timeline,
                                isProcessing = isProcessing,
                                skillCount = skillCount,
                                onNavigateToSkills = onNavigateToSkills
                            )
                        }
                        TextButton(onClick = onNavigateToNotes) { Text("Notes") }
                        TextButton(onClick = onNavigateToConnectedApps) { Text("Connected workflows") }
                        Column(Modifier.fillMaxWidth()) {
                            QuickActionButton("Create Note", Icons.Default.EditNote, enabled = !isProcessing) {
                                if (!isAgentEnabled) showDisabledDialog = true else viewModel.onQuickAction("Create Note")
                            }
                            QuickActionButton("Open Chrome", Icons.Default.OpenInBrowser, enabled = !isProcessing) {
                                if (!isAgentEnabled) showDisabledDialog = true else viewModel.onQuickAction("Open Chrome")
                            }
                            QuickActionButton("Calendar", Icons.Default.CalendarMonth, enabled = !isProcessing) {
                                if (!isAgentEnabled) showDisabledDialog = true else viewModel.onQuickAction("Calendar")
                            }
                        }
                    }
                }
                if (queueNotice.isNotBlank()) {
                    Text(queueNotice, modifier = Modifier.padding(8.dp).semantics { liveRegion = LiveRegionMode.Polite })
                }
                Surface(modifier = Modifier.widthIn(max = 800.dp), color = colors.surface, shadowElevation = 6.dp,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val interrupt = isListening || isHandsFree || isProcessing
                        Surface(onClick = { listen(false) }, shape = CircleShape, modifier = Modifier.size(54.dp),
                            color = if (interrupt) colors.error else colors.primary,
                            contentColor = if (interrupt) colors.onError else colors.onPrimary) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(if (interrupt) Icons.Default.Stop else Icons.Default.Mic,
                                    if (interrupt) voiceAction else "Speak one command", modifier = Modifier.size(30.dp))
                            }
                        }
                        OutlinedTextField(value = textInput, onValueChange = { textInput = it },
                            label = { Text(if (personalMode) "Personal text" else "Ask UnoOne", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(20.dp),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }))
                        Button(onClick = send, enabled = canSubmitText && textInput.isNotBlank(),
                            modifier = Modifier.size(48.dp), contentPadding = PaddingValues(0.dp), shape = CircleShape) {
                            Icon(Icons.AutoMirrored.Filled.Send, "Send")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeDisclosure(title: String, open: Boolean, onToggle: () -> Unit) {
    Surface(onClick = onToggle, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().semantics { stateDescription = if (open) "Expanded" else "Collapsed" }) {
        Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
        }
    }
}

@Composable
private fun ThreadPreview(
    conversations: com.unoone.agent.ui.chat.ConversationThreads,
    activeId: String?, timeline: List<TimelineStep>, busy: Boolean, expanded: Boolean,
    onToggle: () -> Unit, onSelect: (String) -> Unit, onSpeak: (String) -> Unit
) {
    var choosing by remember { mutableStateOf(false) }
    val turns = conversations.settledTurns
    val threads = conversations.threads
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { choosing = true }, enabled = threads.isNotEmpty() && !busy) {
                    Text(threads.firstOrNull { it.id == activeId }?.title ?: "New conversation",
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    if (threads.isNotEmpty()) Icon(Icons.Default.ArrowDropDown, "Switch conversation")
                }
                DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    threads.forEach { thread ->
                        DropdownMenuItem(text = { Text(thread.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            enabled = !busy, onClick = { choosing = false; onSelect(thread.id) })
                    }
                }
            }
            IconButton(onClick = onToggle) {
                Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    if (expanded) "Collapse conversation history" else "Expand conversation history (${turns.size} messages)")
            }
        }
        if (expanded && (turns.isNotEmpty() || busy)) {
            val list = rememberLazyListState()
            LaunchedEffect(activeId, turns.lastOrNull()?.id, busy) { list.scrollToItem(0) }
            LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxWidth().heightIn(max = 316.dp)) {
                if (busy) item { com.unoone.agent.ui.chat.LiveStatusBubble(timeline) }
                items(turns.asReversed(), key = { it.id }) { turn ->
                    com.unoone.agent.ui.chat.TurnBubble(role = turn.role, content = turn.content,
                        onSpeak = if (turn.role == "assistant") ({ onSpeak(turn.content) }) else null)
                }
            }
        }
    }
}

private data class HomeShortcut(val title: String, val icon: ImageVector, val action: () -> Unit,
    val description: String = title, val enabled: Boolean = true)

@Composable
private fun SuggestionStrip(suggestions: List<HomeShortcut>) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val perRow = if (maxWidth.value >= 300 * LocalDensity.current.fontScale) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.chunked(perRow).forEach { group ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEachIndexed { index, item ->
                        Surface(onClick = item.action, enabled = item.enabled,
                            color = colors.surface, contentColor = colors.primary,
                            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(if (index == 0) 1.22f else 1f).fillMaxHeight()) {
                            Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                                Icon(item.icon, null, modifier = Modifier.size(20.dp))
                                Text(item.title, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeShortcuts(
    busy: Boolean, onCameraRead: () -> Unit, onMessages: () -> Unit, onEmail: () -> Unit,
    onReminders: () -> Unit, onApplications: () -> Unit, onPower: () -> Unit,
    onReadScreen: () -> Unit, onDay: () -> Unit
) {
    val shortcuts = listOf(
        HomeShortcut("Read text", Icons.Default.Visibility, onCameraRead, Capability.CAMERA_READ.talkBackLabel, !busy),
        HomeShortcut("Read screen", Icons.AutoMirrored.Filled.VolumeUp, onReadScreen, Capability.READ_SCREEN.talkBackLabel, !busy),
        HomeShortcut("Power", Icons.Default.Computer, onPower, "UnoOne Power. Pair with your computer"),
        HomeShortcut("Messages", Icons.Default.ChatBubbleOutline, onMessages, "Messages. Open messaging app or notification intake"),
        HomeShortcut("Email", Icons.Default.Email, onEmail, "Email accounts"),
        HomeShortcut("Reminders", Icons.Default.CalendarMonth, onReminders),
        HomeShortcut("Applications", Icons.Default.Apps, onApplications),
        HomeShortcut("Your day", Icons.Default.EditNote, onDay, enabled = !busy)
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val colors = MaterialTheme.colorScheme
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = (maxWidth.value / (101f * scale)).toInt().coerceIn(1, 3)
        val horizontal = maxWidth.value / columns >= 194f * scale || columns == 1
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shortcuts.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { entry ->
                        val (background, foreground) = when (entry.title) {
                            "Read text" -> colors.secondaryContainer to colors.onSecondaryContainer
                            "Read screen" -> colors.primaryContainer to colors.onPrimaryContainer
                            "Power" -> colors.tertiaryContainer to colors.onTertiaryContainer
                            else -> colors.surface to colors.onSurface
                        }
                        Surface(onClick = entry.action, enabled = entry.enabled,
                            shape = RoundedCornerShape(18.dp), color = background,
                            contentColor = if (entry.enabled) foreground else foreground.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, foreground.copy(alpha = 0.10f)),
                            modifier = Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = entry.description }) {
                            val label: @Composable () -> Unit = {
                                Text(entry.title, style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.clearAndSetSemantics {}, textAlign = TextAlign.Center)
                            }
                            if (horizontal) {
                                Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(entry.icon, null, modifier = Modifier.size(26.dp))
                                    label()
                                }
                            } else {
                                Column(Modifier.heightIn(min = 80.dp).padding(horizontal = 4.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                                    Icon(entry.icon, null, modifier = Modifier.size(26.dp))
                                    label()
                                }
                            }
                        }
                    }
                    repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun AgentWorkPanel(
    timeline: List<TimelineStep>,
    isProcessing: Boolean,
    skillCount: Int,
    onNavigateToSkills: () -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val latest = timeline.lastOrNull()

    LaunchedEffect(isProcessing) {
        if (isProcessing) expanded = true
    }
    LaunchedEffect(timeline.size) {
        if (timeline.isNotEmpty()) runCatching { listState.animateScrollToItem(timeline.lastIndex) }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .semantics {
                contentDescription = "Agent activity, ${if (expanded) "expanded" else "collapsed"}. " +
                    (latest?.let { "Latest: ${it.label}." } ?: "No recent commands.")
            },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        )
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Agent activity", fontWeight = FontWeight.SemiBold)
                    val summary = latest?.let {
                        if (it.detail.isBlank()) it.label else "${it.label} — ${it.detail}"
                    } ?: "No recent commands"
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "Collapse agent activity" else "Expand agent activity"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    if (isProcessing) "Working" else "Activity log",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onNavigateToSkills) {
                    Text("Skills ($skillCount)")
                }
            }

            AnimatedVisibility(visible = expanded) {
                if (timeline.isEmpty()) {
                    Text(
                        "Steps will appear here while the agent understands, checks safety, executes, and verifies.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((timeline.size * 72).coerceIn(72, 190).dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        itemsIndexed(timeline) { index, step ->
                            TimelineStepCard(step, isLatest = index == timeline.lastIndex)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CameraReadScreen(
    voiceModule: com.unoone.agent.voice.VoiceModule,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onBackground: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }
    val previewSessionActive = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    val previewViewRef = remember {
        java.util.concurrent.atomic.AtomicReference<PreviewView?>(null)
    }
    val boundUseCasesRef = remember {
        java.util.concurrent.atomic.AtomicReference<List<androidx.camera.core.UseCase>>(emptyList())
    }
    // C2: "warming up" state shown until the camera provider is ready and bound off the main thread.
    var cameraBound by remember { mutableStateOf(false) }
    var bindFailed by remember { mutableStateOf(false) }
    var slowStart by remember { mutableStateOf(false) }
    LaunchedEffect(cameraBound, bindFailed) {
        slowStart = false
        if (!cameraBound && !bindFailed) { kotlinx.coroutines.delay(12_000); slowStart = true }
    }

    val teardownStarted = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val stopSession: () -> Unit = remember {
        {
            previewSessionActive.set(false)
            if (teardownStarted.compareAndSet(false, true)) {
                // Independent lifetime: disposing the composition must not cancel native cleanup.
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                    previewViewRef.getAndSet(null)?.previewStreamState?.removeObservers(lifecycleOwner)
                    try {
                        val useCases = boundUseCasesRef.getAndSet(emptyList())
                        if (useCases.isNotEmpty() && cameraProviderFuture.isDone) {
                            cameraProviderFuture.get().unbind(*useCases.toTypedArray())
                        }
                    } catch (failure: Exception) {
                        com.unoone.agent.core.util.Logger.e("CameraReadScreen: cleanup failed", failure)
                    }
                }
            }
        }
    }
    DisposableEffect(lifecycleOwner) {
        val displays = context.getSystemService(android.content.Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        val listener = object : android.hardware.display.DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val display = previewViewRef.get()?.display ?: return
                if (!previewSessionActive.get() || display.displayId != displayId) return
                boundUseCasesRef.get().forEach { useCase ->
                    when (useCase) {
                        is ImageAnalysis -> useCase.targetRotation = display.rotation
                        is Preview -> useCase.targetRotation = display.rotation
                    }
                }
            }
        }
        displays.registerDisplayListener(listener, android.os.Handler(android.os.Looper.getMainLooper()))
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && previewSessionActive.get()) {
                stopSession()
                onBackground()
                onClose()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            displays.unregisterDisplayListener(listener)
            stopSession()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    // TextureView-backed preview composes correctly with status/close controls.
                    // SurfaceView mode can consume overlay/accessibility touches on Xiaomi builds.
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                }
                previewViewRef.set(previewView)
                val streamObserver = androidx.lifecycle.Observer<PreviewView.StreamState> { state ->
                    if (previewSessionActive.get()) {
                        cameraBound = state == PreviewView.StreamState.STREAMING
                    }
                }
                previewView.previewStreamState.observe(lifecycleOwner, streamObserver)

                // C2: bind the camera ASYNCHRONOUSLY off the main thread — build the PreviewView
                // immediately so a surface exists, then bind when the future completes.
                cameraProviderFuture.addListener({
                    if (!previewSessionActive.get()) return@addListener
                    try {
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            previewView.display?.let { display -> it.targetRotation = display.rotation }
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview
                        )
                        boundUseCasesRef.set(listOf(preview))
                    } catch (e: Exception) {
                        bindFailed = true
                        cameraBound = false
                        com.unoone.agent.core.util.Logger.e("CameraReadScreen: Camera binding failed", e)
                    }
                }, ContextCompat.getMainExecutor(context))

                previewView
            },
            modifier = Modifier.fillMaxSize()
        )

        // C2: brief "warming up" overlay until the camera is bound (non-frozen, immediate feedback).
        if (!cameraBound) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val waiting = when {
                        bindFailed -> "Camera could not start. Check camera access."
                        slowStart -> "No live preview yet. Close and try again."
                        else -> "Warming up the camera…"
                    }
                    if (!bindFailed && !slowStart) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(40.dp))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = waiting,
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = waiting
                        }
                    )
                }
            }
        }

        if (cameraBound) {
            CameraReadButton(Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp, end = 80.dp),
                voiceModule, { previewViewRef.get() },
                { previewSessionActive.get() })
        }
        // Overlay Close Button
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .size(52.dp)
                .background(Color.Black.copy(alpha = 0.75f), CircleShape)
        ) {
            Icon(Icons.Default.Close, contentDescription = "Close camera reading", tint = Color.White)
        }
    }
}


@Composable
private fun QuickActionButton(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, null)
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
private fun TimelineStepCard(step: TimelineStep, isLatest: Boolean = false) {
    val color = when (step.status) {
        AgentStatus.LISTENING -> ListeningRed
        AgentStatus.TRANSCRIBING -> TranscribingYellow
        AgentStatus.UNDERSTANDING -> UnderstandingBlue
        AgentStatus.TOOL_SELECTED -> MaterialTheme.colorScheme.tertiary
        AgentStatus.SAFETY_CHECK -> SafetyOrange
        AgentStatus.EXECUTING -> ExecutingCyan
        AgentStatus.VERIFYING -> VerifyingTeal
        AgentStatus.SPEAKING -> SpeakingGreen
        AgentStatus.DONE -> DoneGreen
        AgentStatus.FAILED -> FailedRed
        else -> MaterialTheme.colorScheme.onSurface
    }

    // Pulsing animation for executing steps
    val isExecuting = step.status == AgentStatus.EXECUTING
    val infiniteTransition = rememberInfiniteTransition(label = "pulse_${step.timestampMs}")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.5f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )
    val animatedColor by animateColorAsState(
        targetValue = if (isExecuting) color.copy(alpha = pulseAlpha) else color,
        label = "step_color"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isLatest) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        colors = CardDefaults.cardColors(
            containerColor = animatedColor.copy(alpha = 0.1f)
        ),
        shape = RoundedCornerShape(10.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(animatedColor)
            )
            Column {
                Text(
                    text = step.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                AnimatedVisibility(visible = step.detail.isNotBlank()) {
                    Text(
                        text = step.detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                    )
                }
            }
        }
    }
}


/** 2026-11-14 owner: the collapsible left library — old UnoOne's whole surface, one tap away. */
@Composable
private fun UnoOneSidePanel(
    onConversations: () -> Unit,
    onNotes: () -> Unit,
    onMemory: (() -> Unit)? = null,
    onTasks: () -> Unit,
    onSkills: () -> Unit,
    onReminders: () -> Unit,
    onScheduled: () -> Unit,
    onMailAccount: () -> Unit = {},
    onPersonalAgent: () -> Unit,
    onNotificationIntake: () -> Unit,
    onPeerSync: () -> Unit,
    onLogs: () -> Unit,
    onSettings: () -> Unit,
    onModels: () -> Unit,
    // 2026-11-15 owner: hidden functions get side-panel rows, not two-deep gear dives.
    onPrivacy: () -> Unit,
    onAudit: () -> Unit,
    // D1 (2026-11-15): safeguard surfaces are panel rows — secure browser policy and vault lock.
    onVault: () -> Unit,
    onAppManager: () -> Unit,
    onReadDocument: () -> Unit,
    onFillDocument: () -> Unit,
    launchOrConnect: (List<String>) -> Unit
) {
    ModalDrawerSheet {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 2026-11-14 owner: the panel must scroll end-to-end — rows beyond WhatsApp were
                // unreachable because this Column had no scroll.
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
        Text(
            "UnoOne",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
        )
        Text("CHATS", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 18.dp, bottom = 2.dp))
        PanelRow("Conversations", "Your threads and drafts", onConversations)
        PanelRow("Reminders", "Timed · when something happens · repeating", onReminders)
        PanelRow("Scheduled tasks", "Everything queued ahead", onScheduled)
        PanelRow("Mail accounts", "Connect your email addresses · read-only", onMailAccount)
        PanelRow("Notification intake", "Bounded, local, user-granted", onNotificationIntake)

        Text("MY STUFF", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 18.dp, top = 10.dp, bottom = 2.dp))
        PanelRow("Notes", "Everything saved on this phone", onNotes)
        // 2026-12-22 panel audit: view and forget what UnoOne was told to remember — one row.
        onMemory?.let { PanelRow("Memory", "What UnoOne was told to remember", it) }
        PanelRow("Read a document", "PDF · DOCX · Excel · image · text — for UnoOne to read", onReadDocument)
        PanelRow("Fill a PDF or DOCX", "Fill a form on this phone", onFillDocument)
        PanelRow("Tasks", "Work the agent queued", onTasks)
        PanelRow("Skills", "What UnoOne has learned to do", onSkills)
        PanelRow("Personal agent", "One private conversation", onPersonalAgent)

        Text("CONNECTED", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 18.dp, top = 10.dp, bottom = 2.dp))
        PanelRow("Calendar", "Opens the app", { launchOrConnect(listOf("com.google.android.calendar")) })
        PanelRow("WhatsApp", "Missed items, kept local", { launchOrConnect(listOf("com.whatsapp", "com.whatsapp.w4b")) })
        PanelRow("Mail", "Opens Gmail", { launchOrConnect(listOf("com.google.android.gm")) })
        // 2026-11-14 owner: ONE connection surface — the auto-detect manager. The legacy
        // manual-scope row is gone from the panel; the workflow paths route here too.
        PanelRow("Connected apps", "Auto-detected · per-app read/write", onAppManager)

        Text("THIS PHONE ↔ YOUR COMPUTER", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 18.dp, top = 10.dp, bottom = 2.dp))
        // 2026-11-14 owner: pairing lives here in the MAIN panel, not inside Conversations.
        PanelRow("Phone ↔ computer pairing", "View-only vault review · local", onPeerSync)

        Text("SYSTEM", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 18.dp, top = 10.dp, bottom = 2.dp))
        PanelRow("Logs", "What UnoOne did, receipt by receipt", onLogs)
        // 2026-11-15 owner: "history of tasks … hidden functions should all be organized in the
        // side panel" — every previously two-deep or bare-symbol function is now a visible row.
        PanelRow("Audit log", "Elevated-risk actions, receipt by receipt", onAudit)
        // D1 (2026-11-15): safeguard controls stay 1-tap from the panel — browser policy and the
        // vault lock are named rows, not dives into Settings or chat-only paths.
        PanelRow("Local vault", "Opens and locks with your phone's screen lock · no UnoOne password", onVault)
        PanelRow("Privacy & grants", "Online-service toggles · data stays on this phone", onPrivacy)
        PanelRow("Model status", "Brain · speech · vision", onModels)
        Spacer(Modifier.height(14.dp))
        HorizontalDivider(modifier = Modifier.padding(horizontal = 10.dp))
        Spacer(Modifier.height(6.dp))
        // 2026-11-15 owner: Settings promoted from the bare gear symbol to a full panel row —
        // preferences are a top-level function, not a hidden icon.
        PanelRow("Settings", "Preferences · appearance · grants", onSettings)
        Spacer(Modifier.height(6.dp))
    }
    }
}

@Composable
private fun PanelRow(title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .semantics { contentDescription = "Open $title" },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}
