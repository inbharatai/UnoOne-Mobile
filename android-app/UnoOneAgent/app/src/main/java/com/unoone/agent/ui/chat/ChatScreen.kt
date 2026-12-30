package com.unoone.agent.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.unoone.agent.storage.dao.ConversationTurnDao
import com.unoone.agent.ui.components.ConfirmationDialog
import com.unoone.agent.ui.components.WaveformVisualizer
import com.unoone.agent.ui.viewmodel.AgentViewModel
import kotlinx.coroutines.launch

/** Bound text for reading. The offline voice handles playback and sentence timing. */
internal fun speechChunks(raw: String, maxChars: Int = 280, maxTotal: Int = 2400): List<String> {
    require(maxChars >= 2 && maxTotal >= 0)
    fun safeCut(value: String, index: Int): Int =
        if (index in 1 until value.length && value[index].isLowSurrogate() && value[index - 1].isHighSurrogate()) index - 1 else index
    val text = raw.take(safeCut(raw, minOf(maxTotal, raw.length))).trim()
    if (text.isEmpty()) return emptyList()
    val sentences = Regex("(?<=[.!?])\\s+").split(text)
    val chunks = mutableListOf<String>()
    var current = StringBuilder()
    for (sentence in sentences) {
        val s = sentence.trim()
        if (s.isEmpty()) continue
        if (s.length > maxChars) {
            // Oversized sentence: hard-split at word boundaries.
            if (current.isNotEmpty()) { chunks.add(current.toString().trim()); current = StringBuilder() }
            var rest = s
            while (rest.length > maxChars) {
                val boundary = rest.lastIndexOf(' ', maxChars)
                val cut = if (boundary > 0) boundary else safeCut(rest, maxChars)
                chunks.add(rest.substring(0, cut).trim())
                rest = rest.substring(cut).trim()
            }
            if (rest.isNotEmpty()) current.append(rest)
            continue
        }
        if (current.length + s.length + 1 > maxChars) {
            chunks.add(current.toString().trim()); current = StringBuilder()
        }
        current.append(if (current.isEmpty()) "" else " ").append(s)
    }
    if (current.isNotBlank()) chunks.add(current.toString().trim())
    return chunks.filter { it.isNotBlank() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: AgentViewModel,
    conversationDao: ConversationTurnDao,
    modelStatusViewModel: com.unoone.agent.ui.viewmodel.ModelStatusViewModel? = null,
    voiceLanguage: String = "en",
    onVoiceLanguageSelected: (String) -> Unit = {},
    onNavigateToModels: () -> Unit = {},
    onNavigateToPersonalAgent: () -> Unit = {},
    onNavigateToOrganizer: () -> Unit = {},
    onNavigateToAppManager: () -> Unit = {},
) {
    val context = LocalContext.current
    val conversation = remember(viewModel) { viewModel.conversation(context) }
    val conversationStates by conversation.states.collectAsState()
    val conversationRecoveryError by conversation.recoveryError.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val drawerState = rememberDrawerState(androidx.compose.material3.DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    var textInput by rememberSaveable { mutableStateOf("") }
    var personalMode by rememberSaveable { mutableStateOf(false) }
    var reviewedPersonalDraft by remember { mutableStateOf<com.unoone.agent.personal.ReviewedPersonalDraft?>(null) }
    var showDisabledDialog by remember { mutableStateOf(false) }
    var activeThreadId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(activeThreadId) { conversation.attachThread(activeThreadId) }
    fun beginConversation(kind: com.unoone.agent.conversation.WorkflowKind, request: String = "") {
        val thread = activeThreadId ?: java.util.UUID.randomUUID().toString().also { activeThreadId = it }
        // Admit on the original foreground gesture, not after a queued DB write which could
        // return after global Stop and accidentally capture a fresh read generation.
        runCatching { conversation.begin(thread, kind, request) }
        scope.launch { runCatching { conversationDao.ensureThread(thread, "Reviewed local workflow", System.currentTimeMillis()) } }
    }


    val timeline by viewModel.timelineSteps.collectAsState()
    val manualProcessing by viewModel.isProcessing.collectAsState()
    // Express setup: one tap drives detect → download → activate (state owned by the model VM).
    val expressState = modelStatusViewModel?.express?.collectAsState()?.value
    val expressModelId = modelStatusViewModel?.expressDefault?.collectAsState()?.value
        ?: "gemma-4-e2b"
    val personalProcessing by viewModel.personalProcessing.collectAsState()
    val isProcessing = manualProcessing || personalProcessing
    val queueNotice by viewModel.queueNotice.collectAsState()
    val canSubmitText = !personalProcessing && (!personalMode || !isProcessing)
    val amplitude by viewModel.amplitude.collectAsState()
    val pendingConfirmation by viewModel.pendingConfirmation.collectAsState()
    val isListening by viewModel.isListening.collectAsState()
    val isHandsFree by viewModel.isHandsFree.collectAsState()
    val offlineMode by viewModel.offlineMode.collectAsState()
    val isAgentEnabled by viewModel.isAgentEnabled.collectAsState()
    val loadedDocument by viewModel.loadedDocument.collectAsState()
    val personalResponse by viewModel.personalResponse.collectAsState()
    val isReadingReply by viewModel.isReadingReply.collectAsState()
    val organizerRequest by viewModel.organizerRequest.collectAsState()
    val documentStatus by viewModel.documentStatus.collectAsState()

    val (threads, settledTurns) = collectConversationThreads(conversationDao, activeThreadId)

    val readReplyAloud: (String) -> Unit = { replyText ->
        viewModel.readReplyAloud(speechChunks(spokenText(replyText)))
    }

    // Thread continuity: every run rides the active thread while the chat is open.
    // One stable provider per screen, backed by a ref that is written synchronously (no
    // next-composition delay), and cleared on dispose only if it is still this screen's own.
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
    val (autoSpeak, setAutoSpeak) = rememberAutoSpeak(
        viewModel, activeThreadId, threadProvider,
        isAgentEnabled && !isListening && !isHandsFree && !personalMode
    )
    // First open of a fresh install picks the most recent thread once one appears.
    LaunchedEffect(threads.size == 0, activeThreadId) {
        // Latest LIVE thread only — an archived thread kept in the list for unresolved work
        // is never resumed implicitly.
        if (activeThreadId == null) ThreadContinuity.latest(threads)?.let { activeThreadId = it }
    }
    // Keep-alive cadences carried over verbatim from the original lane: the personal bridge
    // poll (200ms) and the offline chip poll (2000ms, VoiceModule state is @Volatile not a Flow).
    LaunchedEffect(Unit) {
        var observedEpoch=com.unoone.agent.vaultbridge.VaultConnection.sessionEpoch()
        while (true) {
            val currentEpoch=com.unoone.agent.vaultbridge.VaultConnection.sessionEpoch()
            if (observedEpoch != currentEpoch || !com.unoone.agent.vaultbridge.VaultConnection.isBridgeAllowed()) { viewModel.clearPersonalResponse(); viewModel.suspendConversationSensitive() }
            observedEpoch=currentEpoch
            kotlinx.coroutines.delay(200)
        }
    }
    LaunchedEffect(Unit) {
        while (true) { viewModel.refreshOfflineMode(); kotlinx.coroutines.delay(2000) }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) { viewModel.stopReadAloud(); viewModel.dismissDocumentReview(); viewModel.dismissOrganizerRequest(); viewModel.clearPersonalResponse(); viewModel.suspendConversationSensitive(); textInput = "" }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { viewModel.suspendConversationSensitive(); lifecycleOwner.lifecycle.removeObserver(observer); viewModel.stopReadAloud(); viewModel.dismissDocumentReview(); viewModel.clearPersonalResponse() }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startListening(context)
    }
    val documentPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.loadDocument(context, uri, runCatching { context.contentResolver.getType(uri) }.getOrNull())
    }

    val listState = rememberLazyListState()
    LaunchedEffect(settledTurns.lastOrNull()?.id, isProcessing) {
        if (settledTurns.isNotEmpty() && !isProcessing) listState.animateScrollToItem(
            (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
    }

    LaunchedEffect(documentStatus) {
        if (documentStatus.isNotBlank()) listState.animateScrollToItem(0)
    }

    val capabilities = listOf(
        CapabilityItem("Read screen", "Speak what is on the screen (eyes-free lane)", true) {
            if (!isAgentEnabled) showDisabledDialog = true else viewModel.readScreenViaMediaProjection(context)
        },
        CapabilityItem("Attach document", "Load a selected PDF/text or supported file for an on-device extract", true) {
            documentPickerLauncher.launch(arrayOf("*/*"))
        },
        CapabilityItem(
            "Summarize document",
            "On-device extract only; question answering is unavailable, source never runs commands",
            loadedDocument != null,
        ) { viewModel.askAboutDocument(textInput); textInput = "" },
        CapabilityItem(
            if (isHandsFree) "Stop hands-free listening" else "Listen mode (hands-free)",
            "Keep listening and answering without tapping",
            true,
        ) {
            when {
                isHandsFree -> viewModel.stopHandsFreeSession()
                !isAgentEnabled -> showDisabledDialog = true
                else -> viewModel.toggleHandsFreeSession(context)
            }
        },
    )

    androidx.compose.material3.ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ChatDrawer(
                threads = threads,
                activeThreadId = activeThreadId,
                onNewChat = {
                    activeThreadId = java.util.UUID.randomUUID().toString()
                    reviewedPersonalDraft = null
                },
                onSelectThread = { activeThreadId = it },
                onArchiveThread = { id ->
                    // Archiving the ACTIVE thread must detach from it, or its settled turns keep rendering.
                    if (activeThreadId == id) activeThreadId = null
                    textInput = ""
                    scope.launch { conversationDao.archiveThread(id) }
                },
            )
        },
    ) {
        Scaffold(
            // 2026-11-14 owner: the type bar hides under the keyboard (edge-to-edge window);
            // consume IME insets here so the composer + send stay visible while typing.
            modifier = Modifier.fillMaxSize().imePadding(),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            "UnoOne",
                            modifier = Modifier.semantics { contentDescription = "UnoOne. Your private assistant." },
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = { scope.launch { drawerState.open() } },
                            modifier = Modifier.semantics { contentDescription = "Open conversations" },
                        ) { Icon(Icons.Filled.Menu, contentDescription = null) }
                    },
                    actions = {
                        TextButton(
                            onClick = onNavigateToModels,
                            modifier = Modifier.semantics {
                                contentDescription = if (!isAgentEnabled) "UnoOne is disabled. Open models"
                                else when (offlineMode) {
                                    com.unoone.agent.ui.viewmodel.OfflineMode.OFFLINE ->
                                        "Model status: fully offline, brain loaded. Open models"
                                    com.unoone.agent.ui.viewmodel.OfflineMode.MODEL_LOADED ->
                                        "Model loaded and running. Open models"
                                    com.unoone.agent.ui.viewmodel.OfflineMode.MODEL_LOADING ->
                                        "Brain is loading. Open models"
                                    com.unoone.agent.ui.viewmodel.OfflineMode.LIMITED ->
                                        "Model status: limited, system fallback in use. Open models"
                                    com.unoone.agent.ui.viewmodel.OfflineMode.NO_MODEL ->
                                        "Model status: no local model. Open models"
                                }
                            },
                        ) {
                            Text(
                                if (!isAgentEnabled) "DISABLED"
                                else when (offlineMode) {
                                    com.unoone.agent.ui.viewmodel.OfflineMode.OFFLINE -> "OFFLINE"
                                    com.unoone.agent.ui.viewmodel.OfflineMode.MODEL_LOADED -> "LOADED"
                                    com.unoone.agent.ui.viewmodel.OfflineMode.MODEL_LOADING -> "LOADING"
                                    com.unoone.agent.ui.viewmodel.OfflineMode.LIMITED -> "LIMITED"
                                    com.unoone.agent.ui.viewmodel.OfflineMode.NO_MODEL -> "NO MODEL"
                                }
                            )
                        }
                        // 2026-11-14 owner: no settings icon here — Settings lives once, as the
                        // symbol at the end of the MAIN left panel.
                    },
                )
            },
        ) { innerPadding ->
            Box(Modifier.fillMaxSize().padding(innerPadding)) {
                Column(Modifier.fillMaxSize()) {
                    // Status strip: 2026-11-14 owner cleanup — one compact control row. The old
                    // layout had two chip rows + two caption walls + duplicate Organizer/Stop
                    // entries; every control now exists exactly once on this screen.
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        AssistChip(
                            onClick = { personalMode = !personalMode; viewModel.clearPersonalResponse() },
                            label = { Text(if (personalMode) "Personal chat" else "Device commands") },
                            modifier = Modifier.semantics {
                                contentDescription = if (personalMode) "Personal chat mode is on. Switch to device commands."
                                else "Device command mode is on. Switch to personal chat."
                            },
                        )
                        AssistChip(
                            onClick = {
                                setAutoSpeak(!autoSpeak)
                            },
                            label = { Text(if (autoSpeak) "Auto-speak: on" else "Auto-speak") },
                            modifier = Modifier.semantics {
                                contentDescription = if (autoSpeak)
                                    "Auto-speak is on. Tap to turn it off."
                                else "Auto-speak is off. Tap to read new typed replies aloud while this chat is open."
                            },
                        )
                        TextButton(onClick = {
                            setAutoSpeak(false)
                            viewModel.cancelCommand()
                        }, modifier = Modifier.semantics { contentDescription = "Cancel the current request and turn off automatic reply reading" }) { Text("Stop") }
                        if (isReadingReply) {
                            TextButton(onClick = { viewModel.stopReadAloud() },
                                modifier = Modifier.semantics { contentDescription = "Stop reading the reply aloud" }) { Text("Stop reading") }
                        }
                        if (isListening || isHandsFree) {
                            AssistChip(
                                onClick = { viewModel.stopHandsFreeSession(); viewModel.stopListening() },
                                label = { Text(if (isHandsFree) "Listening… stop" else "Mic live") },
                                modifier = Modifier.semantics { contentDescription = "Stop listening" },
                            )
                        }
                    }
                    if (isListening || isHandsFree) {
                        WaveformVisualizer(amplitude = amplitude, isActive = isListening || isHandsFree)
                    }
                    if (personalMode) {
                        com.unoone.agent.personal.PersonalExecutionControls(isProcessing) { reviewedPersonalDraft = it }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        item(key = "selected-document") { DocumentSummaryCard(viewModel) }
                        if (expressState != null) {
                            item(key = "express-setup") {
                                ExpressSetupCard(
                                    express = expressState,
                                    modelId = expressModelId,
                                    onExpress = { id -> modelStatusViewModel?.startExpressSetup(id) },
                                    onConfirmMetered = { modelStatusViewModel?.confirmExpressMetered() },
                                    onDismiss = { modelStatusViewModel?.dismissExpressSetup() },
                                )
                            }
                        } else if (offlineMode == com.unoone.agent.ui.viewmodel.OfflineMode.NO_MODEL && !isProcessing) {
                            item(key = "express-setup-idle") {
                                ExpressSetupIdleCard(
                                    modelId = expressModelId,
                                    onExpress = { id -> modelStatusViewModel?.startExpressSetup(id) },
                                )
                            }
                        }
                        conversationRecoveryError?.let { recovery -> item(key="workflow-recovery-error") { Text(recovery, color=MaterialTheme.colorScheme.error) } }
                        items(conversationStates.values.filter { it.threadId == activeThreadId }, key = { "workflow-${it.id}" }) { state ->
                            ConversationTaskCard(state, conversation, onStop = viewModel::cancelCommand, onPersonalAgent = onNavigateToPersonalAgent) { id ->
                                viewModel.connectedAppsWorkflowId = id
                                // 2026-11-14 owner: ONE connection surface. A workflow that needs an
                                // app or account connects through the auto-detect manager now, not
                                // the legacy manual-config screen.
                                onNavigateToAppManager()
                            }
                        }
                        if (settledTurns.isEmpty() && !isProcessing) {
                            item {
                                Text(
                                    "Ask anything.",
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                        items(settledTurns, key = { it.id }) { turn ->
                            val turnContent = turn.content
                            TurnBubble(
                                role = turn.role,
                                content = turnContent,
                                onSpeak = if (turn.role == "assistant") {
                                    { readReplyAloud(turnContent) }
                                } else null,
                            )
                        }
                        if (personalResponse.isNotBlank()) {
                            item { TurnBubble("assistant", personalResponse, onSpeak = { readReplyAloud(personalResponse) }) }
                        }
                        if (isProcessing) { item { LiveStatusBubble(timeline) } }
                    }

                    // 2026-11-14 owner cleanup: ONE deduplicated quick-action set that wraps.
                    // "Read screen" and "Organizer" were each reachable from three places on this
                    // screen (chips + capability menu + drawer/buttons) — they stay in the "+"
                    // menu and drawer only.
                    // While the keyboard is up the chips cede their space to the thread — the owner
                    // saw the conversation vanish under the IME when typing.
                    // While the keyboard is up the chips cede their space to the thread — the owner
                    // saw the conversation vanish under the IME when typing.
                    val imeVisible = androidx.compose.foundation.layout.WindowInsets.ime
                        .getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
                    if (!imeVisible) SuggestionChips(
                        labels = listOf("Morning briefing", "Organize my day", "Remind me", "Create Note", "Read my calendar", "Reply to selected email", "Connected apps"),
                        enabled = isAgentEnabled && !isProcessing,
                        onChip = { label -> when(label) {
                            "Connected apps" -> { viewModel.connectedAppsWorkflowId = null; onNavigateToAppManager() }
                            // 2026-11-14 owner cure: these chips must read directly, not park on a
                            // Continue card. Calendar chip pre-fills today's date (parseable by
                            // ConversationPolicy.requestedCalendarDay → straight to readCalendar);
                            // mail chip pre-fills an explicit inbox read (parseable by
                            // explicitInboxRead → straight to showInbox). Permission / Google
                            // consent gates still show when they are genuinely unset.
                            "Read my calendar" -> beginConversation(
                                com.unoone.agent.conversation.WorkflowKind.LOCAL_CALENDAR,
                                "read my calendar " + java.time.LocalDate.now())
                            "Reply to selected email" -> beginConversation(
                                com.unoone.agent.conversation.WorkflowKind.MAIL_REPLY,
                                "read my inbox")
                            else -> if (OrganizerIntentPolicy.route(label) != null) viewModel.onTextCommand(label) else viewModel.onQuickAction(label)
                        } },
                    )
                    if (queueNotice.isNotBlank()) Text(queueNotice, modifier = Modifier.padding(8.dp))
                    ChatComposer(
                        canSubmitText = canSubmitText,
                        text = textInput,
                        onTextChange = { textInput = it },
                        onSend = {
                            when {
                                !isAgentEnabled -> showDisabledDialog = true
                                !canSubmitText -> Unit
                                !isProcessing && com.unoone.agent.conversation.ConversationPolicy.routes(textInput) != null -> {
                                    beginConversation(checkNotNull(com.unoone.agent.conversation.ConversationPolicy.routes(textInput)), textInput)
                                    textInput = ""
                                }
                                personalMode -> { viewModel.onPersonalTextCommand(context, textInput, reviewedPersonalDraft); textInput = "" }
                                else -> {
                                    // Continue the latest conversation when one exists; mint a new
                                    // thread only when there is none (never split an ongoing one).
                                    if (activeThreadId == null) activeThreadId =
                                        com.unoone.agent.ui.chat.ThreadContinuity.resumeOrNew(threads)
                                    threadRef.set(activeThreadId)   // synchronous: no composition delay
                                    viewModel.wireActiveThread(threadProvider)
                                    viewModel.onTextCommand(textInput); textInput = ""
                                }
                            }
                        },
                        onMic = {
                            when {
                                !isAgentEnabled -> showDisabledDialog = true
                                isListening -> viewModel.stopListening()
                                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                                    viewModel.startListening(context)
                                else -> micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        listening = isListening,
                        isProcessing = isProcessing,
                        capabilities = capabilities,
                    )
                }
            }
        }
    }

    DocumentOutputReviewDialog(viewModel)
    organizerRequest?.let { request ->
        OrganizerRequestDialog(request, viewModel::dismissOrganizerRequest, onNavigateToOrganizer)
    }
    pendingConfirmation?.let { (message, level) ->
        ConfirmationDialog(message = message, level = level, onResult = { viewModel.respondToConfirmation(it) })
    }
    if (showDisabledDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showDisabledDialog = false },
            title = { Text("UnoOne is disabled") },
            text = { Text("Enable UnoOne before listening, observing, processing, speaking or automating.") },
            confirmButton = { TextButton(onClick = { viewModel.enableAgent(); showDisabledDialog = false }) { Text("Enable") } },
            dismissButton = { TextButton(onClick = { showDisabledDialog = false }) { Text("Cancel") } },
        )
    }
}