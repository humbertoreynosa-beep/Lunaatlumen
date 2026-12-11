package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.os.RemoteSessionStatus
import com.example.os.ScreenUiTarget
import com.example.ui.components.LumenWebBrowserSheet
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.background.BackgroundOperationManager
import com.example.data.ai.LumenAiRepository
import com.example.data.ai.createFirebaseBackend
import com.example.data.ai.provider.ByoModelConfigStore
import com.example.data.ai.provider.RoutedInferenceBackend
import com.example.data.auth.AuthResultState
import com.example.data.auth.GoogleSignInHelper
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.model.MailFolder
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.repository.LumenRepository
import com.example.data.service.FirestoreUserProfileService
import com.example.data.service.LocalUserProfileService
import com.example.domain.FormulaEngine
import com.example.domain.LumenDefaults
import com.example.domain.LumenPackage
import com.example.os.ExternalGrantRequest
import com.example.os.ExternalStorageBridge
import com.example.ui.components.CapabilitiesInspectorDialog
import com.example.ui.components.ClipboardTrayBottomSheet
import com.example.ui.components.CommandPaletteDialog
import com.example.ui.components.ModelEndpointDialog
import com.example.ui.components.LumenAuroraBackground
import com.example.ui.components.LumenFloatingSpacesOverlay
import com.example.ui.components.LumenOverviewFanOverlay
import com.example.ui.components.LumenTopHud
import com.example.ui.components.SettingsDialog
import com.example.ui.components.VersionHistoryDialog
import com.example.ui.components.lumenBackdropBlur
import com.example.ui.desktop.DesktopInputBridge
import com.example.ui.desktop.DesktopShellScreen
import com.example.ui.desktop.LunaExternalPresentationHost
import com.example.ui.desktop.PhoneControllerScreen
import com.example.ui.desktop.rememberConnectedExternalDisplay
import com.example.data.ai.AiUiState
import com.example.domain.CoreOrchestrationState
import com.example.os.OrderStatus
import com.example.ui.screens.CodeScreen
import com.example.ui.screens.ComposeDraftState
import com.example.ui.screens.DocsScreen
import com.example.ui.screens.FilesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MailScreen
import com.example.ui.screens.MediaStudioScreen
import com.example.ui.screens.SheetsScreen
import com.example.ui.screens.SlidesScreen
import com.example.ui.screens.SystemActivityScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

private data class PendingExport(
    val suggestedName: String,
    val bytes: ByteArray
)

private data class WorkspaceBootDeps(
    val backgroundManager: BackgroundOperationManager,
    val repository: com.example.data.repository.WorkspaceRepository,
    val profileService: com.example.data.service.UserProfileService,
    val localLlmManager: com.example.data.ai.local.LocalLlmManager,
    val preloadedCoreState: CoreOrchestrationState?,
    val preloadedAutonomousState: com.example.domain.AutonomousMissionState?,
    val preloadedChatHistory: List<LunaChatMessage>
)

@Composable
fun LumenWorkspaceRoot(
    userId: String,
    userDisplayName: String?,
    userEmail: String?,
    isLocalMode: Boolean,
    preferences: LumenPreferences,
    systemAutoLite: Boolean = false,
    onExitLocalMode: () -> Unit = {}
) {
    val appContext = LocalContext.current.applicationContext
    val bootDeps by androidx.compose.runtime.produceState<WorkspaceBootDeps?>(
        initialValue = null,
        key1 = appContext,
        key2 = isLocalMode,
        key3 = userId
    ) {
        value = withContext(Dispatchers.IO) {
            val bg = BackgroundOperationManager.getInstance(appContext)
            com.example.capabilities.CapabilityRegistry.all()
            val repo = if (isLocalMode) {
                bg.sharedLocalRepository
            } else {
                LumenRepository(appContext)
            }
            val profileSvc = if (isLocalMode) {
                LocalUserProfileService()
            } else {
                FirestoreUserProfileService(appContext)
            }
            val directorDir = java.io.File(appContext.filesDir, "luna_director")
            val sandboxDir = java.io.File(appContext.filesDir, "luna_sandbox")
            val coreRestored = runCatching {
                com.example.domain.DirectorJournalStore(directorDir).loadRestorableState(userId)
            }.getOrNull()
            val autoRestored = runCatching {
                com.example.domain.AutonomousJournalStore(directorDir).loadRestorable(userId)
            }.getOrNull()
            val chatRestored = runCatching {
                com.example.domain.LunaChatHistoryStore(directorDir).load(userId)
            }.getOrDefault(emptyList())
            val localLlmMgr = com.example.data.ai.local.LocalLlmManager(appContext).apply {
                refreshModelsAndStatus()
            }
            WorkspaceBootDeps(
                backgroundManager = bg,
                repository = repo,
                profileService = profileSvc,
                localLlmManager = localLlmMgr,
                preloadedCoreState = coreRestored,
                preloadedAutonomousState = autoRestored,
                preloadedChatHistory = chatRestored
            )
        }
    }

    val resolvedDeps = bootDeps
    if (resolvedDeps == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        )
        return
    }

    val backgroundManager = resolvedDeps.backgroundManager
    LaunchedEffect(backgroundManager, userId, userDisplayName, userEmail, isLocalMode) {
        withContext(Dispatchers.IO) {
            backgroundManager.syncSessionContext(
                userId = userId,
                displayName = userDisplayName,
                email = if (isLocalMode) null else userEmail,
                isLocalMode = isLocalMode
            )
        }
    }

    val vm: LumenViewModel = viewModel(
        key = if (isLocalMode) "lumen_vm_local" else "lumen_vm_$userId",
        factory = viewModelFactory {
            initializer {
                LumenViewModel(
                    repository = resolvedDeps.repository,
                    profileService = resolvedDeps.profileService,
                    aiRepository = LumenAiRepository(
                        backendOverride = RoutedInferenceBackend(ByoModelConfigStore.forContext(appContext)) { createFirebaseBackend() },
                        localLlmManager = resolvedDeps.localLlmManager,
                        connectivityChecker = { isDeviceNetworkConnected(appContext) }
                    ),
                    preferences = preferences,
                    currentUserId = userId,
                    currentUserDisplayName = userDisplayName,
                    currentUserEmail = if (isLocalMode) null else userEmail,
                    sandboxRootDir = java.io.File(appContext.filesDir, "luna_sandbox"),
                    directorJournalDir = java.io.File(appContext.filesDir, "luna_director"),
                    osEnvStore = backgroundManager.osEnvStore,
                    backgroundManager = backgroundManager,
                    preloadStoresOnInit = false,
                    preloadedCoreState = resolvedDeps.preloadedCoreState,
                    preloadedAutonomousState = resolvedDeps.preloadedAutonomousState,
                    preloadedChatHistory = resolvedDeps.preloadedChatHistory
                )
            }
        }
    )

    LaunchedEffect(systemAutoLite) {
        vm.updateSystemAutoLite(systemAutoLite)
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val focusManager = LocalFocusManager.current
    val saveableStateHolder = rememberSaveableStateHolder()

    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val profileState by vm.profileState.collectAsStateWithLifecycle()
    val addressClaimState by vm.addressClaimState.collectAsStateWithLifecycle()
    val recipientLookupState by vm.recipientLookupState.collectAsStateWithLifecycle()
    val mailSendState by vm.mailSendState.collectAsStateWithLifecycle()
    val nodesState by vm.nodesState.collectAsStateWithLifecycle()
    val messagesState by vm.messagesState.collectAsStateWithLifecycle()
    val contactsState by vm.contactsState.collectAsStateWithLifecycle()
    val currentSpace by vm.currentSpace.collectAsStateWithLifecycle()
    val mruSpaces by vm.mruSpaces.collectAsStateWithLifecycle()
    val activeFileIds by vm.activeFileIds.collectAsStateWithLifecycle()
    val activeNodeContents by vm.activeNodeContents.collectAsStateWithLifecycle()
    val evaluatedSheets by vm.evaluatedSheets.collectAsStateWithLifecycle()
    val filesScope by vm.filesScope.collectAsStateWithLifecycle()
    val filesFolderId by vm.filesFolderId.collectAsStateWithLifecycle()
    val filesTag by vm.filesTag.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val sheetSel by vm.sheetSel.collectAsStateWithLifecycle()
    val slideIdx by vm.slideIdx.collectAsStateWithLifecycle()
    val selectedSlideElId by vm.selectedSlideElId.collectAsStateWithLifecycle()
    val presentMode by vm.presentMode.collectAsStateWithLifecycle()
    val codePreview by vm.codePreview.collectAsStateWithLifecycle()
    val terminalState by vm.terminalState.collectAsStateWithLifecycle()
    val mailFolder by vm.mailFolder.collectAsStateWithLifecycle()
    val openMailId by vm.openMailId.collectAsStateWithLifecycle()
    val focusMode by vm.focusMode.collectAsStateWithLifecycle()
    val ringMode by vm.ringMode.collectAsStateWithLifecycle()
    val fanOpen by vm.fanOpen.collectAsStateWithLifecycle()
    val paletteOpen by vm.paletteOpen.collectAsStateWithLifecycle()
    val assistantOpen by vm.assistantOpen.collectAsStateWithLifecycle()
    val trayOpen by vm.trayOpen.collectAsStateWithLifecycle()
    val settingsOpen by vm.settingsOpen.collectAsStateWithLifecycle()
    val clipboardTray by vm.clipboardTray.collectAsStateWithLifecycle()
    val coreState by vm.coreState.collectAsStateWithLifecycle()
    val alwaysPreviewPlan by vm.alwaysPreviewCorePlan.collectAsStateWithLifecycle()
    val coreTelemetry by vm.coreTelemetry.collectAsStateWithLifecycle()
    val aiState by vm.aiState.collectAsStateWithLifecycle()
    val aiEngineMode by vm.aiEngineMode.collectAsStateWithLifecycle()
    val localInferenceStatus by vm.localInferenceStatus.collectAsStateWithLifecycle()
    val installedLocalModels by vm.installedLocalModels.collectAsStateWithLifecycle()
    val longTermMemories by vm.longTermMemories.collectAsStateWithLifecycle()
    val mediaGenState by vm.mediaGenState.collectAsStateWithLifecycle()
    val chatHistory by vm.chatHistory.collectAsStateWithLifecycle()
    val pendingChatAttachments by vm.pendingChatAttachments.collectAsStateWithLifecycle()
    val aiLastAction by vm.aiLastAction.collectAsStateWithLifecycle()
    val aiActionsTaken by vm.aiActionsTaken.collectAsStateWithLifecycle()
    val aiShareResult by vm.aiShareResult.collectAsStateWithLifecycle()
    val canUndoAi by vm.canUndoAi.collectAsStateWithLifecycle()
    val saveState by vm.saveState.collectAsStateWithLifecycle()
    val toastMessage by vm.toastMessage.collectAsStateWithLifecycle()
    val desktopState by vm.desktopState.collectAsStateWithLifecycle()
    val capabilityInspectorOpen by vm.capabilityInspectorOpen.collectAsStateWithLifecycle()
    val spawnedProcesses by vm.spawnedProcesses.collectAsStateWithLifecycle()
    val autonomousState by vm.autonomousState.collectAsStateWithLifecycle()
    val capabilityEvents by vm.capabilityEvents.collectAsStateWithLifecycle()
    val osEnvironment by vm.osEnvironment.collectAsStateWithLifecycle()
    val backgroundState by vm.backgroundState.collectAsStateWithLifecycle()
    val systemServices by vm.systemServicesFlow.collectAsStateWithLifecycle()
    val ipcStatus by vm.ipcStatusFlow.collectAsStateWithLifecycle()
    val hardwareTelemetry by vm.hardwareTelemetryFlow.collectAsStateWithLifecycle()
    val diagnosticReport by vm.diagnosticHealthFlow.collectAsStateWithLifecycle()
    val selfDiagnosticReport by vm.selfDiagnosticReport.collectAsStateWithLifecycle()
    val isolatedProblemReport by vm.isolatedProblemReport.collectAsStateWithLifecycle()
    val lastSelfRepairReport by vm.lastSelfRepairReport.collectAsStateWithLifecycle()
    val deviceState by vm.deviceStateFlow.collectAsStateWithLifecycle()
    val unattendedOrders by vm.ordersFlow.collectAsStateWithLifecycle()
    val externalDevices by vm.externalDevicesFlow.collectAsStateWithLifecycle()
    val pendingExtGrant by vm.pendingExternalGrantFlow.collectAsStateWithLifecycle()
    val installedPlugins by vm.installedPluginsFlow.collectAsStateWithLifecycle()
    val remoteAccess by vm.remoteAccessFlow.collectAsStateWithLifecycle()
    val vmCapabilityInspectorTab by vm.capabilityInspectorTab.collectAsStateWithLifecycle()
    val terminalSessions by vm.terminalSessions.collectAsStateWithLifecycle()
    val activeTerminalTabId by vm.activeTerminalTabId.collectAsStateWithLifecycle()
    val splitTerminalTabId by vm.splitTerminalTabId.collectAsStateWithLifecycle()
    val browserState by vm.browserState.collectAsStateWithLifecycle()
    val screenAccessState by vm.screenAccessState.collectAsStateWithLifecycle()

    val detectedDisplay = rememberConnectedExternalDisplay()
    LaunchedEffect(detectedDisplay?.info) {
        vm.updateConnectedExternalDisplay(detectedDisplay?.info)
    }

    var historyTarget by remember { mutableStateOf<LumenNode?>(null) }
    var mailComposeState by remember { mutableStateOf(ComposeDraftState()) }
    var modelEndpointOpen by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<PendingExport?>(null) }
    var isGoogleSigningIn by remember { mutableStateOf(false) }
    var googleAuthError by remember { mutableStateOf<String?>(null) }
    var inspectorInitialTab by remember { mutableStateOf<String?>(null) }
    var pendingSafTarget by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    val safTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        val target = pendingSafTarget
        pendingSafTarget = null
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            vm.onSafTreePicked(
                uri = uri,
                preferredId = target?.first,
                isLocalPrimary = target?.second == true
            )
        }
    }

    LaunchedEffect(pendingExtGrant) {
        val req = pendingExtGrant ?: return@LaunchedEffect
        if (req is ExternalGrantRequest.OpenSafTree) {
            val isLocalPrimary = req.deviceId == ExternalStorageBridge.LOCAL_DEVICE_ID
            val preferred = if (req.deviceId.startsWith("saf_tree_") || req.deviceId == "saf_custom") null else req.deviceId
            pendingSafTarget = if (preferred == null) null else (preferred to isLocalPrimary)
            val intent = req.initialIntent ?: Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
            }
            runCatching { safTreeLauncher.launch(intent) }
                .onFailure { vm.showToast("Unable to open folder access picker") }
        }
        vm.consumePendingExternalGrant()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Persistence and WorkManager sweeps operate even if notification posting is declined.
    }

    fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val allNodes = (nodesState as? UiState.Success)?.data ?: emptyList()
    val allMessages = (messagesState as? UiState.Success)?.data ?: emptyList()
    val allContacts = (contactsState as? UiState.Success)?.data ?: emptyList()

    fun launchExternalMailto(externalEmail: String, cleanSubject: String, cleanBody: String) {
        val mailtoUri = Uri.parse(
            "mailto:${Uri.encode(externalEmail)}?subject=${Uri.encode(cleanSubject)}&body=${Uri.encode(cleanBody)}"
        )
        val intent = Intent(Intent.ACTION_SENDTO, mailtoUri)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            vm.showToast("Saved to Sent; no external email app installed")
        }
    }

    fun launchDeviceShare(subject: String, body: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        try {
            context.startActivity(Intent.createChooser(sendIntent, "Share via"))
        } catch (_: Exception) {
            vm.showToast("No sharing apps available")
        }
    }
    val userProfile = (profileState as? UiState.Success)?.data
    val effectiveLumenEmail = userProfile?.lumenEmail?.takeIf { it.isNotBlank() }
        ?: prefs.customLumenAddress.ifBlank {
            LumenDefaults.defaultLumenAddress(
                userDisplayName,
                if (isLocalMode) null else userEmail
            )
        }
    val unreadMailCount = remember(allMessages) {
        allMessages.count { it.folder == MailFolder.INBOX.wire && it.unread }
    }
    val activeNode = remember(allNodes, currentSpace, activeFileIds) {
        vm.activeNodeFor(currentSpace)
    }

    // Retain visited spaces so switching back preserves scroll positions, drafts, WebViews, and canvas state
    val retainedSpaces = remember { mutableStateListOf(LumenSpace.HOME) }
    LaunchedEffect(currentSpace, prefs.liteMode) {
        focusManager.clearFocus()
        retainedSpaces.remove(currentSpace)
        retainedSpaces.add(currentSpace)
        val cap = if (prefs.liteMode) 3 else LumenSpace.entries.size
        while (retainedSpaces.size > cap) {
            retainedSpaces.removeAt(0)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                vm.flushPendingSaves()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.flushPendingSaves()
        }
    }

    val hostActivity = context as? Activity
    val appRootView = LocalView.current
    DisposableEffect(hostActivity, appRootView, vm) {
        vm.attachScreenWindow(hostActivity?.window, appRootView)
        onDispose {
            vm.attachScreenWindow(null, null)
        }
    }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.clearToast()
    }

    // SAF Import launcher (all stream reading & decoding happens on background threads)
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveDisplayName(context, uri) ?: "imported"
            val mime = context.contentResolver.getType(uri)
            vm.importFromUri(context, uri, fileName, mime)
        }
    }

    // SAF Local LLM Model (.task / .bin) importer without storage permissions
    val localLlmModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            vm.importLocalLlmModel(uri, resolveDisplayName(context, uri))
        }
    }

    // Zero-permission Android Photo Picker for attaching images to Luna conversation
    val chatImagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            vm.attachChatUri(
                context = context,
                uri = uri,
                displayNameHint = resolveDisplayName(context, uri),
                forceImage = true
            )
        }
    }

    // SAF Document Picker for attaching files (code, text, PDF, etc.) to Luna conversation
    val chatFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            vm.attachChatUri(
                context = context,
                uri = uri,
                displayNameHint = resolveDisplayName(context, uri),
                mimeTypeHint = context.contentResolver.getType(uri),
                forceImage = false
            )
        }
    }

    // SAF Export launcher (writes bytes on Dispatchers.IO)
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val payload = pendingExport
        pendingExport = null
        if (uri != null && payload != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(payload.bytes) }
                    }
                    vm.showToast("Saved ${payload.suggestedName}")
                } catch (e: Exception) {
                    vm.showToast(e.localizedMessage ?: "Export failed")
                }
            }
        }
    }

    fun triggerExport(suggestedName: String, bytes: ByteArray) {
        pendingExport = PendingExport(suggestedName, bytes)
        exportLauncher.launch(suggestedName)
    }

    // System back button hierarchy
    BackHandler(
        enabled = screenAccessState.pendingConsentReason != null ||
            browserState.isOpen ||
            historyTarget != null ||
            mailComposeState.open ||
            trayOpen ||
            assistantOpen ||
            paletteOpen ||
            settingsOpen ||
            fanOpen ||
            ringMode != null ||
            desktopState.launcherOpen ||
            desktopState.contextMenuNormPos != null ||
            desktopState.previewEnabled ||
            focusMode ||
            currentSpace != LumenSpace.HOME
    ) {
        when {
            screenAccessState.pendingConsentReason != null -> vm.respondToScreenConsentPrompt(false)
            browserState.isOpen -> vm.closeInAppBrowser()
            historyTarget != null -> historyTarget = null
            mailComposeState.open -> {
                vm.resetMailComposeState()
                mailComposeState = ComposeDraftState()
            }
            trayOpen -> vm.setTrayOpen(false)
            assistantOpen -> vm.setAssistantOpen(false)
            paletteOpen -> vm.setPaletteOpen(false)
            settingsOpen -> vm.setSettingsOpen(false)
            fanOpen -> vm.setFanOpen(false)
            ringMode != null -> vm.closeRing()
            desktopState.launcherOpen || desktopState.contextMenuNormPos != null -> vm.dismissDesktopOverlays()
            desktopState.previewEnabled && !desktopState.isPhysicalExternalDisplay -> vm.setDesktopPreviewEnabled(false)
            focusMode -> vm.setFocusMode(false)
            currentSpace != LumenSpace.HOME -> vm.navigateTo(LumenSpace.HOME)
        }
    }

    val runningProcessCount = remember(spawnedProcesses) {
        spawnedProcesses.count { it.status.equals("running", ignoreCase = true) }
    }
    val activeTaskCount = remember(coreState, autonomousState, unattendedOrders) {
        val coreActive = if (coreState !is CoreOrchestrationState.Idle) 1 else 0
        val autoActive = if (autonomousState.phase.isActiveLoop) 1 else 0
        val orderActive = unattendedOrders.count {
            it.status.isActiveOrPending || it.status == OrderStatus.AWAITING_APPROVAL
        }
        coreActive + autoActive + orderActive
    }
    val orbBusy = aiState is AiUiState.Loading ||
        aiState is AiUiState.Streaming ||
        coreState is CoreOrchestrationState.Planning ||
        coreState is CoreOrchestrationState.Executing ||
        autonomousState.phase.isActiveLoop
    val effRemoteForOrb = remoteAccess.activeSession?.effectiveStatus() ?: RemoteSessionStatus.NONE
    val orbAttention = coreState is CoreOrchestrationState.AwaitingApproval ||
        coreState is CoreOrchestrationState.RecoveryNeeded ||
        unattendedOrders.any { it.status == OrderStatus.AWAITING_APPROVAL } ||
        (!remoteAccess.emergencyStopped && effRemoteForOrb == RemoteSessionStatus.PENDING_APPROVAL)

    val renderSpaceContent: @Composable (LumenSpace) -> Unit = { space ->
        when (space) {
            LumenSpace.HOME -> {
                val effRemoteStatus = remoteAccess.activeSession?.effectiveStatus()
                val remoteLabel = when {
                    remoteAccess.emergencyStopped -> "Remote Killed"
                    effRemoteStatus != null && effRemoteStatus != RemoteSessionStatus.NONE ->
                        "Remote: ${effRemoteStatus.name.lowercase().replace('_', ' ')}"
                    else -> null
                }
                HomeScreen(
                    nodesState = nodesState,
                    unreadMailCount = unreadMailCount,
                    onOpenNode = { vm.openNode(it) },
                    onCreateFile = { type -> vm.createFile(type) },
                    onNavigate = { vm.navigateTo(it) },
                    onImportDevice = { importLauncher.launch(arrayOf("*/*")) },
                    onOpenLuna = { vm.openRing(RingMode.CORE) },
                    onOpenSpaces = { vm.openRing(RingMode.SPACES) },
                    aiState = aiState,
                    coreState = coreState,
                    chatHistory = chatHistory,
                    actionsTaken = aiActionsTaken,
                    canUndoAi = canUndoAi,
                    installedPluginCount = installedPlugins.installed.size,
                    remoteStatusLabel = remoteLabel,
                    onSendMessage = { prompt ->
                        vm.runInteractiveAssistant(
                            userInput = prompt,
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onStopAi = { vm.cancelAi() },
                    onUndoAi = { vm.undoLastAiChanges() },
                    onClearChat = { vm.clearChatHistory() },
                    onApproveCorePlan = {
                        vm.approveCorePlan(
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onCancelCorePlan = { vm.cancelCorePlan() },
                    onResumeCorePlan = {
                        vm.resumeOrRetryCorePlan(
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onReplanCorePlan = {
                        vm.replanCoreTaskFromFailure(
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onSkipCoreStep = {
                        vm.skipFailedAndResumeCorePlan(
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onRollbackCore = { vm.rollbackCoreTaskToSnapshot() },
                    onDismissRecovery = { vm.dismissRecoveryTask() },
                    onOpenLunaTools = { vm.openRing(RingMode.CORE) },
                    autonomousState = autonomousState,
                    unattendedOrders = unattendedOrders,
                    spawnedProcesses = spawnedProcesses,
                    capabilityEvents = capabilityEvents,
                    backgroundState = backgroundState,
                    systemServices = systemServices,
                    onOpenPalette = { vm.setPaletteOpen(true) },
                    onOpenFan = { vm.setFanOpen(true) },
                    onOpenSettings = { vm.setSettingsOpen(true) },
                    onOpenInspector = { vm.setCapabilityInspectorOpen(true) },
                    onToggleDesktopPreview = { vm.toggleDesktopPreview() },
                    liteMode = prefs.liteMode,
                    activeCodeFile = vm.activeNodeFor(LumenSpace.CODE)?.name,
                    gitBranch = terminalState.gitState.headBranch,
                    selfDiagnosticReport = selfDiagnosticReport
                )
            }
            LumenSpace.ACTIVITY -> SystemActivityScreen(
                coreState = coreState,
                autonomousState = autonomousState,
                unattendedOrders = unattendedOrders,
                spawnedProcesses = spawnedProcesses,
                capabilityEvents = capabilityEvents,
                backgroundState = backgroundState,
                systemServices = systemServices,
                ipcStatus = ipcStatus,
                hardwareTelemetry = hardwareTelemetry,
                diagnosticReport = diagnosticReport,
                externalDevices = externalDevices,
                remoteAccess = remoteAccess,
                onOpenLuna = { vm.openRing(RingMode.CORE) },
                onOpenInspector = { vm.setCapabilityInspectorOpen(true) },
                onRefreshTelemetry = {
                    vm.refreshHardwareAndDiagnostics()
                    vm.refreshDeviceState()
                },
                onApproveCorePlan = {
                    vm.approveCorePlan(
                        onExternalEmailHandoff = ::launchExternalMailto,
                        onOpenMailCompose = { to, subject, body ->
                            vm.closeRing()
                            mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                        }
                    )
                },
                onCancelCorePlan = { vm.cancelCorePlan() },
                onResumeCorePlan = {
                    vm.resumeOrRetryCorePlan(
                        onExternalEmailHandoff = ::launchExternalMailto,
                        onOpenMailCompose = { to, subject, body ->
                            vm.closeRing()
                            mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                        }
                    )
                },
                onReplanCorePlan = {
                    vm.replanCoreTaskFromFailure(
                        onExternalEmailHandoff = ::launchExternalMailto,
                        onOpenMailCompose = { to, subject, body ->
                            vm.closeRing()
                            mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                        }
                    )
                },
                onSkipCoreStep = {
                    vm.skipFailedAndResumeCorePlan(
                        onExternalEmailHandoff = ::launchExternalMailto,
                        onOpenMailCompose = { to, subject, body ->
                            vm.closeRing()
                            mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                        }
                    )
                },
                onRollbackCore = { vm.rollbackCoreTaskToSnapshot() },
                onDismissRecovery = { vm.dismissRecoveryTask() },
                onPauseAutonomous = { vm.pauseAutonomousMission() },
                onResumeAutonomous = {
                    vm.resumeAutonomousMission(
                        onExternalEmailHandoff = ::launchExternalMailto,
                        onOpenMailCompose = { to, subject, body ->
                            vm.closeRing()
                            mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                        }
                    )
                },
                onKillAutonomous = { vm.emergencyKillAutonomousMission() },
                onApproveOrder = { vm.approveOrder(it) },
                onRetryOrder = { vm.retryOrder(it) },
                onCancelOrder = { vm.cancelOrder(it) },
                onCancelProcess = { pid -> scope.launch { vm.cancelProcessForInspector(pid) } },
                onRunSweepNow = { vm.runBackgroundSweepNow() },
                onCancelBgJob = { vm.cancelBackgroundJob(it) },
                onControlService = { sid, act -> vm.controlSystemService(sid, act) },
                onRunAutoRecovery = { vm.runAutoRecoveryNow() },
                selfDiagnosticReport = selfDiagnosticReport,
                isolatedProblemReport = isolatedProblemReport,
                lastSelfRepairReport = lastSelfRepairReport,
                onRunSelfCheck = { vm.runSelfDiagnosticNow() },
                onIsolateProblem = { vm.isolateProblemNow() },
                onRunSelfRepair = { vm.runSelfRepairNow() }
            )
            LumenSpace.FILES -> FilesScreen(
                nodesState = nodesState,
                scope = filesScope,
                folderId = filesFolderId,
                activeTag = filesTag,
                searchQuery = searchQuery,
                isGrid = prefs.filesGrid,
                sort = prefs.filesSort,
                onSetScopeFolder = { vm.setFilesScopeFolder(it) },
                onSetQuickScope = { sc, tag -> vm.setFilesQuickScope(sc, tag) },
                onSearchChange = { vm.setSearchQuery(it) },
                onToggleGrid = { vm.toggleFilesGrid() },
                onSetSort = { vm.setFilesSort(it) },
                onCreateFolder = { name, parent -> vm.createFolder(name, parent) },
                onCreateFile = { type, parent -> vm.createFile(type, parentId = parent) },
                onImportDevice = { importLauncher.launch(arrayOf("*/*")) },
                onOpenNode = { vm.openNode(it) },
                onRenameNode = { node, name -> vm.renameNode(node, name) },
                onMoveNode = { node, parent -> vm.moveNode(node, parent) },
                onToggleFavorite = { node -> vm.toggleFavorite(node) },
                onUpdateTags = { node, raw -> vm.updateTags(node, raw) },
                onDuplicateNode = { node -> vm.duplicateNode(node) },
                onExportLumen = { node -> vm.prepareLumenExport(node, ::triggerExport) },
                onTrashNode = { node -> vm.trashNode(node) },
                onRestoreNode = { node -> vm.restoreNode(node) },
                onPurgeNode = { node -> vm.purgeNode(node) },
                onEmptyTrash = { vm.emptyTrash() }
            )
            LumenSpace.DOCS -> {
                val docNode = vm.activeNodeFor(LumenSpace.DOCS)
                val docContent = docNode?.let { activeNodeContents[it.id] ?: vm.activeContentFor(it.id) }
                    ?: emptyMap()
                DocsScreen(
                    node = docNode,
                    activeContent = docContent,
                    saveState = saveState,
                    isLocalMode = isLocalMode,
                    onCreateDoc = { vm.createFile(LumenNodeType.DOC) },
                    onRenameNode = { n, newName -> vm.renameNode(n, newName) },
                    onSaveContent = { n, content, imm -> vm.saveNodeContentDebounced(n, content, imm) },
                    onSaveNow = { n, content -> vm.saveNodeNow(n, content) },
                    onCopyToTray = { vm.addToTray(it) },
                    onExportLumen = { n -> vm.prepareLumenExport(n, ::triggerExport) },
                    onExportHtml = { n ->
                        val htmlBody = vm.activeContentFor(n.id)["html"] as? String ?: ""
                        val htmlDoc = LumenPackage.exportDocHtmlDocument(n.name, htmlBody)
                        triggerExport("${n.name}.html", htmlDoc.toByteArray(StandardCharsets.UTF_8))
                    },
                    onExportTxt = { n ->
                        val htmlBody = vm.activeContentFor(n.id)["html"] as? String ?: ""
                        val txt = LumenPackage.htmlStripToPlain(htmlBody)
                        triggerExport("${n.name}.txt", txt.toByteArray(StandardCharsets.UTF_8))
                    },
                    onOpenHistory = { n -> historyTarget = n },
                    onShowToast = { vm.showToast(it) }
                )
            }
            LumenSpace.SHEETS -> {
                val sheetNode = vm.activeNodeFor(LumenSpace.SHEETS)
                val sheetContent = sheetNode?.let { activeNodeContents[it.id] ?: vm.activeContentFor(it.id) }
                    ?: emptyMap()
                val sheetEval = sheetNode?.let { evaluatedSheets[it.id] }
                SheetsScreen(
                    node = sheetNode,
                    activeContent = sheetContent,
                    evaluated = sheetEval,
                    sel = sheetSel,
                    onCreateSheet = { vm.createFile(LumenNodeType.SHEET) },
                    onRenameNode = { n, newName -> vm.renameNode(n, newName) },
                    onSelectCell = { c, r, extSel -> vm.selectSheetCell(c, r, extSel) },
                    onToggleRangeMode = { vm.toggleSheetRangeMode() },
                    onSetCellValue = { n, c, r, v -> vm.setSheetCellValue(n, c, r, v) },
                    onToggleBold = { n -> vm.toggleSheetBold(n) },
                    onClearSelection = { n -> vm.clearSheetSelection(n) },
                    onAutoSum = { n -> vm.autoSumSheet(n) },
                    onCopySelection = { n, cut -> vm.copySheetSelection(n, cut) },
                    onImportCsv = { importLauncher.launch(arrayOf("text/*", "*/*")) },
                    onExportCsv = { n ->
                        val csv = FormulaEngine.cellsToCsv(
                            LumenDefaults.mapToCells(vm.activeContentFor(n.id))
                        )
                        triggerExport("${n.name}.csv", csv.toByteArray(StandardCharsets.UTF_8))
                    },
                    onExportLumen = { n -> vm.prepareLumenExport(n, ::triggerExport) },
                    onOpenHistory = { n -> historyTarget = n }
                )
            }
            LumenSpace.SLIDES -> {
                val slidesNode = vm.activeNodeFor(LumenSpace.SLIDES)
                val slidesContent = slidesNode?.let { activeNodeContents[it.id] ?: vm.activeContentFor(it.id) }
                    ?: emptyMap()
                SlidesScreen(
                    node = slidesNode,
                    activeContent = slidesContent,
                    slideIdx = slideIdx,
                    selectedElId = selectedSlideElId,
                    presentMode = presentMode,
                    onCreateDeck = { vm.createFile(LumenNodeType.SLIDES) },
                    onRenameNode = { n, newName -> vm.renameNode(n, newName) },
                    onSelectSlide = { idx, size -> vm.selectSlide(idx, size) },
                    onSelectElement = { id -> vm.selectSlideElement(id) },
                    onUpdateDeck = { n, tr -> vm.updateDeck(n, tr) },
                    onSetPresentMode = { on -> vm.setPresentMode(on) },
                    onExportLumen = { n -> vm.prepareLumenExport(n, ::triggerExport) },
                    onOpenHistory = { n -> historyTarget = n },
                    onShowToast = { vm.showToast(it) }
                )
            }
            LumenSpace.MEDIA -> {
                val mediaNode = vm.activeNodeFor(LumenSpace.MEDIA)
                val mediaContent = mediaNode?.let { activeNodeContents[it.id] ?: vm.activeContentFor(it.id) }
                    ?: emptyMap()
                MediaStudioScreen(
                    node = mediaNode,
                    activeContent = mediaContent,
                    onCreateSampleImage = { vm.createOrUpdateSampleImage() },
                    onPickImageUri = { uri, target -> vm.createImageFromUri(context, uri, target) },
                    onRotate = { n, cw ->
                        vm.applyImageTransform(n, { url -> com.example.domain.BitmapUtils.rotate90(url, cw) })
                    },
                    onFlipHorizontal = { n ->
                        vm.applyImageTransform(n, { url -> com.example.domain.BitmapUtils.flip(url, horizontal = true) })
                    },
                    onCropNormalized = { n, l, t, w, h ->
                        vm.applyImageTransform(
                            n,
                            { url -> com.example.domain.BitmapUtils.cropNormalized(url, l, t, w, h) },
                            "Cropped"
                        )
                    },
                    onRevertToOriginal = { n -> vm.revertImageToOriginal(n) },
                    onCopyToTray = { vm.addToTray(it) },
                    onExportPng = { n, url -> vm.preparePngExport(n, url, ::triggerExport) },
                    onExportLumen = { n -> vm.prepareLumenExport(n, ::triggerExport) },
                    onShowToast = { vm.showToast(it) },
                    mediaGenState = mediaGenState,
                    onGenerateAiImage = { prompt -> vm.generateAiImage(prompt, openMediaTab = false) },
                    onGenerateAiImageConfigured = { prompt, aspectRatio, editCurrent ->
                        vm.generateAiImage(
                            prompt = prompt,
                            openMediaTab = false,
                            aspectRatio = aspectRatio,
                            editActiveImage = editCurrent
                        )
                    },
                    onGenerateAiVideo = { prompt -> vm.generateAiVideo(prompt, durationSeconds = 6, openMediaTab = false) },
                    onExportMp4 = { n -> vm.prepareMp4Export(n, ::triggerExport) }
                )
            }
            LumenSpace.MAIL -> {
                val mailAccountSummary by vm.mailAccountSummary.collectAsStateWithLifecycle()
                val mailConnectionTestState by vm.mailConnectionTestState.collectAsStateWithLifecycle()
                val mailInboxSyncState by vm.mailInboxSyncState.collectAsStateWithLifecycle()
                MailScreen(
                    messagesState = messagesState,
                    contactsState = contactsState,
                    activeFolder = mailFolder,
                    openMailId = openMailId,
                    composeState = mailComposeState,
                    userLumenEmail = effectiveLumenEmail,
                    isLocalMode = isLocalMode,
                    addressClaimState = addressClaimState,
                    recipientLookupState = recipientLookupState,
                    mailSendState = mailSendState,
                    mailAccountSummary = mailAccountSummary,
                    mailConnectionTestState = mailConnectionTestState,
                    mailInboxSyncState = mailInboxSyncState,
                    onCheckHandleAvailability = { vm.checkHandleAvailability(it) },
                    onResetAddressClaimState = { vm.resetAddressClaimState() },
                    onUpdateLumenEmail = { vm.updateLumenEmail(it) },
                    onSelectFolder = { vm.setMailFolder(it) },
                    onOpenMail = { vm.openMail(it) },
                    onCloseReader = { vm.closeMailReader() },
                    onOpenCompose = { next ->
                        if (!next.open) vm.resetMailComposeState()
                        mailComposeState = next
                    },
                    onCheckRecipient = { toInput ->
                        vm.checkMailRecipient(toInput, effectiveLumenEmail)
                    },
                    onClearMailSendError = { vm.clearMailSendError() },
                    onTestMailConnection = { vm.testMailTransportConnection(it) },
                    onResetMailConnectionTest = { vm.resetMailConnectionTestState() },
                    onSaveMailTransport = { cfg, onDone -> vm.saveMailTransportConfig(cfg, onDone) },
                    onDisconnectMailTransport = { onDone -> vm.clearMailTransportConfig(onDone) },
                    onSyncExternalInbox = { vm.syncExternalMailInbox() },
                    onSendEmail = { to, subject, body, draftId, onDelivered, onExternalHandoff ->
                        vm.sendComposeEmail(
                            senderLumenEmail = effectiveLumenEmail,
                            rawTo = to,
                            subject = subject,
                            body = body,
                            draftId = draftId,
                            onDelivered = onDelivered,
                            onExternalHandoff = onExternalHandoff
                        )
                    },
                    onSaveDraft = { msg -> vm.saveMail(msg, MailFolder.DRAFTS, "Saved to Drafts") },
                    onToggleUnread = { msg -> vm.toggleMailUnread(msg) },
                    onToggleStarred = { msg -> vm.toggleMailStarred(msg) },
                    onRestoreFromTrash = { msg -> vm.restoreMailFromTrash(msg) },
                    onTrashOrDelete = { msg -> vm.trashOrDeleteMail(msg) },
                    onSaveContact = { n, e, r, f, id -> vm.saveContact(n, e, r, f, id) },
                    onDeleteContact = { vm.deleteContact(it) },
                    onShowToast = { vm.showToast(it) }
                )
            }
            LumenSpace.CODE -> {
                val codeNode = vm.activeNodeFor(LumenSpace.CODE)
                val codeContent = codeNode?.let { activeNodeContents[it.id] ?: vm.activeContentFor(it.id) }
                    ?: emptyMap()
                val runCoreBridge: (String) -> Unit = { prompt ->
                    vm.openRing(RingMode.CORE)
                    vm.runInteractiveAssistant(
                        userInput = prompt,
                        onExternalEmailHandoff = ::launchExternalMailto,
                        onOpenMailCompose = { to, subject, body ->
                            vm.closeRing()
                            mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                        }
                    )
                }
                CodeScreen(
                    node = codeNode,
                    activeContent = codeContent,
                    previewOpen = codePreview,
                    terminalState = terminalState,
                    terminalPrompt = vm.terminalPromptPrefix(),
                    allNodes = allNodes,
                    onRunTerminalCommand = { raw -> vm.runTerminalCommand(raw, runCoreBridge) },
                    onClearTerminal = { vm.clearTerminal() },
                    onAutocompleteTerminal = { raw -> vm.autocompleteTerminal(raw) },
                    terminalSessions = terminalSessions,
                    activeTerminalTabId = activeTerminalTabId,
                    splitTerminalTabId = splitTerminalTabId,
                    externalDevices = externalDevices,
                    onSelectTerminalTab = { vm.selectTerminalTab(it) },
                    onAddTerminalTab = { vm.addTerminalTab() },
                    onCloseTerminalTab = { vm.closeTerminalTab(it) },
                    onToggleTerminalSplit = { vm.toggleSplitTerminal() },
                    onRunTerminalCommandInTab = { sid, raw -> vm.runTerminalCommandInTab(sid, raw, runCoreBridge) },
                    onClearTerminalInTab = { sid -> vm.clearTerminalInTab(sid) },
                    onAutocompleteTerminalInTab = { sid, raw -> vm.autocompleteTerminalInTab(sid, raw) },
                    onMountExternal = { target -> vm.requestExternalMount(target) },
                    onRefreshExternal = { vm.refreshExternalDevices() },
                    onCreateCode = { vm.createFile(LumenNodeType.CODE) },
                    onRenameNode = { n, newName -> vm.renameNode(n, newName) },
                    onTogglePreview = { vm.toggleCodePreview() },
                    onSaveContent = { n, content, imm -> vm.saveNodeContentDebounced(n, content, imm) },
                    onSaveNow = { n, content -> vm.saveNodeNow(n, content) },
                    onCopyToTray = { vm.addToTray(it) },
                    onExportSource = { n, text ->
                        triggerExport(n.name, text.toByteArray(StandardCharsets.UTF_8))
                    },
                    onExportLumen = { n -> vm.prepareLumenExport(n, ::triggerExport) },
                    onOpenHistory = { n -> historyTarget = n },
                    onOpenCapabilitiesInspector = { vm.setCapabilityInspectorOpen(true) },
                    onAnalyzeCode = { n -> vm.analyzeActiveCodeFile(n) },
                    onRunCodeTests = { n -> vm.runActiveCodeTests(n) },
                    onAskLunaAboutCode = { vm.openRing(RingMode.CORE) },
                    onSelfRepairWorkspace = { vm.runSelfRepairNow() },
                    onShowToast = { vm.showToast(it) }
                )
            }
        }
    }

    val renderDesktopShell: @Composable (Modifier) -> Unit = { shellModifier ->
        DesktopShellScreen(
            desktopState = desktopState,
            windowTitleForSpace = { sp ->
                when (sp) {
                    LumenSpace.ACTIVITY -> "$activeTaskCount tasks · $runningProcessCount procs"
                    LumenSpace.MAIL -> if (unreadMailCount > 0) "$unreadMailCount unread" else "Mail"
                    LumenSpace.FILES -> "${allNodes.count { !it.trashed }} items"
                    else -> vm.activeNodeFor(sp)?.name ?: sp.label
                }
            },
            trayCount = clipboardTray.size,
            onOpenSpace = { vm.openDesktopSpace(it) },
            onCreateFile = { type -> vm.createFile(type) },
            onFocusWindow = { vm.focusDesktopWindow(it) },
            onToggleTaskbarWindow = { vm.toggleDesktopTaskbarWindow(it) },
            onMoveWindow = { id, dx, dy, maxW, maxH -> vm.moveDesktopWindow(id, dx, dy, maxW, maxH) },
            onResizeWindow = { id, dw, dh, maxW, maxH -> vm.resizeDesktopWindow(id, dw, dh, maxW, maxH) },
            onMinimizeWindow = { vm.minimizeDesktopWindow(it) },
            onToggleMaximizeWindow = { vm.toggleMaximizeDesktopWindow(it) },
            onSnapWindow = { id, snap -> vm.snapDesktopWindow(id, snap) },
            onCloseWindow = { vm.closeDesktopWindow(it) },
            onCascadeWindows = { vm.cascadeDesktopWindows() },
            onToggleLauncher = { vm.toggleDesktopLauncher() },
            onDismissOverlays = { vm.dismissDesktopOverlays() },
            onOpenPalette = { vm.setPaletteOpen(true) },
            onOpenAssistant = { vm.openRing(RingMode.CORE) },
            onToggleTheme = { vm.toggleDarkTheme() },
            onOpenSettings = { vm.setSettingsOpen(true) },
            onExitPreview = { vm.setDesktopPreviewEnabled(false) },
            modifier = shellModifier,
            hardwareTelemetry = hardwareTelemetry,
            healthyServicesCount = systemServices.count { it.state == com.example.os.ServiceLifecycleState.RUNNING },
            totalServicesCount = systemServices.size,
            backgroundDaemonRunning = backgroundState.daemonRunning,
            lunaIsBusy = orbBusy,
            lunaNeedsAttention = orbAttention,
            activeTaskCount = activeTaskCount,
            runningProcessCount = runningProcessCount,
            onOpenOsStatus = {
                inspectorInitialTab = "OS"
                vm.refreshHardwareAndDiagnostics()
                vm.setCapabilityInspectorOpen(true)
            },
            renderSpaceContent = renderSpaceContent
        )
    }

    // Physical External Display Presentation Host
    LunaExternalPresentationHost(
        detectedDisplay = detectedDisplay,
        darkTheme = prefs.darkTheme,
        liteMode = prefs.liteMode
    ) {
        renderDesktopShell(Modifier.fillMaxSize())
    }

    val hasOverlayOrModal = ringMode != null ||
        fanOpen ||
        paletteOpen ||
        settingsOpen ||
        historyTarget != null ||
        mailComposeState.open ||
        trayOpen ||
        browserState.isOpen ||
        screenAccessState.pendingConsentReason != null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        LumenAuroraBackground(spaceKey = currentSpace)

        if (desktopState.isDesktopActive) {
            val rootView = LocalView.current
            val showInlinePreviewMonitor = !desktopState.isPhysicalExternalDisplay && !desktopState.previewControllerOnly
            if (showInlinePreviewMonitor) {
                DisposableEffect(rootView) {
                    onDispose { DesktopInputBridge.detachDesktopView(rootView) }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .lumenBackdropBlur(active = hasOverlayOrModal, radius = 14.dp)
            ) {
                if (showInlinePreviewMonitor) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.95f)
                            .onGloballyPositioned { coords ->
                                val r = coords.boundsInRoot()
                                DesktopInputBridge.attachDesktopView(
                                    rootView,
                                    RectF(r.left, r.top, r.right, r.bottom)
                                )
                            }
                    ) {
                        renderDesktopShell(Modifier.fillMaxSize())
                    }
                }

                PhoneControllerScreen(
                    desktopState = desktopState,
                    onMoveCursor = { dx, dy -> vm.moveDesktopCursor(dx, dy) },
                    onTapCursor = { vm.tapDesktopCursor() },
                    onRightClickCursor = { vm.rightClickDesktopCursor() },
                    onTogglePressHold = { down -> vm.toggleDesktopPressHold(down) },
                    onScrollAtCursor = { dy -> vm.scrollDesktopAtCursor(dy) },
                    onCycleSensitivity = { vm.cycleDesktopCursorSensitivity() },
                    onKeyPress = { key -> vm.handleDesktopKey(key) },
                    onToggleShift = { vm.toggleDesktopShift() },
                    onToggleCapsLock = { vm.toggleDesktopCapsLock() },
                    onToggleCtrl = { vm.toggleDesktopCtrl() },
                    onToggleAlt = { vm.toggleDesktopAlt() },
                    onToggleSymbols = { vm.toggleDesktopSymbols() },
                    onToggleLauncher = { vm.toggleDesktopLauncher() },
                    onCycleWindow = { vm.cycleDesktopWindow() },
                    onTogglePreviewSplit = if (!desktopState.isPhysicalExternalDisplay) {
                        { vm.toggleDesktopPreviewControllerOnly() }
                    } else null,
                    onExitPreview = if (!desktopState.isPhysicalExternalDisplay) {
                        { vm.setDesktopPreviewEnabled(false) }
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1.05f),
                    hardwareKeyboardAttached = hardwareTelemetry.hardwareKeyboardAttached,
                    onSnapFocusedWindow = { snap ->
                        desktopState.focusedWindowId?.let { wid -> vm.snapDesktopWindow(wid, snap) }
                    },
                    onHardwareHaptic = { vm.triggerHardwareHaptic("tick") },
                    onOpenLunaOnDisplay = { vm.openRing(RingMode.CORE) },
                    onOpenActivityOnDisplay = { vm.openDesktopSpace(LumenSpace.ACTIVITY) }
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .lumenBackdropBlur(active = hasOverlayOrModal, radius = 14.dp)
            ) {
                if (currentSpace != LumenSpace.HOME) {
                    LumenTopHud(
                        currentSpace = currentSpace,
                        mruSpaces = mruSpaces,
                        activeFileName = activeNode?.name,
                        trayCount = clipboardTray.size,
                        focusMode = focusMode,
                        isLocalMode = isLocalMode,
                        userDisplayName = userProfile?.displayName ?: userDisplayName,
                        saveState = saveState,
                        onSelectSpace = { vm.navigateTo(it) },
                        onOpenSpaces = { vm.toggleRing(RingMode.SPACES) },
                        onOpenPalette = { vm.setPaletteOpen(true) },
                        onOpenAssistant = { vm.openRing(RingMode.CORE) },
                        onOpenTray = { vm.setTrayOpen(true) },
                        onToggleFocus = { vm.toggleFocusMode() },
                        onOpenSettings = { vm.setSettingsOpen(true) },
                        modifier = Modifier.onGloballyPositioned { coords ->
                            val r = coords.boundsInRoot()
                            val rw = appRootView.width.coerceAtLeast(1).toFloat()
                            val rh = appRootView.height.coerceAtLeast(1).toFloat()
                            vm.registerScreenTarget(
                                ScreenUiTarget(
                                    tag = "hud_top_bar",
                                    label = "Top Workspace HUD & Navigation",
                                    role = "toolbar",
                                    boundsInRoot = RectF(r.left, r.top, r.right, r.bottom),
                                    normX = ((r.left + r.right) / 2f / rw).coerceIn(0f, 1f),
                                    normY = ((r.top + r.bottom) / 2f / rh).coerceIn(0f, 1f),
                                    onActivate = { vm.openRing(RingMode.SPACES) }
                                )
                            )
                        }
                    )
                }

                val remoteSess = remoteAccess.activeSession
                val effRemoteStatus = remoteSess?.effectiveStatus() ?: RemoteSessionStatus.NONE
                AnimatedVisibility(
                    visible = !remoteAccess.emergencyStopped &&
                        (effRemoteStatus == RemoteSessionStatus.PENDING_APPROVAL ||
                            effRemoteStatus == RemoteSessionStatus.ACTIVE)
                ) {
                    val isPending = effRemoteStatus == RemoteSessionStatus.PENDING_APPROVAL
                    val bannerTint = if (isPending) LumenCoral else LumenMint
                    Surface(
                        color = bannerTint.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, bannerTint.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .testTag("remote_control_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(
                                        if (isPending) com.example.R.string.remote_banner_pending_title
                                        else com.example.R.string.remote_banner_active_title
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${remoteSess?.controllerName ?: "Remote"} · ${remoteSess?.reason ?: ""} · cmds=${remoteSess?.commandsExecuted ?: 0}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isPending) {
                                Button(
                                    onClick = { vm.approveRemoteTakeover(remoteSess?.sessionId) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("remote_banner_approve_btn")
                                ) {
                                    Text(stringResource(com.example.R.string.remote_banner_approve), style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = { vm.denyRemoteTakeover(remoteSess?.sessionId) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("remote_banner_deny_btn")
                                ) {
                                    Text(stringResource(com.example.R.string.remote_banner_deny), style = MaterialTheme.typography.labelSmall)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { vm.revokeRemoteTakeover(remoteSess?.sessionId) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("remote_banner_revoke_btn")
                                ) {
                                    Text(stringResource(com.example.R.string.remote_banner_revoke), style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = { vm.emergencyStopRemoteAccess() },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("remote_banner_kill_btn")
                                ) {
                                    Text(stringResource(com.example.R.string.remote_banner_kill), style = MaterialTheme.typography.labelSmall, color = LumenCoral)
                                }
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    for (space in retainedSpaces) {
                        androidx.compose.runtime.key(space) {
                            val isVisible = space == currentSpace
                            val layerModifier = if (isVisible) {
                                Modifier.fillMaxSize()
                            } else {
                                // Keep composition, remembered scroll positions, drafts, and WebView/Canvas alive
                                // without painting or intercepting touches while inactive.
                                Modifier
                                    .fillMaxSize()
                                    .layout { measurable, constraints ->
                                        measurable.measure(constraints)
                                        layout(0, 0) {}
                                    }
                            }
                            Box(modifier = layerModifier) {
                                saveableStateHolder.SaveableStateProvider(space.name) {
                                    renderSpaceContent(space)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Spatial Grid (Spaces / Create) & Orb-anchored Luna Overlay
        AnimatedVisibility(
            visible = ringMode != null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            ringMode?.let { mode ->
                LumenFloatingSpacesOverlay(
                    mode = mode,
                    currentSpace = currentSpace,
                    spaceFileSummary = { sp ->
                        when (sp) {
                            LumenSpace.HOME -> "${allNodes.count { !it.isFolder && !it.trashed }} files"
                            LumenSpace.ACTIVITY -> "$activeTaskCount tasks · $runningProcessCount procs"
                            LumenSpace.FILES -> "${allNodes.count { it.isFolder && !it.trashed }} folders"
                            LumenSpace.MAIL -> if (unreadMailCount > 0) "$unreadMailCount unread" else "Lumen Mail"
                            else -> vm.activeNodeFor(sp)?.name ?: "Tap to open"
                        }
                    },
                    activeFileName = activeNode?.name,
                    activeCellRef = sheetSel.label,
                    coreState = coreState,
                    aiState = aiState,
                    aiLastAction = aiLastAction,
                    actionsTaken = aiActionsTaken,
                    canUndoAi = canUndoAi,
                    alwaysPreviewPlan = alwaysPreviewPlan,
                    shareResult = aiShareResult,
                    contacts = allContacts,
                    onDismiss = { vm.closeRing() },
                    onSwitchMode = { vm.openRing(it) },
                    onNavigate = { vm.navigateTo(it) },
                    onCreateFile = { vm.createFile(it) },
                    onImportDevice = {
                        vm.closeRing()
                        importLauncher.launch(arrayOf("*/*"))
                    },
                    onComposeMail = {
                        vm.closeRing()
                        vm.navigateTo(LumenSpace.MAIL)
                        mailComposeState = ComposeDraftState(open = true)
                    },
                    onOpenPalette = { vm.setPaletteOpen(true) },
                    onOpenFan = { vm.setFanOpen(true) },
                    onOpenSettings = { vm.setSettingsOpen(true) },
                    onOpenCapabilitiesInspector = { vm.setCapabilityInspectorOpen(true) },
                    onRunAction = { act, input ->
                        vm.runInteractiveAssistant(
                            userInput = input,
                            actionOverride = act,
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onStopAi = { vm.cancelAi() },
                    onApplyAiResult = {
                        vm.applyAiOutputToActiveSpace { subject, body ->
                            vm.closeRing()
                            mailComposeState = ComposeDraftState(open = true, subject = subject, body = body)
                        }
                    },
                    onUndoAi = { vm.undoLastAiChanges() },
                    onToggleAlwaysPreview = { vm.setAlwaysPreviewCorePlan(it) },
                    onToggleCoreStep = { vm.toggleCoreStep(it) },
                    onSelectCoreStepContact = { stepId, contact -> vm.selectCoreStepContact(stepId, contact) },
                    onQuickAddCoreContact = { stepId, name, email -> vm.quickAddCoreContact(stepId, name, email) },
                    onApproveCorePlan = {
                        vm.approveCorePlan(
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onCancelCorePlan = { vm.cancelCorePlan() },
                    onResumeCorePlan = {
                        vm.resumeOrRetryCorePlan(
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onReplanCorePlan = {
                        vm.replanCoreTaskFromFailure(
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onSkipCoreStepAndResume = {
                        vm.skipFailedAndResumeCorePlan(
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onRollbackCoreSnapshot = { vm.rollbackCoreTaskToSnapshot() },
                    onDismissRecovery = { vm.dismissRecoveryTask() },
                    onPickShareContact = { contact, note ->
                        vm.resolveShareDisambiguation(contact, note, ::launchExternalMailto)
                    },
                    onQuickAddAndShare = { name, email, note ->
                        vm.quickAddContactAndShare(name, email, note = note, onExternalEmailHandoff = ::launchExternalMailto)
                    },
                    onShareViaDeviceApps = ::launchDeviceShare,
                    onUpdateContactEmailAndRetry = { contact, newEmail, note ->
                        vm.saveContact(contact.name, newEmail, contact.role, contact.favorite, contact.id)
                        vm.resolveShareDisambiguation(contact.copy(email = newEmail), note, ::launchExternalMailto)
                    },
                    onClearShareResult = { vm.clearAiShareResult() },
                    onAddTray = { txt ->
                        vm.addToTray(
                            com.example.data.model.ClipboardTrayItem.TextItem(
                                LumenDefaults.newUid(),
                                "Luna",
                                System.currentTimeMillis(),
                                txt
                            )
                        )
                        vm.showToast("Copied to Tray")
                    },
                    autonomousState = autonomousState,
                    onSetAutonomyPolicy = { vm.setAutonomyPolicy(it) },
                    onStartAutonomousMission = { goal ->
                        vm.startAutonomousMission(
                            goal = goal,
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onPauseAutonomousMission = { vm.pauseAutonomousMission() },
                    onResumeAutonomousMission = {
                        vm.resumeAutonomousMission(
                            onExternalEmailHandoff = ::launchExternalMailto,
                            onOpenMailCompose = { to, subject, body ->
                                vm.closeRing()
                                mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                            }
                        )
                    },
                    onEmergencyKillAutonomous = { vm.emergencyKillAutonomousMission() },
                    onToggleAutonomousWatcher = { vm.toggleAutonomousWatcher(it) },
                    unattendedOrders = unattendedOrders,
                    onSubmitUnattendedOrder = { prompt, preAuth, speak ->
                        requestNotificationsIfNeeded()
                        vm.submitUnattendedOrder(prompt, preAuth, speak)
                    },
                    onApproveOrder = { vm.approveOrder(it) },
                    onCancelOrder = { vm.cancelOrder(it) },
                    onRetryOrder = { vm.retryOrder(it) },
                    coreTelemetry = coreTelemetry,
                    onRunLunaObjective = { vm.runLunaDeepObjective(it) },
                    onCollectLunaResources = { vm.collectLunaResourcesSnapshot() },
                    onResumeLunaObjective = { vm.resumeLunaDeepObjective() },
                    onExplainLuna = { vm.explainLunaActions() },
                    pluginRegistry = installedPlugins,
                    remoteAccess = remoteAccess,
                    onApproveRemoteSession = { vm.approveRemoteTakeover(it) },
                    onRevokeRemoteSession = { vm.revokeRemoteTakeover(it) },
                    onEmergencyStopRemote = { vm.emergencyStopRemoteAccess() },
                    onOpenPluginsAndRemoteInspector = {
                        inspectorInitialTab = "OS"
                        vm.setCapabilityInspectorOpen(true, initialTab = "OS")
                    },
                    chatHistory = chatHistory,
                    onClearChatHistory = { vm.clearChatHistory() },
                    aiEngineMode = aiEngineMode,
                    localInferenceStatus = localInferenceStatus,
                    installedLocalModels = installedLocalModels,
                    onSetAiEngineMode = { vm.setAiEngineMode(it) },
                    onImportLocalModel = { localLlmModelLauncher.launch(arrayOf("*/*")) },
                    onLoadLocalModel = { vm.loadLocalLlmModel(it) },
                    onUnloadLocalModel = { vm.unloadLocalLlmModel() },
                    onDeleteLocalModel = { vm.deleteLocalLlmModel(it) },
                    longTermMemories = longTermMemories,
                    onDeleteLongTermMemory = { vm.deleteLongTermMemory(it) },
                    pendingAttachments = pendingChatAttachments,
                    onPickChatImage = {
                        chatImagePickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onPickChatFile = {
                        chatFilePickerLauncher.launch(arrayOf("*/*"))
                    },
                    onRemovePendingAttachment = { vm.removePendingChatAttachment(it) },
                    screenAccessAllowed = prefs.screenAccessAllowed,
                    githubUsername = prefs.githubUsername,
                    githubConnected = prefs.githubHasToken,
                    onOpenInAppBrowser = { vm.openInAppBrowser(it) },
                    onToggleScreenAccess = { vm.toggleScreenAccess(it) },
                    onConnectGitHub = { vm.connectGitHubToken(it) },
                    onDisconnectGitHub = { vm.disconnectGitHub() }
                )
            }
        }

        // Overview Fan Overlay
        AnimatedVisibility(
            visible = fanOpen,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            LumenOverviewFanOverlay(
                currentSpace = currentSpace,
                spaceFileSummary = { sp ->
                    when (sp) {
                        LumenSpace.HOME -> "${allNodes.count { !it.isFolder && !it.trashed }} files in workspace"
                        LumenSpace.ACTIVITY -> "$activeTaskCount tasks · $runningProcessCount procs"
                        LumenSpace.FILES -> "${allNodes.count { it.isFolder && !it.trashed }} folders"
                        LumenSpace.MAIL -> if (unreadMailCount > 0) "$unreadMailCount unread messages" else "Lumen Mail"
                        else -> vm.activeNodeFor(sp)?.name ?: "Tap to start"
                    }
                },
                onSelectSpace = { vm.navigateTo(it) },
                onDismiss = { vm.setFanOpen(false) }
            )
        }

        val showFloatingOrb = !desktopState.isDesktopActive &&
            ringMode == null &&
            !fanOpen &&
            !focusMode &&
            currentSpace != LumenSpace.HOME
        if (showFloatingOrb) {
            DisposableEffect(Unit) {
                onDispose { vm.unregisterScreenTarget("luna_floating_orb") }
            }
            com.example.ui.components.LunaInteractionOrb(
                isBusy = orbBusy,
                needsAttention = orbAttention,
                onClick = { vm.openRing(RingMode.CORE) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
                    .onGloballyPositioned { coords ->
                        val r = coords.boundsInRoot()
                        val rw = appRootView.width.coerceAtLeast(1).toFloat()
                        val rh = appRootView.height.coerceAtLeast(1).toFloat()
                        vm.registerScreenTarget(
                            ScreenUiTarget(
                                tag = "luna_floating_orb",
                                label = "Luna Orb Button",
                                role = "button",
                                boundsInRoot = RectF(r.left, r.top, r.right, r.bottom),
                                normX = ((r.left + r.right) / 2f / rw).coerceIn(0f, 1f),
                                normY = ((r.top + r.bottom) / 2f / rh).coerceIn(0f, 1f),
                                onActivate = { vm.openRing(RingMode.CORE) }
                            )
                        )
                    }
            )
        }

        if (browserState.isOpen) {
            LumenWebBrowserSheet(
                controller = vm.browserController,
                state = browserState,
                onScrapeToDocs = { vm.scrapeBrowserPageToDocs(it) },
                onAskLunaAboutPage = { url, dom ->
                    vm.closeInAppBrowser()
                    vm.openRing(RingMode.CORE)
                    vm.runInteractiveAssistant(
                        userInput = "Summarize and extract key information from this web page ($url):\n\n${dom.take(3000)}",
                        onExternalEmailHandoff = ::launchExternalMailto,
                        onOpenMailCompose = { to, subject, body ->
                            vm.closeRing()
                            mailComposeState = ComposeDraftState(open = true, to = to, subject = subject, body = body)
                        }
                    )
                },
                onClose = { vm.closeInAppBrowser() },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("lumen_web_browser_container")
            )
        }

        // Explicit-consent Screen Vision & Control status pulse pill
        AnimatedVisibility(
            visible = screenAccessState.allowed && !screenAccessState.activePulseLabel.isNullOrBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 6.dp, start = 16.dp, end = 16.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, LumenCyan.copy(alpha = 0.6f)),
                shadowElevation = 4.dp,
                modifier = Modifier.testTag("screen_access_pulse_pill")
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Visibility,
                        contentDescription = null,
                        tint = LumenCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = screenAccessState.activePulseLabel.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = { vm.dismissScreenPulse() },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("screen_access_pulse_dismiss_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss screen status",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Explicit-consent prompt when Luna requests screen vision / interaction
        AnimatedVisibility(
            visible = screenAccessState.pendingConsentReason != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.56f))
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, LumenCyan.copy(alpha = 0.5f)),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("screen_consent_prompt")
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = LumenCyan,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = stringResource(com.example.R.string.screen_access_consent_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        screenAccessState.pendingConsentReason?.takeIf { it.isNotBlank() }?.let { reason ->
                            Text(
                                text = reason,
                                style = MaterialTheme.typography.labelMedium,
                                color = LumenCyan
                            )
                        }
                        Text(
                            text = stringResource(com.example.R.string.screen_access_consent_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { vm.respondToScreenConsentPrompt(false) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("screen_consent_deny_btn")
                            ) {
                                Text(stringResource(com.example.R.string.screen_access_deny))
                            }
                            Button(
                                onClick = { vm.respondToScreenConsentPrompt(true) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("screen_consent_allow_btn")
                            ) {
                                Text(stringResource(com.example.R.string.screen_access_allow))
                            }
                        }
                    }
                }
            }
        }

        // Snackbar Host anchored cleanly above the floating Luna Orb / navigation bar
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (showFloatingOrb) 96.dp else 16.dp, start = 16.dp, end = 16.dp)
        )
    }

    // Dialogs & Bottom Sheets
    if (paletteOpen) {
        CommandPaletteDialog(
            nodes = allNodes,
            focusMode = focusMode,
            liteMode = prefs.liteMode,
            onDismiss = { vm.setPaletteOpen(false) },
            onOpenNode = { vm.openNode(it) },
            onNavigate = { vm.navigateTo(it) },
            onCreateFile = { vm.createFile(it) },
            onOpenAssistant = { vm.openRing(RingMode.CORE) },
            onToggleTheme = { vm.toggleDarkTheme() },
            onToggleLite = { vm.toggleLiteMode() },
            onToggleFocus = { vm.toggleFocusMode() },
            onImportDevice = { importLauncher.launch(arrayOf("*/*")) },
            onOpenTray = { vm.setTrayOpen(true) },
            onComposeMail = {
                vm.navigateTo(LumenSpace.MAIL)
                mailComposeState = ComposeDraftState(open = true)
            },
            onOpenSettings = { vm.setSettingsOpen(true) },
            onOpenCapabilitiesInspector = { vm.setCapabilityInspectorOpen(true) },
            desktopPreviewEnabled = prefs.desktopPreviewEnabled,
            onToggleDesktopPreview = { vm.toggleDesktopPreview() },
            onOpenModelEndpoint = { modelEndpointOpen = true }
        )
    }

    if (modelEndpointOpen) {
        ModelEndpointDialog(
            store = remember { ByoModelConfigStore.forContext(appContext) },
            onDismiss = { modelEndpointOpen = false }
        )
    }

    if (trayOpen) {
        ClipboardTrayBottomSheet(
            items = clipboardTray,
            currentSpace = currentSpace,
            onDismiss = { vm.setTrayOpen(false) },
            onInsert = { vm.insertTrayItemIntoCurrentSpace(it) },
            onRemove = { vm.removeTrayItem(it) },
            onClear = { vm.clearTray() }
        )
    }

    if (settingsOpen) {
        SettingsDialog(
            prefs = prefs,
            userEmail = userProfile?.contactEmail ?: userEmail,
            userName = userProfile?.displayName ?: userDisplayName,
            userLumenEmail = effectiveLumenEmail,
            fileCount = allNodes.count { !it.trashed },
            isLocalMode = isLocalMode,
            isSigningIn = isGoogleSigningIn,
            authErrorMessage = googleAuthError,
            onDismiss = {
                googleAuthError = null
                vm.setSettingsOpen(false)
            },
            onUpdateDisplayName = { vm.updateDisplayName(it) },
            onToggleTheme = { vm.toggleDarkTheme() },
            onToggleLite = { vm.toggleLiteMode() },
            onResetLiteAuto = { vm.clearLiteModeOverride() },
            onToggleDesktopPreview = { vm.toggleDesktopPreview() },
            backgroundState = backgroundState,
            onToggleBackgroundPersistence = { enabled ->
                if (enabled) requestNotificationsIfNeeded()
                vm.setBackgroundPersistenceEnabled(enabled)
            },
            onOpenBackgroundInspector = {
                inspectorInitialTab = "BG"
                vm.setCapabilityInspectorOpen(true)
            },
            onOpenCapabilitiesInspector = {
                inspectorInitialTab = null
                vm.setCapabilityInspectorOpen(true)
            },
            onImportDevice = { importLauncher.launch(arrayOf("*/*")) },
            onGoogleSignIn = if (isLocalMode) {
                {
                    if (!isGoogleSigningIn) {
                        isGoogleSigningIn = true
                        googleAuthError = null
                        scope.launch {
                            when (val res = GoogleSignInHelper.signInInteractive(context)) {
                                is AuthResultState.Success -> {
                                    isGoogleSigningIn = false
                                    vm.setSettingsOpen(false)
                                }
                                AuthResultState.Cancelled -> {
                                    isGoogleSigningIn = false
                                }
                                is AuthResultState.Error -> {
                                    isGoogleSigningIn = false
                                    googleAuthError = res.message
                                }
                            }
                        }
                    }
                }
            } else null,
            onSignOut = {
                if (isLocalMode) {
                    onExitLocalMode()
                } else {
                    scope.launch {
                        vm.flushPendingSaves()
                        GoogleSignInHelper.signOut(context)
                    }
                }
            }
        )
    }

    if (capabilityInspectorOpen) {
        CapabilitiesInspectorDialog(
            spawnedProcesses = spawnedProcesses,
            onInvokeCapability = { cid, args, channel ->
                vm.invokeCapabilityForInspector(cid, args, channel)
            },
            onRunCli = { cmd -> vm.executeCliCommandForInspector(cmd) },
            onExecuteMcp = { rpc -> vm.executeMcpForInspector(rpc) },
            onRunInTerminal = { cmd ->
                vm.navigateTo(LumenSpace.CODE)
                vm.runTerminalCommand(cmd)
            },
            onCancelProcess = { pid -> vm.cancelProcessForInspector(pid) },
            capabilityEvents = capabilityEvents,
            osEnvironment = osEnvironment,
            backgroundState = backgroundState,
            initialTab = inspectorInitialTab ?: vmCapabilityInspectorTab,
            onSetBgPersistence = { enabled ->
                if (enabled) requestNotificationsIfNeeded()
                vm.setBackgroundPersistenceEnabled(enabled)
            },
            onSetBgDaemon = { enabled ->
                if (enabled) requestNotificationsIfNeeded()
                vm.setBackgroundDaemonEnabled(enabled)
            },
            onSetBgInterval = { vm.setBackgroundIntervalMinutes(it) },
            onToggleWatchdog = { snap, audit ->
                vm.setBackgroundWatchdogs(snapshotEnabled = snap, codeAuditEnabled = audit)
            },
            onRunBgSweepNow = { vm.runBackgroundSweepNow() },
            onScheduleBgJob = { cap, iv, lbl ->
                if (!backgroundState.config.persistentEnabled) requestNotificationsIfNeeded()
                vm.scheduleBackgroundCapabilityJob(cap, intervalMinutes = iv, label = lbl)
            },
            onCancelBgJob = { vm.cancelBackgroundJob(it) },
            systemServices = systemServices,
            ipcStatus = ipcStatus,
            hardwareTelemetry = hardwareTelemetry,
            diagnosticReport = diagnosticReport,
            onControlService = { sid, act -> vm.controlSystemService(sid, act) },
            onSendIpcPing = { vm.sendIpcTestPing("daemon") },
            onRefreshOsTelemetry = {
                vm.refreshHardwareAndDiagnostics()
                vm.refreshDeviceState()
            },
            onRunAutoRecovery = { vm.runAutoRecoveryNow() },
            deviceState = deviceState,
            unattendedOrders = unattendedOrders,
            onTestDeviceNotify = {
                requestNotificationsIfNeeded()
                vm.testDeviceNotify()
            },
            onTestDeviceSpeak = { vm.testDeviceSpeak() },
            onRefreshDeviceState = { vm.refreshDeviceState() },
            externalDevices = externalDevices,
            onRefreshExternalDevices = { vm.refreshExternalDevices() },
            onRequestExternalMount = { target -> vm.requestExternalMount(target) },
            pluginRegistry = installedPlugins,
            remoteAccess = remoteAccess,
            onInstallPlugin = { id -> vm.installPluginById(id) },
            onTogglePlugin = { id, en -> vm.togglePluginEnabled(id, en) },
            onRunPlugin = { id -> vm.runPluginWorkflow(id) },
            onUninstallPlugin = { id -> vm.uninstallPlugin(id) },
            onStartRemoteServer = { port, host -> vm.startRemoteServer(port, host) },
            onStopRemoteServer = { vm.stopRemoteServer() },
            onRotateRemoteToken = { vm.rotateRemoteToken() },
            onApproveRemoteSession = { sid -> vm.approveRemoteTakeover(sid) },
            onDenyRemoteSession = { sid -> vm.denyRemoteTakeover(sid) },
            onRevokeRemoteSession = { sid -> vm.revokeRemoteTakeover(sid) },
            onEmergencyStopRemote = { vm.emergencyStopRemoteAccess() },
            onClearRemoteEmergencyStop = { vm.clearRemoteEmergencyStop() },
            onDismiss = {
                inspectorInitialTab = null
                vm.setCapabilityInspectorOpen(false)
            }
        )
    }

    historyTarget?.let { target ->
        val freshNode = allNodes.firstOrNull { it.id == target.id } ?: target
        VersionHistoryDialog(
            node = freshNode,
            onLoadRevisions = { id -> vm.loadRevisions(id) },
            onDismiss = { historyTarget = null },
            onRestoreSnapshot = { snapContent -> vm.restoreVersion(freshNode, snapContent) }
        )
    }
}

private fun resolveDisplayName(context: android.content.Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment
    } catch (_: Exception) {
        uri.lastPathSegment
    }
}

private fun isDeviceNetworkConnected(context: android.content.Context): Boolean {
    return runCatching {
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)
}
