package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiAction
import com.example.data.ai.AiAgentPlan
import com.example.data.ai.AiScreenOperation
import com.example.data.ai.AiUiState
import com.example.data.ai.LumenAiRepository
import com.example.data.ai.MediaGenUiState
import com.example.data.ai.OfflineHelpers
import com.example.data.ai.VideoStoryboardScene
import com.example.data.ai.local.AiEngineMode
import com.example.data.ai.local.InstalledLocalModel
import com.example.data.ai.local.LocalInferenceStatus
import com.example.data.ai.local.LunaEpistemicCalibrator
import com.example.data.model.ClipboardTrayItem
import com.example.data.model.DeckContent
import com.example.data.model.FilesScope
import com.example.data.model.FilesSort
import com.example.data.model.LumenContact
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.model.MailFolder
import com.example.data.model.MailMessage
import com.example.data.model.MailSendResult
import com.example.data.model.RecipientLookupResult
import com.example.data.model.ShareContentResult
import com.example.data.model.SheetCell
import com.example.data.model.SlideElement
import com.example.data.model.SlideItem
import com.example.data.model.UserProfile
import com.example.data.model.UserWorkspace
import com.example.data.model.VersionSnapshot
import com.example.data.prefs.LumenPreferences
import com.example.data.prefs.LumenUserPrefs
import com.example.data.prefs.MailTransportStore
import com.example.data.repository.WorkspaceRepository
import com.example.data.service.AddressClaimResult
import com.example.data.service.MailAccountSummary
import com.example.data.service.MailConnectionTestResult
import com.example.data.service.MailInboxSyncResult
import com.example.data.service.MailTransportConfig
import com.example.data.service.RealEmailSendResult
import com.example.data.service.RealEmailService
import com.example.data.service.RealSmtpAndRelayEmailService
import com.example.data.service.UserProfileService
import com.example.domain.AuthorizationPolicyEvaluator
import com.example.domain.AuthorizationStatus
import com.example.domain.AutonomyBudget
import com.example.domain.AutonomousDecision
import com.example.domain.AutonomousJournalStore
import com.example.domain.AutonomousMissionState
import com.example.domain.AutonomyPhase
import com.example.domain.AutonomyPolicy
import com.example.domain.BitmapUtils
import com.example.domain.BuiltinAutonomousWatchers
import com.example.domain.CodeIntelligenceEngine
import com.example.domain.ContactResolution
import com.example.domain.ContactShareHelper
import com.example.domain.CoreOrchestrationState
import com.example.domain.CorePlannedStep
import com.example.domain.CoreRiskClassifier
import com.example.domain.CoreRiskLevel
import com.example.domain.CoreStepStatus
import com.example.domain.DirectorAutonomousEngine
import com.example.domain.DirectorJournalStore
import com.example.domain.DirectorResultInspector
import com.example.domain.JournalPhase
import com.example.domain.LunaCoreTelemetrySnapshot
import com.example.domain.LunaLongTermMemoryEngine
import com.example.domain.LunaMultiAgentOrchestrator
import com.example.domain.LunaParameterBounds
import com.example.domain.LunaReasoningEngine
import com.example.domain.LunaResourceCollector
import com.example.domain.LunaSandboxVerifier
import com.example.domain.PersistedDirectorTask
import com.example.domain.SpecialistAgentRole
import com.example.domain.StepInspectionVerdict
import com.example.domain.DesktopModeState
import com.example.domain.DesktopWindowReducer
import com.example.domain.DesktopWindowSnap
import com.example.domain.ExternalDisplayInfo
import com.example.domain.FormulaEngine
import com.example.domain.HtmlSanitizer
import com.example.domain.LumenDefaults
import com.example.domain.LumenPackage
import com.example.domain.TerminalGitState
import com.example.domain.TerminalOutputLine
import com.example.domain.TerminalSessionState
import com.example.domain.WebBrowserAndScraperEngine
import com.example.domain.TerminalWorkspaceActions
import com.example.domain.TerminalWorkspaceSnapshot
import com.example.domain.UnpackedLumenFile
import com.example.domain.VideoGeneratorUtils
import com.example.domain.WorkspaceTerminalEngine
import com.example.background.BackgroundOperationManager
import com.example.background.BackgroundRuntimeSnapshot
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityCliAdapter
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityInvocationEvent
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityResult
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.capabilities.DirectorCapabilityHarness
import com.example.capabilities.DirectorPlanSnapshot
import com.example.capabilities.MailListResult
import com.example.capabilities.MailSendOutcome
import com.example.capabilities.McpCapabilityServer
import com.example.capabilities.MkdirOutcome
import com.example.capabilities.MoveRenameOutcome
import com.example.capabilities.OsEnvironmentStore
import com.example.capabilities.PlanRevisionAction
import com.example.capabilities.PlanStepSnapshot
import com.example.capabilities.SandboxResourceLimits
import com.example.capabilities.SandboxedProcessManager
import com.example.capabilities.SnapshotDiffResult
import com.example.capabilities.SnapshotRestoreOutcome
import com.example.capabilities.SpawnedProcessRecord
import com.example.capabilities.WorkspaceSnapshot
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.capabilities.WriteFileOutcome
import com.example.capabilities.inferLangForFileName
import com.example.capabilities.inferTypeForFileName
import com.example.os.ApprovalGrant
import com.example.os.ExternalGrantRequest
import com.example.os.ExternalStorageBridge
import com.example.os.MountedExternalDevice
import com.example.os.UnifiedAuthorizationAuthority
import com.example.ui.desktop.DesktopInputBridge
import com.example.ui.desktop.DesktopKeyAction
import java.io.File
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface AddressClaimUiState {
    data object Idle : AddressClaimUiState
    data object Checking : AddressClaimUiState
    data class Available(val previewEmail: String) : AddressClaimUiState
    data class Taken(val requestedEmail: String, val suggestions: List<String>) : AddressClaimUiState
    data class Invalid(val reason: String) : AddressClaimUiState
    data object Saving : AddressClaimUiState
    data class Claimed(val email: String) : AddressClaimUiState
    data class Error(val message: String) : AddressClaimUiState
}

sealed interface WorkspaceSaveState {
    data object Idle : WorkspaceSaveState
    data class Saving(val documentName: String) : WorkspaceSaveState
    data class Saved(val documentName: String, val timestampMs: Long) : WorkspaceSaveState
    data class Error(val message: String) : WorkspaceSaveState
}

sealed interface RecipientLookupUiState {
    data object Idle : RecipientLookupUiState
    data object Checking : RecipientLookupUiState
    data class Resolved(val result: RecipientLookupResult) : RecipientLookupUiState
    data class Error(val message: String) : RecipientLookupUiState
}

sealed interface MailSendUiState {
    data object Idle : MailSendUiState
    data object Sending : MailSendUiState
    data class Failed(val message: String) : MailSendUiState
}

sealed interface MailConnectionTestUiState {
    data object Idle : MailConnectionTestUiState
    data object Testing : MailConnectionTestUiState
    data class Success(val message: String) : MailConnectionTestUiState
    data class Failed(val message: String) : MailConnectionTestUiState
}

sealed interface MailInboxSyncUiState {
    data object Idle : MailInboxSyncUiState
    data object Syncing : MailInboxSyncUiState
    data class Synced(val newCount: Int, val sourceLabel: String) : MailInboxSyncUiState
    data class Failed(val message: String) : MailInboxSyncUiState
}

enum class RingMode { SPACES, CREATE, CORE }

data class LunaChatMessage(
    val id: String = LumenDefaults.newUid(),
    val isUser: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val actionsTaken: List<String> = emptyList(),
    val isFallback: Boolean = false,
    val attachmentLabels: List<String> = emptyList()
)

data class SheetSelectionState(
    val selCol: Int = 0,
    val selRow: Int = 0,
    val anchorCol: Int = 0,
    val anchorRow: Int = 0,
    val rangeMode: Boolean = false
) {
    val c0: Int get() = minOf(selCol, anchorCol)
    val c1: Int get() = maxOf(selCol, anchorCol)
    val r0: Int get() = minOf(selRow, anchorRow)
    val r1: Int get() = maxOf(selRow, anchorRow)
    val label: String
        get() = if (c0 != c1 || r0 != r1) {
            "${FormulaEngine.refName(c0, r0)}:${FormulaEngine.refName(c1, r1)}"
        } else {
            FormulaEngine.refName(selCol, selRow)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LumenViewModel(
    private val repository: WorkspaceRepository,
    private val profileService: UserProfileService,
    private val aiRepository: LumenAiRepository,
    private val preferences: LumenPreferences,
    private val currentUserId: String,
    private val currentUserDisplayName: String?,
    private val currentUserEmail: String? = null,
    private val sandboxRootDir: File? = null,
    private val directorJournalDir: File? = null,
    private val osEnvStore: OsEnvironmentStore = OsEnvironmentStore(),
    private val backgroundManager: BackgroundOperationManager? = null,
    private val preloadStoresOnInit: Boolean = true,
    preloadedCoreState: CoreOrchestrationState? = null,
    preloadedAutonomousState: AutonomousMissionState? = null,
    preloadedChatHistory: List<LunaChatMessage>? = null,
    private val mailTransportStore: MailTransportStore = preferences,
    private val realEmailService: RealEmailService = RealSmtpAndRelayEmailService()
) : ViewModel() {

    private val _systemAutoLite = MutableStateFlow(false)

    val prefs: StateFlow<LumenUserPrefs> = combine(preferences.prefsFlow, _systemAutoLite) { p, autoLite ->
        p.copy(liteMode = p.liteModeOverride ?: autoLite)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), LumenUserPrefs())

    val mailAccountSummary: StateFlow<MailAccountSummary> = mailTransportStore.mailTransportConfigFlow
        .map { it.redactedSummary() }
        .catch { emit(MailAccountSummary()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), MailAccountSummary())

    val profileState: StateFlow<UiState<UserProfile?>> = profileService.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            val root = fsErr ?: error
            Log.w(TAG, "Error observing user profile", root)
            emit(UiState.Error(root.localizedMessage ?: "Failed to load user profile"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val workspaceState: StateFlow<UiState<UserWorkspace?>> = repository.observeWorkspace(currentUserId)
        .map<UserWorkspace?, UiState<UserWorkspace?>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            val root = fsErr ?: error
            Log.w(TAG, "Error observing workspace", root)
            emit(UiState.Error(root.localizedMessage ?: "Failed to load workspace metadata"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    private val _addressClaimState = MutableStateFlow<AddressClaimUiState>(AddressClaimUiState.Idle)
    val addressClaimState: StateFlow<AddressClaimUiState> = _addressClaimState.asStateFlow()
    private var availabilityJob: Job? = null

    private val _recipientLookupState = MutableStateFlow<RecipientLookupUiState>(RecipientLookupUiState.Idle)
    val recipientLookupState: StateFlow<RecipientLookupUiState> = _recipientLookupState.asStateFlow()
    private var recipientLookupJob: Job? = null

    private val _mailSendState = MutableStateFlow<MailSendUiState>(MailSendUiState.Idle)
    val mailSendState: StateFlow<MailSendUiState> = _mailSendState.asStateFlow()

    private val _mailConnectionTestState =
        MutableStateFlow<MailConnectionTestUiState>(MailConnectionTestUiState.Idle)
    val mailConnectionTestState: StateFlow<MailConnectionTestUiState> =
        _mailConnectionTestState.asStateFlow()

    private val _mailInboxSyncState =
        MutableStateFlow<MailInboxSyncUiState>(MailInboxSyncUiState.Idle)
    val mailInboxSyncState: StateFlow<MailInboxSyncUiState> =
        _mailInboxSyncState.asStateFlow()

    private val _saveState = MutableStateFlow<WorkspaceSaveState>(WorkspaceSaveState.Idle)
    val saveState: StateFlow<WorkspaceSaveState> = _saveState.asStateFlow()

    val nodesState: StateFlow<UiState<List<LumenNode>>> = repository.observeNodes(currentUserId)
        .map<List<LumenNode>, UiState<List<LumenNode>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            val root = fsErr ?: error
            Log.w(TAG, "Error observing nodes", root)
            emit(UiState.Error(root.localizedMessage ?: "Failed to load workspace files"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val messagesState: StateFlow<UiState<List<MailMessage>>> = repository.observeMessages(currentUserId)
        .map<List<MailMessage>, UiState<List<MailMessage>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            val root = fsErr ?: error
            Log.w(TAG, "Error observing mail", root)
            emit(UiState.Error(root.localizedMessage ?: "Failed to load mailbox"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val contactsState: StateFlow<UiState<List<LumenContact>>> = repository.observeContacts(currentUserId)
        .map<List<LumenContact>, UiState<List<LumenContact>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            val root = fsErr ?: error
            Log.w(TAG, "Error observing contacts", root)
            emit(UiState.Error(root.localizedMessage ?: "Failed to load contacts"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    private val _currentSpace = MutableStateFlow(LumenSpace.HOME)
    val currentSpace: StateFlow<LumenSpace> = _currentSpace.asStateFlow()

    private val _mruSpaces = MutableStateFlow(listOf(LumenSpace.HOME))
    val mruSpaces: StateFlow<List<LumenSpace>> = _mruSpaces.asStateFlow()

    private val _activeFileIds = MutableStateFlow<Map<LumenSpace, String>>(emptyMap())
    val activeFileIds: StateFlow<Map<LumenSpace, String>> = _activeFileIds.asStateFlow()

    private val _optimisticContents = MutableStateFlow<Map<String, Map<String, Any?>>>(emptyMap())
    private val _optimisticNodes = MutableStateFlow<Map<String, LumenNode>>(emptyMap())
    private val _optimisticTrashedIds = MutableStateFlow<Set<String>>(emptySet())

    private val editorSpaces = listOf(
        LumenSpace.DOCS,
        LumenSpace.SHEETS,
        LumenSpace.SLIDES,
        LumenSpace.CODE,
        LumenSpace.MEDIA
    )

    private val observedActiveContents: StateFlow<Map<String, Map<String, Any?>>> =
        combine(nodesState, _activeFileIds) { state, activeMap ->
            val all = (state as? UiState.Success)?.data ?: emptyList()
            editorSpaces.mapNotNull { space ->
                resolveActiveNode(space, all, activeMap)?.id
            }.distinct().sorted()
        }
            .distinctUntilChanged()
            .flatMapLatest { activeIds ->
                if (activeIds.isEmpty()) {
                    flowOf(emptyMap())
                } else {
                    combine(
                        activeIds.map { id ->
                            repository.observeNodeContent(currentUserId, id)
                                .catch { emit(emptyMap()) }
                                .map { content -> id to content }
                        }
                    ) { pairs ->
                        pairs.toMap()
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    val activeNodeContents: StateFlow<Map<String, Map<String, Any?>>> =
        combine(observedActiveContents, _optimisticContents) { observed, optimistic ->
            if (optimistic.isEmpty()) observed
            else observed + optimistic
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    private val sheetGraphs = mutableMapOf<String, FormulaEngine.SheetDependencyGraph>()
    private val _evaluatedSheets = MutableStateFlow<Map<String, Map<String, Any>>>(emptyMap())
    val evaluatedSheets: StateFlow<Map<String, Map<String, Any>>> = _evaluatedSheets.asStateFlow()

    // Files navigation state
    private val _filesScope = MutableStateFlow(FilesScope.FOLDER)
    val filesScope: StateFlow<FilesScope> = _filesScope.asStateFlow()

    private val _filesFolderId = MutableStateFlow("root")
    val filesFolderId: StateFlow<String> = _filesFolderId.asStateFlow()

    private val _filesTag = MutableStateFlow<String?>(null)
    val filesTag: StateFlow<String?> = _filesTag.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    // Sheets UI selection
    private val _sheetSel = MutableStateFlow(SheetSelectionState())
    val sheetSel: StateFlow<SheetSelectionState> = _sheetSel.asStateFlow()

    // Slides UI selection
    private val _slideIdx = MutableStateFlow(0)
    val slideIdx: StateFlow<Int> = _slideIdx.asStateFlow()

    private val _selectedSlideElId = MutableStateFlow<String?>(null)
    val selectedSlideElId: StateFlow<String?> = _selectedSlideElId.asStateFlow()

    private val _presentMode = MutableStateFlow(false)
    val presentMode: StateFlow<Boolean> = _presentMode.asStateFlow()

    // Code UI preview & terminal state
    private val _codePreview = MutableStateFlow(false)
    val codePreview: StateFlow<Boolean> = _codePreview.asStateFlow()

    private val _terminalState = MutableStateFlow(TerminalSessionState())
    val terminalState: StateFlow<TerminalSessionState> = _terminalState.asStateFlow()

    private var nextTerminalTabNum = 2
    private val _terminalSessions = MutableStateFlow(
        listOf(TerminalSessionState(sessionId = "term_1", title = "Shell 1"))
    )
    val terminalSessions: StateFlow<List<TerminalSessionState>> = _terminalSessions.asStateFlow()

    private val _activeTerminalTabId = MutableStateFlow("term_1")
    val activeTerminalTabId: StateFlow<String> = _activeTerminalTabId.asStateFlow()

    private val _splitTerminalTabId = MutableStateFlow<String?>(null)
    val splitTerminalTabId: StateFlow<String?> = _splitTerminalTabId.asStateFlow()

    // In-App Browser Plugin, Headless Scraper, GitHub Client, Persistent Git & Consent-Gated Screen Access
    val webEngine: WebBrowserAndScraperEngine = WebBrowserAndScraperEngine()
    val browserController: com.example.os.LumenBrowserController = com.example.os.LumenBrowserController()
    val browserState: StateFlow<com.example.os.BrowserSessionState> = browserController.state
    val screenAccessController: com.example.os.LumenScreenAccessController =
        com.example.os.LumenScreenAccessController(browserController)
    val screenAccessState: StateFlow<com.example.os.ScreenAccessState> = screenAccessController.state
    private val gitHubClient: com.example.data.service.GitHubApiClient = com.example.data.service.GitHubApiClient()
    private val gitStateStore: com.example.data.service.TerminalGitStateStore by lazy {
        val base = directorJournalDir ?: sandboxRootDir ?: File(System.getProperty("java.io.tmpdir"), "luna_git")
        val safeUid = currentUserId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }
        com.example.data.service.TerminalGitStateStore(File(base, "git_$safeUid"))
    }

    // External USB-C (MTP & Flash) + Phone Local Storage bridge
    private val _fallbackExternalDevices = MutableStateFlow<List<MountedExternalDevice>>(emptyList())
    val externalDevicesFlow: StateFlow<List<MountedExternalDevice>> =
        backgroundManager?.externalStorageBridge?.devicesFlow ?: _fallbackExternalDevices.asStateFlow()

    private val _fallbackPendingGrant = MutableStateFlow<ExternalGrantRequest?>(null)
    val pendingExternalGrantFlow: StateFlow<ExternalGrantRequest?> =
        backgroundManager?.externalStorageBridge?.pendingGrantFlow ?: _fallbackPendingGrant.asStateFlow()

    // External display Desktop Mode & Phone Touchpad/Keyboard state
    private val _desktopState = MutableStateFlow(DesktopModeState())
    val desktopState: StateFlow<DesktopModeState> = _desktopState.asStateFlow()

    // Mail UI selection
    private val _mailFolder = MutableStateFlow(MailFolder.INBOX)
    val mailFolder: StateFlow<MailFolder> = _mailFolder.asStateFlow()

    private val _openMailId = MutableStateFlow<String?>(null)
    val openMailId: StateFlow<String?> = _openMailId.asStateFlow()

    // Spatial chrome & overlays
    private val _focusMode = MutableStateFlow(false)
    val focusMode: StateFlow<Boolean> = _focusMode.asStateFlow()

    private val _ringMode = MutableStateFlow<RingMode?>(null)
    val ringMode: StateFlow<RingMode?> = _ringMode.asStateFlow()

    private val _fanOpen = MutableStateFlow(false)
    val fanOpen: StateFlow<Boolean> = _fanOpen.asStateFlow()

    private val _paletteOpen = MutableStateFlow(false)
    val paletteOpen: StateFlow<Boolean> = _paletteOpen.asStateFlow()

    private val _assistantOpen = MutableStateFlow(false)
    val assistantOpen: StateFlow<Boolean> = _assistantOpen.asStateFlow()

    private val _trayOpen = MutableStateFlow(false)
    val trayOpen: StateFlow<Boolean> = _trayOpen.asStateFlow()

    private val _settingsOpen = MutableStateFlow(false)
    val settingsOpen: StateFlow<Boolean> = _settingsOpen.asStateFlow()

    private val _clipboardTray = MutableStateFlow<List<ClipboardTrayItem>>(emptyList())
    val clipboardTray: StateFlow<List<ClipboardTrayItem>> = _clipboardTray.asStateFlow()

    // Assistant & Luna orchestration state
    private val _aiState = MutableStateFlow<AiUiState>(AiUiState.Idle)
    val aiState: StateFlow<AiUiState> = _aiState.asStateFlow()

    val aiEngineMode: StateFlow<AiEngineMode> = aiRepository.engineMode

    val localInferenceStatus: StateFlow<LocalInferenceStatus> =
        aiRepository.localInferenceStatus ?: MutableStateFlow(LocalInferenceStatus()).asStateFlow()

    val installedLocalModels: StateFlow<List<InstalledLocalModel>> =
        aiRepository.installedLocalModels ?: MutableStateFlow(emptyList<InstalledLocalModel>()).asStateFlow()

    private val _mediaGenState = MutableStateFlow<MediaGenUiState>(MediaGenUiState.Idle)
    val mediaGenState: StateFlow<MediaGenUiState> = _mediaGenState.asStateFlow()

    private val _chatHistory = MutableStateFlow<List<LunaChatMessage>>(emptyList())
    val chatHistory: StateFlow<List<LunaChatMessage>> = _chatHistory.asStateFlow()

    private val _pendingChatAttachments = MutableStateFlow<List<com.example.data.ai.LunaChatAttachment>>(emptyList())
    val pendingChatAttachments: StateFlow<List<com.example.data.ai.LunaChatAttachment>> = _pendingChatAttachments.asStateFlow()

    private val _aiLastAction = MutableStateFlow<AiAction?>(null)
    val aiLastAction: StateFlow<AiAction?> = _aiLastAction.asStateFlow()

    private val _aiActionsTaken = MutableStateFlow<List<String>>(emptyList())
    val aiActionsTaken: StateFlow<List<String>> = _aiActionsTaken.asStateFlow()

    private val _aiShareResult = MutableStateFlow<ShareContentResult?>(null)
    val aiShareResult: StateFlow<ShareContentResult?> = _aiShareResult.asStateFlow()

    private val _coreState = MutableStateFlow<CoreOrchestrationState>(CoreOrchestrationState.Idle)
    val coreState: StateFlow<CoreOrchestrationState> = _coreState.asStateFlow()

    private val _alwaysPreviewCorePlan = MutableStateFlow(false)
    val alwaysPreviewCorePlan: StateFlow<Boolean> = _alwaysPreviewCorePlan.asStateFlow()

    private val _coreTelemetry = MutableStateFlow(LunaCoreTelemetrySnapshot())
    val coreTelemetry: StateFlow<LunaCoreTelemetrySnapshot> = _coreTelemetry.asStateFlow()

    private val _capabilityInspectorOpen = MutableStateFlow(false)
    val capabilityInspectorOpen: StateFlow<Boolean> = _capabilityInspectorOpen.asStateFlow()

    private val _capabilityInspectorTab = MutableStateFlow<String?>(null)
    val capabilityInspectorTab: StateFlow<String?> = _capabilityInspectorTab.asStateFlow()

    private val fallbackPluginManager: com.example.os.LunaPluginManager by lazy {
        val dir = File(
            directorJournalDir ?: sandboxRootDir ?: File(System.getProperty("java.io.tmpdir"), "luna_plugins"),
            "plugins"
        ).apply { mkdirs() }
        com.example.os.LunaPluginManager(dir)
    }

    private val fallbackRemoteAccessManager: com.example.os.RemoteAccessManager by lazy {
        val dir = File(
            directorJournalDir ?: sandboxRootDir ?: File(System.getProperty("java.io.tmpdir"), "luna_remote"),
            "remote"
        ).apply { mkdirs() }
        com.example.os.RemoteAccessManager(dir) { buildCapabilityBridge() }
    }

    private val fallbackLocalMemoryStore: com.example.os.LocalMemoryStore by lazy {
        val dir = File(
            directorJournalDir ?: sandboxRootDir ?: File(System.getProperty("java.io.tmpdir"), "luna_local_mem"),
            "local_memory"
        ).apply { mkdirs() }
        com.example.os.LocalMemoryStore(dir)
    }

    private val pluginManagerRef: com.example.os.LunaPluginManager
        get() = backgroundManager?.pluginManager ?: fallbackPluginManager

    private val remoteAccessManagerRef: com.example.os.RemoteAccessManager
        get() = backgroundManager?.remoteAccessManager ?: fallbackRemoteAccessManager

    private val localMemoryStoreRef: com.example.os.LocalMemoryStore
        get() = backgroundManager?.localMemoryStore ?: fallbackLocalMemoryStore

    val installedPluginsFlow: StateFlow<com.example.os.PluginRegistrySnapshot>
        get() = pluginManagerRef.state

    val remoteAccessFlow: StateFlow<com.example.os.RemoteAccessSnapshot>
        get() = remoteAccessManagerRef.state

    val longTermMemories: StateFlow<List<com.example.os.LocalMemoryEntry>>
        get() = localMemoryStoreRef.entriesFlow

    private val snapshotStore = WorkspaceSnapshotStore(defaultMaterializeRoot = sandboxRootDir)
    private val sandboxProcessManager = SandboxedProcessManager(
        sandboxBaseDir = sandboxRootDir,
        snapshotStore = snapshotStore,
        envStore = osEnvStore,
        reapOnInit = preloadStoresOnInit
    )
    private val directorJournalStore = DirectorJournalStore(directorJournalDir)
    private val autonomousJournalStore = AutonomousJournalStore(directorJournalDir)
    private val chatHistoryStore = com.example.domain.LunaChatHistoryStore(directorJournalDir ?: sandboxRootDir)
    private val executionLedgerStore = com.example.domain.LunaExecutionLedgerStore(
        storageDir = backgroundManager?.ledgerDir ?: directorJournalDir ?: sandboxRootDir,
        preloadOnInit = preloadStoresOnInit
    )
    val spawnedProcesses: StateFlow<List<SpawnedProcessRecord>> = sandboxProcessManager.processesFlow

    val capabilityEvents: StateFlow<List<CapabilityInvocationEvent>> = CapabilityRegistry.eventsFlow
    val osEnvironment: StateFlow<Map<String, String>> = osEnvStore.envFlow

    private val _fallbackBgState = MutableStateFlow(BackgroundRuntimeSnapshot())
    val backgroundState: StateFlow<BackgroundRuntimeSnapshot> =
        backgroundManager?.state ?: _fallbackBgState.asStateFlow()

    private val _fallbackServices = MutableStateFlow<List<com.example.os.ManagedServiceRecord>>(emptyList())
    val systemServicesFlow: StateFlow<List<com.example.os.ManagedServiceRecord>> =
        backgroundManager?.serviceSupervisor?.servicesFlow ?: _fallbackServices.asStateFlow()

    private val _fallbackIpc = MutableStateFlow(com.example.os.IpcBusStatusSnapshot())
    val ipcStatusFlow: StateFlow<com.example.os.IpcBusStatusSnapshot> =
        backgroundManager?.ipcBus?.statusFlow ?: _fallbackIpc.asStateFlow()

    private val _fallbackHardware = MutableStateFlow(com.example.os.HardwareTelemetrySnapshot())
    val hardwareTelemetryFlow: StateFlow<com.example.os.HardwareTelemetrySnapshot> =
        backgroundManager?.hardwareMonitor?.telemetry ?: _fallbackHardware.asStateFlow()

    private val _fallbackDiag = MutableStateFlow(
        com.example.os.DiagnosticHealthReport(overallHealthy = true, checkedAtMs = 0L)
    )
    val diagnosticHealthFlow: StateFlow<com.example.os.DiagnosticHealthReport> =
        backgroundManager?.diagnosticsEngine?.healthFlow ?: _fallbackDiag.asStateFlow()

    private val _selfDiagnosticReport = MutableStateFlow<com.example.os.SelfDiagnosticReport?>(null)
    val selfDiagnosticReport: StateFlow<com.example.os.SelfDiagnosticReport?> = _selfDiagnosticReport.asStateFlow()

    private val _isolatedProblemReport = MutableStateFlow<com.example.os.ProblemIsolationReport?>(null)
    val isolatedProblemReport: StateFlow<com.example.os.ProblemIsolationReport?> = _isolatedProblemReport.asStateFlow()

    private val _lastSelfRepairReport = MutableStateFlow<com.example.os.SelfRepairReport?>(null)
    val lastSelfRepairReport: StateFlow<com.example.os.SelfRepairReport?> = _lastSelfRepairReport.asStateFlow()

    private val _fallbackDeviceState = MutableStateFlow(com.example.os.DeviceStateSnapshot())
    val deviceStateFlow: StateFlow<com.example.os.DeviceStateSnapshot> =
        backgroundManager?.deviceInteractionEngine?.stateFlow ?: _fallbackDeviceState.asStateFlow()

    private val _fallbackOrders = MutableStateFlow<List<com.example.os.LumenOrderRecord>>(emptyList())
    val ordersFlow: StateFlow<List<com.example.os.LumenOrderRecord>> =
        backgroundManager?.orderCoordinator?.ordersFlow ?: _fallbackOrders.asStateFlow()

    private val _autonomousState = MutableStateFlow(AutonomousMissionState())
    val autonomousState: StateFlow<AutonomousMissionState> = _autonomousState.asStateFlow()

    @Volatile
    private var autonomousKillSwitch = false
    private var autonomousJob: Job? = null
    private var watcherHeartbeatJob: Job? = null
    private var lastWatcherSnapshotHash: String? = null
    private var lastWatcherSnapshotAtMs: Long = 0L
    private var lastCodeAuditHash: String? = null
    private var activeAutonomousPlanner: (suspend (AutonomousMissionState) -> AutonomousDecision)? = null
    private var activeAutonomousExternalHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    private var activeAutonomousMailCompose: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }

    @Volatile
    private var explicitDiscardRequested = false

    private data class NodeUndoEntry(
        val node: LumenNode,
        val previousContent: Map<String, Any?>,
        val previousName: String,
        val previousFav: Boolean
    )

    private data class AiUndoSnapshot(
        val nodeEntries: Map<String, NodeUndoEntry>,
        val previousSpace: LumenSpace,
        val previousDarkTheme: Boolean,
        val previousFocusMode: Boolean,
        val previousLiteMode: Boolean
    )

    private var lastAiUndoSnapshot: AiUndoSnapshot? = null
    private val _canUndoAi = MutableStateFlow(false)
    val canUndoAi: StateFlow<Boolean> = _canUndoAi.asStateFlow()

    private var aiJob: Job? = null

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val saveJobs = mutableMapOf<String, Job>()
    private val pendingContentSaves = mutableMapOf<String, Pair<LumenNode, Map<String, Any?>>>()

    init {
        backgroundManager?.setLiveUiBridgeProvider { buildCapabilityBridge() }
        if (preloadedCoreState != null) {
            _coreState.value = preloadedCoreState
        } else if (preloadStoresOnInit) {
            directorJournalStore.loadRestorableState(currentUserId)?.let { restored ->
                _coreState.value = restored
            }
        }
        if (preloadedAutonomousState != null) {
            _autonomousState.value = preloadedAutonomousState
            if (preloadedAutonomousState.enabledWatchers.isNotEmpty()) {
                ensureWatcherHeartbeatRunning()
            }
        } else if (preloadStoresOnInit) {
            autonomousJournalStore.loadRestorable(currentUserId)?.let { restoredAuto ->
                _autonomousState.value = restoredAuto
                if (restoredAuto.enabledWatchers.isNotEmpty()) {
                    ensureWatcherHeartbeatRunning()
                }
            }
        }
        if (!preloadedChatHistory.isNullOrEmpty()) {
            _chatHistory.value = preloadedChatHistory
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (!preloadStoresOnInit) {
                runCatching { sandboxProcessManager.reapOrphanSandboxes() }
                runCatching { executionLedgerStore.warm() }
                if (preloadedCoreState == null) {
                    runCatching { directorJournalStore.loadRestorableState(currentUserId) }.getOrNull()?.let { restored ->
                        if (_coreState.value is CoreOrchestrationState.Idle) {
                            _coreState.value = restored
                        }
                    }
                }
                if (preloadedAutonomousState == null) {
                    runCatching { autonomousJournalStore.loadRestorable(currentUserId) }.getOrNull()?.let { restoredAuto ->
                        if (_autonomousState.value.missionId.isEmpty() && _autonomousState.value.enabledWatchers.isEmpty()) {
                            _autonomousState.value = restoredAuto
                            if (restoredAuto.enabledWatchers.isNotEmpty()) {
                                withContext(Dispatchers.Main) {
                                    ensureWatcherHeartbeatRunning()
                                }
                            }
                        }
                    }
                }
            }
            if (preloadedChatHistory == null) {
                val loadedChat = runCatching { chatHistoryStore.load(currentUserId) }.getOrDefault(emptyList())
                if (loadedChat.isNotEmpty()) {
                    _chatHistory.update { current ->
                        if (current.isEmpty()) loadedChat
                        else {
                            val existingIds = current.mapTo(HashSet(current.size)) { it.id }
                            loadedChat.filter { it.id !in existingIds } + current
                        }
                    }
                }
            }
            val savedGit = runCatching { gitStateStore.load() }.getOrNull()
            if (savedGit != null) {
                _terminalSessions.update { list -> list.map { it.copy(gitState = savedGit) } }
                _terminalState.update { it.copy(gitState = savedGit) }
            }
            viewModelScope.launch {
                preferences.prefsFlow
                    .map { it.screenAccessAllowed }
                    .distinctUntilChanged()
                    .collect { allowed ->
                        screenAccessController.setConsentAllowed(allowed)
                    }
            }
            try {
                profileService.ensureProfileAndAssignLumenAddress(
                    userId = currentUserId,
                    displayName = currentUserDisplayName,
                    contactEmail = currentUserEmail
                )
                repository.ensureWorkspaceAndSeed(currentUserId, currentUserDisplayName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Initial workspace setup failed", e)
                showToast(e.localizedMessage ?: "Failed to initialize workspace")
            }
        }

        // Sync SheetDependencyGraph whenever the active sheet's payload changes remotely or locally
        viewModelScope.launch(Dispatchers.Default) {
            combine(nodesState, _activeFileIds, activeNodeContents) { state, activeMap, contents ->
                val all = (state as? UiState.Success)?.data ?: emptyList()
                val sheetNode = resolveActiveNode(LumenSpace.SHEETS, all, activeMap) ?: return@combine null
                val content = contents[sheetNode.id] ?: sheetNode.content
                sheetNode.id to content
            }
                .distinctUntilChanged()
                .collect { pair ->
                    if (pair != null) {
                        val (nodeId, content) = pair
                        val cells = LumenDefaults.mapToCells(content)
                        updateSheetGraph(nodeId, cells, changedIds = null)
                    }
                }
        }

        // Prune optimistic node overlays once Firestore/repo flow catches up
        viewModelScope.launch {
            nodesState.collect { state ->
                val observed = (state as? UiState.Success)?.data ?: return@collect
                val byId = observed.associateBy { it.id }
                if (_optimisticNodes.value.isNotEmpty()) {
                    _optimisticNodes.update { cur ->
                        cur.filterNot { (id, optNode) ->
                            val obs = byId[id]
                            obs != null &&
                                obs.parent == optNode.parent &&
                                obs.name == optNode.name &&
                                obs.fav == optNode.fav
                        }
                    }
                }
                if (_optimisticTrashedIds.value.isNotEmpty()) {
                    _optimisticTrashedIds.update { cur ->
                        cur.filterNot { id -> byId[id]?.trashed == true }.toSet()
                    }
                }
            }
        }

        // Sync Desktop Mode preview preference into desktop state
        viewModelScope.launch {
            preferences.prefsFlow
                .map { it.desktopPreviewEnabled }
                .distinctUntilChanged()
                .collect { enabled ->
                    _desktopState.update { cur ->
                        val next = cur.copy(
                            previewEnabled = enabled,
                            previewControllerOnly = if (enabled) cur.previewControllerOnly else false,
                            launcherOpen = if (enabled || cur.connectedDisplay != null) cur.launcherOpen else false,
                            contextMenuNormPos = null
                        )
                        if (next.isDesktopActive) {
                            DesktopWindowReducer.ensureDefaultWindows(next, _currentSpace.value)
                        } else next
                    }
                }
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                aiRepository.localManager()?.attachMemoryStore(localMemoryStoreRef)
                aiRepository.warmupLocalEngine()
            }
        }
    }

    fun updateSystemAutoLite(auto: Boolean) {
        _systemAutoLite.value = auto
    }

    fun setAiEngineMode(mode: AiEngineMode) {
        aiRepository.setEngineMode(mode)
        showToast("Luna AI mode: ${mode.label}")
    }

    fun importLocalLlmModel(uri: Uri, preferredName: String? = null) {
        val manager = aiRepository.localManager()
        if (manager == null) {
            showToast("Local LLM model manager unavailable")
            return
        }
        viewModelScope.launch {
            showToast("Importing local LLM model…")
            runCatching {
                val installed = manager.importModelFromUri(uri, preferredName)
                val loaded = manager.loadExternalModel(installed.filePath)
                installed to loaded
            }.onSuccess { (installed, loadRes) ->
                if (loadRes.isSuccess) {
                    aiRepository.setEngineMode(AiEngineMode.LOCAL_LLM)
                    showToast("Loaded local LLM: ${loadRes.getOrNull() ?: installed.displayName}")
                } else {
                    showToast("Imported ${installed.displayName}; tap Load to activate")
                }
            }.onFailure { err ->
                showToast(err.localizedMessage ?: "Failed to import local LLM model")
            }
        }
    }

    fun loadLocalLlmModel(modelPath: String) {
        val manager = aiRepository.localManager() ?: return
        viewModelScope.launch {
            showToast("Initializing MediaPipe GenAI runtime…")
            val res = manager.loadExternalModel(modelPath)
            if (res.isSuccess) {
                aiRepository.setEngineMode(AiEngineMode.LOCAL_LLM)
                showToast("Active local LLM: ${res.getOrNull()}")
            } else {
                showToast(res.exceptionOrNull()?.localizedMessage ?: "Unable to load model")
            }
        }
    }

    fun unloadLocalLlmModel() {
        val manager = aiRepository.localManager() ?: return
        viewModelScope.launch {
            manager.unloadExternalModel()
            showToast("Switched back to Luna Embedded Neural LM")
        }
    }

    fun deleteLocalLlmModel(modelPath: String) {
        val manager = aiRepository.localManager() ?: return
        viewModelScope.launch {
            if (manager.deleteModel(modelPath)) {
                showToast("Deleted local model weights")
            }
        }
    }

    fun saveLongTermMemory(
        key: String,
        value: String,
        category: String = com.example.os.MemoryCategory.NOTE.wire
    ) {
        val cleanKey = key.trim()
        val cleanVal = value.trim()
        if (cleanKey.isEmpty() || cleanVal.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            localMemoryStoreRef.saveStructured(
                key = cleanKey,
                value = cleanVal,
                tags = listOf(category, "manual"),
                category = category,
                importance = 0.92f,
                source = "user_panel",
                pinned = true
            )
            aiRepository.localManager()?.attachMemoryStore(localMemoryStoreRef)
        }
        showToast("Saved memory: $cleanKey")
    }

    fun deleteLongTermMemory(key: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val removed = localMemoryStoreRef.delete(key)
            if (removed) {
                aiRepository.localManager()?.attachMemoryStore(localMemoryStoreRef)
                showToast("Removed memory \"$key\"")
            }
        }
    }

    fun currentNodes(): List<LumenNode> {
        val observed = (nodesState.value as? UiState.Success)?.data.orEmpty()
        val opt = _optimisticNodes.value
        val observedIds = observed.mapTo(HashSet(observed.size)) { it.id }
        val mergedObserved = if (opt.isEmpty()) observed else observed.map { opt[it.id] ?: it }
        val extras = opt.values.filter { it.id !in observedIds }
        val trashedIds = _optimisticTrashedIds.value
        val combined = if (extras.isEmpty()) mergedObserved else mergedObserved + extras
        return if (trashedIds.isEmpty()) {
            combined
        } else {
            combined.map { node ->
                if (node.id in trashedIds && !node.trashed) node.copy(trashed = true) else node
            }
        }
    }

    fun currentMessages(): List<MailMessage> =
        (messagesState.value as? UiState.Success)?.data ?: emptyList()

    fun currentContacts(): List<LumenContact> =
        (contactsState.value as? UiState.Success)?.data ?: emptyList()

    private fun currentSenderEmail(): String {
        val profEmail = (profileState.value as? UiState.Success)?.data?.lumenEmail?.takeIf { it.isNotBlank() }
        return profEmail ?: prefs.value.customLumenAddress.ifBlank {
            LumenDefaults.defaultLumenAddress(currentUserDisplayName, currentUserEmail)
        }
    }

    fun nodeById(id: String?): LumenNode? =
        if (id == null) null else currentNodes().firstOrNull { it.id == id }

    private fun resolveActiveNode(
        space: LumenSpace,
        all: List<LumenNode>,
        activeMap: Map<LumenSpace, String>
    ): LumenNode? {
        val mapped = activeMap[space]?.let { id ->
            all.firstOrNull { it.id == id && !it.trashed }
        }
        if (mapped != null) return mapped
        val targetType = when (space) {
            LumenSpace.DOCS -> LumenNodeType.DOC.wire
            LumenSpace.SHEETS -> LumenNodeType.SHEET.wire
            LumenSpace.SLIDES -> LumenNodeType.SLIDES.wire
            LumenSpace.CODE -> LumenNodeType.CODE.wire
            LumenSpace.MEDIA -> LumenNodeType.IMAGE.wire
            else -> return null
        }
        return all.filter { !it.isFolder && !it.trashed && it.type == targetType && !isInTrash(it, all) }
            .maxByOrNull { maxOf(it.opened, it.updatedMillis) }
    }

    fun activeNodeFor(space: LumenSpace): LumenNode? =
        resolveActiveNode(space, currentNodes(), _activeFileIds.value)

    fun activeContentFor(nodeId: String?): Map<String, Any?> {
        if (nodeId == null) return emptyMap()
        pendingContentSaves[nodeId]?.second?.let { if (it.isNotEmpty()) return it }
        _optimisticContents.value[nodeId]?.let { if (it.isNotEmpty()) return it }
        activeNodeContents.value[nodeId]?.let { if (it.isNotEmpty()) return it }
        return nodeById(nodeId)?.content ?: emptyMap()
    }

    fun evaluatedSheetFor(nodeId: String, fallbackCells: Map<String, SheetCell>? = null): Map<String, Any> {
        _evaluatedSheets.value[nodeId]?.let { return it }
        val cells = fallbackCells ?: LumenDefaults.mapToCells(activeContentFor(nodeId))
        return updateSheetGraph(nodeId, cells, changedIds = null)
    }

    private fun updateSheetGraph(
        nodeId: String,
        cells: Map<String, SheetCell>,
        changedIds: Set<String>?
    ): Map<String, Any> {
        val values = synchronized(sheetGraphs) {
            val graph = sheetGraphs.getOrPut(nodeId) { FormulaEngine.SheetDependencyGraph(cells) }
            if (changedIds != null) {
                graph.updateCells(changedIds, cells)
            } else {
                graph.syncWith(cells)
            }
            graph.values()
        }
        _evaluatedSheets.update { it + (nodeId to values) }
        return values
    }

    fun isInTrash(node: LumenNode, all: List<LumenNode> = currentNodes()): Boolean {
        val byId = all.associateBy { it.id }
        var cur: LumenNode? = node
        var guard = 0
        while (cur != null && guard++ < 40) {
            if (cur.trashed) return true
            cur = if (cur.parent == "root") null else byId[cur.parent]
        }
        return false
    }

    fun folderBreadcrumbs(folderId: String, all: List<LumenNode> = currentNodes()): List<LumenNode> {
        val byId = all.associateBy { it.id }
        val out = mutableListOf<LumenNode>()
        var cur: LumenNode? = byId[folderId]
        var guard = 0
        while (cur != null && guard++ < 40) {
            out.add(0, cur)
            cur = if (cur.parent == "root") null else byId[cur.parent]
        }
        return out
    }

    fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    private fun performNavigate(space: LumenSpace, triggerAutoCreate: Boolean = true) {
        flushPendingSaves()
        _ringMode.value = null
        _fanOpen.value = false
        _currentSpace.value = space
        _mruSpaces.value = (listOf(space) + _mruSpaces.value.filter { it != space }).take(8)
        if (_desktopState.value.isDesktopActive) {
            _desktopState.update { cur -> DesktopWindowReducer.openOrFocusSpace(cur, space) }
        }
        if (triggerAutoCreate && space in listOf(LumenSpace.DOCS, LumenSpace.SHEETS, LumenSpace.SLIDES, LumenSpace.CODE)) {
            if (activeNodeFor(space) == null) {
                val type = when (space) {
                    LumenSpace.DOCS -> LumenNodeType.DOC
                    LumenSpace.SHEETS -> LumenNodeType.SHEET
                    LumenSpace.SLIDES -> LumenNodeType.SLIDES
                    else -> LumenNodeType.CODE
                }
                createFile(type, parentId = "root", openAfter = false)
            }
        }
    }

    private fun launchAppCapability(
        capabilityId: String,
        args: Map<String, Any?>,
        bridgeOverride: CapabilityRuntimeBridge? = null
    ) {
        viewModelScope.launch {
            CapabilityRegistry.invoke(
                capabilityId = capabilityId,
                rawArgs = args,
                context = CapabilityInvocationContext(
                    channel = CapabilityChannel.APP,
                    bridge = bridgeOverride ?: buildCapabilityBridge()
                )
            )
        }
    }

    // Navigation & overlays
    fun navigateTo(space: LumenSpace) {
        performNavigate(space, triggerAutoCreate = true)
        launchAppCapability(
            "workspace.navigate",
            mapOf("space" to space.key),
            bridgeOverride = object : CapabilityRuntimeBridge by buildCapabilityBridge() {
                override suspend fun navigateSpace(spaceKey: String): Boolean = true
            }
        )
    }

    fun stepSpace(delta: Int) {
        val all = LumenSpace.navigable
        val idx = all.indexOf(_currentSpace.value)
        if (idx < 0) {
            navigateTo(all.first())
            return
        }
        val next = all[(idx + delta + all.size) % all.size]
        navigateTo(next)
    }

    fun toggleRing(mode: RingMode = RingMode.SPACES) {
        _ringMode.value = if (_ringMode.value == mode) null else mode
    }

    fun openRing(mode: RingMode) {
        _ringMode.value = mode
    }

    fun closeRing() {
        _ringMode.value = null
    }

    fun setFanOpen(open: Boolean) {
        _ringMode.value = null
        _fanOpen.value = open
    }

    fun setPaletteOpen(open: Boolean) {
        _ringMode.value = null
        _paletteOpen.value = open
    }

    fun setAssistantOpen(open: Boolean) {
        _ringMode.value = null
        _assistantOpen.value = open
    }

    fun setTrayOpen(open: Boolean) {
        _trayOpen.value = open
    }

    fun setSettingsOpen(open: Boolean) {
        _ringMode.value = null
        _settingsOpen.value = open
    }

    fun toggleFocusMode() {
        val next = !_focusMode.value
        setFocusMode(next)
        if (next) showToast("Focus mode on")
    }

    fun setFocusMode(on: Boolean) {
        _focusMode.value = on
        launchAppCapability(
            "workspace.set_setting",
            mapOf("setting" to "focus_mode", "enabled" to on),
            bridgeOverride = object : CapabilityRuntimeBridge by buildCapabilityBridge() {
                override suspend fun setWorkspaceSetting(setting: String, enabled: Boolean?): String =
                    if (on) "Enabled Focus mode" else "Exited Focus mode"
            }
        )
    }

    fun setPresentMode(on: Boolean) {
        _presentMode.value = on
    }

    fun toggleCodePreview() {
        _codePreview.value = !_codePreview.value
    }

    private fun resolvedUserEmail(): String {
        val profile = (profileState.value as? UiState.Success)?.data
        return profile?.lumenEmail?.takeIf { it.isNotBlank() }
            ?: profile?.contactEmail?.takeIf { it.isNotBlank() }
            ?: currentUserEmail?.takeIf { it.isNotBlank() }
            ?: LumenDefaults.defaultLumenAddress(currentUserDisplayName, currentUserEmail)
    }

    private fun buildTerminalSnapshot(): TerminalWorkspaceSnapshot = TerminalWorkspaceSnapshot(
        userDisplayName = currentUserDisplayName ?: "Luna User",
        userEmail = resolvedUserEmail(),
        activeSpaceLabel = _currentSpace.value.label,
        activeCodeNode = activeNodeFor(LumenSpace.CODE),
        nodes = currentNodes(),
        contentProvider = { node -> activeContentFor(node.id) },
        isDarkTheme = prefs.value.darkTheme
    )

    fun terminalPromptPrefix(): String =
        WorkspaceTerminalEngine.promptPrefix(_terminalState.value, buildTerminalSnapshot())

    fun terminalPromptPrefixForTab(sessionId: String): String {
        val session = _terminalSessions.value.firstOrNull { it.sessionId == sessionId } ?: _terminalState.value
        return WorkspaceTerminalEngine.promptPrefix(session, buildTerminalSnapshot())
    }

    fun autocompleteTerminal(rawInput: String): Pair<String, List<String>> =
        autocompleteTerminalInTab(_activeTerminalTabId.value, rawInput)

    fun autocompleteTerminalInTab(sessionId: String, rawInput: String): Pair<String, List<String>> {
        val session = _terminalSessions.value.firstOrNull { it.sessionId == sessionId } ?: _terminalState.value
        return WorkspaceTerminalEngine.complete(rawInput, session, buildTerminalSnapshot())
    }

    fun clearTerminal() {
        clearTerminalInTab(_activeTerminalTabId.value)
    }

    fun clearTerminalInTab(sessionId: String) {
        updateTerminalSession(sessionId) { it.copy(lines = emptyList()) }
    }

    fun addTerminalTab(): String {
        val id = "term_${nextTerminalTabNum}"
        val label = "Shell ${nextTerminalTabNum}"
        nextTerminalTabNum += 1
        val created = TerminalSessionState(sessionId = id, title = label)
        _terminalSessions.update { it + created }
        _activeTerminalTabId.value = id
        _terminalState.value = created
        return id
    }

    fun selectTerminalTab(sessionId: String) {
        val target = _terminalSessions.value.firstOrNull { it.sessionId == sessionId } ?: return
        _activeTerminalTabId.value = sessionId
        _terminalState.value = target
    }

    fun closeTerminalTab(sessionId: String) {
        val list = _terminalSessions.value
        if (list.size <= 1) return
        val remaining = list.filterNot { it.sessionId == sessionId }
        _terminalSessions.value = remaining
        if (_splitTerminalTabId.value == sessionId) {
            _splitTerminalTabId.value = remaining.firstOrNull { it.sessionId != _activeTerminalTabId.value }?.sessionId
        }
        if (_activeTerminalTabId.value == sessionId) {
            val nextActive = remaining.first()
            _activeTerminalTabId.value = nextActive.sessionId
            _terminalState.value = nextActive
        }
    }

    fun toggleSplitTerminal() {
        val curSplit = _splitTerminalTabId.value
        if (curSplit != null) {
            _splitTerminalTabId.value = null
            return
        }
        val activeId = _activeTerminalTabId.value
        val other = _terminalSessions.value.firstOrNull { it.sessionId != activeId }
        val splitId = if (other != null) {
            other.sessionId
        } else {
            val id = "term_${nextTerminalTabNum}"
            val label = "Shell ${nextTerminalTabNum}"
            nextTerminalTabNum += 1
            val created = TerminalSessionState(sessionId = id, title = label)
            _terminalSessions.update { it + created }
            id
        }
        _splitTerminalTabId.value = splitId
    }

    private fun updateTerminalSession(
        sessionId: String,
        transform: (TerminalSessionState) -> TerminalSessionState
    ) {
        var updatedTarget: TerminalSessionState? = null
        _terminalSessions.update { list ->
            val found = list.any { it.sessionId == sessionId }
            if (found) {
                list.map { item ->
                    if (item.sessionId == sessionId) {
                        transform(item).also { updatedTarget = it }
                    } else item
                }
            } else {
                list.mapIndexed { index, item ->
                    if (index == 0) transform(item).also { updatedTarget = it } else item
                }
            }
        }
        if (sessionId == _activeTerminalTabId.value || updatedTarget?.sessionId == _activeTerminalTabId.value) {
            updatedTarget?.let { _terminalState.value = it }
        }
    }

    fun setCapabilityInspectorOpen(open: Boolean, initialTab: String? = null) {
        _capabilityInspectorTab.value = if (open) initialTab else null
        _capabilityInspectorOpen.value = open
    }

    private fun buildTerminalActions(
        onRunCoreFromTerminal: (String) -> Unit = {}
    ): TerminalWorkspaceActions = object : TerminalWorkspaceActions {
        override suspend fun createFile(
            type: LumenNodeType,
            parentId: String,
            name: String,
            content: Map<String, Any?>
        ): LumenNode? {
            val resolved = uniqueName(parentId, name)
            val created = repository.createFile(
                userId = currentUserId,
                type = type,
                name = resolved,
                content = content,
                parent = parentId
            )
            _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
            _optimisticContents.value = _optimisticContents.value + (created.id to content.ifEmpty { created.content })
            if (type == LumenNodeType.CODE) {
                _activeFileIds.value = _activeFileIds.value + (LumenSpace.CODE to created.id)
            } else if (type == LumenNodeType.IMAGE) {
                _activeFileIds.value = _activeFileIds.value + (LumenSpace.MEDIA to created.id)
            }
            return created
        }

        override suspend fun createFolder(parentId: String, name: String): LumenNode? {
            val resolved = uniqueName(parentId, name)
            val created = repository.createFolder(currentUserId, resolved, parentId)
            _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
            return created
        }

        override suspend fun updateFileText(node: LumenNode, newText: String, langOverride: String?) {
            val cur = activeContentFor(node.id).ifEmpty { node.content }
            val nextContent = when (node.nodeType) {
                LumenNodeType.DOC -> mapOf("html" to "<p>${newText.replace("\n", "</p><p>")}</p>")
                else -> cur.toMutableMap().apply {
                    put("text", newText)
                    if (langOverride != null) put("lang", langOverride)
                }
            }
            _optimisticContents.value = _optimisticContents.value + (node.id to nextContent)
            repository.saveFileContent(
                userId = currentUserId,
                node = node,
                newContent = nextContent,
                forceSnapshot = true
            )
        }

        override suspend fun renameOrMoveNode(node: LumenNode, targetParentId: String, newName: String) {
            val resolved = uniqueName(targetParentId, newName)
            if (targetParentId != node.parent) {
                repository.moveNode(currentUserId, node.id, targetParentId, resolved)
            } else {
                repository.updateNodeMeta(currentUserId, node.id, name = resolved)
            }
        }

        override suspend fun trashNode(node: LumenNode) {
            _optimisticTrashedIds.value = _optimisticTrashedIds.value + node.id
            repository.trashNode(currentUserId, node.id)
        }

        override fun openNode(node: LumenNode) {
            this@LumenViewModel.openNode(node)
        }

        override fun openHtmlPreview(node: LumenNode) {
            _activeFileIds.value = _activeFileIds.value + (LumenSpace.CODE to node.id)
            _codePreview.value = true
        }

        override fun runCorePrompt(prompt: String) {
            onRunCoreFromTerminal(prompt)
        }
    }

    fun buildCapabilityBridge(
        onRunCoreFromTerminal: (String) -> Unit = {}
    ): CapabilityRuntimeBridge = object : CapabilityRuntimeBridge {
        override suspend fun modelComplete(system: String, user: String): String? {
            var text: String? = null
            aiRepository.streamPrompt(systemPrompt = system, userPrompt = user, timeoutMs = 180_000L).collect { st ->
                when (st) {
                    is AiUiState.Success -> text = st.text
                    is AiUiState.Streaming -> text = st.text
                    is AiUiState.Error -> throw IllegalStateException(st.message)
                    else -> {}
                }
            }
            return text
        }

        override val activeSpace: LumenSpace get() = _currentSpace.value
        override val activeNode: LumenNode? get() = activeNodeFor(_currentSpace.value)
        override val isDarkTheme: Boolean get() = prefs.value.darkTheme
        override val focusMode: Boolean get() = _focusMode.value
        override val liteMode: Boolean get() = prefs.value.liteMode
        override val desktopModeActive: Boolean get() = _desktopState.value.isDesktopActive
        override val gitBranch: String get() = _terminalState.value.gitState.headBranch
        override val cwdFolderId: String get() = _terminalState.value.cwdFolderId
        override val cwdPath: String
            get() = WorkspaceTerminalEngine.cwdDisplayPath(_terminalState.value.cwdFolderId, currentNodes())

        override fun listNodes(includeTrashed: Boolean): List<LumenNode> =
            if (includeTrashed) currentNodes() else currentNodes().filter { !it.trashed }

        override fun readNodeContent(node: LumenNode): Map<String, Any?> = activeContentFor(node.id)

        override fun readNodePlainText(node: LumenNode): String {
            val map = activeContentFor(node.id)
            return when (node.nodeType) {
                LumenNodeType.CODE -> map["text"] as? String ?: ""
                LumenNodeType.DOC -> {
                    val html = map["html"] as? String ?: ""
                    LumenPackage.htmlStripToPlain(html).ifBlank { html }
                }
                LumenNodeType.SHEET -> LumenDefaults.mapToCells(map).entries
                    .sortedBy { it.key }
                    .joinToString("\n") { (k, c) -> "$k=${c.v}" }
                LumenNodeType.SLIDES -> LumenDefaults.mapToDeck(map).slides
                    .mapIndexed { idx, s ->
                        "Slide ${idx + 1}: " + s.els.joinToString(" | ") { LumenPackage.htmlStripToPlain(it.html) }
                    }.joinToString("\n")
                LumenNodeType.IMAGE -> "[Image asset: ${node.name}]"
                LumenNodeType.FOLDER -> ""
            }
        }

        override fun nodePath(node: LumenNode): String {
            val active = listNodes(includeTrashed = false).associateBy { it.id }
            val parts = mutableListOf<String>()
            var cur: LumenNode? = node
            var guard = 0
            while (cur != null && guard++ < 32) {
                parts.add(0, cur.name)
                cur = if (cur.parent == "root") null else active[cur.parent]
            }
            return parts.joinToString("/")
        }

        override fun resolveNode(rawPath: String): LumenNode? {
            val trimmed = rawPath.trim().removeSuffix("/")
            if (trimmed.isEmpty() || trimmed == "/" || trimmed == "~") return null
            val active = listNodes(includeTrashed = false)
            // Exact ID match
            active.firstOrNull { it.id == trimmed }?.let { return it }
            // Path traversal from root or cwd
            val startId = if (trimmed.startsWith("/") || trimmed.startsWith("~/")) "root" else cwdFolderId
            val clean = trimmed.removePrefix("~/").removePrefix("/")
            val parts = clean.split('/').filter { it.isNotEmpty() && it != "." }
            if (parts.isEmpty()) return null
            var curId = startId
            var last: LumenNode? = null
            for (part in parts) {
                if (part == "..") {
                    curId = active.firstOrNull { it.id == curId }?.parent ?: "root"
                    last = active.firstOrNull { it.id == curId }
                } else {
                    val match = active.firstOrNull { it.parent == curId && it.name.equals(part, ignoreCase = false) }
                        ?: active.firstOrNull { it.parent == curId && it.name.equals(part, ignoreCase = true) }
                    if (match != null) {
                        last = match
                        curId = match.id
                    } else {
                        last = null
                        break
                    }
                }
            }
            if (last != null) return last
            // Fallback full-path match across workspace
            return active.firstOrNull { nodePath(it).equals(clean, ignoreCase = true) }
                ?: active.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        }

        override fun resolveFolderId(rawPath: String?): String? {
            val clean = rawPath?.trim().orEmpty()
            if (clean.isEmpty() || clean == "/" || clean == "~") return "root"
            if (clean == ".") return cwdFolderId
            if (clean == "..") {
                return listNodes(false).firstOrNull { it.id == cwdFolderId }?.parent ?: "root"
            }
            return resolveNode(clean)?.takeIf { it.isFolder }?.id
        }

        override suspend fun writeFile(
            rawPath: String,
            contentText: String,
            createIfMissing: Boolean,
            overwrite: Boolean,
            append: Boolean
        ): WriteFileOutcome {
            val actions = buildTerminalActions(onRunCoreFromTerminal)
            val existing = resolveNode(rawPath)
            if (existing != null && !existing.isFolder) {
                val updated = if (append) {
                    val prev = readNodePlainText(existing)
                    if (prev.isEmpty()) contentText else "$prev\n$contentText"
                } else contentText
                val lang = inferLangForFileName(existing.name)
                if (existing.nodeType == LumenNodeType.IMAGE && contentText.startsWith("data:image/")) {
                    val thumb = BitmapUtils.createThumbnailDataUrl(contentText)
                    val imgMap = mapOf("dataUrl" to contentText, "original" to contentText)
                    _optimisticContents.value = _optimisticContents.value + (existing.id to imgMap)
                    repository.saveFileContent(
                        userId = currentUserId,
                        node = existing,
                        newContent = imgMap,
                        imageThumb = thumb,
                        forceSnapshot = true
                    )
                    _activeFileIds.value = _activeFileIds.value + (LumenSpace.MEDIA to existing.id)
                } else {
                    actions.updateFileText(existing, updated, lang)
                    if (existing.nodeType == LumenNodeType.CODE) {
                        _activeFileIds.value = _activeFileIds.value + (LumenSpace.CODE to existing.id)
                    }
                }
                return WriteFileOutcome(
                    node = existing,
                    path = nodePath(existing),
                    created = false,
                    bytesWritten = updated.length
                )
            }
            val cleanName = rawPath.substringAfterLast('/').ifBlank { "untitled.txt" }
            val parentPart = rawPath.substringBeforeLast('/', "")
            val targetParentId = if (parentPart.isNotEmpty() && parentPart != rawPath) {
                resolveFolderId(parentPart) ?: run {
                    val segs = parentPart.split('/').filter { it.isNotBlank() }
                    var cur = ""
                    for (seg in segs) {
                        cur = if (cur.isEmpty()) seg else "$cur/$seg"
                        if (resolveFolderId(cur) == null) createDirectory(cur)
                    }
                    resolveFolderId(parentPart) ?: cwdFolderId
                }
            } else {
                cwdFolderId
            }
            val type = inferTypeForFileName(cleanName)
            val lang = inferLangForFileName(cleanName)
            val created = if (type == LumenNodeType.IMAGE) {
                val dataUrl = if (contentText.startsWith("data:image/")) {
                    contentText
                } else {
                    BitmapUtils.createStyledArtworkDataUrl(
                        title = cleanName.substringBeforeLast('.').ifBlank { "Luna Artwork" },
                        prompt = contentText.take(80),
                        style = "aurora"
                    )
                }
                val thumb = BitmapUtils.createThumbnailDataUrl(dataUrl)
                val imgMap = mapOf("dataUrl" to dataUrl, "original" to dataUrl)
                val node = repository.createFile(
                    userId = currentUserId,
                    type = LumenNodeType.IMAGE,
                    name = uniqueName(targetParentId, cleanName),
                    content = imgMap,
                    parent = targetParentId,
                    imageThumb = thumb
                )
                _optimisticNodes.value = _optimisticNodes.value + (node.id to node)
                _optimisticContents.value = _optimisticContents.value + (node.id to imgMap)
                _activeFileIds.value = _activeFileIds.value + (LumenSpace.MEDIA to node.id)
                node
            } else {
                val contentMap = WorkspaceTerminalEngine.contentMapForText(type, contentText, lang)
                actions.createFile(type, targetParentId, cleanName, contentMap)
                    ?: throw IllegalStateException("Failed to create file '$cleanName'")
            }
            onAutonomousWorkspaceMutation("write_file", nodePath(created))
            return WriteFileOutcome(
                node = created,
                path = nodePath(created),
                created = true,
                bytesWritten = contentText.length
            )
        }

        override suspend fun trashNode(node: LumenNode): Boolean {
            _optimisticTrashedIds.value = _optimisticTrashedIds.value + node.id
            repository.trashNode(currentUserId, node.id)
            onAutonomousWorkspaceMutation("delete_file", node.name)
            return true
        }

        override suspend fun spawnCommand(
            command: String,
            cwdPath: String?,
            timeoutMs: Int,
            maxStdoutBytes: Int,
            maxStderrBytes: Int,
            maxOutputLines: Int,
            background: Boolean,
            syncBack: Boolean
        ): SpawnedProcessRecord {
            val limits = SandboxResourceLimits(
                timeoutMs = timeoutMs,
                maxStdoutBytes = maxStdoutBytes,
                maxStderrBytes = maxStderrBytes,
                maxOutputLines = maxOutputLines
            )
            return sandboxProcessManager.spawn(
                command = command,
                bridge = this,
                channel = CapabilityChannel.INTERNAL_HARNESS,
                cwdPath = cwdPath,
                limits = limits,
                wait = !background,
                syncBack = syncBack
            )
        }

        override fun getProcessStatus(pid: Int): SpawnedProcessRecord? =
            sandboxProcessManager.getStatus(pid)

        override suspend fun cancelProcess(pid: Int, force: Boolean, reason: String): SpawnedProcessRecord? =
            sandboxProcessManager.cancel(pid, force = force, reason = reason)

        override fun listProcesses(limit: Int, statusFilter: String?): List<SpawnedProcessRecord> =
            sandboxProcessManager.list(limit = limit, statusFilter = statusFilter)

        override suspend fun createWorkspaceSnapshot(
            label: String,
            channel: CapabilityChannel,
            materialize: Boolean
        ): WorkspaceSnapshot = snapshotStore.capture(
            bridge = this,
            label = label,
            channel = channel,
            materializeDir = if (materialize) File(sandboxRootDir ?: SandboxedProcessManager.defaultSandboxBaseDir(), "snap_${System.currentTimeMillis()}") else null
        )

        override fun listWorkspaceSnapshots(limit: Int): List<WorkspaceSnapshot> =
            snapshotStore.list(limit)

        override fun diffWorkspaceSnapshot(fromSnapshotId: String, toSnapshotId: String?): SnapshotDiffResult? =
            snapshotStore.diff(fromSnapshotId, toSnapshotId, this)

        override suspend fun restoreWorkspaceSnapshot(snapshotId: String): SnapshotRestoreOutcome? =
            snapshotStore.restore(snapshotId, this, CapabilityChannel.INTERNAL_HARNESS)

        override fun currentPlan(): DirectorPlanSnapshot? = when (val st = _coreState.value) {
            is CoreOrchestrationState.AwaitingApproval -> DirectorPlanSnapshot(
                intent = st.intent,
                summary = st.summary,
                phase = "awaiting_approval",
                revisionCount = st.revisionCount,
                steps = st.steps.toSnapshots(),
                taskId = st.taskId,
                cycle = st.cycle,
                baselineSnapshotId = st.baselineSnapshotId,
                executionLog = st.executionLog
            )
            is CoreOrchestrationState.Executing -> DirectorPlanSnapshot(
                intent = st.intent,
                summary = st.summary,
                phase = "executing",
                revisionCount = st.revisionCount,
                steps = st.steps.toSnapshots(),
                taskId = st.taskId,
                cycle = st.cycle,
                baselineSnapshotId = st.baselineSnapshotId,
                executionLog = st.executionLog
            )
            is CoreOrchestrationState.RecoveryNeeded -> DirectorPlanSnapshot(
                intent = st.intent,
                summary = st.summary,
                phase = "recovery_needed",
                revisionCount = st.revisionCount,
                steps = st.steps.toSnapshots(),
                taskId = st.taskId,
                cycle = st.cycle,
                baselineSnapshotId = st.baselineSnapshotId,
                executionLog = st.executionLog
            )
            is CoreOrchestrationState.Completed -> DirectorPlanSnapshot(
                intent = st.intent,
                summary = st.summary,
                phase = "completed",
                revisionCount = st.revisionCount,
                steps = st.steps.toSnapshots(),
                taskId = st.taskId,
                cycle = st.cycle,
                baselineSnapshotId = st.baselineSnapshotId,
                executionLog = st.executionLog
            )
            else -> null
        }

        override fun createPlan(
            intent: String,
            summary: String,
            actions: List<PlanRevisionAction>
        ): DirectorPlanSnapshot? {
            val steps = DirectorCapabilityHarness.applyPlanRevision(emptyList(), actions, this)
            if (steps.isEmpty()) return null
            val taskId = DirectorJournalStore.newTaskId()
            val baseline = snapshotStore.capture(
                bridge = this,
                label = "plan:$taskId",
                channel = CapabilityChannel.INTERNAL_HARNESS
            )
            val createdState = CoreOrchestrationState.AwaitingApproval(
                intent = intent,
                summary = summary,
                steps = steps,
                requiresPermission = steps.any { AuthorizationPolicyEvaluator.requiresExplicitAuthorization(it) },
                revisionCount = 0,
                taskId = taskId,
                baselineSnapshotId = baseline.snapshotId,
                cycle = 1,
                executionLog = listOf("Planned ${steps.size} step(s) (baseline ${baseline.snapshotId})")
            )
            publishAndPersistCoreState(createdState)
            return currentPlan()
        }

        override fun revisePlan(
            reason: String,
            newSummary: String?,
            actions: List<PlanRevisionAction>
        ): DirectorPlanSnapshot? {
            return when (val st = _coreState.value) {
                is CoreOrchestrationState.AwaitingApproval -> {
                    val updatedSteps = DirectorCapabilityHarness.applyPlanRevision(st.steps, actions, this)
                    val nextState = st.copy(
                        summary = newSummary ?: st.summary,
                        steps = updatedSteps,
                        requiresPermission = updatedSteps.any { AuthorizationPolicyEvaluator.requiresExplicitAuthorization(it) },
                        revisionCount = st.revisionCount + 1,
                        executionLog = st.executionLog + "Revised: $reason"
                    )
                    publishAndPersistCoreState(nextState)
                    currentPlan()
                }
                is CoreOrchestrationState.Executing -> {
                    val updatedSteps = DirectorCapabilityHarness.applyPlanRevision(st.steps, actions, this)
                    val nextState = st.copy(
                        summary = newSummary ?: st.summary,
                        steps = updatedSteps,
                        revisionCount = st.revisionCount + 1,
                        executionLog = st.executionLog + "Revised in-flight: $reason"
                    )
                    publishAndPersistCoreState(nextState)
                    currentPlan()
                }
                is CoreOrchestrationState.RecoveryNeeded -> {
                    val updatedSteps = DirectorCapabilityHarness.applyPlanRevision(st.steps, actions, this)
                    val nextState = CoreOrchestrationState.AwaitingApproval(
                        intent = st.intent,
                        summary = newSummary ?: st.summary,
                        steps = updatedSteps,
                        requiresPermission = updatedSteps.any { AuthorizationPolicyEvaluator.requiresExplicitAuthorization(it) },
                        revisionCount = st.revisionCount + 1,
                        taskId = st.taskId,
                        baselineSnapshotId = st.baselineSnapshotId,
                        cycle = st.cycle + 1,
                        approvalReason = "Revised after failure: $reason",
                        executionLog = st.executionLog + "Revised from recovery: $reason"
                    )
                    publishAndPersistCoreState(nextState)
                    currentPlan()
                }
                else -> {
                    if (actions.isEmpty() && newSummary == null) return null
                    val updatedSteps = DirectorCapabilityHarness.applyPlanRevision(emptyList(), actions, this)
                    val taskId = DirectorJournalStore.newTaskId()
                    val nextState = CoreOrchestrationState.AwaitingApproval(
                        intent = reason,
                        summary = newSummary ?: reason,
                        steps = updatedSteps,
                        requiresPermission = updatedSteps.any { AuthorizationPolicyEvaluator.requiresExplicitAuthorization(it) },
                        revisionCount = 1,
                        taskId = taskId,
                        cycle = 1,
                        executionLog = listOf("Created via revision: $reason")
                    )
                    publishAndPersistCoreState(nextState)
                    currentPlan()
                }
            }
        }

        override suspend fun setWorkspaceSetting(setting: String, enabled: Boolean?): String =
            performSetSetting(setting, enabled)

        override suspend fun navigateSpace(spaceKey: String): Boolean {
            val target = LumenSpace.resolve(spaceKey) ?: return false
            performNavigate(target, triggerAutoCreate = _currentSpace.value != target)
            return true
        }

        override suspend fun openNode(node: LumenNode) {
            performOpenNode(node)
            runCatching { repository.updateNodeMeta(currentUserId, node.id, opened = System.currentTimeMillis()) }
        }

        override fun autonomousStatus(): Map<String, Any?> = autonomousStatusMap(_autonomousState.value)

        override suspend fun startAutonomousMission(
            goal: String,
            policyWire: String,
            maxRounds: Int,
            maxOperations: Int
        ): Map<String, Any?> {
            val policy = AutonomyPolicy.fromWire(policyWire)
            val budget = _autonomousState.value.budget.copy(
                maxRounds = maxRounds,
                maxOperations = maxOperations
            ).clamped()
            this@LumenViewModel.startAutonomousMission(
                goal = goal,
                policy = policy,
                budget = budget
            )
            return autonomousStatusMap(_autonomousState.value)
        }

        override suspend fun controlAutonomousMission(
            action: String,
            watcherId: String?,
            reason: String?
        ): Map<String, Any?> {
            when (action.trim().lowercase()) {
                "pause" -> pauseAutonomousMission(reason ?: "Paused via capability")
                "resume" -> resumeAutonomousMission()
                "stop" -> stopAutonomousMission(reason ?: "Stopped via capability")
                "emergency_kill" -> emergencyKillAutonomousMission(reason ?: "Emergency stop via capability")
                "toggle_watcher" -> {
                    val wid = watcherId?.trim().orEmpty().ifEmpty { BuiltinAutonomousWatchers.SNAPSHOT_GUARD }
                    toggleAutonomousWatcher(wid)
                }
            }
            return autonomousStatusMap(_autonomousState.value)
        }

        override fun osEnvironment(): Map<String, String> = osEnvStore.snapshot()

        override fun setOsEnvVar(key: String, value: String?): Map<String, String> =
            if (value == null) osEnvStore.unset(key) else osEnvStore.set(key, value)

        override suspend fun createDirectory(rawPath: String): MkdirOutcome? {
            val clean = rawPath.trim().removeSuffix("/").removePrefix("~/").removePrefix("/")
            if (clean.isEmpty()) return null
            resolveNode(clean)?.takeIf { it.isFolder }?.let {
                return MkdirOutcome(it, nodePath(it), created = false)
            }
            val folderName = clean.substringAfterLast('/')
            val parentPart = clean.substringBeforeLast('/', "")
            val parentId = if (parentPart.isNotEmpty() && parentPart != clean) {
                resolveFolderId(parentPart) ?: cwdFolderId
            } else cwdFolderId
            val created = performCreateFolder(folderName, parentId)
            return MkdirOutcome(created, nodePath(created), created = true)
        }

        override suspend fun moveOrRenameNode(sourcePath: String, targetPath: String): MoveRenameOutcome? {
            val src = resolveNode(sourcePath) ?: return null
            return performMoveOrRename(src, targetPath, this)
        }

        override suspend fun setNodeFavorite(rawPath: String, favorite: Boolean?): Pair<LumenNode, Boolean>? {
            val target = resolveNode(rawPath) ?: return null
            val nextFav = favorite ?: !target.fav
            repository.updateNodeMeta(currentUserId, target.id, fav = nextFav)
            val updated = target.copy(fav = nextFav)
            _optimisticNodes.value = _optimisticNodes.value + (updated.id to updated)
            return updated to nextFav
        }

        override suspend fun editDocument(targetPath: String?, mode: String, html: String): Pair<LumenNode, String>? {
            val docNode = if (!targetPath.isNullOrBlank()) {
                resolveNode(targetPath)?.takeIf { it.nodeType == LumenNodeType.DOC }
            } else {
                activeNodeFor(LumenSpace.DOCS)
            } ?: return null
            return performEditDocument(docNode, mode, html)
        }

        override suspend fun editSheetCells(
            targetPath: String?,
            updates: Map<String, String>,
            clearRefs: List<String>
        ): Pair<LumenNode, Map<String, Any>>? {
            val sheetNode = if (!targetPath.isNullOrBlank()) {
                resolveNode(targetPath)?.takeIf { it.nodeType == LumenNodeType.SHEET }
            } else {
                activeNodeFor(LumenSpace.SHEETS)
            } ?: return null
            return performEditSheetCells(sheetNode, updates, clearRefs)
        }

        override suspend fun editSlidesDeck(
            targetPath: String?,
            action: String,
            title: String?,
            bullets: List<String>,
            theme: String?
        ): Pair<LumenNode, String>? {
            val deckNode = if (!targetPath.isNullOrBlank()) {
                resolveNode(targetPath)?.takeIf { it.nodeType == LumenNodeType.SLIDES }
            } else {
                activeNodeFor(LumenSpace.SLIDES)
            } ?: return null
            return performEditSlidesDeck(deckNode, action, title, bullets, theme)
        }

        override suspend fun listMailMessages(folder: String, limit: Int): MailListResult =
            performListMailMessages(folder, limit)

        override suspend fun sendMailMessage(to: String, subject: String, body: String): MailSendOutcome =
            performSendMailViaCapability(currentSenderEmail(), to, subject, body, draftId = null)

        override suspend fun scheduleBackgroundJob(
            capabilityId: String,
            args: Map<String, Any?>,
            intervalMinutes: Int,
            label: String
        ): Map<String, Any?> {
            val mgr = backgroundManager
            return if (mgr != null) {
                val job = mgr.scheduleCapabilityJob(capabilityId, args, intervalMinutes, label)
                mgr.state.value.toCapabilityMap() + ("created_job_id" to job.id)
            } else {
                val job = com.example.background.BackgroundJobRecord(
                    id = "job_${System.currentTimeMillis()}",
                    label = label.ifBlank { capabilityId },
                    capabilityId = capabilityId,
                    args = args,
                    intervalMinutes = intervalMinutes
                )
                _fallbackBgState.update { cur ->
                    cur.copy(
                        config = cur.config.copy(persistentEnabled = true, intervalMinutes = intervalMinutes),
                        jobs = cur.jobs + job
                    )
                }
                _fallbackBgState.value.toCapabilityMap() + ("created_job_id" to job.id)
            }
        }

        override fun listBackgroundJobs(): Map<String, Any?> =
            (backgroundManager?.state?.value ?: _fallbackBgState.value).toCapabilityMap()

        override suspend fun controlBackgroundOperation(
            action: String,
            jobId: String?,
            intervalMinutes: Int?,
            daemonEnabled: Boolean?,
            capabilityId: String?
        ): Map<String, Any?> {
            val mgr = backgroundManager
            if (mgr != null) {
                return mgr.controlFromCapability(action, jobId, intervalMinutes, daemonEnabled)
            }
            _fallbackBgState.update { cur ->
                when (action.lowercase()) {
                    "enable_persistent" -> cur.copy(
                        config = cur.config.copy(
                            persistentEnabled = true,
                            intervalMinutes = intervalMinutes ?: cur.config.intervalMinutes,
                            daemonEnabled = daemonEnabled ?: cur.config.daemonEnabled
                        ),
                        daemonRunning = daemonEnabled ?: cur.config.daemonEnabled
                    )
                    "disable_persistent" -> cur.copy(
                        config = cur.config.copy(persistentEnabled = false, daemonEnabled = false),
                        daemonRunning = false
                    )
                    "start_daemon" -> cur.copy(
                        config = cur.config.copy(persistentEnabled = true, daemonEnabled = true),
                        daemonRunning = true
                    )
                    "stop_daemon" -> cur.copy(
                        config = cur.config.copy(daemonEnabled = false),
                        daemonRunning = false
                    )
                    "cancel_job" -> cur.copy(jobs = cur.jobs.filterNot { it.id == jobId })
                    "toggle_job" -> cur.copy(
                        jobs = cur.jobs.map { if (it.id == jobId) it.copy(enabled = !it.enabled) else it }
                    )
                    else -> cur
                }
            }
            return _fallbackBgState.value.toCapabilityMap()
        }

        override fun listSystemServices(): Map<String, Any?> =
            backgroundManager?.serviceSupervisor?.summaryMap() ?: super.listSystemServices()

        override suspend fun controlSystemService(serviceId: String, action: String): Map<String, Any?>? {
            val sup = backgroundManager?.serviceSupervisor ?: return null
            when (action.lowercase()) {
                "start" -> sup.startService(serviceId)
                "stop" -> sup.stopService(serviceId)
                "restart" -> sup.restartService(serviceId)
                "probe" -> sup.probeAllServices(autoHeal = true)
                else -> return null
            }
            return sup.summaryMap() + mapOf("service_id" to serviceId, "action" to action.lowercase())
        }

        override fun sendIpcMessage(
            sender: String,
            recipient: String,
            topic: String,
            payloadJson: String,
            correlationId: String?
        ): Map<String, Any?>? = backgroundManager?.ipcBus?.send(
            sender = sender,
            recipient = recipient,
            topic = topic,
            payloadJson = payloadJson,
            correlationId = correlationId ?: ""
        )?.toCapabilityMap()

        override fun pollIpcMessages(
            recipient: String?,
            topic: String?,
            ackId: String?,
            limit: Int
        ): Map<String, Any?> {
            val bus = backgroundManager?.ipcBus ?: return super.pollIpcMessages(recipient, topic, ackId, limit)
            if (!ackId.isNullOrBlank()) {
                bus.ack(ackId, "ui")
            }
            val list = bus.poll(recipient = recipient, topic = topic, markDelivered = true, limit = limit)
            return bus.statusSnapshot().toCapabilityMap() + mapOf("envelopes" to list.map { it.toCapabilityMap() })
        }

        override fun ipcStatus(): Map<String, Any?> =
            backgroundManager?.ipcBus?.statusSnapshot()?.toCapabilityMap() ?: super.ipcStatus()

        override fun hardwareTelemetry(): Map<String, Any?> =
            backgroundManager?.hardwareMonitor?.refresh()?.toCapabilityMap() ?: super.hardwareTelemetry()

        override suspend fun sampleHardwareSensors(): Map<String, Any?> {
            val hw = backgroundManager?.hardwareMonitor ?: return super.sampleHardwareSensors()
            val sensors = hw.availableSensors().map { s ->
                mapOf("name" to s.name, "type" to s.typeLabel, "vendor" to s.vendor, "max_range" to s.maxRange)
            }
            val live = hw.sampleLiveSensors(300L)
            return mapOf("sensors" to sensors, "live_samples" to live)
        }

        override fun triggerHardwareHaptic(pattern: String): Map<String, Any?> {
            val fired = backgroundManager?.hardwareMonitor?.triggerHaptic(pattern) ?: false
            return mapOf("triggered" to fired, "pattern" to pattern)
        }

        override fun diagnosticStatus(): Map<String, Any?> =
            backgroundManager?.diagnosticsEngine?.runDiagnosticHealthCheck()?.toCapabilityMap() ?: super.diagnosticStatus()

        override suspend fun performAutoRecovery(): Map<String, Any?> =
            backgroundManager?.diagnosticsEngine?.performAutoRecovery()?.toCapabilityMap() ?: super.performAutoRecovery()

        override fun deviceStateSnapshot(): Map<String, Any?> =
            backgroundManager?.deviceInteractionEngine?.inspectDeviceState()?.toCapabilityMap() ?: super.deviceStateSnapshot()

        override fun deviceClipboard(action: String, text: String, label: String): Map<String, Any?> {
            val engine = backgroundManager?.deviceInteractionEngine ?: return super.deviceClipboard(action, text, label)
            val res = if (action.equals("write", ignoreCase = true)) {
                engine.writeClipboard(text, label)
            } else {
                engine.readClipboard()
            }
            return buildMap {
                put("ok", res.ok)
                put("summary", res.summary)
                putAll(res.data)
                res.errorCode?.let { put("error_code", it) }
                res.errorMessage?.let { put("error_message", it) }
            }
        }

        override fun devicePostNotification(title: String, message: String, priority: String): Map<String, Any?> {
            val engine = backgroundManager?.deviceInteractionEngine ?: return super.devicePostNotification(title, message, priority)
            val res = engine.postNotification(title, message, priority)
            return buildMap {
                put("ok", res.ok)
                put("summary", res.summary)
                putAll(res.data)
                res.errorCode?.let { put("error_code", it) }
                res.errorMessage?.let { put("error_message", it) }
            }
        }

        override fun deviceAudioControl(
            action: String,
            stream: String,
            volumePct: Int?,
            speakText: String?
        ): Map<String, Any?> {
            val engine = backgroundManager?.deviceInteractionEngine ?: return super.deviceAudioControl(action, stream, volumePct, speakText)
            val res = when (action.trim().lowercase()) {
                "set_volume" -> engine.setStreamVolumePct(stream, volumePct ?: 50)
                "speak" -> engine.speakText(speakText.orEmpty())
                else -> engine.getAudioStatus()
            }
            return buildMap {
                put("ok", res.ok)
                put("summary", res.summary)
                putAll(res.data)
                res.errorCode?.let { put("error_code", it) }
                res.errorMessage?.let { put("error_message", it) }
            }
        }

        override fun deviceOpenTarget(target: String, value: String, title: String): Map<String, Any?> {
            val engine = backgroundManager?.deviceInteractionEngine ?: return super.deviceOpenTarget(target, value, title)
            val res = engine.openDeviceTarget(target, value, title)
            return buildMap {
                put("ok", res.ok)
                put("summary", res.summary)
                putAll(res.data)
                res.errorCode?.let { put("error_code", it) }
                res.errorMessage?.let { put("error_message", it) }
            }
        }

        override fun submitUnattendedOrder(
            prompt: String,
            source: String,
            policyWire: String,
            preAuthorized: Boolean,
            notifyOnComplete: Boolean,
            speakOnComplete: Boolean,
            maxRounds: Int
        ): Map<String, Any?>? {
            val mgr = backgroundManager ?: return null
            val rec = mgr.submitOrder(
                prompt = prompt,
                source = source,
                policyWire = policyWire,
                preAuthorizedExternal = preAuthorized,
                notifyOnComplete = notifyOnComplete,
                speakOnComplete = speakOnComplete,
                maxRounds = maxRounds
            )
            return rec.toCapabilityMap()
        }

        override fun listUnattendedOrders(statusFilter: String?, limit: Int): Map<String, Any?> {
            val coord = backgroundManager?.orderCoordinator ?: return super.listUnattendedOrders(statusFilter, limit)
            val all = coord.listOrders(statusFilter = null, limit = 50)
            val filtered = coord.listOrders(statusFilter = statusFilter, limit = limit)
            return mapOf(
                "total" to filtered.size,
                "active_count" to all.count { it.status.isActiveOrPending },
                "awaiting_approval_count" to all.count { it.status == com.example.os.OrderStatus.AWAITING_APPROVAL },
                "orders" to filtered.map { it.toCapabilityMap() }
            )
        }

        override suspend fun controlUnattendedOrder(orderId: String, action: String): Map<String, Any?>? {
            val mgr = backgroundManager ?: return null
            val coord = mgr.orderCoordinator
            return when (action.trim().lowercase()) {
                "run_pending" -> {
                    val processed = mgr.processPendingOrders("ui_order_drain")
                    mapOf(
                        "ok" to true,
                        "action" to "run_pending",
                        "processed_count" to processed,
                        "summary" to "Processed $processed queued order(s)"
                    )
                }
                "approve" -> {
                    val rec = mgr.approveOrder(orderId) ?: return mapOf(
                        "ok" to false,
                        "error_code" to "ORDER_NOT_FOUND",
                        "error_message" to "Order '$orderId' not found."
                    )
                    rec.toCapabilityMap() + mapOf("ok" to true, "action" to "approve", "summary" to "Approved order ${rec.orderId}")
                }
                "cancel" -> {
                    val rec = mgr.cancelOrder(orderId) ?: return mapOf(
                        "ok" to false,
                        "error_code" to "ORDER_NOT_FOUND",
                        "error_message" to "Order '$orderId' not found."
                    )
                    rec.toCapabilityMap() + mapOf("ok" to true, "action" to "cancel", "summary" to "Cancelled order ${rec.orderId}")
                }
                "retry" -> {
                    val rec = mgr.retryOrder(orderId) ?: return mapOf(
                        "ok" to false,
                        "error_code" to "ORDER_NOT_FOUND",
                        "error_message" to "Order '$orderId' not found."
                    )
                    rec.toCapabilityMap() + mapOf("ok" to true, "action" to "retry", "summary" to "Re-queued order ${rec.orderId}")
                }
                else -> mapOf(
                    "ok" to false,
                    "error_code" to "INVALID_ORDER_ACTION",
                    "error_message" to "Unknown action '$action'."
                )
            }
        }

        override fun externalDevicesSnapshot(): Map<String, Any?> {
            val bridge = backgroundManager?.externalStorageBridge ?: return super.externalDevicesSnapshot()
            val list = bridge.refreshDevices()
            return mapOf(
                "total" to list.size,
                "readable_count" to list.count { it.readable },
                "devices" to list.map { it.toCapabilityMap() }
            )
        }

        private fun mapExtErrorCode(t: Throwable, fallback: String): String = when (t) {
            is com.example.os.ExternalPermissionRevokedException -> "EXT_PERMISSION_REVOKED"
            is com.example.os.UsbDisconnectedException -> "USB_DISCONNECTED"
            else -> fallback
        }

        override fun executionLedger(): com.example.domain.LunaExecutionLedgerStore = executionLedgerStore

        override fun externalListFiles(deviceId: String, path: String): Map<String, Any?> {
            val bridge = backgroundManager?.externalStorageBridge ?: return super.externalListFiles(deviceId, path)
            return bridge.listFiles(deviceId, path).fold(
                onSuccess = { entries ->
                    val norm = ExternalStorageBridge.normalizeExtPath(path)
                    mapOf(
                        "ok" to true,
                        "device_id" to deviceId,
                        "path" to norm,
                        "count" to entries.size,
                        "entries" to entries.map { it.toMap() }
                    )
                },
                onFailure = { e ->
                    mapOf(
                        "ok" to false,
                        "error_code" to mapExtErrorCode(e, "EXT_LS_FAILED"),
                        "error_message" to (e.message ?: "Failed to list $deviceId:$path")
                    )
                }
            )
        }

        override fun externalReadFile(deviceId: String, path: String, maxBytes: Int): Map<String, Any?> {
            val bridge = backgroundManager?.externalStorageBridge ?: return super.externalReadFile(deviceId, path, maxBytes)
            return bridge.readFile(deviceId, path, maxBytes).fold(
                onSuccess = { res ->
                    mapOf(
                        "ok" to true,
                        "device_id" to res.deviceId,
                        "path" to res.path,
                        "size_bytes" to res.sizeBytes,
                        "sha256" to res.sha256,
                        "is_binary" to res.isBinary,
                        "content" to if (res.isBinary) res.hexPreview else res.textContent,
                        "hex_preview" to res.hexPreview
                    )
                },
                onFailure = { e ->
                    mapOf(
                        "ok" to false,
                        "error_code" to mapExtErrorCode(e, "EXT_READ_FAILED"),
                        "error_message" to (e.message ?: "Failed to read $deviceId:$path")
                    )
                }
            )
        }

        override fun externalMountAction(action: String, target: String): Map<String, Any?> {
            val bridge = backgroundManager?.externalStorageBridge ?: return super.externalMountAction(action, target)
            return when (action.trim().lowercase()) {
                "unmount" -> {
                    val removed = bridge.unmountSafDevice(target)
                    val list = bridge.refreshDevices()
                    if (removed) {
                        mapOf("ok" to true, "message" to "Unmounted '$target'", "total" to list.size)
                    } else {
                        mapOf("ok" to false, "error_code" to "NOT_UNMOUNTABLE", "error_message" to "No persisted SAF mount found for '$target'.")
                    }
                }
                "grant" -> {
                    bridge.requestDeviceAccess(target).fold(
                        onSuccess = { msg ->
                            val list = bridge.refreshDevices()
                            mapOf("ok" to true, "message" to msg, "total" to list.size)
                        },
                        onFailure = { e ->
                            mapOf("ok" to false, "error_code" to mapExtErrorCode(e, "GRANT_FAILED"), "error_message" to (e.message ?: "Mount request failed"))
                        }
                    )
                }
                else -> {
                    val list = bridge.refreshDevices()
                    mapOf("ok" to true, "message" to "Scanned ${list.size} external/local storage device(s)", "total" to list.size)
                }
            }
        }

        override suspend fun externalImportToWorkspace(deviceId: String, sourcePath: String, destPath: String?): Map<String, Any?> {
            val bridge = backgroundManager?.externalStorageBridge ?: return super.externalImportToWorkspace(deviceId, sourcePath, destPath)
            return bridge.importFileToWorkspace(deviceId, sourcePath, destPath, this).fold(
                onSuccess = { m -> mapOf("ok" to true) + m },
                onFailure = { e ->
                    mapOf(
                        "ok" to false,
                        "error_code" to mapExtErrorCode(e, "EXT_IMPORT_FAILED"),
                        "error_message" to (e.message ?: "Import failed")
                    )
                }
            )
        }

        override fun externalWriteFile(
            deviceId: String,
            path: String,
            content: String,
            append: Boolean,
            createDirs: Boolean
        ): Map<String, Any?> {
            val bridge = backgroundManager?.externalStorageBridge ?: return super.externalWriteFile(deviceId, path, content, append, createDirs)
            return bridge.writeFile(deviceId, path, content.toByteArray(Charsets.UTF_8), append = append, createDirs = createDirs).fold(
                onSuccess = { out ->
                    mapOf(
                        "ok" to true,
                        "device_id" to out.deviceId,
                        "path" to out.path,
                        "bytes_written" to out.bytesWritten,
                        "sha256" to out.sha256,
                        "appended" to out.appended,
                        "created" to out.created
                    )
                },
                onFailure = { e ->
                    mapOf(
                        "ok" to false,
                        "error_code" to mapExtErrorCode(e, "EXT_WRITE_FAILED"),
                        "error_message" to (e.message ?: "Write failed for $deviceId:$path")
                    )
                }
            )
        }

        override fun externalMakeDirectory(deviceId: String, path: String): Map<String, Any?> {
            val bridge = backgroundManager?.externalStorageBridge ?: return super.externalMakeDirectory(deviceId, path)
            return bridge.makeDirectory(deviceId, path).fold(
                onSuccess = { entry ->
                    mapOf(
                        "ok" to true,
                        "device_id" to deviceId,
                        "path" to entry.path,
                        "name" to entry.name
                    )
                },
                onFailure = { e ->
                    mapOf(
                        "ok" to false,
                        "error_code" to mapExtErrorCode(e, "EXT_MKDIR_FAILED"),
                        "error_message" to (e.message ?: "Mkdir failed for $deviceId:$path")
                    )
                }
            )
        }

        override fun externalDeleteEntry(deviceId: String, path: String): Map<String, Any?> {
            val bridge = backgroundManager?.externalStorageBridge ?: return super.externalDeleteEntry(deviceId, path)
            return bridge.deleteEntry(deviceId, path).fold(
                onSuccess = { deleted ->
                    mapOf(
                        "ok" to true,
                        "device_id" to deviceId,
                        "path" to path,
                        "deleted" to deleted
                    )
                },
                onFailure = { e ->
                    mapOf(
                        "ok" to false,
                        "error_code" to mapExtErrorCode(e, "EXT_DELETE_FAILED"),
                        "error_message" to (e.message ?: "Delete failed for $deviceId:$path")
                    )
                }
            )
        }

        override suspend fun externalExportFromWorkspace(
            workspacePath: String,
            deviceId: String,
            destPath: String?
        ): Map<String, Any?> {
            val bridge = backgroundManager?.externalStorageBridge ?: return super.externalExportFromWorkspace(workspacePath, deviceId, destPath)
            return bridge.exportWorkspaceFileToExternal(workspacePath, deviceId, destPath, this).fold(
                onSuccess = { m -> mapOf("ok" to true) + m },
                onFailure = { e ->
                    mapOf(
                        "ok" to false,
                        "error_code" to mapExtErrorCode(e, "EXT_EXPORT_FAILED"),
                        "error_message" to (e.message ?: "Export failed")
                    )
                }
            )
        }

        override suspend fun coreCollectResources(query: String, args: Map<String, Any?>): Map<String, Any?> {
            val bounds = LunaParameterBounds.fromMap(args)
            val includeExt = (args["include_external"] as? Boolean) ?: true
            val bundle = LunaResourceCollector.collect(
                bridge = this,
                query = query,
                rawBounds = bounds,
                includeExternalSamples = includeExt
            )
            _coreTelemetry.value = _coreTelemetry.value.copy(
                activeRole = SpecialistAgentRole.RESEARCHER,
                collectedResourceSignals = bundle.totalResourceSignals,
                externalDeviceCount = bundle.externalDevices.size,
                lastBounds = bounds,
                updatedAtMs = System.currentTimeMillis()
            )
            return mapOf("ok" to true) + bundle.toMap()
        }

        override suspend fun coreReason(goal: String, args: Map<String, Any?>): Map<String, Any?> {
            val bounds = LunaParameterBounds.fromMap(args)
            val bundle = LunaResourceCollector.collect(
                bridge = this,
                query = goal,
                rawBounds = bounds,
                includeExternalSamples = true
            )
            val analysis = LunaReasoningEngine.analyze(goal, bundle, bounds)
            _coreTelemetry.value = _coreTelemetry.value.copy(
                activeRole = SpecialistAgentRole.REASONER,
                lastObjective = goal,
                lastConfidence = analysis.confidence,
                collectedResourceSignals = bundle.totalResourceSignals,
                externalDeviceCount = bundle.externalDevices.size,
                lastEngagedAgents = analysis.assignments.map { it.role.wire }.distinct(),
                lastBounds = bounds,
                updatedAtMs = System.currentTimeMillis()
            )
            return mapOf("ok" to true) + analysis.toMap()
        }

        override suspend fun coreDelegateAgent(
            roleWire: String,
            taskPrompt: String,
            capabilityId: String?,
            capabilityArgs: Map<String, Any?>,
            args: Map<String, Any?>,
            channel: CapabilityChannel
        ): Map<String, Any?> {
            val role = SpecialistAgentRole.fromWire(roleWire)
                ?: return super.coreDelegateAgent(roleWire, taskPrompt, capabilityId, capabilityArgs, args, channel)
            val bounds = LunaParameterBounds.fromMap(args)
            val idempotencyKey = (args["idempotency_key"] as? String)?.trim()?.ifBlank { null }
            _coreTelemetry.value = _coreTelemetry.value.copy(
                activeRole = role,
                lastObjective = taskPrompt,
                lastBounds = bounds,
                updatedAtMs = System.currentTimeMillis()
            )
            val report = LunaMultiAgentOrchestrator.delegateToAgent(
                role = role,
                taskPrompt = taskPrompt,
                preferredCapabilityId = capabilityId,
                capabilityArgs = capabilityArgs,
                rawBounds = bounds,
                bridge = this,
                channel = channel,
                idempotencyKey = idempotencyKey,
                ledger = executionLedgerStore
            )
            _coreTelemetry.value = _coreTelemetry.value.copy(
                activeRole = null,
                lastEngagedAgents = (_coreTelemetry.value.lastEngagedAgents + role.wire).distinct().takeLast(7),
                latestActionRecords = executionLedgerStore.recentActionRecords(12),
                latestAccountabilitySummary = (executionLedgerStore.explain(limit = 6)["accountability_text"] as? String).orEmpty(),
                updatedAtMs = System.currentTimeMillis()
            )
            return report.toMap()
        }

        override suspend fun coreExecuteObjective(
            objective: String,
            args: Map<String, Any?>,
            channel: CapabilityChannel
        ): Map<String, Any?> {
            val bounds = LunaParameterBounds.fromMap(args)
            val objectiveId = (args["objective_id"] as? String)?.trim()?.ifBlank { null }
            val res = LunaMultiAgentOrchestrator.executeObjective(
                objective = objective,
                rawBounds = bounds,
                bridge = this,
                channel = channel,
                objectiveId = objectiveId,
                ledger = executionLedgerStore,
                onTelemetryUpdate = { _coreTelemetry.value = it }
            )
            return res.toMap()
        }

        override suspend fun coreResumeObjective(
            objectiveId: String?,
            args: Map<String, Any?>,
            channel: CapabilityChannel
        ): Map<String, Any?> {
            val hasBoundsOverride = args.keys.any {
                it in setOf("max_sub_steps", "max_rounds", "max_files_scanned", "max_external_writes", "allow_external_write", "allow_external_comms", "allow_destructive")
            }
            val boundsOverride = if (hasBoundsOverride) LunaParameterBounds.fromMap(args) else null
            val res = LunaMultiAgentOrchestrator.resumeObjective(
                objectiveId = objectiveId?.trim()?.ifBlank { null },
                rawBoundsOverride = boundsOverride,
                bridge = this,
                channel = channel,
                ledger = executionLedgerStore,
                onTelemetryUpdate = { _coreTelemetry.value = it }
            )
            return res.toMap()
        }

        override fun coreExplainActions(objectiveId: String?, limit: Int): Map<String, Any?> =
            executionLedgerStore.explain(
                objectiveId = objectiveId?.trim()?.ifBlank { null },
                limit = limit.coerceIn(1, 100)
            )

        override fun uiInspect(): Map<String, Any?> = mapOf(
            "ok" to true,
            "active_space" to _currentSpace.value.key,
            "active_file" to activeNodeFor(_currentSpace.value)?.let { nodePath(it) },
            "ring_mode" to (_ringMode.value?.name?.lowercase() ?: "closed"),
            "fan_open" to _fanOpen.value,
            "palette_open" to _paletteOpen.value,
            "tray_open" to _trayOpen.value,
            "settings_open" to _settingsOpen.value,
            "capabilities_inspector_open" to _capabilityInspectorOpen.value,
            "assistant_open" to _assistantOpen.value,
            "code_preview_open" to _codePreview.value,
            "dark_theme" to prefs.value.darkTheme,
            "focus_mode" to _focusMode.value,
            "lite_mode" to prefs.value.liteMode,
            "desktop_mode" to _desktopState.value.isDesktopActive,
            "current_slide_index" to _slideIdx.value,
            "selected_sheet_cell" to _sheetSel.value.label,
            "remote_control_active" to (remoteAccessManagerRef.statusSnapshot()["remote_control_active"] == true),
            "installed_plugins_count" to pluginManagerRef.listInstalled().size
        )

        override suspend fun uiControl(action: String, args: Map<String, Any?>): Map<String, Any?> {
            val act = action.trim().lowercase()
            val summary = when (act) {
                "navigate_space" -> {
                    val spaceKey = (args["space"] as? String)?.trim()?.lowercase().orEmpty()
                    val target = LumenSpace.resolve(spaceKey)
                        ?: return mapOf("ok" to false, "error_code" to "INVALID_SPACE", "error_message" to "Unknown space '$spaceKey'")
                    performNavigate(target, triggerAutoCreate = _currentSpace.value != target)
                    "Navigated UI to '${target.label}'"
                }
                "open_ring" -> {
                    val modeStr = (args["ring_mode"] as? String)?.trim()?.lowercase().orEmpty().ifBlank { "spaces" }
                    val mode = when (modeStr) {
                        "create" -> RingMode.CREATE
                        "core", "luna" -> RingMode.CORE
                        else -> RingMode.SPACES
                    }
                    openRing(mode)
                    "Opened floating hub (${mode.name.lowercase()})"
                }
                "close_ring" -> {
                    closeRing()
                    "Closed floating hub"
                }
                "open_fan" -> {
                    setFanOpen(true)
                    "Opened fan overview"
                }
                "close_fan" -> {
                    setFanOpen(false)
                    "Closed fan overview"
                }
                "open_palette" -> {
                    setPaletteOpen(true)
                    "Opened command palette"
                }
                "close_palette" -> {
                    setPaletteOpen(false)
                    "Closed command palette"
                }
                "open_tray" -> {
                    setTrayOpen(true)
                    "Opened clipboard tray"
                }
                "close_tray" -> {
                    setTrayOpen(false)
                    "Closed clipboard tray"
                }
                "open_settings" -> {
                    setSettingsOpen(true)
                    "Opened settings"
                }
                "close_settings" -> {
                    setSettingsOpen(false)
                    "Closed settings"
                }
                "open_inspector" -> {
                    val tab = ((args["tab"] as? String) ?: (args["message"] as? String))
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    setCapabilityInspectorOpen(true, initialTab = tab)
                    "Opened Capabilities & OS Inspector"
                }
                "close_inspector" -> {
                    setCapabilityInspectorOpen(false)
                    "Closed Capabilities & OS Inspector"
                }
                "open_assistant" -> {
                    setAssistantOpen(true)
                    "Opened assistant"
                }
                "close_assistant" -> {
                    setAssistantOpen(false)
                    "Closed assistant"
                }
                "toggle_code_preview" -> {
                    val enabled = args["enabled"] as? Boolean
                    _codePreview.value = enabled ?: !_codePreview.value
                    performNavigate(LumenSpace.CODE, triggerAutoCreate = false)
                    "Code preview -> ${_codePreview.value}"
                }
                "set_desktop_preview" -> {
                    val enabled = (args["enabled"] as? Boolean) ?: !prefs.value.desktopPreviewEnabled
                    performSetDesktopPreview(enabled)
                    if (enabled) "Enabled desktop preview" else "Disabled desktop preview"
                }
                "set_theme" -> performSetSetting("dark_theme", args["enabled"] as? Boolean)
                "set_focus_mode" -> performSetSetting("focus_mode", args["enabled"] as? Boolean)
                "set_lite_mode" -> performSetSetting("lite_mode", args["enabled"] as? Boolean)
                "select_slide" -> {
                    val idx = (args["slide_index"] as? Number)?.toInt() ?: 0
                    val deckNode = activeNodeFor(LumenSpace.SLIDES)
                    val maxIdx = deckNode?.let { LumenDefaults.mapToDeck(activeContentFor(it.id)).slides.lastIndex } ?: Int.MAX_VALUE
                    val clamped = idx.coerceIn(0, maxOf(0, maxIdx))
                    _slideIdx.value = clamped
                    performNavigate(LumenSpace.SLIDES, triggerAutoCreate = false)
                    "Selected slide ${clamped + 1}"
                }
                "select_cell" -> {
                    val rawRef = (args["cell_ref"] as? String)?.trim()?.uppercase().orEmpty()
                    val coord = FormulaEngine.parseRef(rawRef)
                        ?: return mapOf("ok" to false, "error_code" to "INVALID_CELL_REF", "error_message" to "Invalid A1 cell ref '$rawRef'")
                    _sheetSel.value = SheetSelectionState(
                        selCol = coord.col,
                        selRow = coord.row,
                        anchorCol = coord.col,
                        anchorRow = coord.row,
                        rangeMode = false
                    )
                    performNavigate(LumenSpace.SHEETS, triggerAutoCreate = false)
                    "Selected sheet cell $rawRef"
                }
                "show_toast" -> {
                    val msg = (args["message"] as? String)?.trim().orEmpty().ifBlank { "Luna notification" }
                    showToast(msg)
                    "Displayed toast: $msg"
                }
                else -> return mapOf("ok" to false, "error_code" to "UNKNOWN_UI_ACTION", "error_message" to "Unsupported UI action '$action'")
            }
            return uiInspect() + mapOf("ok" to true, "action" to act, "summary" to summary)
        }

        override suspend fun createImageAsset(
            name: String,
            title: String,
            prompt: String,
            style: String,
            openMediaTab: Boolean
        ): Map<String, Any?> {
            val cleanTitle = title.ifBlank { name.substringBeforeLast('.').ifBlank { "Luna Artwork" } }
            val safeName = name.trim().ifBlank { "luna_artwork_${System.currentTimeMillis() % 100000}.png" }
            val dataUrl = BitmapUtils.createStyledArtworkDataUrl(
                title = cleanTitle,
                prompt = prompt,
                style = style
            )
            val thumb = BitmapUtils.createThumbnailDataUrl(dataUrl)
            val contentMap = mapOf("dataUrl" to dataUrl, "original" to dataUrl)
            val resolvedName = uniqueName("root", safeName)
            val created = repository.createFile(
                userId = currentUserId,
                type = LumenNodeType.IMAGE,
                name = resolvedName,
                content = contentMap,
                parent = "root",
                imageThumb = thumb
            )
            _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
            _optimisticContents.value = _optimisticContents.value + (created.id to contentMap)
            _activeFileIds.value = _activeFileIds.value + (LumenSpace.MEDIA to created.id)
            if (openMediaTab) {
                performNavigate(LumenSpace.MEDIA, triggerAutoCreate = false)
            }
            onAutonomousWorkspaceMutation("create_image", created.name)
            return mapOf(
                "ok" to true,
                "id" to created.id,
                "name" to created.name,
                "path" to nodePath(created),
                "active_space" to _currentSpace.value.key,
                "opened_media_tab" to openMediaTab,
                "summary" to "Created image '${created.name}'${if (openMediaTab) " and opened Media tab" else ""}"
            )
        }

        override fun pluginSearch(query: String, category: String): Map<String, Any?> =
            pluginManagerRef.search(query = query, category = category, workspaceBridge = this)

        override fun pluginList(): Map<String, Any?> =
            pluginManagerRef.listAsMap()

        override suspend fun pluginInstall(
            pluginId: String?,
            manifestJson: String?,
            workspacePath: String?,
            url: String?,
            enable: Boolean
        ): Map<String, Any?> = pluginManagerRef.install(
            pluginId = pluginId,
            manifestJson = manifestJson,
            workspacePath = workspacePath,
            url = url,
            enable = enable,
            workspaceBridge = this
        )

        override suspend fun pluginManage(
            pluginId: String,
            action: String,
            confirm: Boolean,
            channel: CapabilityChannel
        ): Map<String, Any?> = pluginManagerRef.manage(
            pluginId = pluginId,
            action = action,
            confirm = confirm,
            bridge = this,
            channel = channel
        )

        override fun remoteStatus(includeToken: Boolean): Map<String, Any?> =
            remoteAccessManagerRef.statusSnapshot(includeSecretToken = includeToken)

        override fun remoteServerControl(action: String, port: Int, host: String): Map<String, Any?> =
            when (action.trim().lowercase()) {
                "start" -> remoteAccessManagerRef.startServer(port = port, host = host)
                "stop" -> remoteAccessManagerRef.stopServer()
                "rotate_token" -> remoteAccessManagerRef.rotateToken()
                else -> remoteAccessManagerRef.statusSnapshot(includeSecretToken = false)
            }

        override fun remoteSessionControl(action: String, args: Map<String, Any?>): Map<String, Any?> =
            when (action.trim().lowercase()) {
                "request_takeover" -> remoteAccessManagerRef.requestTakeover(
                    controllerName = (args["controller_name"] as? String)?.ifBlank { "Remote Operator" } ?: "Remote Operator",
                    reason = (args["reason"] as? String)?.ifBlank { "Requested remote device control" } ?: "Requested remote device control",
                    allowUiControl = (args["allow_ui_control"] as? Boolean) ?: true,
                    allowDeviceControl = (args["allow_device_control"] as? Boolean) ?: true,
                    leaseMinutes = (args["lease_minutes"] as? Number)?.toInt() ?: 15,
                    autoApproveLocal = (args["auto_approve"] as? Boolean) ?: false
                )
                "approve" -> remoteAccessManagerRef.approveSession(
                    sessionId = args["session_id"] as? String,
                    leaseMinutes = (args["lease_minutes"] as? Number)?.toInt()
                )
                "deny" -> remoteAccessManagerRef.denySession(args["session_id"] as? String)
                "revoke" -> remoteAccessManagerRef.revokeOrEmergencyStop(emergency = false)
                "emergency_stop" -> remoteAccessManagerRef.revokeOrEmergencyStop(emergency = true)
                else -> remoteAccessManagerRef.statusSnapshot(includeSecretToken = false)
            }

        override suspend fun remoteExecute(
            capabilityId: String?,
            capabilityArgs: Map<String, Any?>,
            prompt: String?
        ): Map<String, Any?> = remoteAccessManagerRef.executeRemoteCommand(
            capabilityId = capabilityId,
            capabilityArgs = capabilityArgs,
            prompt = prompt,
            requireTokenCheck = false
        )

        override fun onSelfDiagnosticUpdated(report: com.example.os.SelfDiagnosticReport) {
            _selfDiagnosticReport.value = report
        }

        override fun onProblemIsolated(report: com.example.os.ProblemIsolationReport) {
            _isolatedProblemReport.value = report
        }

        override fun onSelfRepairCompleted(report: com.example.os.SelfRepairReport) {
            _lastSelfRepairReport.value = report
        }

        override fun localMemoryStore(): com.example.os.LocalMemoryStore = localMemoryStoreRef

        override fun remoteAccessManager(): com.example.os.RemoteAccessManager = remoteAccessManagerRef

        override fun pluginManager(): com.example.os.LunaPluginManager = pluginManagerRef

        override fun appStorageRootDir(): File? = directorJournalDir ?: sandboxRootDir

        override fun webEngine(): WebBrowserAndScraperEngine = webEngine

        override fun browserController(): com.example.os.LumenBrowserController = browserController

        override suspend fun browserControl(
            action: String,
            url: String?,
            target: String?,
            value: String?,
            scrollY: Int?
        ): Map<String, Any?> = browserController.control(action = action, url = url, target = target, value = value, scrollY = scrollY)

        override fun gitHubClient(): com.example.data.service.GitHubApiClient = gitHubClient

        override fun currentGitState(): TerminalGitState = _terminalState.value.gitState

        override fun updateGitState(next: TerminalGitState) {
            val activeId = _activeTerminalTabId.value
            _terminalSessions.update { list -> list.map { it.copy(gitState = next) } }
            _terminalState.update { it.copy(gitState = next) }
            runCatching { gitStateStore.save(next) }
            updateTerminalSession(activeId) { it.copy(gitState = next) }
        }

        override suspend fun getGitHubToken(): String = preferences.getGitHubTokenOnce().orEmpty()

        override suspend fun saveGitHubToken(token: String, username: String) {
            preferences.saveGitHubCredentials(token, username)
        }

        override suspend fun clearGitHubToken() {
            preferences.clearGitHubCredentials()
        }

        override suspend fun executeTerminalCommand(command: String): Map<String, Any?> {
            val sessionId = _activeTerminalTabId.value
            val currentSession = _terminalSessions.value.firstOrNull { it.sessionId == sessionId }
                ?: _terminalState.value
            val prevCount = currentSession.lines.size
            val snapshot = buildTerminalSnapshot()
            val actions = buildTerminalActions(onRunCoreFromTerminal)
            val next = WorkspaceTerminalEngine.execute(
                rawInput = command,
                state = currentSession,
                snapshot = snapshot,
                actions = actions,
                capabilityBridge = this
            )
            updateTerminalSession(sessionId) { next }
            if (next.gitState != currentSession.gitState) {
                runCatching { gitStateStore.save(next.gitState) }
            }
            val addedLines = if (next.lines.size > prevCount) next.lines.drop(prevCount).map { it.text } else emptyList()
            return mapOf(
                "ok" to (next.lastExitCode == 0),
                "command" to command,
                "exit_code" to next.lastExitCode,
                "output" to addedLines,
                "text" to addedLines.joinToString("\n"),
                "branch" to next.gitState.headBranch,
                "remotes" to next.gitState.remotes
            )
        }

        override fun screenAccessController(): com.example.os.LumenScreenAccessController = screenAccessController

        override fun isScreenAccessAllowed(): Boolean = screenAccessState.value.allowed

        override suspend fun setScreenAccessAllowed(allowed: Boolean) {
            preferences.setScreenAccessAllowed(allowed)
            screenAccessController.setConsentAllowed(allowed)
        }
    }

    private suspend fun performSetSetting(setting: String, enabled: Boolean?): String {
        return when (setting) {
            "dark_theme" -> {
                val target = enabled ?: !prefs.value.darkTheme
                preferences.setDarkTheme(target)
                if (target) "Switched to dark glass theme" else "Switched to light glass theme"
            }
            "focus_mode" -> {
                val target = enabled ?: !_focusMode.value
                _focusMode.value = target
                if (target) "Enabled Focus mode" else "Exited Focus mode"
            }
            "lite_mode" -> {
                val target = enabled ?: !prefs.value.liteMode
                preferences.setLiteMode(target)
                if (target) "Enabled Lite mode" else "Disabled Lite mode"
            }
            "desktop_preview" -> {
                val target = enabled ?: !prefs.value.desktopPreviewEnabled
                performSetDesktopPreview(target)
                if (target) "Enabled Desktop Preview" else "Disabled Desktop Preview"
            }
            else -> "Unsupported setting: $setting"
        }
    }

    private fun performOpenNode(node: LumenNode) {
        if (node.isFolder) {
            setFilesScopeFolder(node.id)
            performNavigate(LumenSpace.FILES, triggerAutoCreate = false)
            return
        }
        val targetSpace = node.nodeType.space ?: return
        _activeFileIds.value = _activeFileIds.value + (targetSpace to node.id)
        if (targetSpace == LumenSpace.SLIDES) {
            _slideIdx.value = 0
            _selectedSlideElId.value = null
        } else if (targetSpace == LumenSpace.SHEETS) {
            _sheetSel.value = SheetSelectionState()
        }
        performNavigate(targetSpace, triggerAutoCreate = false)
    }

    private suspend fun performCreateFolder(name: String, parentId: String): LumenNode {
        val resolved = uniqueName(parentId, name.trim().ifEmpty { "New folder" })
        val created = repository.createFolder(currentUserId, resolved, parentId)
        _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
        return created
    }

    private suspend fun performMoveOrRename(
        src: LumenNode,
        targetPath: String,
        bridge: CapabilityRuntimeBridge
    ): MoveRenameOutcome? {
        val fromPath = bridge.nodePath(src)
        val trimmedTarget = targetPath.trim()
        val (newParent, rawNewName) = if (trimmedTarget == "/" || trimmedTarget == "~" || trimmedTarget == "~/") {
            "root" to src.name
        } else {
            val targetFolder = bridge.resolveNode(trimmedTarget)?.takeIf { it.isFolder }
            if (targetFolder != null) {
                targetFolder.id to src.name
            } else {
                val explicitRoot = trimmedTarget.startsWith("/") || trimmedTarget.startsWith("~/")
                val cleanTarget = trimmedTarget.removePrefix("~/").removePrefix("/")
                val parentPart = cleanTarget.substringBeforeLast('/', "")
                val resolvedParent = when {
                    parentPart.isNotEmpty() && parentPart != cleanTarget -> bridge.resolveFolderId(parentPart) ?: src.parent
                    explicitRoot -> "root"
                    else -> src.parent
                }
                val namePart = cleanTarget.substringAfterLast('/').ifBlank { src.name }
                resolvedParent to namePart
            }
        }
        if (src.isFolder && newParent != src.parent) {
            val byId = currentNodes().associateBy { it.id }
            var checkId: String? = newParent
            var guard = 0
            while (checkId != null && checkId != "root" && guard++ < 40) {
                if (checkId == src.id) return null
                checkId = byId[checkId]?.parent
            }
        }
        val finalName = if (rawNewName == src.name && newParent == src.parent) {
            src.name
        } else {
            uniqueName(newParent, rawNewName)
        }
        if (newParent != src.parent) {
            repository.moveNode(currentUserId, src.id, newParent, finalName)
        } else {
            repository.updateNodeMeta(currentUserId, src.id, name = finalName)
        }
        val updated = src.copy(parent = newParent, name = finalName)
        _optimisticNodes.value = _optimisticNodes.value + (updated.id to updated)
        return MoveRenameOutcome(updated, fromPath, bridge.nodePath(updated))
    }

    private fun performEditDocument(docNode: LumenNode, mode: String, html: String): Pair<LumenNode, String> {
        val cleanAppend = HtmlSanitizer.sanitize(html)
        val merged = if (mode.equals("replace", ignoreCase = true)) {
            cleanAppend
        } else {
            val existing = activeContentFor(docNode.id)["html"] as? String ?: ""
            HtmlSanitizer.sanitize("$existing$cleanAppend")
        }
        saveNodeContentDebounced(docNode, mapOf("html" to merged), immediate = true)
        performNavigate(LumenSpace.DOCS, triggerAutoCreate = false)
        return docNode to merged
    }

    private fun performEditSheetCells(
        sheetNode: LumenNode,
        updates: Map<String, String>,
        clearRefs: List<String>
    ): Pair<LumenNode, Map<String, Any>> {
        val cells = LumenDefaults.mapToCells(activeContentFor(sheetNode.id)).toMutableMap()
        val sel = _sheetSel.value
        val changedIds = linkedSetOf<String>()
        updates.forEach { (rawKey, rawVal) ->
            val keyUpper = rawKey.trim().uppercase()
            val resolvedRef = if (keyUpper == "CURRENT" || keyUpper == "SELECTED") {
                FormulaEngine.refName(sel.selCol, sel.selRow)
            } else keyUpper
            if (FormulaEngine.parseRef(resolvedRef) != null) {
                if (rawVal.isEmpty()) {
                    val prev = cells[resolvedRef]
                    if (prev?.b == true) cells[resolvedRef] = prev.copy(v = "") else cells.remove(resolvedRef)
                } else {
                    cells[resolvedRef] = (cells[resolvedRef] ?: SheetCell()).copy(v = rawVal)
                }
                changedIds.add(resolvedRef)
            }
        }
        clearRefs.forEach { rawRef ->
            val norm = rawRef.trim().uppercase()
            if (cells.remove(norm) != null) changedIds.add(norm)
        }
        val eval = updateSheetGraph(sheetNode.id, cells, changedIds = changedIds)
        saveNodeContentDebounced(sheetNode, LumenDefaults.cellsToMap(cells), immediate = true)
        performNavigate(LumenSpace.SHEETS, triggerAutoCreate = false)
        return sheetNode to eval
    }

    private fun performEditSlidesDeck(
        deckNode: LumenNode,
        action: String,
        title: String?,
        bullets: List<String>,
        theme: String?
    ): Pair<LumenNode, String> {
        val deck = LumenDefaults.mapToDeck(activeContentFor(deckNode.id))
        var detail = ""
        val next = when (action.lowercase()) {
            "set_theme" -> {
                val targetTheme = theme?.ifBlank { deck.theme } ?: deck.theme
                detail = "Applied slide theme $targetTheme"
                deck.copy(theme = targetTheme)
            }
            else -> {
                val safeTitle = title?.ifBlank { "Untitled Slide" } ?: "Untitled Slide"
                val newSlide = SlideItem(
                    id = LumenDefaults.newUid(),
                    els = listOf(
                        SlideElement(
                            id = LumenDefaults.newUid(),
                            type = "text",
                            x = 8f, y = 12f, w = 84f, h = 18f, size = 44,
                            html = "<b>${HtmlSanitizer.escapeHtml(safeTitle)}</b>"
                        ),
                        SlideElement(
                            id = LumenDefaults.newUid(),
                            type = "text",
                            x = 8f, y = 34f, w = 84f, h = 52f, size = 24,
                            html = bullets.joinToString("<br>") { "• ${HtmlSanitizer.escapeHtml(it)}" }
                        )
                    )
                )
                val nextDeck = deck.copy(slides = deck.slides + newSlide)
                _slideIdx.value = nextDeck.slides.lastIndex
                detail = "Added slide \"$safeTitle\""
                nextDeck
            }
        }
        saveNodeContentDebounced(deckNode, LumenDefaults.deckToMap(next), immediate = true)
        performNavigate(LumenSpace.SLIDES, triggerAutoCreate = false)
        return deckNode to detail
    }

    private suspend fun performListMailMessages(folder: String, limit: Int): MailListResult {
        val all = currentMessages().ifEmpty {
            runCatching { repository.observeMessages(currentUserId).first() }.getOrDefault(emptyList())
        }
        val norm = folder.trim().lowercase().ifBlank { "all" }
        val filtered = if (norm == "all") all else all.filter { it.folder.equals(norm, ignoreCase = true) }
        val sorted = filtered.sortedByDescending { it.sentAtMs }
        return MailListResult(
            folder = norm,
            totalCount = sorted.size,
            unreadCount = sorted.count { it.unread },
            messages = sorted.take(limit.coerceIn(1, 50)).map { m ->
                mapOf(
                    "id" to m.id,
                    "folder" to m.folder,
                    "from" to m.from,
                    "to" to m.to,
                    "subject" to m.subject,
                    "unread" to m.unread,
                    "starred" to m.starred,
                    "sent_at_ms" to m.sentAtMs
                )
            }
        )
    }

    private suspend fun performSendMailViaCapability(
        senderLumenEmail: String,
        rawTo: String,
        subject: String,
        body: String,
        draftId: String? = null
    ): MailSendOutcome {
        if (subject.length > 300) {
            return MailSendOutcome(
                ok = false,
                status = "invalid_input",
                recipientEmail = rawTo,
                message = "Subject cannot exceed 300 characters."
            )
        }
        if (body.length > 20000) {
            return MailSendOutcome(
                ok = false,
                status = "invalid_input",
                recipientEmail = rawTo,
                message = "Message body cannot exceed 20,000 characters."
            )
        }
        val contacts = currentContacts()
        val resolvedTo = if (rawTo.contains('@')) {
            rawTo
        } else {
            when (val r = ContactShareHelper.resolveContact(rawTo, contacts)) {
                is ContactResolution.ExactSingle -> r.contact.email
                else -> rawTo
            }
        }
        val lookup = repository.resolveMailRecipient(resolvedTo, currentUserId)
        if (lookup is RecipientLookupResult.ExternalEmail) {
            val transport = mailTransportStore.getMailTransportConfigOnce()
            if (transport.isConfigured) {
                val cleanSubject = subject.trim().ifEmpty { "(no subject)" }
                return when (val delivered = realEmailService.sendEmail(
                    config = transport,
                    toEmail = lookup.email,
                    subject = cleanSubject,
                    body = body,
                    lumenIdentityEmail = senderLumenEmail
                )) {
                    is RealEmailSendResult.Sent -> {
                        if (!draftId.isNullOrBlank()) {
                            runCatching { repository.deleteMessage(currentUserId, draftId) }
                        }
                        repository.saveMessage(
                            currentUserId,
                            MailMessage(
                                id = LumenDefaults.newUid(),
                                folder = MailFolder.SENT.wire,
                                from = delivered.fromEmail,
                                to = delivered.toEmail,
                                subject = cleanSubject,
                                body = body,
                                unread = false,
                                sample = false,
                                starred = false,
                                senderUid = currentUserId,
                                sentAtMs = System.currentTimeMillis()
                            )
                        )
                        MailSendOutcome(
                            ok = true,
                            status = "delivered_external",
                            recipientEmail = delivered.toEmail,
                            message = "Sent real email from ${delivered.fromEmail} to ${delivered.toEmail} via ${delivered.providerLabel}",
                            externalHandoff = false
                        )
                    }
                    is RealEmailSendResult.Failed -> MailSendOutcome(
                        ok = false,
                        status = "external_send_failed",
                        recipientEmail = lookup.email,
                        message = delivered.errorMessage,
                        externalHandoff = false
                    )
                }
            }
        }
        return when (val res = repository.sendEmail(currentUserId, senderLumenEmail, resolvedTo, subject, body, draftId)) {
            is MailSendResult.DeliveredInApp -> MailSendOutcome(
                ok = true,
                status = if (res.isSelf) "delivered_self" else "delivered_in_app",
                recipientEmail = res.recipientEmail,
                message = if (res.isSelf) "Delivered to your inbox (${res.recipientEmail})" else "Sent to ${res.recipientEmail}"
            )
            is MailSendResult.LocalPreviewSent -> MailSendOutcome(
                ok = true,
                status = "local_preview_sent",
                recipientEmail = res.recipientEmail,
                message = "Saved to Sent (${res.recipientEmail}). Sign in for cloud inbox delivery."
            )
            is MailSendResult.ExternalHandoffRequired -> MailSendOutcome(
                ok = true,
                status = "external_handoff_required",
                recipientEmail = res.externalEmail,
                message = "Prepared external email to ${res.externalEmail}",
                externalHandoff = true
            )
            is MailSendResult.RecipientNotFound -> MailSendOutcome(
                ok = false,
                status = "recipient_not_found",
                recipientEmail = res.recipientEmail,
                message = "${res.recipientEmail} isn't registered in Lumen yet. Check the handle or enter a full external email."
            )
            is MailSendResult.InvalidInput -> MailSendOutcome(
                ok = false,
                status = "invalid_input",
                recipientEmail = rawTo,
                message = res.reason
            )
        }
    }

    private fun List<CorePlannedStep>.toSnapshots(): List<PlanStepSnapshot> = map { step ->
        PlanStepSnapshot(
            id = step.id,
            capabilityId = step.capabilityId ?: DirectorCapabilityHarness.capabilityIdForStep(step.operation),
            title = step.title,
            detail = step.detail,
            riskLevel = step.riskLevel.label,
            selected = step.selected,
            status = step.status.name.lowercase(),
            args = step.capabilityArgs,
            authCategory = step.authCategory.wire,
            authStatus = step.authStatus.wire,
            attemptCount = step.attemptCount,
            lastError = step.lastError
        )
    }

    private fun publishAndPersistCoreState(state: CoreOrchestrationState) {
        _coreState.value = state
        val now = System.currentTimeMillis()
        when (state) {
            is CoreOrchestrationState.Idle -> directorJournalStore.clear(currentUserId)
            is CoreOrchestrationState.Completed -> directorJournalStore.clear(currentUserId)
            is CoreOrchestrationState.Error -> directorJournalStore.clear(currentUserId)
            is CoreOrchestrationState.Planning -> directorJournalStore.save(
                PersistedDirectorTask(
                    taskId = state.taskId.ifBlank { DirectorJournalStore.newTaskId() },
                    userId = currentUserId,
                    intent = state.intent,
                    summary = state.intent,
                    phase = JournalPhase.PLANNING,
                    revisionCount = 0,
                    cycle = 1,
                    activeIndex = 0,
                    failedStepIndex = null,
                    baselineSnapshotId = null,
                    failureReason = null,
                    approvalReason = null,
                    steps = emptyList(),
                    executionLog = listOf("Planning: ${state.intent}"),
                    updatedAtMs = now
                )
            )
            is CoreOrchestrationState.AwaitingApproval -> directorJournalStore.save(
                PersistedDirectorTask(
                    taskId = state.taskId.ifBlank { DirectorJournalStore.newTaskId() },
                    userId = currentUserId,
                    intent = state.intent,
                    summary = state.summary,
                    phase = JournalPhase.AWAITING_APPROVAL,
                    revisionCount = state.revisionCount,
                    cycle = state.cycle,
                    activeIndex = 0,
                    failedStepIndex = null,
                    baselineSnapshotId = state.baselineSnapshotId,
                    failureReason = null,
                    approvalReason = state.approvalReason,
                    steps = state.steps,
                    executionLog = state.executionLog,
                    updatedAtMs = now
                )
            )
            is CoreOrchestrationState.Executing -> directorJournalStore.save(
                PersistedDirectorTask(
                    taskId = state.taskId.ifBlank { DirectorJournalStore.newTaskId() },
                    userId = currentUserId,
                    intent = state.intent,
                    summary = state.summary,
                    phase = JournalPhase.EXECUTING,
                    revisionCount = state.revisionCount,
                    cycle = state.cycle,
                    activeIndex = state.activeIndex,
                    failedStepIndex = null,
                    baselineSnapshotId = state.baselineSnapshotId,
                    failureReason = null,
                    approvalReason = null,
                    steps = state.steps,
                    executionLog = state.executionLog,
                    updatedAtMs = now
                )
            )
            is CoreOrchestrationState.RecoveryNeeded -> directorJournalStore.save(
                PersistedDirectorTask(
                    taskId = state.taskId,
                    userId = currentUserId,
                    intent = state.intent,
                    summary = state.summary,
                    phase = JournalPhase.RECOVERY_NEEDED,
                    revisionCount = state.revisionCount,
                    cycle = state.cycle,
                    activeIndex = state.failedStepIndex ?: 0,
                    failedStepIndex = state.failedStepIndex,
                    baselineSnapshotId = state.baselineSnapshotId,
                    failureReason = state.reason,
                    approvalReason = null,
                    steps = state.steps,
                    executionLog = state.executionLog,
                    updatedAtMs = now
                )
            )
        }
    }

    suspend fun cancelProcessForInspector(pid: Int): SpawnedProcessRecord? =
        sandboxProcessManager.cancel(pid, force = true, reason = "Cancelled from Inspector UI")

    suspend fun invokeCapabilityForInspector(
        capabilityId: String,
        rawArgs: Map<String, Any?>,
        channel: CapabilityChannel = CapabilityChannel.INSPECTOR
    ): CapabilityResult {
        val bridge = buildCapabilityBridge()
        val ctx = com.example.capabilities.CapabilityInvocationContext(channel = channel, bridge = bridge)
        return CapabilityRegistry.invoke(capabilityId, rawArgs, ctx)
    }

    suspend fun executeCliCommandForInspector(rawCommand: String): String {
        val trimmed = rawCommand.trim()
        val tokens = trimmed.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val args = when (tokens.firstOrNull()) {
            "app" -> tokens.drop(1)
            "cap" -> tokens
            else -> tokens
        }
        val res = CapabilityCliAdapter.executeCli(args, buildCapabilityBridge())
        return (res.stdout + res.stderr).joinToString("\n")
    }

    suspend fun executeMcpForInspector(rawJsonRpc: String): String =
        McpCapabilityServer.handleJsonRpc(rawJsonRpc, buildCapabilityBridge(), CapabilityChannel.MCP)

    fun runTerminalCommand(
        rawCommand: String,
        onRunCoreFromTerminal: (String) -> Unit = {}
    ) {
        runTerminalCommandInTab(_activeTerminalTabId.value, rawCommand, onRunCoreFromTerminal)
    }

    fun runTerminalCommandInTab(
        sessionId: String,
        rawCommand: String,
        onRunCoreFromTerminal: (String) -> Unit = {}
    ) {
        if (rawCommand.isBlank()) return
        viewModelScope.launch {
            val currentSession = _terminalSessions.value.firstOrNull { it.sessionId == sessionId }
                ?: _terminalState.value
            val snapshot = buildTerminalSnapshot()
            val actions = buildTerminalActions(onRunCoreFromTerminal)
            val bridge = buildCapabilityBridge(onRunCoreFromTerminal)
            val next = WorkspaceTerminalEngine.execute(
                rawInput = rawCommand,
                state = currentSession,
                snapshot = snapshot,
                actions = actions,
                capabilityBridge = bridge
            )
            updateTerminalSession(sessionId) { next }
        }
    }

    fun refreshExternalDevices() {
        val list = backgroundManager?.externalStorageBridge?.refreshDevices().orEmpty()
        showToast("Scanned ${list.size} storage device(s) · ${list.count { it.readable }} ready")
    }

    fun requestExternalMount(target: String = ExternalStorageBridge.LOCAL_DEVICE_ID) {
        val bridge = backgroundManager?.externalStorageBridge
        if (bridge == null) {
            showToast("External storage bridge unavailable in headless mode")
            return
        }
        bridge.requestDeviceAccess(target).fold(
            onSuccess = { msg -> showToast(msg) },
            onFailure = { e -> showToast(e.message ?: "Mount request failed") }
        )
    }

    fun onSafTreePicked(uri: Uri, preferredId: String?, isLocalPrimary: Boolean) {
        val bridge = backgroundManager?.externalStorageBridge ?: return
        val mounted = bridge.registerSafTreeMount(uri, preferredId = preferredId, isLocalPrimary = isLocalPrimary)
        showToast("Mounted ${mounted.label} (${mounted.mountPath})")
    }

    fun consumePendingExternalGrant() {
        backgroundManager?.externalStorageBridge?.consumePendingGrant()
    }

    fun unmountExternalDevice(deviceId: String) {
        val removed = backgroundManager?.externalStorageBridge?.unmountSafDevice(deviceId) == true
        showToast(if (removed) "Unmounted $deviceId" else "Cannot unmount $deviceId")
    }

    // Settings
    fun toggleDarkTheme() {
        val next = !prefs.value.darkTheme
        launchAppCapability(
            "workspace.set_setting",
            mapOf("setting" to "dark_theme", "enabled" to next)
        )
    }

    fun toggleLiteMode() {
        val next = !prefs.value.liteMode
        viewModelScope.launch {
            CapabilityRegistry.invoke(
                capabilityId = "workspace.set_setting",
                rawArgs = mapOf("setting" to "lite_mode", "enabled" to next),
                context = CapabilityInvocationContext(CapabilityChannel.APP, buildCapabilityBridge())
            )
            showToast(if (next) "Lite mode on" else "Lite mode off")
        }
    }

    fun clearLiteModeOverride() {
        viewModelScope.launch {
            preferences.clearLiteModeOverride()
            showToast("Lite mode set to automatic")
        }
    }

    fun toggleFilesGrid() {
        viewModelScope.launch {
            preferences.setFilesGrid(!prefs.value.filesGrid)
        }
    }

    fun setFilesSort(sort: FilesSort) {
        viewModelScope.launch {
            preferences.setFilesSort(sort)
        }
    }

    fun resetAddressClaimState() {
        availabilityJob?.cancel()
        _addressClaimState.value = AddressClaimUiState.Idle
    }

    fun checkHandleAvailability(rawHandleOrEmail: String) {
        availabilityJob?.cancel()
        val trimmed = rawHandleOrEmail.trim()
        if (trimmed.isEmpty() || !LumenDefaults.hasHandleCharacters(trimmed)) {
            _addressClaimState.value = AddressClaimUiState.Invalid(
                "Enter letters or numbers for your @${LumenDefaults.LUMEN_DOMAIN} handle."
            )
            return
        }
        val handle = LumenDefaults.sanitizeMailHandle(trimmed)
        val previewEmail = "$handle@${LumenDefaults.LUMEN_DOMAIN}"
        availabilityJob = viewModelScope.launch {
            _addressClaimState.value = AddressClaimUiState.Checking
            delay(250L)
            try {
                val available = profileService.isHandleAvailable(trimmed, currentUserId)
                if (available) {
                    _addressClaimState.value = AddressClaimUiState.Available(previewEmail)
                } else {
                    val suggestions = profileService.suggestAvailableHandles(handle, currentUserId, count = 3)
                    _addressClaimState.value = AddressClaimUiState.Taken(previewEmail, suggestions)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _addressClaimState.value = AddressClaimUiState.Error(
                    e.localizedMessage ?: "Could not check availability"
                )
            }
        }
    }

    fun updateLumenEmail(rawHandleOrAddress: String) {
        availabilityJob?.cancel()
        viewModelScope.launch {
            _addressClaimState.value = AddressClaimUiState.Saving
            try {
                when (val result = profileService.claimUniqueLumenAddress(currentUserId, rawHandleOrAddress)) {
                    is AddressClaimResult.Success -> {
                        preferences.setCustomLumenAddress(result.email)
                        _addressClaimState.value = AddressClaimUiState.Claimed(result.email)
                        showToast("Claimed ${result.email}")
                    }
                    is AddressClaimResult.AlreadyTaken -> {
                        _addressClaimState.value = AddressClaimUiState.Taken(
                            requestedEmail = result.requestedEmail,
                            suggestions = result.suggestions
                        )
                    }
                    is AddressClaimResult.InvalidHandle -> {
                        _addressClaimState.value = AddressClaimUiState.Invalid(result.reason)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _addressClaimState.value = AddressClaimUiState.Error(
                    e.localizedMessage ?: "Failed to claim @lumen.com address"
                )
            }
        }
    }

    fun updateDisplayName(rawDisplayName: String) {
        viewModelScope.launch {
            try {
                val saved = profileService.updateDisplayName(currentUserId, rawDisplayName)
                showToast("Profile updated ($saved)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Failed to update display name")
            }
        }
    }

    // Files & VFS actions
    fun setFilesScopeFolder(folderId: String) {
        _searchQuery.value = ""
        _filesScope.value = FilesScope.FOLDER
        _filesFolderId.value = folderId
    }

    fun setFilesQuickScope(scope: FilesScope, tag: String? = null) {
        _searchQuery.value = ""
        _filesScope.value = scope
        _filesTag.value = tag
    }

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
        if (q.isNotBlank() && _currentSpace.value != LumenSpace.MAIL && _currentSpace.value != LumenSpace.FILES) {
            _filesScope.value = FilesScope.SEARCH
            navigateTo(LumenSpace.FILES)
        } else if (_currentSpace.value == LumenSpace.FILES) {
            if (q.isNotBlank()) _filesScope.value = FilesScope.SEARCH
            else if (_filesScope.value == FilesScope.SEARCH) _filesScope.value = FilesScope.FOLDER
        }
    }

    private fun uniqueName(parent: String, baseName: String): String {
        val all = currentNodes()
        val siblings = all.filter { it.parent == parent && !isInTrash(it, all) }
            .map { it.name.lowercase() }
            .toSet()
        if (baseName.lowercase() !in siblings) return baseName
        val dotIdx = baseName.lastIndexOf('.')
        val stem = if (dotIdx > 0) baseName.substring(0, dotIdx) else baseName
        val ext = if (dotIdx > 0) baseName.substring(dotIdx) else ""
        var i = 2
        while ("$stem ($i)$ext".lowercase() in siblings) i++
        return "$stem ($i)$ext"
    }

    fun createFolder(name: String, parentId: String = "root") {
        viewModelScope.launch {
            try {
                val bridge = buildCapabilityBridge()
                val resolved = uniqueName(parentId, name.trim().ifEmpty { "New folder" })
                val parentPrefix = if (parentId == "root") {
                    ""
                } else {
                    nodeById(parentId)?.let { "${bridge.nodePath(it)}/" } ?: ""
                }
                val res = CapabilityRegistry.invoke(
                    capabilityId = "fs.mkdir",
                    rawArgs = mapOf("path" to "$parentPrefix$resolved"),
                    context = CapabilityInvocationContext(CapabilityChannel.APP, bridge)
                )
                if (res.ok) {
                    showToast("Created folder $resolved")
                } else {
                    showToast(res.errorMessage ?: "Could not create folder")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Could not create folder")
            }
        }
    }

    fun createFile(
        type: LumenNodeType,
        parentId: String? = null,
        customName: String? = null,
        customContent: Map<String, Any?>? = null,
        openAfter: Boolean = true,
        imageThumb: String? = null
    ) {
        val targetParent = parentId ?: if (_currentSpace.value == LumenSpace.FILES && _filesScope.value == FilesScope.FOLDER) {
            _filesFolderId.value
        } else "root"

        viewModelScope.launch {
            try {
                val desiredName = customName ?: LumenDefaults.defaultName(type)
                val resolvedName = uniqueName(targetParent, desiredName)
                val content = customContent ?: LumenDefaults.defaultContentMap(type)
                val resolvedThumb = if (type == LumenNodeType.IMAGE) {
                    imageThumb ?: BitmapUtils.createThumbnailDataUrl(content["dataUrl"] as? String)
                } else null
                val created = repository.createFile(
                    userId = currentUserId,
                    type = type,
                    name = resolvedName,
                    content = content,
                    parent = targetParent,
                    imageThumb = resolvedThumb
                )
                _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
                _optimisticContents.value = _optimisticContents.value + (created.id to created.content)
                if (type == LumenNodeType.SHEET) {
                    updateSheetGraph(created.id, LumenDefaults.mapToCells(created.content), changedIds = null)
                }
                type.space?.let { sp ->
                    _activeFileIds.value = _activeFileIds.value + (sp to created.id)
                    if (sp == LumenSpace.SLIDES) {
                        _slideIdx.value = 0
                        _selectedSlideElId.value = null
                    }
                    if (openAfter) performNavigate(sp, triggerAutoCreate = false)
                }
                onAutonomousWorkspaceMutation("create_file", created.name)
                showToast("Created ${created.name}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Failed to create file")
            }
        }
    }

    fun openNode(node: LumenNode) {
        performOpenNode(node)
        val bridge = buildCapabilityBridge()
        val path = bridge.nodePath(node)
        launchAppCapability(
            "workspace.open_file",
            mapOf("path" to path),
            bridgeOverride = object : CapabilityRuntimeBridge by bridge {
                override suspend fun openNode(node: LumenNode) {
                    runCatching { repository.updateNodeMeta(currentUserId, node.id, opened = System.currentTimeMillis()) }
                }
            }
        )
        if (!node.isFolder) {
            val langHint = (activeContentFor(node.id)["lang"] as? String)
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    LunaLongTermMemoryEngine.recordWorkspaceProjectTouch(
                        store = localMemoryStoreRef,
                        fileName = node.name,
                        fileType = node.nodeType.wire,
                        language = langHint
                    )
                    aiRepository.localManager()?.attachMemoryStore(localMemoryStoreRef)
                }
            }
        }
    }

    fun renameNode(node: LumenNode, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed == node.name) return
        viewModelScope.launch {
            try {
                val bridge = buildCapabilityBridge()
                val resolved = uniqueName(node.parent, trimmed)
                val parentPrefix = if (node.parent == "root") {
                    "/"
                } else {
                    nodeById(node.parent)?.let { "/${bridge.nodePath(it)}/" } ?: "/"
                }
                val res = CapabilityRegistry.invoke(
                    capabilityId = "fs.move_rename",
                    rawArgs = mapOf(
                        "source_path" to bridge.nodePath(node),
                        "target_path" to "$parentPrefix$resolved"
                    ),
                    context = CapabilityInvocationContext(CapabilityChannel.APP, bridge)
                )
                if (res.ok) {
                    showToast("Renamed to $resolved")
                } else {
                    showToast(res.errorMessage ?: "Rename failed")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Rename failed")
            }
        }
    }

    fun toggleFavorite(node: LumenNode) {
        viewModelScope.launch {
            try {
                val bridge = buildCapabilityBridge()
                val res = CapabilityRegistry.invoke(
                    capabilityId = "fs.toggle_favorite",
                    rawArgs = mapOf(
                        "path" to bridge.nodePath(node),
                        "favorite" to !node.fav
                    ),
                    context = CapabilityInvocationContext(CapabilityChannel.APP, bridge)
                )
                if (!res.ok) {
                    showToast(res.errorMessage ?: "Failed to update favorite")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Failed to update favorite")
            }
        }
    }

    fun updateTags(node: LumenNode, rawCommaTags: String) {
        val parsed = rawCommaTags.split(",")
            .map { it.trim().removePrefix("#") }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(15)
        viewModelScope.launch {
            try {
                repository.updateNodeMeta(currentUserId, node.id, tags = parsed)
                showToast("Tags updated")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Failed to update tags")
            }
        }
    }

    fun duplicateNode(node: LumenNode) {
        if (node.isFolder) return
        viewModelScope.launch {
            try {
                val copyBase = node.name.replace(Regex("""(\.[^.]*)?$"""), " copy$1")
                val resolved = uniqueName(node.parent, copyBase)
                val fullContent = activeContentFor(node.id).ifEmpty {
                    repository.getNodeContentOnce(currentUserId, node.id)
                }
                val thumb = if (node.nodeType == LumenNodeType.IMAGE) {
                    (node.preview["thumb"] as? String)
                        ?: BitmapUtils.createThumbnailDataUrl(fullContent["dataUrl"] as? String)
                } else null
                val created = repository.createFile(
                    userId = currentUserId,
                    type = node.nodeType,
                    name = resolved,
                    content = fullContent,
                    parent = node.parent,
                    tags = node.tags,
                    imageThumb = thumb
                )
                _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
                _optimisticContents.value = _optimisticContents.value + (created.id to created.content)
                showToast("Duplicated")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Duplicate failed")
            }
        }
    }

    fun moveNode(node: LumenNode, targetParent: String) {
        if (node.parent == targetParent) return
        val all = currentNodes()
        if (node.isFolder) {
            val byId = all.associateBy { it.id }
            var checkId: String? = targetParent
            var guard = 0
            while (checkId != null && checkId != "root" && guard++ < 40) {
                if (checkId == node.id) {
                    showToast("Can't move a folder into itself")
                    return
                }
                checkId = byId[checkId]?.parent
            }
        }
        viewModelScope.launch {
            try {
                val bridge = buildCapabilityBridge()
                val targetFolderPath = if (targetParent == "root") {
                    "/"
                } else {
                    nodeById(targetParent)?.let { bridge.nodePath(it) } ?: "/"
                }
                val res = CapabilityRegistry.invoke(
                    capabilityId = "fs.move_rename",
                    rawArgs = mapOf(
                        "source_path" to bridge.nodePath(node),
                        "target_path" to targetFolderPath
                    ),
                    context = CapabilityInvocationContext(CapabilityChannel.APP, bridge)
                )
                if (res.ok) showToast("Moved") else showToast(res.errorMessage ?: "Move failed")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Move failed")
            }
        }
    }

    fun trashNode(node: LumenNode) {
        val bridge = buildCapabilityBridge()
        val path = bridge.nodePath(node)
        _optimisticTrashedIds.value = _optimisticTrashedIds.value + node.id
        viewModelScope.launch {
            try {
                val res = CapabilityRegistry.invoke(
                    capabilityId = "fs.delete_file",
                    rawArgs = mapOf("path" to path, "confirm" to true),
                    context = CapabilityInvocationContext(
                        channel = CapabilityChannel.APP,
                        bridge = object : CapabilityRuntimeBridge by bridge {
                            override fun listNodes(includeTrashed: Boolean): List<LumenNode> =
                                bridge.listNodes(includeTrashed = true).map { n ->
                                    if (n.id == node.id) n.copy(trashed = false) else n
                                }.let { list -> if (includeTrashed) list else list.filter { !it.trashed } }
                        }
                    )
                )
                if (res.ok) {
                    showToast("Moved to Trash")
                } else {
                    _optimisticTrashedIds.value = _optimisticTrashedIds.value - node.id
                    showToast(res.errorMessage ?: "Failed to trash")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _optimisticTrashedIds.value = _optimisticTrashedIds.value - node.id
                showToast(e.localizedMessage ?: "Failed to trash")
            }
        }
    }

    fun restoreNode(node: LumenNode) {
        val all = currentNodes()
        val parentNode = if (node.parent == "root") null else all.firstOrNull { it.id == node.parent }
        val targetParent = if (parentNode == null || isInTrash(parentNode, all)) "root" else node.parent
        _optimisticTrashedIds.value = _optimisticTrashedIds.value - node.id
        viewModelScope.launch {
            try {
                val resolved = uniqueName(targetParent, node.name)
                repository.restoreNode(currentUserId, node.id, targetParent, resolved)
                showToast("Restored")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Restore failed")
            }
        }
    }

    fun purgeNode(node: LumenNode) {
        val all = currentNodes()
        val ids = mutableListOf<String>()
        fun collect(id: String) {
            ids.add(id)
            all.filter { it.parent == id }.forEach { collect(it.id) }
        }
        collect(node.id)
        viewModelScope.launch {
            try {
                repository.purgeNodes(currentUserId, ids)
                val idSet = ids.toSet()
                _optimisticNodes.value = _optimisticNodes.value - idSet
                _optimisticTrashedIds.value = _optimisticTrashedIds.value - idSet
                ids.forEach {
                    sheetGraphs.remove(it)
                    _evaluatedSheets.value = _evaluatedSheets.value - it
                    _optimisticContents.value = _optimisticContents.value - it
                }
                showToast("Deleted forever")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Delete failed")
            }
        }
    }

    fun emptyTrash() {
        val all = currentNodes()
        val trashedRoots = all.filter { it.trashed }
        val ids = mutableSetOf<String>()
        fun collect(id: String) {
            ids.add(id)
            all.filter { it.parent == id }.forEach { collect(it.id) }
        }
        trashedRoots.forEach { collect(it.id) }
        viewModelScope.launch {
            try {
                repository.purgeNodes(currentUserId, ids.toList())
                _optimisticNodes.value = _optimisticNodes.value - ids
                _optimisticTrashedIds.value = _optimisticTrashedIds.value - ids
                ids.forEach {
                    sheetGraphs.remove(it)
                    _evaluatedSheets.value = _evaluatedSheets.value - it
                    _optimisticContents.value = _optimisticContents.value - it
                }
                showToast("Trash emptied")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Empty trash failed")
            }
        }
    }

    // Content saving (debounced, immediate, and explicit manual checkpoint)
    fun saveNodeContentDebounced(
        node: LumenNode,
        content: Map<String, Any?>,
        immediate: Boolean = false,
        imageThumb: String? = null
    ) {
        _optimisticContents.value = _optimisticContents.value + (node.id to content)
        pendingContentSaves[node.id] = node to content
        saveJobs[node.id]?.cancel()
        if (immediate) {
            pendingContentSaves.remove(node.id)
            viewModelScope.launch {
                val freshNode = nodeById(node.id) ?: node
                _saveState.value = WorkspaceSaveState.Saving(freshNode.name)
                try {
                    val thumb = imageThumb ?: if (freshNode.nodeType == LumenNodeType.IMAGE) {
                        BitmapUtils.createThumbnailDataUrl(content["dataUrl"] as? String)
                    } else null
                    repository.saveFileContent(
                        userId = currentUserId,
                        node = freshNode,
                        newContent = content,
                        forceSnapshot = false,
                        imageThumb = thumb
                    )
                    if (!pendingContentSaves.containsKey(node.id)) {
                        _optimisticContents.value = _optimisticContents.value - node.id
                    }
                    _saveState.value = WorkspaceSaveState.Saved(freshNode.name, System.currentTimeMillis())
                    onAutonomousWorkspaceMutation("save_file", freshNode.name)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.localizedMessage ?: "Save failed"
                    _saveState.value = WorkspaceSaveState.Error(msg)
                    showToast(msg)
                }
            }
        } else {
            saveJobs[node.id] = viewModelScope.launch {
                delay(650L)
                val pending = pendingContentSaves.remove(node.id) ?: return@launch
                val freshNode = nodeById(pending.first.id) ?: pending.first
                _saveState.value = WorkspaceSaveState.Saving(freshNode.name)
                try {
                    repository.saveFileContent(
                        userId = currentUserId,
                        node = freshNode,
                        newContent = pending.second,
                        forceSnapshot = false,
                        imageThumb = imageThumb
                    )
                    if (!pendingContentSaves.containsKey(freshNode.id)) {
                        _optimisticContents.value = _optimisticContents.value - freshNode.id
                    }
                    _saveState.value = WorkspaceSaveState.Saved(freshNode.name, System.currentTimeMillis())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.localizedMessage ?: "Autosave failed"
                    _saveState.value = WorkspaceSaveState.Error(msg)
                    showToast(msg)
                }
            }
        }
    }

    fun saveNodeNow(node: LumenNode, content: Map<String, Any?>? = null) {
        saveJobs[node.id]?.cancel()
        val pending = pendingContentSaves.remove(node.id)
        val freshNode = nodeById(node.id) ?: pending?.first ?: node
        val resolvedContent = content ?: pending?.second ?: activeContentFor(freshNode.id)
        _optimisticContents.value = _optimisticContents.value + (freshNode.id to resolvedContent)
        viewModelScope.launch {
            _saveState.value = WorkspaceSaveState.Saving(freshNode.name)
            try {
                val thumb = if (freshNode.nodeType == LumenNodeType.IMAGE) {
                    BitmapUtils.createThumbnailDataUrl(resolvedContent["dataUrl"] as? String)
                } else null
                repository.saveFileContent(
                    userId = currentUserId,
                    node = freshNode,
                    newContent = resolvedContent,
                    forceSnapshot = true,
                    imageThumb = thumb
                )
                if (!pendingContentSaves.containsKey(freshNode.id)) {
                    _optimisticContents.value = _optimisticContents.value - freshNode.id
                }
                _saveState.value = WorkspaceSaveState.Saved(freshNode.name, System.currentTimeMillis())
                showToast("Saved ${freshNode.name}")
                val bridge = buildCapabilityBridge()
                val recBridge = object : CapabilityRuntimeBridge by bridge {
                    override suspend fun editDocument(targetPath: String?, mode: String, html: String) =
                        freshNode to html
                    override suspend fun writeFile(
                        rawPath: String,
                        contentText: String,
                        createIfMissing: Boolean,
                        overwrite: Boolean,
                        append: Boolean
                    ) = WriteFileOutcome(freshNode, bridge.nodePath(freshNode), false, contentText.length)
                }
                when (freshNode.nodeType) {
                    LumenNodeType.DOC -> {
                        val html = (resolvedContent["html"] as? String).orEmpty()
                        if (html.isNotBlank()) {
                            CapabilityRegistry.invoke(
                                "doc.edit",
                                mapOf("path" to bridge.nodePath(freshNode), "mode" to "replace", "html" to html),
                                CapabilityInvocationContext(CapabilityChannel.APP, recBridge)
                            )
                        }
                    }
                    LumenNodeType.CODE -> {
                        val txt = (resolvedContent["text"] as? String).orEmpty()
                        CapabilityRegistry.invoke(
                            "fs.write_file",
                            mapOf("path" to bridge.nodePath(freshNode), "content" to txt),
                            CapabilityInvocationContext(CapabilityChannel.APP, recBridge)
                        )
                    }
                    else -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Save failed"
                _saveState.value = WorkspaceSaveState.Error(msg)
                showToast(msg)
            }
        }
    }

    fun saveActiveDocumentNow() {
        val active = activeNodeFor(_currentSpace.value) ?: return
        saveNodeNow(active)
    }

    fun flushPendingSaves() {
        val entries = pendingContentSaves.entries.toList()
        pendingContentSaves.clear()
        entries.forEach { (id, pair) ->
            saveJobs[id]?.cancel()
            viewModelScope.launch {
                val freshNode = nodeById(pair.first.id) ?: pair.first
                _saveState.value = WorkspaceSaveState.Saving(freshNode.name)
                try {
                    repository.saveFileContent(currentUserId, freshNode, pair.second, forceSnapshot = false)
                    if (!pendingContentSaves.containsKey(freshNode.id)) {
                        _optimisticContents.value = _optimisticContents.value - freshNode.id
                    }
                    _saveState.value = WorkspaceSaveState.Saved(freshNode.name, System.currentTimeMillis())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _saveState.value = WorkspaceSaveState.Error(e.localizedMessage ?: "Save failed")
                }
            }
        }
    }

    suspend fun loadRevisions(nodeId: String): List<VersionSnapshot> =
        repository.getNodeRevisions(currentUserId, nodeId)

    fun restoreVersion(node: LumenNode, snapshotContent: Map<String, Any?>) {
        saveNodeContentDebounced(node, snapshotContent, immediate = true)
        if (node.nodeType == LumenNodeType.SHEET) {
            updateSheetGraph(node.id, LumenDefaults.mapToCells(snapshotContent), changedIds = null)
        }
        showToast("Version restored")
    }

    // Import / Export helpers (all file I/O, compression, bitmap encoding, and validation off main thread)
    fun importUnpackedLumen(unpacked: UnpackedLumenFile, parentId: String = "root") {
        viewModelScope.launch {
            try {
                val resolved = uniqueName(parentId, unpacked.name)
                val thumb = if (unpacked.type == LumenNodeType.IMAGE) {
                    BitmapUtils.createThumbnailDataUrl(unpacked.content["dataUrl"] as? String)
                } else null
                val created = repository.createFile(
                    userId = currentUserId,
                    type = unpacked.type,
                    name = resolved,
                    content = unpacked.content,
                    parent = parentId,
                    tags = unpacked.tags,
                    fav = unpacked.fav,
                    history = unpacked.history,
                    imageThumb = thumb
                )
                _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
                _optimisticContents.value = _optimisticContents.value + (created.id to created.content)
                openNode(created)
                showToast("Opened ${created.name}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Import failed")
            }
        }
    }

    fun importFromUri(
        context: Context,
        uri: Uri,
        fileName: String,
        mimeType: String?,
        parentId: String = if (_currentSpace.value == LumenSpace.FILES && _filesScope.value == FilesScope.FOLDER) _filesFolderId.value else "root"
    ) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }
                if (bytes == null) {
                    showToast("Could not read selected file")
                } else {
                    importFileBytesInternal(fileName, mimeType, bytes, parentId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast("Could not open: ${e.localizedMessage ?: "Invalid file"}")
            }
        }
    }

    fun importFileBytes(
        fileName: String,
        mimeType: String?,
        bytes: ByteArray,
        parentId: String = if (_currentSpace.value == LumenSpace.FILES && _filesScope.value == FilesScope.FOLDER) _filesFolderId.value else "root"
    ) {
        viewModelScope.launch {
            importFileBytesInternal(fileName, mimeType, bytes, parentId)
        }
    }

    private suspend fun importFileBytesInternal(
        fileName: String,
        mimeType: String?,
        bytes: ByteArray,
        parentId: String
    ) {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val base = fileName.substringBeforeLast('.', fileName).ifBlank { "Imported" }
        try {
            when {
                ext == "lumen" -> {
                    val unpacked = LumenPackage.unpack(bytes, base)
                    val resolved = uniqueName(parentId, unpacked.name)
                    val thumb = if (unpacked.type == LumenNodeType.IMAGE) {
                        BitmapUtils.createThumbnailDataUrl(unpacked.content["dataUrl"] as? String)
                    } else null
                    val created = repository.createFile(
                        userId = currentUserId,
                        type = unpacked.type,
                        name = resolved,
                        content = unpacked.content,
                        parent = parentId,
                        tags = unpacked.tags,
                        fav = unpacked.fav,
                        history = unpacked.history,
                        imageThumb = thumb
                    )
                    _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
                    _optimisticContents.value = _optimisticContents.value + (created.id to created.content)
                    openNode(created)
                    showToast("Opened ${created.name}")
                }
                ext == "csv" || ext == "tsv" -> {
                    val cells = withContext(Dispatchers.Default) {
                        FormulaEngine.csvToCells(bytes.decodeToString(), if (ext == "tsv") '\t' else ',')
                    }
                    createFile(LumenNodeType.SHEET, parentId, base, LumenDefaults.cellsToMap(cells))
                }
                ext == "html" || ext == "htm" -> {
                    val clean = withContext(Dispatchers.Default) {
                        val raw = bytes.decodeToString()
                        val body = Regex("""<body[^>]*>([\s\S]*)</body>""", RegexOption.IGNORE_CASE)
                            .find(raw)?.groupValues?.get(1) ?: raw
                        HtmlSanitizer.sanitize(body)
                    }
                    createFile(LumenNodeType.DOC, parentId, base, mapOf("html" to clean))
                }
                ext == "txt" || ext == "md" -> {
                    val html = withContext(Dispatchers.Default) {
                        bytes.decodeToString().lines().joinToString("") { line ->
                            "<p>${HtmlSanitizer.escapeHtml(line).ifEmpty { "<br>" }}</p>"
                        }
                    }
                    createFile(LumenNodeType.DOC, parentId, base, mapOf("html" to html))
                }
                ext in listOf("js", "css", "json", "py", "ts", "xml", "sh", "c", "cpp", "java", "go", "rs", "kt", "kts", "yaml", "yml", "sql", "log", "svg", "toml", "env", "properties", "ini") -> {
                    createFile(
                        LumenNodeType.CODE,
                        parentId,
                        fileName,
                        mapOf("text" to bytes.decodeToString(), "lang" to ext)
                    )
                }
                mimeType?.startsWith("image/") == true -> {
                    val dataUrl = BitmapUtils.bytesToDataUrl(bytes, maxDim = 960)
                    if (dataUrl == null) {
                        showToast("Could not decode image")
                        return
                    }
                    val thumb = BitmapUtils.createThumbnailDataUrl(dataUrl)
                    createFile(
                        LumenNodeType.IMAGE,
                        parentId,
                        base,
                        mapOf("dataUrl" to dataUrl, "original" to dataUrl),
                        imageThumb = thumb
                    )
                }
                else -> showToast("Unsupported file type .$ext")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            showToast("Could not open: ${e.localizedMessage ?: "Invalid file"}")
        }
    }

    fun prepareLumenExport(node: LumenNode, onReady: (String, ByteArray) -> Unit) {
        viewModelScope.launch {
            try {
                val content = activeContentFor(node.id).ifEmpty {
                    repository.getNodeContentOnce(currentUserId, node.id)
                }
                val revisions = repository.getNodeRevisions(currentUserId, node.id)
                val packed = LumenPackage.pack(node, contentOverride = content, historyRevisions = revisions)
                onReady(LumenPackage.suggestedFileName(node), packed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Export failed")
            }
        }
    }

    fun preparePngExport(node: LumenNode, dataUrl: String, onReady: (String, ByteArray) -> Unit) {
        viewModelScope.launch {
            val pngBytes = BitmapUtils.dataUrlToPngBytes(dataUrl)
            if (pngBytes != null) {
                onReady("${node.name}.png", pngBytes)
            } else {
                showToast("Could not encode PNG")
            }
        }
    }

    fun prepareMp4Export(node: LumenNode, onReady: (String, ByteArray) -> Unit) {
        val videoPath = activeContentFor(node.id)["videoPath"] as? String
        if (videoPath.isNullOrBlank()) {
            showToast("Video file path not available")
            return
        }
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                val f = File(videoPath)
                if (f.exists() && f.isFile) f.readBytes() else null
            }
            if (bytes != null && bytes.isNotEmpty()) {
                val baseName = node.name.substringBeforeLast('.').ifBlank { "luna_video" }
                onReady("$baseName.mp4", bytes)
            } else {
                showToast("Video file not found on device")
            }
        }
    }

    // Sheet Actions
    fun selectSheetCell(col: Int, row: Int, extend: Boolean = false) {
        val c = col.coerceIn(0, FormulaEngine.COLS - 1)
        val r = row.coerceIn(0, FormulaEngine.ROWS - 1)
        val prev = _sheetSel.value
        val useExtend = extend || prev.rangeMode
        _sheetSel.value = prev.copy(
            selCol = c,
            selRow = r,
            anchorCol = if (useExtend) prev.anchorCol else c,
            anchorRow = if (useExtend) prev.anchorRow else r
        )
    }

    fun toggleSheetRangeMode() {
        val cur = _sheetSel.value
        _sheetSel.value = cur.copy(rangeMode = !cur.rangeMode)
        showToast(if (!cur.rangeMode) "Range mode: tap cells to extend" else "Range mode off")
    }

    fun setSheetCellValue(node: LumenNode, col: Int, row: Int, rawValue: String) {
        val cells = LumenDefaults.mapToCells(activeContentFor(node.id)).toMutableMap()
        val id = FormulaEngine.refName(col, row)
        if (rawValue.isEmpty()) {
            val prev = cells[id]
            if (prev?.b == true) cells[id] = prev.copy(v = "") else cells.remove(id)
        } else {
            val existing = cells[id]
            cells[id] = (existing ?: SheetCell()).copy(v = rawValue)
        }
        val eval = updateSheetGraph(node.id, cells, changedIds = setOf(id))
        saveNodeContentDebounced(node, LumenDefaults.cellsToMap(cells), immediate = true)
        val bridge = buildCapabilityBridge()
        val args = if (rawValue.isEmpty()) {
            mapOf("path" to bridge.nodePath(node), "clear_refs" to listOf(id))
        } else {
            mapOf("path" to bridge.nodePath(node), "cells" to mapOf(id to rawValue))
        }
        launchAppCapability(
            "sheet.edit",
            args,
            bridgeOverride = object : CapabilityRuntimeBridge by bridge {
                override suspend fun editSheetCells(
                    targetPath: String?,
                    updates: Map<String, String>,
                    clearRefs: List<String>
                ) = node to eval
            }
        )
    }

    fun toggleSheetBold(node: LumenNode) {
        val sel = _sheetSel.value
        val cells = LumenDefaults.mapToCells(activeContentFor(node.id)).toMutableMap()
        val curBold = cells[FormulaEngine.refName(sel.selCol, sel.selRow)]?.b ?: false
        val target = !curBold
        for (r in sel.r0..sel.r1) {
            for (c in sel.c0..sel.c1) {
                val id = FormulaEngine.refName(c, r)
                val existing = cells[id]
                if (target) {
                    cells[id] = (existing ?: SheetCell()).copy(b = true)
                } else if (existing != null) {
                    if (existing.v.isEmpty()) cells.remove(id)
                    else cells[id] = existing.copy(b = false)
                }
            }
        }
        // Only formatting changed; syncWith recalculates 0 formulas
        updateSheetGraph(node.id, cells, changedIds = emptySet())
        saveNodeContentDebounced(node, LumenDefaults.cellsToMap(cells), immediate = true)
    }

    fun clearSheetSelection(node: LumenNode) {
        val sel = _sheetSel.value
        val cells = LumenDefaults.mapToCells(activeContentFor(node.id)).toMutableMap()
        val changed = linkedSetOf<String>()
        for (r in sel.r0..sel.r1) {
            for (c in sel.c0..sel.c1) {
                val id = FormulaEngine.refName(c, r)
                if (cells.remove(id) != null) changed.add(id)
            }
        }
        if (changed.isEmpty()) return
        val eval = updateSheetGraph(node.id, cells, changedIds = changed)
        saveNodeContentDebounced(node, LumenDefaults.cellsToMap(cells), immediate = true)
        val bridge = buildCapabilityBridge()
        launchAppCapability(
            "sheet.edit",
            mapOf("path" to bridge.nodePath(node), "clear_refs" to changed.toList()),
            bridgeOverride = object : CapabilityRuntimeBridge by bridge {
                override suspend fun editSheetCells(
                    targetPath: String?,
                    updates: Map<String, String>,
                    clearRefs: List<String>
                ) = node to eval
            }
        )
    }

    fun autoSumSheet(node: LumenNode) {
        val sel = _sheetSel.value
        val cells = LumenDefaults.mapToCells(activeContentFor(node.id)).toMutableMap()
        val evaluated = evaluatedSheetFor(node.id, cells)
        val rangeAndTarget: Pair<String, Int>? = if (sel.r0 == sel.r1 && sel.c0 == sel.c1) {
            var r = sel.r0 - 1
            while (r >= 0 && evaluated[FormulaEngine.refName(sel.c0, r)] is Number) r--
            if (r == sel.r0 - 1) null
            else "${FormulaEngine.refName(sel.c0, r + 1)}:${FormulaEngine.refName(sel.c0, sel.r0 - 1)}" to sel.r0
        } else {
            "${FormulaEngine.refName(sel.c0, sel.r0)}:${FormulaEngine.refName(sel.c0, sel.r1)}" to (sel.r1 + 1)
        }
        if (rangeAndTarget == null || rangeAndTarget.second >= FormulaEngine.ROWS) {
            showToast("Select numbers above or a range")
            return
        }
        val (rng, tr) = rangeAndTarget
        setSheetCellValue(node, sel.c0, tr, "=SUM($rng)")
        selectSheetCell(sel.c0, tr, extend = false)
    }

    fun copySheetSelection(node: LumenNode, cut: Boolean) {
        val sel = _sheetSel.value
        val cells = LumenDefaults.mapToCells(activeContentFor(node.id))
        val eval = evaluatedSheetFor(node.id, cells)
        val rows = (sel.r0..sel.r1).map { r ->
            (sel.c0..sel.c1).map { c ->
                val id = FormulaEngine.refName(c, r)
                FormulaEngine.formatValue(eval[id])
            }
        }
        if (rows.size == 1 && rows[0].size == 1) {
            addToTray(ClipboardTrayItem.TextItem(LumenDefaults.newUid(), "Sheets", System.currentTimeMillis(), rows[0][0]))
        } else {
            addToTray(ClipboardTrayItem.TableItem(LumenDefaults.newUid(), "Sheets", System.currentTimeMillis(), rows))
        }
        if (cut) {
            clearSheetSelection(node)
            showToast("Cut to Tray")
        } else {
            showToast("Copied ${rows.size * rows[0].size} cell(s) to Tray")
        }
    }

    fun pasteRowsIntoSheet(node: LumenNode, rows: List<List<String>>) {
        val sel = _sheetSel.value
        val cells = LumenDefaults.mapToCells(activeContentFor(node.id)).toMutableMap()
        val changed = linkedSetOf<String>()
        rows.forEachIndexed { ri, row ->
            row.forEachIndexed { ci, v ->
                val nc = sel.selCol + ci
                val nr = sel.selRow + ri
                if (nc < FormulaEngine.COLS && nr < FormulaEngine.ROWS) {
                    val id = FormulaEngine.refName(nc, nr)
                    if (v.isEmpty()) cells.remove(id)
                    else cells[id] = SheetCell(v = v)
                    changed.add(id)
                }
            }
        }
        updateSheetGraph(node.id, cells, changedIds = changed)
        saveNodeContentDebounced(node, LumenDefaults.cellsToMap(cells), immediate = true)
        showToast("Pasted into sheet")
    }

    // Slides Actions
    fun selectSlide(idx: Int, deckSize: Int) {
        _slideIdx.value = idx.coerceIn(0, maxOf(0, deckSize - 1))
        _selectedSlideElId.value = null
    }

    fun selectSlideElement(elId: String?) {
        _selectedSlideElId.value = elId
    }

    fun updateDeck(node: LumenNode, transform: (DeckContent) -> DeckContent) {
        val deck = LumenDefaults.mapToDeck(activeContentFor(node.id))
        val next = transform(deck)
        saveNodeContentDebounced(node, LumenDefaults.deckToMap(next), immediate = true)
        val bridge = buildCapabilityBridge()
        val recBridge = object : CapabilityRuntimeBridge by bridge {
            override suspend fun editSlidesDeck(
                targetPath: String?,
                action: String,
                title: String?,
                bullets: List<String>,
                theme: String?
            ) = node to "Updated deck ${node.name}"
        }
        val args = if (next.theme != deck.theme) {
            mapOf("path" to bridge.nodePath(node), "action" to "set_theme", "theme" to next.theme)
        } else {
            mapOf("path" to bridge.nodePath(node), "action" to "add_slide", "title" to "Slide ${next.slides.size}")
        }
        launchAppCapability("slides.edit", args, recBridge)
    }

    // Media / Image Studio Actions (all heavy bitmap work runs off the main thread)
    fun createOrUpdateSampleImage() {
        viewModelScope.launch {
            val dataUrl = BitmapUtils.createSampleDataUrl()
            val thumb = BitmapUtils.createThumbnailDataUrl(dataUrl)
            createFile(
                type = LumenNodeType.IMAGE,
                parentId = "root",
                customName = "Sample image",
                customContent = mapOf("dataUrl" to dataUrl, "original" to dataUrl),
                imageThumb = thumb
            )
        }
    }

    fun createImageFromUri(context: Context, uri: Uri, targetNode: LumenNode?) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val picked = BitmapUtils.uriToDataUrl(appContext, uri, maxDim = 960)
            if (picked == null) {
                showToast("Could not decode image")
                return@launch
            }
            val thumb = BitmapUtils.createThumbnailDataUrl(picked)
            if (targetNode == null) {
                createFile(
                    type = LumenNodeType.IMAGE,
                    parentId = "root",
                    customName = "Photo",
                    customContent = mapOf("dataUrl" to picked, "original" to picked),
                    imageThumb = thumb
                )
            } else {
                saveNodeContentDebounced(
                    targetNode,
                    mapOf("dataUrl" to picked, "original" to picked),
                    immediate = true,
                    imageThumb = thumb
                )
            }
        }
    }

    fun applyImageTransform(
        node: LumenNode,
        transform: suspend (String) -> String?,
        successToast: String? = null
    ) {
        val curUrl = activeContentFor(node.id)["dataUrl"] as? String ?: return
        if (curUrl.isBlank()) return
        viewModelScope.launch {
            val next = transform(curUrl)
            if (next != null) {
                val thumb = BitmapUtils.createThumbnailDataUrl(next)
                saveNodeContentDebounced(
                    node,
                    mapOf("dataUrl" to next),
                    immediate = true,
                    imageThumb = thumb
                )
                if (successToast != null) showToast(successToast)
            } else {
                showToast("Image edit failed")
            }
        }
    }

    fun revertImageToOriginal(node: LumenNode) {
        viewModelScope.launch {
            val original = repository.getImageOriginalDataUrl(currentUserId, node.id)
                ?: (activeContentFor(node.id)["original"] as? String)?.takeIf { it.isNotBlank() }
                ?: (activeContentFor(node.id)["dataUrl"] as? String)?.takeIf { it.isNotBlank() }
            if (original == null) {
                showToast("Original image not available")
                return@launch
            }
            val thumb = BitmapUtils.createThumbnailDataUrl(original)
            saveNodeContentDebounced(
                node,
                mapOf("dataUrl" to original),
                immediate = true,
                imageThumb = thumb
            )
            showToast("Reverted to original")
        }
    }

    fun clearMediaGenState() {
        _mediaGenState.value = MediaGenUiState.Idle
    }

    fun generateAiImage(
        prompt: String,
        openMediaTab: Boolean = true,
        aspectRatio: String? = null,
        editActiveImage: Boolean = false
    ) {
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            _mediaGenState.value = MediaGenUiState.Error("Please enter a prompt for the image.")
            return
        }
        viewModelScope.launch {
            _mediaGenState.value = MediaGenUiState.Loading(
                if (editActiveImage) "Editing image with Luna Media Engine…" else "Synthesizing image with Luna Media Engine…"
            )
            try {
                val node = generateAiImageAndSave(
                    prompt = clean,
                    openMediaTab = openMediaTab,
                    aspectRatio = aspectRatio,
                    editActiveImage = editActiveImage
                )
                _mediaGenState.value = MediaGenUiState.Success(
                    nodeId = node.id,
                    label = "Created ${node.name}",
                    isVideo = false
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Image generation failed."
                Log.w(TAG, "AI image generation failed", e)
                _mediaGenState.value = MediaGenUiState.Error(msg)
                showToast(msg)
            }
        }
    }

    fun generateAiVideo(prompt: String, durationSeconds: Int = 6, openMediaTab: Boolean = true) {
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            _mediaGenState.value = MediaGenUiState.Error("Please enter a prompt for the video.")
            return
        }
        viewModelScope.launch {
            _mediaGenState.value = MediaGenUiState.Loading("Planning storyboard scenes…")
            try {
                val node = generateAiVideoAndSave(
                    prompt = clean,
                    durationSeconds = durationSeconds,
                    openMediaTab = openMediaTab
                )
                _mediaGenState.value = MediaGenUiState.Success(
                    nodeId = node.id,
                    label = "Synthesized ${node.name}",
                    isVideo = true
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Video generation failed."
                Log.w(TAG, "AI video generation failed", e)
                _mediaGenState.value = MediaGenUiState.Error(msg)
                showToast(msg)
            }
        }
    }

    private suspend fun generateAiImageAndSave(
        prompt: String,
        name: String? = null,
        openMediaTab: Boolean = true,
        aspectRatio: String? = null,
        editActiveImage: Boolean = false
    ): LumenNode {
        val sourceBitmap = if (editActiveImage) {
            val activeMedia = activeNodeFor(LumenSpace.MEDIA)
            val dataUrl = activeMedia?.let { activeContentFor(it.id)["dataUrl"] as? String }.orEmpty()
            if (dataUrl.isNotBlank()) {
                withContext(Dispatchers.Default) { BitmapUtils.dataUrlToBitmapSync(dataUrl) }
            } else null
        } else null
        val bitmap = try {
            aiRepository.generateImage(
                prompt = prompt,
                inputBitmap = sourceBitmap,
                aspectRatio = aspectRatio
            )
        } finally {
            if (sourceBitmap != null && !sourceBitmap.isRecycled) {
                sourceBitmap.recycle()
            }
        }
        val (dataUrl, thumb) = try {
            withContext(Dispatchers.Default) {
                val url = BitmapUtils.bitmapToDataUrlSync(bitmap, useJpegIfLarge = true)
                val t = BitmapUtils.createThumbnailDataUrl(url)
                url to t
            }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        val rawName = name?.trim()?.takeIf { it.isNotBlank() }
            ?: prompt.trim().take(28).replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "Luna Artwork" }
        val fileName = if (rawName.endsWith(".png", ignoreCase = true) || rawName.endsWith(".jpg", ignoreCase = true)) {
            rawName
        } else {
            "$rawName.png"
        }
        val contentMap = buildMap<String, Any?> {
            put("dataUrl", dataUrl)
            put("original", dataUrl)
            put("mediaKind", "image")
            put("prompt", prompt)
            if (!aspectRatio.isNullOrBlank()) put("aspectRatio", aspectRatio)
        }
        val created = repository.createFile(
            userId = currentUserId,
            type = LumenNodeType.IMAGE,
            name = uniqueName("root", fileName),
            content = contentMap,
            parent = "root",
            imageThumb = thumb
        )
        _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
        _optimisticContents.value = _optimisticContents.value + (created.id to contentMap)
        _activeFileIds.value = _activeFileIds.value + (LumenSpace.MEDIA to created.id)
        if (openMediaTab) {
            performNavigate(LumenSpace.MEDIA, triggerAutoCreate = false)
        }
        return created
    }

    private suspend fun generateAiVideoAndSave(
        prompt: String,
        name: String? = null,
        durationSeconds: Int = 6,
        openMediaTab: Boolean = true
    ): LumenNode {
        val sceneCount = (durationSeconds / 2).coerceIn(2, 4)
        _mediaGenState.value = MediaGenUiState.Loading("Planning $sceneCount storyboard scenes…")
        val scenes: List<VideoStoryboardScene> = aiRepository.generateVideoStoryboard(
            prompt = prompt,
            sceneCount = sceneCount
        )
        val keyframeBitmaps = mutableListOf<android.graphics.Bitmap>()
        try {
            scenes.forEachIndexed { idx, scene ->
                _mediaGenState.value = MediaGenUiState.Loading("Rendering keyframe ${idx + 1}/${scenes.size}…")
                val frame = aiRepository.generateImage(prompt = scene.visualPrompt)
                keyframeBitmaps.add(frame)
            }
            _mediaGenState.value = MediaGenUiState.Loading("Encoding H.264 MP4 video…")
            val mediaDir = File(
                sandboxRootDir ?: File(System.getProperty("java.io.tmpdir"), "luna_media"),
                "generated_videos"
            ).apply { mkdirs() }
            val outFile = File(mediaDir, "luna_video_${System.currentTimeMillis()}.mp4")
            VideoGeneratorUtils.synthesizeMp4FromKeyframes(
                keyframes = keyframeBitmaps,
                captions = scenes.map { it.caption },
                outputFile = outFile,
                secondsPerScene = 2.0f
            )
            val poster = keyframeBitmaps.first()
            val posterUrl = withContext(Dispatchers.Default) {
                BitmapUtils.bitmapToDataUrlSync(poster, useJpegIfLarge = true)
            }
            val thumb = BitmapUtils.createThumbnailDataUrl(posterUrl)
            val rawName = name?.trim()?.takeIf { it.isNotBlank() }
                ?: prompt.trim().take(26).replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "Luna Video" }
            val fileName = if (rawName.endsWith(".mp4", ignoreCase = true)) rawName else "$rawName.mp4"
            val contentMap = mapOf(
                "dataUrl" to posterUrl,
                "original" to posterUrl,
                "mediaKind" to "video",
                "videoPath" to outFile.absolutePath,
                "prompt" to prompt,
                "sceneCaptions" to scenes.joinToString(" · ") { it.caption },
                "durationSeconds" to (scenes.size * 2)
            )
            val created = repository.createFile(
                userId = currentUserId,
                type = LumenNodeType.IMAGE,
                name = uniqueName("root", fileName),
                content = contentMap,
                parent = "root",
                imageThumb = thumb
            )
            _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
            _optimisticContents.value = _optimisticContents.value + (created.id to contentMap)
            _activeFileIds.value = _activeFileIds.value + (LumenSpace.MEDIA to created.id)
            if (openMediaTab) {
                performNavigate(LumenSpace.MEDIA, triggerAutoCreate = false)
            }
            return created
        } finally {
            keyframeBitmaps.forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    // Mail Actions
    fun setMailFolder(folder: MailFolder) {
        _mailFolder.value = folder
        _openMailId.value = null
    }

    fun openMail(msg: MailMessage) {
        _openMailId.value = msg.id
        if (msg.unread) {
            viewModelScope.launch {
                try {
                    repository.updateMessageFolderAndRead(currentUserId, msg.id, msg.folder, unread = false)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun closeMailReader() {
        _openMailId.value = null
    }

    fun toggleMailUnread(msg: MailMessage) {
        viewModelScope.launch {
            try {
                val nextUnread = !msg.unread
                repository.updateMessageFolderAndRead(currentUserId, msg.id, msg.folder, unread = nextUnread)
                showToast(if (nextUnread) "Marked unread" else "Marked read")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Failed to update message")
            }
        }
    }

    fun toggleMailStarred(msg: MailMessage) {
        viewModelScope.launch {
            try {
                repository.toggleMessageStarred(currentUserId, msg.id, !msg.starred)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Failed to update star")
            }
        }
    }

    fun restoreMailFromTrash(msg: MailMessage) {
        val targetFolder = if (msg.from.equals(profileState.value.let { (it as? UiState.Success)?.data?.lumenEmail }, ignoreCase = true) && msg.recipientHandle == null) {
            MailFolder.SENT.wire
        } else {
            MailFolder.INBOX.wire
        }
        viewModelScope.launch {
            try {
                repository.updateMessageFolderAndRead(currentUserId, msg.id, targetFolder, msg.unread)
                _openMailId.value = null
                showToast("Restored from Trash")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Restore failed")
            }
        }
    }

    fun resetMailComposeState() {
        recipientLookupJob?.cancel()
        _recipientLookupState.value = RecipientLookupUiState.Idle
        _mailSendState.value = MailSendUiState.Idle
    }

    fun clearMailSendError() {
        if (_mailSendState.value is MailSendUiState.Failed) {
            _mailSendState.value = MailSendUiState.Idle
        }
    }

    fun resetMailConnectionTestState() {
        _mailConnectionTestState.value = MailConnectionTestUiState.Idle
    }

    fun testMailTransportConnection(draftConfig: MailTransportConfig) {
        viewModelScope.launch {
            _mailConnectionTestState.value = MailConnectionTestUiState.Testing
            val existingSecret = mailTransportStore.getMailTransportConfigOnce().secret
            val resolved = draftConfig.copy(
                enabled = true,
                secret = draftConfig.secret.ifBlank { existingSecret }
            )
            when (val res = realEmailService.testConnection(resolved)) {
                is MailConnectionTestResult.Success ->
                    _mailConnectionTestState.value = MailConnectionTestUiState.Success(res.detail)
                is MailConnectionTestResult.Failure ->
                    _mailConnectionTestState.value = MailConnectionTestUiState.Failed(res.errorMessage)
            }
        }
    }

    fun saveMailTransportConfig(draftConfig: MailTransportConfig, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            val existingSecret = mailTransportStore.getMailTransportConfigOnce().secret
            val normalized = draftConfig.copy(
                secret = draftConfig.secret.ifBlank { existingSecret }
            )
            mailTransportStore.saveMailTransportConfig(normalized)
            _mailConnectionTestState.value = MailConnectionTestUiState.Idle
            val msg = if (normalized.isConfigured) {
                "Outgoing mail configured (${normalized.fromEmail.trim()})"
            } else {
                "Mail transport settings saved"
            }
            showToast(msg)
            onSaved()
        }
    }

    fun clearMailTransportConfig(onCleared: () -> Unit = {}) {
        viewModelScope.launch {
            mailTransportStore.clearMailTransportConfig()
            _mailConnectionTestState.value = MailConnectionTestUiState.Idle
            _mailInboxSyncState.value = MailInboxSyncUiState.Idle
            showToast("External mail account disconnected")
            onCleared()
        }
    }

    fun syncExternalMailInbox() {
        viewModelScope.launch {
            _mailInboxSyncState.value = MailInboxSyncUiState.Syncing
            val config = mailTransportStore.getMailTransportConfigOnce()
            if (!config.canSyncInbox) {
                val msg = "Enable IMAP sync with your mail host & credentials in Outgoing Mail Setup first."
                _mailInboxSyncState.value = MailInboxSyncUiState.Failed(msg)
                showToast(msg)
                return@launch
            }
            when (val res = realEmailService.fetchRecentInbox(config, currentUserId, maxMessages = 15)) {
                is MailInboxSyncResult.Success -> {
                    val existingIds = (messagesState.value as? UiState.Success)?.data
                        ?.map { it.id }?.toSet() ?: emptySet()
                    var added = 0
                    res.messages.forEach { msg ->
                        if (msg.id !in existingIds) {
                            repository.saveMessage(currentUserId, msg)
                            added++
                        }
                    }
                    _mailInboxSyncState.value = MailInboxSyncUiState.Synced(added, res.sourceLabel)
                    showToast(
                        if (added > 0) "Synced $added new email(s) from ${res.sourceLabel}"
                        else "Inbox up to date (${res.sourceLabel})"
                    )
                }
                is MailInboxSyncResult.Failure -> {
                    _mailInboxSyncState.value = MailInboxSyncUiState.Failed(res.errorMessage)
                    showToast(res.errorMessage)
                }
            }
        }
    }

    fun checkMailRecipient(rawTo: String, currentUserLumenEmail: String) {
        recipientLookupJob?.cancel()
        val trimmed = rawTo.trim()
        if (trimmed.isEmpty()) {
            _recipientLookupState.value = RecipientLookupUiState.Idle
            return
        }
        recipientLookupJob = viewModelScope.launch {
            _recipientLookupState.value = RecipientLookupUiState.Checking
            delay(250L)
            try {
                var result = repository.resolveMailRecipient(trimmed, currentUserId)
                if (result is RecipientLookupResult.LumenNotFound &&
                    result.email.equals(currentUserLumenEmail, ignoreCase = true)
                ) {
                    result = RecipientLookupResult.LumenRegistered(
                        handle = result.handle,
                        email = result.email,
                        ownerUid = currentUserId,
                        isSelf = true
                    )
                }
                _recipientLookupState.value = RecipientLookupUiState.Resolved(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _recipientLookupState.value = RecipientLookupUiState.Error(
                    e.localizedMessage ?: "Could not verify recipient"
                )
            }
        }
    }

    fun sendComposeEmail(
        senderLumenEmail: String,
        rawTo: String,
        subject: String,
        body: String,
        draftId: String?,
        onDelivered: () -> Unit,
        onExternalHandoff: (externalEmail: String, cleanSubject: String, body: String) -> Unit
    ) {
        recipientLookupJob?.cancel()
        viewModelScope.launch {
            _mailSendState.value = MailSendUiState.Sending
            try {
                var capturedOutcome: MailSendOutcome? = null
                val bridge = buildCapabilityBridge()
                val composeBridge = object : CapabilityRuntimeBridge by bridge {
                    override suspend fun sendMailMessage(to: String, subject: String, body: String): MailSendOutcome {
                        return performSendMailViaCapability(senderLumenEmail, to, subject, body, draftId).also {
                            capturedOutcome = it
                        }
                    }
                }
                val res = CapabilityRegistry.invoke(
                    capabilityId = "mail.send",
                    rawArgs = mapOf("to" to rawTo, "subject" to subject, "body" to body),
                    context = CapabilityInvocationContext(CapabilityChannel.APP, composeBridge)
                )
                val out = capturedOutcome
                when {
                    out != null && out.ok && out.externalHandoff -> {
                        _mailSendState.value = MailSendUiState.Idle
                        _recipientLookupState.value = RecipientLookupUiState.Idle
                        _mailFolder.value = MailFolder.SENT
                        onExternalHandoff(
                            out.recipientEmail,
                            subject.trim().ifEmpty { "(no subject)" },
                            body
                        )
                    }
                    out != null && out.ok -> {
                        _mailSendState.value = MailSendUiState.Idle
                        _recipientLookupState.value = RecipientLookupUiState.Idle
                        _mailFolder.value = if (out.status == "delivered_self") MailFolder.INBOX else MailFolder.SENT
                        showToast(out.message)
                        onDelivered()
                    }
                    else -> {
                        _mailSendState.value = MailSendUiState.Failed(
                            out?.message ?: res.errorMessage ?: "Failed to send email"
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _mailSendState.value = MailSendUiState.Failed(
                    e.localizedMessage ?: "Failed to send email"
                )
            }
        }
    }

    fun saveMail(msg: MailMessage, switchFolder: MailFolder? = null, toastText: String? = null) {
        viewModelScope.launch {
            try {
                repository.saveMessage(currentUserId, msg)
                if (switchFolder != null) _mailFolder.value = switchFolder
                if (toastText != null) showToast(toastText)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Failed to save message")
            }
        }
    }

    fun trashOrDeleteMail(msg: MailMessage) {
        viewModelScope.launch {
            try {
                if (msg.folder == MailFolder.TRASH.wire) {
                    repository.deleteMessage(currentUserId, msg.id)
                    showToast("Deleted forever")
                } else {
                    repository.updateMessageFolderAndRead(currentUserId, msg.id, MailFolder.TRASH.wire, msg.unread)
                    showToast("Moved to Trash")
                }
                _openMailId.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Delete failed")
            }
        }
    }

    // Shared Clipboard Tray
    fun addToTray(item: ClipboardTrayItem) {
        val list = _clipboardTray.value.toMutableList()
        list.add(0, item)
        _clipboardTray.value = list.take(12)
    }

    fun removeTrayItem(id: String) {
        _clipboardTray.value = _clipboardTray.value.filterNot { it.id == id }
    }

    fun clearTray() {
        _clipboardTray.value = emptyList()
        _trayOpen.value = false
    }

    fun insertTrayItemIntoCurrentSpace(item: ClipboardTrayItem) {
        val space = _currentSpace.value
        val active = activeNodeFor(space)
        _trayOpen.value = false
        when (space) {
            LumenSpace.DOCS -> {
                val target = active ?: return
                val curHtml = activeContentFor(target.id)["html"] as? String ?: ""
                val snippet = when (item) {
                    is ClipboardTrayItem.ImageItem -> "<p><img src=\"${item.dataUrl}\" /></p>"
                    is ClipboardTrayItem.TableItem -> buildString {
                        append("<table>")
                        item.rows.forEachIndexed { idx, row ->
                            append("<tr>")
                            row.forEach { cell ->
                                val tag = if (idx == 0) "th" else "td"
                                append("<$tag>${HtmlSanitizer.escapeHtml(cell)}</$tag>")
                            }
                            append("</tr>")
                        }
                        append("</table>")
                    }
                    is ClipboardTrayItem.TextItem -> "<p>${HtmlSanitizer.escapeHtml(item.text).replace("\n", "<br>")}</p>"
                }
                saveNodeContentDebounced(target, mapOf("html" to (curHtml + snippet)), immediate = true)
                showToast("Inserted into document")
            }
            LumenSpace.SHEETS -> {
                val target = active ?: return
                when (item) {
                    is ClipboardTrayItem.ImageItem -> showToast("Images can't go into cells")
                    is ClipboardTrayItem.TableItem -> pasteRowsIntoSheet(target, item.rows)
                    is ClipboardTrayItem.TextItem -> pasteRowsIntoSheet(
                        target,
                        item.text.lines().map { it.split('\t') }
                    )
                }
            }
            LumenSpace.SLIDES -> {
                val target = active ?: return
                updateDeck(target) { deck ->
                    val sIdx = _slideIdx.value.coerceIn(0, deck.slides.lastIndex)
                    val curSlide = deck.slides[sIdx]
                    val newEl = when (item) {
                        is ClipboardTrayItem.ImageItem -> SlideElement(
                            id = LumenDefaults.newUid(),
                            type = "img",
                            x = 25f, y = 20f, w = 50f, h = 55f,
                            src = item.dataUrl
                        )
                        is ClipboardTrayItem.TableItem -> SlideElement(
                            id = LumenDefaults.newUid(),
                            type = "text",
                            x = 10f, y = 30f, w = 80f, h = 40f, size = 24,
                            html = item.rows.joinToString("<br>") { row ->
                                row.joinToString(" · ") { HtmlSanitizer.escapeHtml(it) }
                            }
                        )
                        is ClipboardTrayItem.TextItem -> SlideElement(
                            id = LumenDefaults.newUid(),
                            type = "text",
                            x = 10f, y = 30f, w = 80f, h = 40f, size = 24,
                            html = HtmlSanitizer.escapeHtml(item.text).replace("\n", "<br>")
                        )
                    }
                    val updatedSlides = deck.slides.toMutableList()
                    updatedSlides[sIdx] = curSlide.copy(els = curSlide.els + newEl)
                    _selectedSlideElId.value = newEl.id
                    deck.copy(slides = updatedSlides)
                }
                showToast("Added to slide")
            }
            LumenSpace.CODE -> {
                val target = active ?: return
                when (item) {
                    is ClipboardTrayItem.ImageItem -> showToast("Images can't go into code")
                    is ClipboardTrayItem.TableItem, is ClipboardTrayItem.TextItem -> {
                        val txt = if (item is ClipboardTrayItem.TableItem) {
                            item.rows.joinToString("\n") { it.joinToString("\t") }
                        } else (item as ClipboardTrayItem.TextItem).text
                        val content = activeContentFor(target.id)
                        val curText = content["text"] as? String ?: ""
                        val lang = content["lang"] as? String ?: "html"
                        saveNodeContentDebounced(
                            target,
                            mapOf("text" to "$curText\n$txt", "lang" to lang),
                            immediate = true
                        )
                        showToast("Inserted into code")
                    }
                }
            }
            LumenSpace.MEDIA -> {
                if (item is ClipboardTrayItem.ImageItem) {
                    createFile(
                        LumenNodeType.IMAGE,
                        "root",
                        "From tray",
                        mapOf("dataUrl" to item.dataUrl, "original" to item.dataUrl)
                    )
                } else showToast("Only images can open in Media")
            }
            else -> {
                if (item is ClipboardTrayItem.ImageItem) {
                    createFile(
                        LumenNodeType.IMAGE,
                        "root",
                        "From tray",
                        mapOf("dataUrl" to item.dataUrl, "original" to item.dataUrl)
                    )
                } else if (item is ClipboardTrayItem.TextItem) {
                    createFile(
                        LumenNodeType.DOC,
                        "root",
                        "From tray",
                        mapOf("html" to "<p>${HtmlSanitizer.escapeHtml(item.text).replace("\n", "<br>")}</p>")
                    )
                } else if (item is ClipboardTrayItem.TableItem) {
                    val cells = linkedMapOf<String, SheetCell>()
                    item.rows.forEachIndexed { r, row ->
                        row.forEachIndexed { c, v ->
                            if (v.isNotEmpty()) cells[FormulaEngine.refName(c, r)] = SheetCell(v)
                        }
                    }
                    createFile(LumenNodeType.SHEET, "root", "From tray", LumenDefaults.cellsToMap(cells))
                }
            }
        }
    }

    private fun persistChatHistoryAsync(snapshot: List<LunaChatMessage>) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { chatHistoryStore.save(currentUserId, snapshot) }
        }
    }

    fun attachChatItem(attachment: com.example.data.ai.LunaChatAttachment) {
        _pendingChatAttachments.update { existing ->
            (existing.filterNot { it.id == attachment.id } + attachment).takeLast(5)
        }
    }

    fun removePendingChatAttachment(attachmentId: String) {
        _pendingChatAttachments.update { list -> list.filterNot { it.id == attachmentId } }
    }

    fun clearPendingChatAttachments() {
        _pendingChatAttachments.value = emptyList()
    }

    fun attachChatUri(
        context: Context,
        uri: Uri,
        displayNameHint: String? = null,
        mimeTypeHint: String? = null,
        forceImage: Boolean = false
    ) {
        viewModelScope.launch {
            val attachment = withContext(Dispatchers.IO) {
                runCatching {
                    val cr = context.contentResolver
                    val resolvedName = displayNameHint?.takeIf { it.isNotBlank() }
                        ?: runCatching {
                            cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                                val col = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (col >= 0 && c.moveToFirst()) c.getString(col) else null
                            }
                        }.getOrNull()
                        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                        ?: if (forceImage) "image.jpg" else "attachment"

                    val detectedMime = (mimeTypeHint?.takeIf { it.isNotBlank() }
                        ?: cr.getType(uri)
                        ?: guessMimeFromFileName(resolvedName, forceImage)).lowercase()

                    val ext = resolvedName.substringAfterLast('.', "").lowercase()
                    val isImage = forceImage ||
                        detectedMime.startsWith("image/") ||
                        ext in CHAT_IMAGE_EXTENSIONS

                    val maxBytes = 15 * 1024 * 1024
                    val rawBytes = cr.openInputStream(uri)?.use { input ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val read = input.read(chunk)
                            if (read <= 0) break
                            total += read
                            if (total > maxBytes) {
                                return@withContext null to "File exceeds the 15 MB chat attachment limit"
                            }
                            buffer.write(chunk, 0, read)
                        }
                        buffer.toByteArray()
                    } ?: return@withContext null to "Unable to read the selected item"

                    if (isImage) {
                        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
                        val largest = maxOf(bounds.outWidth, bounds.outHeight)
                        var sample = 1
                        while (largest > 0 && largest / sample > 1280 * 2) sample *= 2
                        val decodeOpts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                        val decoded = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                        val scaled = decoded?.let { bmp ->
                            BitmapUtils.scaleDown(bmp, 1280).also { sc ->
                                if (sc !== bmp) bmp.recycle()
                            }
                        }
                        com.example.data.ai.LunaChatAttachment(
                            id = LumenDefaults.newUid(),
                            displayName = resolvedName,
                            mimeType = if (detectedMime.startsWith("image/")) detectedMime else "image/jpeg",
                            sizeBytes = rawBytes.size.toLong(),
                            isImage = true,
                            bitmap = scaled,
                            inlineBytes = if (scaled == null) rawBytes else null
                        ) to null
                    } else {
                        val isTextLike = detectedMime.startsWith("text/") ||
                            detectedMime in CHAT_TEXT_MIMES ||
                            ext in CHAT_TEXT_EXTENSIONS
                        val preview = if (isTextLike) {
                            rawBytes.toString(Charsets.UTF_8)
                                .replace("\u0000", "")
                                .take(24_000)
                        } else {
                            null
                        }
                        val fullTextForWorkspace = if (isTextLike) {
                            rawBytes.toString(Charsets.UTF_8).replace("\u0000", "").take(250_000)
                        } else null
                        val savedWsPath = if (fullTextForWorkspace != null) {
                            persistUploadedWorkspaceFile(resolvedName, fullTextForWorkspace, isImage = false, imageDataUrl = null)
                        } else null
                        com.example.data.ai.LunaChatAttachment(
                            id = LumenDefaults.newUid(),
                            displayName = resolvedName,
                            mimeType = detectedMime,
                            sizeBytes = rawBytes.size.toLong(),
                            isImage = false,
                            textPreview = preview,
                            inlineBytes = if (preview == null) rawBytes else null,
                            workspacePath = savedWsPath
                        ) to null
                    }
                }.getOrElse { err ->
                    null to (err.localizedMessage ?: "Failed to load attachment")
                }
            }
            val (item, errorMsg) = attachment
            if (item != null) {
                val persistedItem = if (item.isImage && item.workspacePath == null && item.bitmap != null) {
                    val dataUrl = runCatching {
                        val out = java.io.ByteArrayOutputStream()
                        item.bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                        "data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                    }.getOrNull()
                    val wsPath = if (dataUrl != null) {
                        persistUploadedWorkspaceFile(item.displayName, "", isImage = true, imageDataUrl = dataUrl)
                    } else null
                    item.copy(workspacePath = wsPath)
                } else item
                attachChatItem(persistedItem)
                showToast(
                    if (persistedItem.workspacePath != null) "Attached ${persistedItem.displayName} (saved to ${persistedItem.workspacePath})"
                    else "Attached ${persistedItem.displayName}"
                )
            } else {
                showToast(errorMsg ?: "Could not attach selected file")
            }
        }
    }

    private suspend fun persistUploadedWorkspaceFile(
        fileName: String,
        textContent: String,
        isImage: Boolean,
        imageDataUrl: String?
    ): String? = runCatching {
        val active = currentNodes().filter { !it.trashed }
        val uploadedFolder = active.firstOrNull { it.isFolder && it.parent == "root" && it.name.equals("Uploaded", ignoreCase = true) }
            ?: repository.createFolder(currentUserId, "Uploaded", "root").also { createdDir ->
                _optimisticNodes.value = _optimisticNodes.value + (createdDir.id to createdDir)
            }
        val cleanName = uniqueName(uploadedFolder.id, fileName.ifBlank { if (isImage) "uploaded_image.png" else "uploaded.txt" })
        if (isImage && imageDataUrl != null) {
            val thumb = BitmapUtils.createThumbnailDataUrl(imageDataUrl)
            val imgMap = mapOf("dataUrl" to imageDataUrl, "original" to imageDataUrl)
            val created = repository.createFile(
                userId = currentUserId,
                type = LumenNodeType.IMAGE,
                name = cleanName,
                content = imgMap,
                parent = uploadedFolder.id,
                imageThumb = thumb
            )
            _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
            _optimisticContents.value = _optimisticContents.value + (created.id to imgMap)
            "Uploaded/$cleanName"
        } else {
            val ext = cleanName.substringAfterLast('.', "").lowercase()
            val nodeType = when {
                ext == "csv" || ext == "tsv" -> LumenNodeType.SHEET
                ext in setOf("txt", "md", "markdown", "html", "htm") -> LumenNodeType.DOC
                else -> LumenNodeType.CODE
            }
            val contentMap = WorkspaceTerminalEngine.contentMapForText(nodeType, textContent, ext.ifBlank { "txt" })
            val created = repository.createFile(
                userId = currentUserId,
                type = nodeType,
                name = cleanName,
                content = contentMap,
                parent = uploadedFolder.id
            )
            _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
            _optimisticContents.value = _optimisticContents.value + (created.id to contentMap)
            "Uploaded/$cleanName"
        }
    }.getOrNull()

    private fun guessMimeFromFileName(name: String, forceImage: Boolean): String {
        if (forceImage) return "image/jpeg"
        return when (name.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "pdf" -> "application/pdf"
            "json" -> "application/json"
            "csv" -> "text/csv"
            "md" -> "text/markdown"
            "html", "htm" -> "text/html"
            "kt", "kts", "java", "py", "js", "ts", "txt", "log", "xml", "yaml", "yml" -> "text/plain"
            "mp3", "m4a", "wav" -> "audio/mpeg"
            "mp4", "mov", "webm" -> "video/mp4"
            else -> "application/octet-stream"
        }
    }

    fun clearChatHistory() {
        _chatHistory.value = emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { chatHistoryStore.clear(currentUserId) }
        }
    }

    private fun appendUserChatMessage(text: String, attachmentLabels: List<String> = emptyList()) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachmentLabels.isEmpty()) return
        val display = trimmed.ifEmpty {
            if (attachmentLabels.size == 1) "Sent ${attachmentLabels.first()}"
            else "Sent ${attachmentLabels.size} attachments"
        }
        var updatedSnapshot: List<LunaChatMessage> = emptyList()
        _chatHistory.update { list ->
            (list + LunaChatMessage(
                isUser = true,
                text = display,
                attachmentLabels = attachmentLabels
            )).also { updatedSnapshot = it }
        }
        persistChatHistoryAsync(updatedSnapshot)
    }

    private fun appendLunaChatMessage(
        text: String,
        actionsTaken: List<String> = emptyList(),
        isFallback: Boolean = false
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && actionsTaken.isEmpty()) return
        val display = trimmed.ifEmpty { actionsTaken.joinToString("; ") }
        var updatedSnapshot: List<LunaChatMessage>? = null
        _chatHistory.update { list ->
            val last = list.lastOrNull()
            if (last != null && !last.isUser && last.text == display &&
                System.currentTimeMillis() - last.timestampMs < 1_500L
            ) {
                list
            } else {
                (list + LunaChatMessage(
                    isUser = false,
                    text = display,
                    actionsTaken = actionsTaken,
                    isFallback = isFallback
                )).also { updatedSnapshot = it }
            }
        }
        updatedSnapshot?.let { persistChatHistoryAsync(it) }
    }

    internal fun recentConversationHistory(limit: Int = 500): List<com.example.data.ai.LunaConversationTurn> =
        _chatHistory.value.takeLast(limit).map { msg ->
            com.example.data.ai.LunaConversationTurn(
                role = if (msg.isUser) "user" else "model",
                text = msg.text
            )
        }

    internal fun buildLocalConversationalFallback(
        action: AiAction,
        userInput: String,
        contextText: String
    ): String {
        val cleanInput = userInput.trim()
        val priorUserMsg = _chatHistory.value.lastOrNull { it.isUser && it.text != cleanInput }?.text
        val spaceLabel = _currentSpace.value.label
        val activeName = activeNodeFor(_currentSpace.value)?.name
        return when (action) {
            AiAction.SUMMARIZE, AiAction.OFFLINE_SUMMARY -> {
                val base = contextText.ifBlank { cleanInput }
                if (base.isNotBlank()) "Quick local summary (${activeName ?: spaceLabel}):\n${OfflineHelpers.summary(base)}"
                else "Nothing to summarize yet in $spaceLabel."
            }
            AiAction.REWRITE -> {
                val base = contextText.ifBlank { cleanInput }
                if (base.isBlank()) "Enter or select text in $spaceLabel to rewrite."
                else "Local clarity draft for ${activeName ?: spaceLabel}:\n$base"
            }
            AiAction.GRAMMAR -> {
                val base = contextText.ifBlank { cleanInput }
                if (base.isBlank()) "Enter or select text to check."
                else "Local grammar check (${OfflineHelpers.countStats(base)}):\n$base"
            }
            AiAction.FORMULA -> {
                val sel = _sheetSel.value
                val active = activeNodeFor(LumenSpace.SHEETS)
                val cells = active?.let { LumenDefaults.mapToCells(activeContentFor(it.id)) }.orEmpty()
                if (cleanInput.isNotBlank()) {
                    OfflineHelpers.formulaFromWords(cleanInput, cells, sel.selCol, sel.selRow, sel.anchorCol, sel.anchorRow)
                } else "=SUM(${sel.label})"
            }
            AiAction.EMAIL -> OfflineHelpers.emailTemplate(cleanInput.ifBlank { "Update on ${activeName ?: "our project"}" })
            AiAction.OUTLINE -> OfflineHelpers.outlineSkeleton(cleanInput.ifBlank { activeName ?: "Presentation" })
            AiAction.EXPLAIN -> OfflineHelpers.explainCodeOverview(contextText.ifBlank { cleanInput }, "code")
            else -> buildString {
                append("Here is my local reply")
                if (activeName != null) append(" ($spaceLabel · $activeName)")
                append(": ")
                if (cleanInput.isNotBlank()) {
                    append("I received \"$cleanInput\". ")
                }
                if (!priorUserMsg.isNullOrBlank()) {
                    append("I also remember your earlier note: \"${priorUserMsg.take(120)}\". ")
                }
                append("I'm answering directly on Luna Core—try a quick action, ask me to create an image, write code, or run Tools.")
            }
        }
    }

    // AI Assistant Execution
    fun runAiAction(action: AiAction, userInput: String, contextTextOverride: String? = null) {
        aiJob?.cancel()
        _aiLastAction.value = action
        val space = _currentSpace.value
        val active = activeNodeFor(space)
        val activeContent = active?.let { activeContentFor(it.id) } ?: emptyMap()

        if (action.isOffline) {
            val contextText = contextTextOverride ?: when (space) {
                LumenSpace.DOCS -> LumenPackage.htmlStripToPlain(activeContent["html"] as? String ?: "")
                LumenSpace.CODE -> activeContent["text"] as? String ?: ""
                else -> ""
            }.ifBlank { userInput }

            val output = when (action) {
                AiAction.OFFLINE_SUMMARY -> OfflineHelpers.summary(contextText)
                AiAction.OFFLINE_COUNT -> OfflineHelpers.countStats(contextText.ifBlank { userInput })
                AiAction.OFFLINE_FORMULA -> {
                    if (userInput.isBlank()) {
                        showToast("Describe the formula first")
                        return
                    }
                    val sel = _sheetSel.value
                    val cells = LumenDefaults.mapToCells(activeContent)
                    OfflineHelpers.formulaFromWords(userInput, cells, sel.selCol, sel.selRow, sel.anchorCol, sel.anchorRow)
                }
                AiAction.OFFLINE_OUTLINE -> OfflineHelpers.outlineSkeleton(userInput)
                AiAction.OFFLINE_EMAIL -> OfflineHelpers.emailTemplate(userInput)
                AiAction.OFFLINE_EXPLAIN -> {
                    val codeText = activeContent["text"] as? String ?: userInput
                    val lang = activeContent["lang"] as? String ?: "html"
                    OfflineHelpers.explainCodeOverview(codeText, lang)
                }
                else -> ""
            }
            appendUserChatMessage(userInput.trim().ifBlank { action.label })
            _aiState.value = AiUiState.Success(output)
            appendLunaChatMessage(output, isFallback = true)
            return
        }

        if (action in listOf(AiAction.FORMULA, AiAction.EMAIL, AiAction.OUTLINE, AiAction.ASK) && userInput.isBlank()) {
            showToast("Type a request or topic first")
            return
        }

        val docPlain = LumenPackage.htmlStripToPlain(activeContent["html"] as? String ?: "")
        val codeText = activeContent["text"] as? String ?: ""
        val lang = activeContent["lang"] as? String ?: "html"
        val selText = contextTextOverride ?: when (space) {
            LumenSpace.DOCS -> docPlain
            LumenSpace.CODE -> codeText
            else -> userInput
        }

        val (sys, usr) = when (action) {
            AiAction.SUMMARIZE -> "Summarize this text concisely as bullet points. Reply with the summary only." to
                "${if (userInput.isNotBlank()) "Instructions: $userInput\n\n" else ""}Text:\n$selText"
            AiAction.REWRITE -> "Rewrite text to be clearer and more concise while preserving meaning and language. Reply with the rewritten text only." to
                "${if (userInput.isNotBlank()) "Instructions: $userInput\n\n" else ""}$selText"
            AiAction.GRAMMAR -> "Fix grammar, spelling and punctuation without changing meaning or tone. Reply with the corrected text only." to
                selText
            AiAction.FORMULA -> {
                val sel = _sheetSel.value
                val cells = LumenDefaults.mapToCells(activeContent)
                val headers = (0 until 8).mapNotNull { c ->
                    val v = cells[FormulaEngine.refName(c, 0)]?.v
                    if (!v.isNullOrBlank()) "${FormulaEngine.colName(c)}1=\"$v\"" else null
                }
                "Write ONE spreadsheet formula starting with = and nothing else. Supported functions: SUM, AVERAGE, MIN, MAX, COUNT, COUNTA, PRODUCT, ROUND, ABS, SQRT, IF, MEDIAN, CONCAT, LEN, UPPER, LOWER; operators + - * / ^ & and comparisons; A1 refs and ranges." to
                    "Headers: ${headers.joinToString(", ").ifEmpty { "none" }}. Selection: ${sel.label}. Active cell: ${FormulaEngine.refName(sel.selCol, sel.selRow)}.\nRequest: $userInput"
            }
            AiAction.EMAIL -> "Draft a short, friendly, professional email. First line MUST be \"Subject: ...\", then a blank line, then the body. No placeholders for the sender's name." to
                userInput
            AiAction.OUTLINE -> "Create a slide deck outline of 5-8 slides. Use \"# \" for each slide title and \"- \" for 2-4 concise bullets per slide. No other text." to
                userInput
            AiAction.EXPLAIN -> "Explain this code clearly: its purpose, step-by-step flow, and any potential bugs or risks. Be concise." to
                "${if (userInput.isNotBlank()) "Question: $userInput\n\n" else ""}Language: $lang\n\n${selText.take(24000)}"
            else -> "You are Luna, a concise, helpful assistant inside an office productivity workspace. Always speak directly to the user in the first person ('I', 'my', 'me') and never refer to yourself in the third person." to
                userInput
        }

        val historyBeforeTurn = recentConversationHistory()
        appendUserChatMessage(userInput.trim().ifBlank { action.label })
        aiJob = viewModelScope.launch {
            aiRepository.streamPrompt(
                systemPrompt = sys,
                userPrompt = usr,
                history = historyBeforeTurn
            ).collect { state ->
                when (state) {
                    is AiUiState.Success -> {
                        _aiState.value = state
                        appendLunaChatMessage(state.text)
                    }
                    is AiUiState.Error -> {
                        _aiState.value = state
                        appendLunaChatMessage("Request failed: ${state.message}", isFallback = false)
                    }
                    else -> _aiState.value = state
                }
            }
        }
    }

    fun cancelAi() {
        val currentCore = _coreState.value
        aiJob?.cancel()
        if (_autonomousState.value.phase.isActiveLoop) {
            pauseAutonomousMission("Paused when AI execution was stopped")
        }
        when (currentCore) {
            is CoreOrchestrationState.Executing -> {
                val interruptedSteps = currentCore.steps.mapIndexed { idx, step ->
                    if (idx == currentCore.activeIndex && step.status == CoreStepStatus.RUNNING) {
                        step.copy(status = CoreStepStatus.FAILED, lastError = "Interrupted by user stop")
                    } else step
                }
                publishAndPersistCoreState(
                    CoreOrchestrationState.RecoveryNeeded(
                        taskId = currentCore.taskId.ifBlank { DirectorJournalStore.newTaskId() },
                        intent = currentCore.intent,
                        summary = currentCore.summary,
                        reason = "Interrupted during step #${currentCore.activeIndex + 1}; remaining steps preserved.",
                        steps = interruptedSteps,
                        failedStepIndex = currentCore.activeIndex,
                        revisionCount = currentCore.revisionCount,
                        cycle = currentCore.cycle,
                        baselineSnapshotId = currentCore.baselineSnapshotId,
                        interruptedByRestart = false,
                        canAutoReplan = true,
                        executionLog = currentCore.executionLog + "Interrupted by user stop"
                    )
                )
            }
            is CoreOrchestrationState.Planning -> {
                publishAndPersistCoreState(
                    CoreOrchestrationState.RecoveryNeeded(
                        taskId = currentCore.taskId.ifBlank { DirectorJournalStore.newTaskId() },
                        intent = currentCore.intent,
                        summary = currentCore.intent,
                        reason = "Planning interrupted before steps were generated.",
                        steps = emptyList(),
                        canAutoReplan = true,
                        executionLog = listOf("Planning interrupted: ${currentCore.intent}")
                    )
                )
            }
            else -> Unit
        }
        val cur = _aiState.value
        if (cur is AiUiState.Streaming) {
            _aiState.value = AiUiState.Success(cur.text + "\n\n(stopped)")
        } else {
            _aiState.value = AiUiState.Idle
        }
    }

    fun applyAiOutputToActiveSpace(onOpenCompose: (subject: String, body: String) -> Unit) {
        val state = _aiState.value
        val output = (state as? AiUiState.Success)?.text ?: return
        val action = _aiLastAction.value ?: return
        _assistantOpen.value = false

        when {
            action == AiAction.FORMULA || action == AiAction.OFFLINE_FORMULA -> {
                val formula = Regex("""=[^\n`]+""").find(output)?.value?.trim() ?: output.trim()
                val sheetNode = activeNodeFor(LumenSpace.SHEETS)
                if (sheetNode != null) {
                    val sel = _sheetSel.value
                    setSheetCellValue(sheetNode, sel.selCol, sel.selRow, formula)
                    navigateTo(LumenSpace.SHEETS)
                    showToast("Formula placed in ${FormulaEngine.refName(sel.selCol, sel.selRow)}")
                }
            }
            action == AiAction.EMAIL || action == AiAction.OFFLINE_EMAIL -> {
                val subjMatch = Regex("""^\s*Subject:\s*(.+)\n+""", RegexOption.IGNORE_CASE).find(output)
                val subject = subjMatch?.groupValues?.get(1)?.trim().orEmpty()
                val body = if (subjMatch != null) output.substring(subjMatch.range.last + 1).trim() else output
                navigateTo(LumenSpace.MAIL)
                onOpenCompose(subject, body)
            }
            action == AiAction.OUTLINE || action == AiAction.OFFLINE_OUTLINE -> {
                val parsedSlides = mutableListOf<Pair<String, MutableList<String>>>()
                var currentTitle: Pair<String, MutableList<String>>? = null
                output.lines().forEach { line ->
                    val t = line.trim()
                    if (t.isEmpty()) return@forEach
                    val head = Regex("""^(?:#+\s*|slide\s*\d+[:.)-]\s*)(.+)""", RegexOption.IGNORE_CASE).find(t)
                    if (head != null) {
                        currentTitle = head.groupValues[1].replace("**", "") to mutableListOf()
                        parsedSlides.add(currentTitle!!)
                    } else if (currentTitle != null) {
                        currentTitle!!.second.add(
                            t.replace(Regex("""^[-*•\d.)]+\s*"""), "").replace("**", "")
                        )
                    }
                }
                if (parsedSlides.isEmpty()) {
                    showToast("Couldn't parse slide outline")
                    return
                }
                val deckNode = activeNodeFor(LumenSpace.SLIDES) ?: return
                updateDeck(deckNode) { deck ->
                    val added = parsedSlides.map { (title, bullets) ->
                        SlideItem(
                            id = LumenDefaults.newUid(),
                            els = listOf(
                                SlideElement(
                                    id = LumenDefaults.newUid(),
                                    type = "text",
                                    x = 8f, y = 10f, w = 84f, h = 16f, size = 48,
                                    html = "<b>${HtmlSanitizer.escapeHtml(title)}</b>"
                                ),
                                SlideElement(
                                    id = LumenDefaults.newUid(),
                                    type = "text",
                                    x = 8f, y = 32f, w = 84f, h = 56f, size = 26,
                                    html = bullets.joinToString("<br>") { "• ${HtmlSanitizer.escapeHtml(it)}" }
                                )
                            )
                        )
                    }
                    val nextDeck = deck.copy(slides = deck.slides + added)
                    _slideIdx.value = nextDeck.slides.size - added.size
                    nextDeck
                }
                navigateTo(LumenSpace.SLIDES)
                showToast("Added ${parsedSlides.size} slides")
            }
            _currentSpace.value == LumenSpace.DOCS -> {
                val docNode = activeNodeFor(LumenSpace.DOCS) ?: return
                val existingHtml = activeContentFor(docNode.id)["html"] as? String ?: ""
                val safeOut = HtmlSanitizer.escapeHtml(output).replace("\n", "<br>")
                val newHtml = if (action == AiAction.REWRITE || action == AiAction.GRAMMAR) {
                    "<p>$safeOut</p>"
                } else {
                    "$existingHtml<p>$safeOut</p>"
                }
                saveNodeContentDebounced(docNode, mapOf("html" to newHtml), immediate = true)
                showToast("Inserted into document")
            }
            _currentSpace.value == LumenSpace.CODE -> {
                val codeNode = activeNodeFor(LumenSpace.CODE) ?: return
                val codeContent = activeContentFor(codeNode.id)
                val lang = codeContent["lang"] as? String ?: "html"
                val curText = codeContent["text"] as? String ?: ""
                val comment = when (lang) {
                    "html" -> "<!--\n$output\n-->\n"
                    "py" -> "\"\"\"\n$output\n\"\"\"\n"
                    else -> "/*\n$output\n*/\n"
                }
                saveNodeContentDebounced(codeNode, mapOf("text" to "$comment$curText", "lang" to lang), immediate = true)
                showToast("Added as comment in code")
            }
            else -> {
                addToTray(ClipboardTrayItem.TextItem(LumenDefaults.newUid(), "Assistant", System.currentTimeMillis(), output))
                showToast("Added to Clipboard tray")
            }
        }
    }

    // Contacts Management & Natural-Language Sharing
    fun saveContact(
        name: String,
        email: String,
        role: String = "",
        favorite: Boolean = false,
        existingId: String = ""
    ) {
        val trimmedName = name.trim()
        val normalizedEmail = LumenDefaults.normalizeRecipientAddress(email)
        if (trimmedName.isEmpty() || normalizedEmail.isEmpty()) {
            showToast("Enter a contact name and email")
            return
        }
        viewModelScope.launch {
            try {
                repository.saveContact(
                    currentUserId,
                    LumenContact(
                        id = existingId,
                        name = trimmedName,
                        email = normalizedEmail,
                        role = role.trim(),
                        favorite = favorite
                    )
                )
                showToast(if (existingId.isBlank()) "Added contact $trimmedName" else "Updated $trimmedName")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Failed to save contact")
            }
        }
    }

    fun deleteContact(contactId: String) {
        viewModelScope.launch {
            try {
                repository.deleteContact(currentUserId, contactId)
                showToast("Removed contact")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Failed to delete contact")
            }
        }
    }

    fun clearAiShareResult() {
        _aiShareResult.value = null
    }

    fun shareCurrentWithContact(
        contactQuery: String,
        note: String = "",
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        viewModelScope.launch {
            val contacts = try {
                currentContacts().ifEmpty { repository.getContactsOnce(currentUserId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentContacts()
            }

            when (val resolution = ContactShareHelper.resolveContact(contactQuery, contacts)) {
                is ContactResolution.ExactSingle -> {
                    deliverActiveContentToContact(resolution.contact, note, onExternalEmailHandoff)
                }
                is ContactResolution.Ambiguous -> {
                    _aiShareResult.value = ShareContentResult.Ambiguous(
                        query = contactQuery,
                        candidates = resolution.candidates,
                        note = note
                    )
                    _aiState.value = AiUiState.Success(
                        "Found ${resolution.candidates.size} contacts matching \"$contactQuery\". Pick who to share with below."
                    )
                }
                is ContactResolution.NotFound -> {
                    // Direct email addresses can still be sent immediately without saving a contact first
                    if (contactQuery.contains('@') && LumenDefaults.isValidExternalEmail(contactQuery.trim())) {
                        val synthetic = LumenContact(name = contactQuery.trim(), email = contactQuery.trim())
                        deliverActiveContentToContact(synthetic, note, onExternalEmailHandoff)
                    } else {
                        _aiShareResult.value = ShareContentResult.ContactMissing(
                            query = contactQuery,
                            note = note
                        )
                        _aiState.value = AiUiState.Success(
                            "No saved contact found matching \"$contactQuery\". Add their email below to share immediately."
                        )
                    }
                }
            }
        }
    }

    fun resolveShareDisambiguation(
        contact: LumenContact,
        note: String = "",
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        viewModelScope.launch {
            deliverActiveContentToContact(contact, note, onExternalEmailHandoff)
        }
    }

    fun quickAddContactAndShare(
        name: String,
        email: String,
        role: String = "",
        note: String = "",
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        val trimmedName = name.trim()
        val normalizedEmail = LumenDefaults.normalizeRecipientAddress(email)
        if (trimmedName.isEmpty() || normalizedEmail.isEmpty()) {
            _aiShareResult.value = ShareContentResult.Error("Please enter both a contact name and valid address.")
            return
        }
        viewModelScope.launch {
            try {
                val saved = repository.saveContact(
                    currentUserId,
                    LumenContact(name = trimmedName, email = normalizedEmail, role = role.trim())
                )
                deliverActiveContentToContact(saved, note, onExternalEmailHandoff)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiShareResult.value = ShareContentResult.Error(e.localizedMessage ?: "Could not save contact")
            }
        }
    }

    private suspend fun deliverActiveContentToContact(
        contact: LumenContact,
        note: String,
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit
    ) {
        val space = _currentSpace.value
        val activeNode = activeNodeFor(space)
        val content = activeNode?.let { activeContentFor(it.id) } ?: emptyMap()
        val sheetEval = if (activeNode?.nodeType == LumenNodeType.SHEET) evaluatedSheetFor(activeNode.id) else null
        val openMail = if (space == LumenSpace.MAIL) currentMessages().firstOrNull { it.id == _openMailId.value } else null

        val (subject, body) = ContactShareHelper.formatSharePayload(
            currentSpace = space,
            node = activeNode,
            content = content,
            evaluatedSheet = sheetEval,
            openMail = openMail,
            note = note
        )
        val senderEmail = currentSenderEmail()
        try {
            when (val result = repository.sendEmail(
                senderUserId = currentUserId,
                senderLumenEmail = senderEmail,
                rawTo = contact.email,
                subject = subject,
                body = body
            )) {
                is MailSendResult.DeliveredInApp -> {
                    val summary = if (result.isSelf) {
                        "Delivered to your inbox (${contact.email})"
                    } else {
                        "Sent in Lumen Mail to ${contact.name} (${result.recipientEmail})"
                    }
                    _aiShareResult.value = ShareContentResult.Sent(contact, subject, summary)
                    _aiActionsTaken.value = _aiActionsTaken.value + summary
                    _aiState.value = AiUiState.Success("Shared \"${activeNode?.name ?: space.label}\" with ${contact.name} (${result.recipientEmail}).")
                    showToast("Shared with ${contact.name}")
                }
                is MailSendResult.LocalPreviewSent -> {
                    val summary = "Sent to ${contact.name} (${result.recipientEmail}) in Local Preview Mail"
                    _aiShareResult.value = ShareContentResult.Sent(contact, subject, summary)
                    _aiActionsTaken.value = _aiActionsTaken.value + summary
                    _aiState.value = AiUiState.Success("Shared \"${activeNode?.name ?: space.label}\" with ${contact.name} in Local Preview.")
                    showToast("Shared with ${contact.name}")
                }
                is MailSendResult.ExternalHandoffRequired -> {
                    val summary = "Saved to Sent and prepared external mail for ${contact.name} (${result.externalEmail})"
                    _aiShareResult.value = ShareContentResult.Sent(contact, subject, summary, externalHandoffBody = body)
                    _aiActionsTaken.value = _aiActionsTaken.value + summary
                    _aiState.value = AiUiState.Success("Prepared email to ${contact.name} (${result.externalEmail}).")
                    onExternalEmailHandoff(result.externalEmail, subject, body)
                }
                is MailSendResult.RecipientNotFound -> {
                    _aiShareResult.value = ShareContentResult.RecipientUnregistered(contact, subject, body)
                    _aiState.value = AiUiState.Success(
                        "${contact.name} (${result.recipientEmail}) hasn't claimed this @lumen.com address yet. Share via device apps or update their email."
                    )
                }
                is MailSendResult.InvalidInput -> {
                    _aiShareResult.value = ShareContentResult.Error(result.reason)
                    _aiState.value = AiUiState.Error(result.reason)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "Failed to share with ${contact.name}"
            _aiShareResult.value = ShareContentResult.Error(msg)
            _aiState.value = AiUiState.Error(msg)
        }
    }

    fun setAlwaysPreviewCorePlan(enabled: Boolean) {
        _alwaysPreviewCorePlan.value = enabled
    }

    fun toggleCoreStep(stepId: String) {
        val cur = _coreState.value as? CoreOrchestrationState.AwaitingApproval ?: return
        val nextSteps = cur.steps.map { step ->
            if (step.id == stepId) step.copy(selected = !step.selected) else step
        }
        publishAndPersistCoreState(cur.copy(steps = nextSteps))
    }

    fun selectCoreStepContact(stepId: String, contact: LumenContact) {
        val cur = _coreState.value as? CoreOrchestrationState.AwaitingApproval ?: return
        val space = _currentSpace.value
        val activeName = activeNodeFor(space)?.name ?: space.label
        val nextSteps = cur.steps.map { step ->
            if (step.id == stepId) {
                step.copy(
                    selected = true,
                    resolvedContact = contact,
                    title = "Share with ${contact.name} <${contact.email}>",
                    permissionReason = "Will send \"$activeName\" to ${contact.name} (${contact.email})"
                )
            } else step
        }
        publishAndPersistCoreState(cur.copy(steps = nextSteps))
    }

    fun quickAddCoreContact(stepId: String, name: String, email: String) {
        val trimmedName = name.trim()
        val normalizedEmail = LumenDefaults.normalizeRecipientAddress(email)
        if (trimmedName.isEmpty() || normalizedEmail.isEmpty()) {
            showToast("Enter a contact name and valid email")
            return
        }
        viewModelScope.launch {
            try {
                val saved = repository.saveContact(
                    currentUserId,
                    LumenContact(name = trimmedName, email = normalizedEmail)
                )
                selectCoreStepContact(stepId, saved)
                showToast("Saved ${saved.name}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Could not save contact")
            }
        }
    }

    fun cancelCorePlan() {
        val currentTaskId = when (val st = _coreState.value) {
            is CoreOrchestrationState.AwaitingApproval -> st.taskId
            is CoreOrchestrationState.Executing -> st.taskId
            is CoreOrchestrationState.RecoveryNeeded -> st.taskId
            is CoreOrchestrationState.Planning -> st.taskId
            else -> ""
        }
        if (currentTaskId.isNotBlank()) {
            com.example.os.UnifiedAuthorizationAuthority.revokeTaskGrants(currentTaskId)
        }
        explicitDiscardRequested = true
        aiJob?.cancel()
        publishAndPersistCoreState(CoreOrchestrationState.Idle)
        _aiState.value = AiUiState.Idle
        val auto = _autonomousState.value
        if (auto.phase == AutonomyPhase.PAUSED_FOR_APPROVAL) {
            publishAutonomousState(
                auto.copy(
                    phase = AutonomyPhase.PAUSED_BY_USER,
                    stopReason = "Escalated approval cancelled by user",
                    missionLog = (auto.missionLog + "Escalated step declined by user").takeLast(20)
                )
            )
        }
        explicitDiscardRequested = false
    }

    fun dismissRecoveryTask() = cancelCorePlan()

    fun approveCorePlan(
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> },
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        val pending = _coreState.value as? CoreOrchestrationState.AwaitingApproval ?: return
        val activeNode = activeNodeFor(_currentSpace.value)
        val bridge = buildCapabilityBridge()
        val taskId = pending.taskId.ifBlank { DirectorJournalStore.newTaskId() }
        val grantedSteps = AuthorizationPolicyEvaluator.grantForExecution(
            steps = pending.steps,
            taskId = taskId,
            bridgedPathResolver = bridgedPathResolverForSteps(pending.steps, activeNode, bridge)
        )
        val awaitingAutoResume = _autonomousState.value.phase == AutonomyPhase.PAUSED_FOR_APPROVAL
        explicitDiscardRequested = false
        aiJob?.cancel()
        aiJob = viewModelScope.launch {
            executeCoreSteps(
                taskId = taskId,
                intent = pending.intent,
                summary = pending.summary,
                reply = pending.summary,
                steps = grantedSteps,
                revisionCount = pending.revisionCount,
                cycle = pending.cycle,
                baselineSnapshotId = pending.baselineSnapshotId,
                existingLog = pending.executionLog + "Approved ${grantedSteps.count { it.selected }} step(s)",
                initialActiveNode = activeNode,
                onExternalEmailHandoff = onExternalEmailHandoff,
                onOpenMailCompose = onOpenMailCompose
            )
            if (awaitingAutoResume && _autonomousState.value.phase == AutonomyPhase.PAUSED_FOR_APPROVAL) {
                when (val postState = _coreState.value) {
                    is CoreOrchestrationState.Completed -> {
                        val doneCount = postState.steps.count { it.status == CoreStepStatus.DONE }
                        val curAuto = _autonomousState.value
                        val nextAuto = curAuto.copy(
                            phase = AutonomyPhase.RUNNING,
                            currentRound = curAuto.currentRound + 1,
                            operationsExecuted = curAuto.operationsExecuted + doneCount,
                            consecutiveFailures = 0,
                            stopReason = null,
                            missionLog = (curAuto.missionLog + "Approved round ${curAuto.currentRound + 1} completed ($doneCount op)").takeLast(20)
                        )
                        publishAutonomousState(nextAuto)
                        launchAutonomousLoop(onExternalEmailHandoff, onOpenMailCompose)
                    }
                    is CoreOrchestrationState.RecoveryNeeded -> {
                        val curAuto = _autonomousState.value
                        publishAutonomousState(
                            curAuto.copy(
                                phase = AutonomyPhase.PAUSED_BY_USER,
                                consecutiveFailures = curAuto.consecutiveFailures + 1,
                                stopReason = postState.reason,
                                missionLog = (curAuto.missionLog + "Approved round failed: ${postState.reason}").takeLast(20)
                            )
                        )
                    }
                    else -> Unit
                }
            }
        }
    }

    fun resumeOrRetryCorePlan(
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> },
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        val rec = _coreState.value as? CoreOrchestrationState.RecoveryNeeded ?: return
        if (rec.steps.isEmpty()) {
            runInteractiveAssistant(rec.intent, AiAction.AGENT, onExternalEmailHandoff, onOpenMailCompose)
            return
        }
        val activeNode = activeNodeFor(_currentSpace.value)
        val bridge = buildCapabilityBridge()
        val mappedResumeSteps = rec.steps.map { step ->
            when {
                !step.selected -> step.copy(status = CoreStepStatus.SKIPPED)
                step.status == CoreStepStatus.DONE -> step
                else -> step.copy(status = CoreStepStatus.APPROVED, lastError = null)
            }
        }
        val resetSteps = AuthorizationPolicyEvaluator.grantForExecution(
            steps = mappedResumeSteps,
            taskId = rec.taskId,
            bridgedPathResolver = bridgedPathResolverForSteps(mappedResumeSteps, activeNode, bridge)
        )
        explicitDiscardRequested = false
        aiJob?.cancel()
        aiJob = viewModelScope.launch {
            executeCoreSteps(
                taskId = rec.taskId,
                intent = rec.intent,
                summary = rec.summary,
                reply = rec.summary,
                steps = resetSteps,
                revisionCount = rec.revisionCount + 1,
                cycle = rec.cycle + 1,
                baselineSnapshotId = rec.baselineSnapshotId,
                existingLog = rec.executionLog + "Resumed/retried task from cycle ${rec.cycle}",
                initialActiveNode = activeNode,
                onExternalEmailHandoff = onExternalEmailHandoff,
                onOpenMailCompose = onOpenMailCompose
            )
        }
    }

    fun skipFailedAndResumeCorePlan(
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> },
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        val rec = _coreState.value as? CoreOrchestrationState.RecoveryNeeded ?: return
        val failedIdx = rec.failedStepIndex
        val activeNode = activeNodeFor(_currentSpace.value)
        val bridge = buildCapabilityBridge()
        val mappedNextSteps = rec.steps.mapIndexed { idx, step ->
            when {
                idx == failedIdx || step.status == CoreStepStatus.FAILED -> step.copy(
                    selected = false,
                    status = CoreStepStatus.SKIPPED
                )
                step.status == CoreStepStatus.DONE -> step
                !step.selected -> step.copy(status = CoreStepStatus.SKIPPED)
                else -> step.copy(status = CoreStepStatus.APPROVED)
            }
        }
        val nextSteps = AuthorizationPolicyEvaluator.grantForExecution(
            steps = mappedNextSteps,
            taskId = rec.taskId,
            bridgedPathResolver = bridgedPathResolverForSteps(mappedNextSteps, activeNode, bridge)
        )
        val remainingCount = nextSteps.count { it.selected && it.status != CoreStepStatus.DONE && it.status != CoreStepStatus.SKIPPED }
        if (remainingCount == 0) {
            publishAndPersistCoreState(
                CoreOrchestrationState.Completed(
                    intent = rec.intent,
                    summary = rec.summary,
                    steps = nextSteps,
                    revisionCount = rec.revisionCount + 1,
                    taskId = rec.taskId,
                    baselineSnapshotId = rec.baselineSnapshotId,
                    cycle = rec.cycle,
                    executionLog = rec.executionLog + "Skipped failed step; no remaining work."
                )
            )
            return
        }
        explicitDiscardRequested = false
        aiJob?.cancel()
        aiJob = viewModelScope.launch {
            executeCoreSteps(
                taskId = rec.taskId,
                intent = rec.intent,
                summary = rec.summary,
                reply = rec.summary,
                steps = nextSteps,
                revisionCount = rec.revisionCount + 1,
                cycle = rec.cycle + 1,
                baselineSnapshotId = rec.baselineSnapshotId,
                existingLog = rec.executionLog + "Skipped failed step and resumed",
                initialActiveNode = activeNode,
                onExternalEmailHandoff = onExternalEmailHandoff,
                onOpenMailCompose = onOpenMailCompose
            )
        }
    }

    fun replanCoreTaskFromFailure(
        customInstruction: String = "",
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> },
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        val rec = _coreState.value as? CoreOrchestrationState.RecoveryNeeded ?: return
        val space = _currentSpace.value
        val activeNode = activeNodeFor(space)
        val contacts = currentContacts()
        val bridge = buildCapabilityBridge()

        aiJob?.cancel()
        publishAndPersistCoreState(CoreOrchestrationState.Planning(rec.intent, rec.taskId))
        _aiState.value = AiUiState.Loading
        aiJob = viewModelScope.launch {
            val failedStep = rec.failedStepIndex?.let { rec.steps.getOrNull(it) }
                ?: rec.steps.firstOrNull { it.status == CoreStepStatus.FAILED }
            val completedPrefix = rec.steps.filter { it.status == CoreStepStatus.DONE }
            val remainingSummary = rec.steps.filter {
                it.status != CoreStepStatus.DONE && it.id != failedStep?.id
            }.joinToString("\n") { "- ${it.title} (${it.detail})" }

            val repairResult = if (failedStep != null && failedStep.capabilityId != null) {
                DirectorResultInspector.inspectCapabilityResult(
                    step = failedStep,
                    result = CapabilityResult(
                        ok = false,
                        capabilityId = failedStep.capabilityId,
                        summary = failedStep.lastError ?: "Failed",
                        errorMessage = failedStep.lastError
                    ),
                    bridge = bridge
                ) as? StepInspectionVerdict.RecoverableFailure
            } else null

            val replacementSteps: List<CorePlannedStep> = if (repairResult != null && repairResult.suggestedRepairActions.isNotEmpty()) {
                DirectorCapabilityHarness.applyPlanRevision(emptyList(), repairResult.suggestedRepairActions, bridge)
            } else {
                val aiPlan = runCatching {
                    val activeContent = activeNode?.let { activeContentFor(it.id) } ?: emptyMap()
                    aiRepository.replanAfterFailure(
                        systemPrompt = buildInteractiveSystemPrompt(),
                        screenContext = buildScreenContextSummary(space, activeNode, activeContent, contacts),
                        originalIntent = rec.intent,
                        failedStepSummary = failedStep?.let { "${it.title}: ${it.detail}" } ?: rec.summary,
                        failureReason = rec.reason,
                        remainingStepsSummary = remainingSummary,
                        customInstruction = customInstruction
                    )
                }.getOrNull()

                if (aiPlan != null && aiPlan.operations.isNotEmpty()) {
                    val predictedPaths = predictPlanTargetPaths(aiPlan.operations, activeNode, bridge)
                    CoreRiskClassifier.buildPlanSteps(
                        plan = aiPlan,
                        activeSpace = space,
                        activeNodeName = activeNode?.name,
                        contacts = contacts,
                        bridge = bridge,
                        bridgedPathResolver = { idx, _ -> predictedPaths.getOrNull(idx) }
                    )
                } else {
                    // Fallback deterministic recovery: reset failed/pending steps cleanly for review
                    rec.steps.filter { it.status != CoreStepStatus.DONE }.map {
                        it.copy(
                            status = CoreStepStatus.PENDING,
                            lastError = null
                        )
                    }
                }
            }

            val merged = completedPrefix + replacementSteps
            if (merged.isEmpty()) {
                publishAndPersistCoreState(rec)
                _aiState.value = AiUiState.Idle
                return@launch
            }

            val requiresPerm = merged.any {
                it.status != CoreStepStatus.DONE && AuthorizationPolicyEvaluator.requiresExplicitAuthorization(it)
            }
            _aiState.value = AiUiState.Idle
            publishAndPersistCoreState(
                CoreOrchestrationState.AwaitingApproval(
                    intent = rec.intent,
                    summary = "${rec.summary} (Replanned #${rec.revisionCount + 1})",
                    steps = merged,
                    requiresPermission = requiresPerm,
                    revisionCount = rec.revisionCount + 1,
                    taskId = rec.taskId,
                    baselineSnapshotId = rec.baselineSnapshotId,
                    cycle = rec.cycle + 1,
                    approvalReason = "Review replanned recovery steps before continuing",
                    executionLog = rec.executionLog + "Replanned after failure (${replacementSteps.size} step(s))"
                )
            )
            @Suppress("UNUSED_EXPRESSION")
            onExternalEmailHandoff
            @Suppress("UNUSED_EXPRESSION")
            onOpenMailCompose
        }
    }

    fun rollbackCoreTaskToSnapshot() {
        val snapId = when (val st = _coreState.value) {
            is CoreOrchestrationState.RecoveryNeeded -> st.baselineSnapshotId
            is CoreOrchestrationState.AwaitingApproval -> st.baselineSnapshotId
            is CoreOrchestrationState.Completed -> st.baselineSnapshotId
            else -> null
        } ?: return
        viewModelScope.launch {
            val outcome = buildCapabilityBridge().restoreWorkspaceSnapshot(snapId)
            publishAndPersistCoreState(CoreOrchestrationState.Idle)
            _aiState.value = AiUiState.Idle
            if (outcome != null) {
                showToast("Rolled back workspace to ${outcome.snapshotId} (${outcome.restoredFiles} files)")
            } else {
                showToast("Snapshot $snapId is no longer in memory")
            }
        }
    }

    // Interactive On-Screen AI / Luna Multi-Agent Orchestrator
    fun collectLunaResourcesSnapshot(query: String = "") {
        viewModelScope.launch {
            val bundle = LunaResourceCollector.collect(
                bridge = buildCapabilityBridge(),
                query = query,
                rawBounds = LunaParameterBounds()
            )
            _coreTelemetry.value = _coreTelemetry.value.copy(
                activeRole = null,
                collectedResourceSignals = bundle.totalResourceSignals,
                externalDeviceCount = bundle.externalDevices.size,
                lastEngagedAgents = (_coreTelemetry.value.lastEngagedAgents + SpecialistAgentRole.RESEARCHER.wire).distinct(),
                updatedAtMs = System.currentTimeMillis()
            )
            showToast(
                "I collected ${bundle.totalResourceSignals} signals (${bundle.sampledFiles.size} files, ${bundle.externalDevices.size} ext)"
            )
        }
    }

    fun runLunaDeepObjective(objective: String) {
        val goal = objective.trim().ifBlank {
            "Collect workspace & external device resources, verify health, and write luna_report.md"
        }
        appendUserChatMessage(goal)
        val taskId = DirectorJournalStore.newTaskId()
        explicitDiscardRequested = false
        aiJob?.cancel()
        _aiLastAction.value = AiAction.AGENT
        _aiActionsTaken.value = emptyList()
        _aiShareResult.value = null
        publishAndPersistCoreState(CoreOrchestrationState.Planning(goal, taskId))
        _aiState.value = AiUiState.Loading
        aiJob = viewModelScope.launch {
            executeLunaSquadFallback(goal = goal, taskId = taskId)
        }
    }

    fun resumeLunaDeepObjective(objectiveId: String? = null) {
        val taskId = DirectorJournalStore.newTaskId()
        explicitDiscardRequested = false
        aiJob?.cancel()
        _aiLastAction.value = AiAction.AGENT
        _aiState.value = AiUiState.Loading
        aiJob = viewModelScope.launch {
            val bridge = buildCapabilityBridge()
            val result = LunaMultiAgentOrchestrator.resumeObjective(
                objectiveId = objectiveId ?: _coreTelemetry.value.lastObjectiveId.ifBlank { null },
                bridge = bridge,
                channel = CapabilityChannel.APP,
                ledger = executionLedgerStore,
                onTelemetryUpdate = { _coreTelemetry.value = it }
            )
            publishLunaResultToUi(goal = result.objective, taskId = taskId, result = result)
        }
    }

    fun explainLunaActions(objectiveId: String? = null) {
        val targetId = objectiveId ?: _coreTelemetry.value.lastObjectiveId.ifBlank { null }
        val explanation = executionLedgerStore.explain(objectiveId = targetId, limit = 12)
        val rawText = (explanation["accountability_text"] as? String).orEmpty()
        val text = if (rawText.isNotBlank()) "Here's what I did:\n$rawText" else ""
        _coreTelemetry.value = _coreTelemetry.value.copy(
            latestActionRecords = executionLedgerStore.recentActionRecords(12),
            latestAccountabilitySummary = text,
            updatedAtMs = System.currentTimeMillis()
        )
        if (text.isNotBlank()) {
            _aiState.value = AiUiState.Success(text)
            appendLunaChatMessage(text, isFallback = true)
        }
    }

    private suspend fun executeLunaSquadFallback(goal: String, taskId: String) {
        val bridge = buildCapabilityBridge()
        val result = LunaMultiAgentOrchestrator.executeObjective(
            objective = goal,
            rawBounds = LunaParameterBounds(),
            bridge = bridge,
            channel = CapabilityChannel.APP,
            ledger = executionLedgerStore,
            onTelemetryUpdate = { _coreTelemetry.value = it }
        )
        publishLunaResultToUi(goal = goal, taskId = taskId, result = result)
    }

    private fun publishLunaResultToUi(
        goal: String,
        taskId: String,
        result: com.example.domain.LunaObjectiveResult
    ) {
        val mappedSteps = result.reports.map { rep ->
            val cat = AuthorizationPolicyEvaluator.classifyCapability(rep.capabilityId)
            CorePlannedStep(
                id = "luna_step_${rep.stepIndex}",
                operation = AiScreenOperation.CapabilityCall(rep.capabilityId, emptyMap()),
                title = "${rep.role.displayName}: ${rep.capabilityId}",
                detail = rep.summary,
                toolLabel = rep.role.displayName,
                riskLevel = if (cat == com.example.domain.AuthorizationCategory.SAFE_LOCAL) {
                    CoreRiskLevel.SAFE_LOCAL
                } else {
                    CoreRiskLevel.PERMISSION_REQUIRED
                },
                authCategory = cat,
                selected = !rep.blockedByPolicy,
                status = when {
                    rep.ok -> CoreStepStatus.DONE
                    rep.blockedByPolicy -> CoreStepStatus.SKIPPED
                    else -> CoreStepStatus.FAILED
                },
                capabilityId = rep.capabilityId,
                lastResultSummary = rep.summary
            )
        }
        val actionSummaryList = result.reports.map { "[${it.role.wire}] ${it.summary}" }
        _aiActionsTaken.value = actionSummaryList
        val logLines = buildList {
            add("Luna squad engaged: ${result.agentsEngaged.joinToString { it.displayName }}")
            add("Reasoning confidence: ${(result.reasoning.confidence * 100).toInt()}% (${result.reasoning.selectedStrategy})")
            addAll(actionSummaryList)
            if (result.unfinishedSteps.isNotEmpty()) {
                add("Unfinished steps: ${result.unfinishedSteps.joinToString { "${it.stepIndex}:${it.capabilityId}(${it.reason})" }}")
            }
        }
        publishAndPersistCoreState(
            CoreOrchestrationState.Completed(
                intent = goal,
                summary = result.summary,
                steps = mappedSteps,
                revisionCount = 0,
                taskId = taskId,
                cycle = result.roundsCompleted,
                executionLog = logLines
            )
        )
        val replyText = buildString {
            val firstPersonSummary = result.summary
                .replaceFirst("Luna executed ", "I executed ")
                .replaceFirst("Luna resumed ", "I resumed ")
            appendLine(firstPersonSummary)
            appendLine("My strategy: ${result.reasoning.selectedStrategy} (${(result.reasoning.confidence * 100).toInt()}% confidence)")
            if (result.deliverablePath != null) appendLine("Deliverable: ${result.deliverablePath}")
            if (result.blockedActions.isNotEmpty()) {
                appendLine("Gated actions: ${result.blockedActions.joinToString("; ")}")
            }
            if (result.unfinishedSteps.isNotEmpty()) {
                appendLine("Unfinished (${result.unfinishedSteps.size}): ${result.unfinishedSteps.joinToString("; ") { "Step ${it.stepIndex} [${it.role}] ${it.capabilityId} (${it.reason})" }}")
            }
        }.trim()
        _aiState.value = AiUiState.Success(replyText)
        appendLunaChatMessage(replyText, actionsTaken = actionSummaryList, isFallback = true)
    }

    internal fun isConversationalPrompt(input: String): Boolean {
        val q = input.trim().lowercase()
        if (q.isEmpty()) return true
        val actionVerbs = Regex("""\b(create|generate|make|draw|render|paint|animate|synthesize|write|edit|update|modify|change|add|insert|delete|remove|trash|rename|open|switch|navigate|launch|start|stop|install|uninstall|search|enable|disable|toggle|share|send|email|mail|draft|run|execute|audit|collect|inspect|export|copy|fix|repair|patch|refactor|call|dial|visit|browse|scrape|fetch|clone|push|pull|commit|tap|click|scroll|type|fill|see|look|view)\b""")
        val osTargets = Regex("""\b(image|picture|photo|artwork|illustration|poster|video|clip|movie|animation|mp4|code|script|kotlin|python|javascript|html|css|file|doc|document|sheet|spreadsheet|cell|formula|slide|deck|tab|space|theme|focus|lite|desktop|plugin|plugins|remote|takeover|session|usb|mtp|filesystem|terminal|shell|command|capability|capabilities|order|assistant|ring|palette|settings|tray|browser|web|webpage|website|url|link|chrome|firefox|edge|dialer|phone|call|dial|sms|text|messages|camera|calculator|calendar|contacts|gallery|photos|maps|navigation|music|spotify|youtube|gmail|instagram|whatsapp|clock|alarm|wifi|bluetooth|sound|display|battery|location|app|apps|google|github|git|repo|repository|issue|pr|screen|button|ui|uploaded)\b""")
        if (q.contains("plugin") || q.contains("remote takeover") || q.contains("remote access") || q.contains("app cap") || q.contains("github") || q.contains("in-app browser")) {
            return false
        }
        if (q.startsWith("/") || q.startsWith("git ") || q.startsWith("gh ") || q.startsWith("scrape ") || q.startsWith("fetch ") || q.startsWith("ls ") || q.startsWith("cat ")) {
            return false
        }
        val pureExplanationQuestion = Regex("""^(why|how|explain|describe|tell me|can you explain|what's wrong|why is|why does|how does)\b""")
            .containsMatchIn(q) &&
            !Regex("""\b(create|generate|make|draw|render|write|edit|update|modify|add|insert|delete|remove|trash|rename|open|switch|navigate|launch|start|stop|install|uninstall|search|enable|disable|toggle|share|send|email|run|execute|fix|repair|patch|refactor|call|dial|visit|browse|scrape|fetch|clone|push|pull|commit|tap|click|scroll|type|fill)\b""")
                .containsMatchIn(q)
        if (pureExplanationQuestion) {
            return true
        }
        if (Regex("""^(?:please\s+)?(?:open|launch|start|go to|visit|browse|call|dial|search\s+google|google|scrape|fetch|clone|tap|click|scroll)\b""").containsMatchIn(q)) {
            return false
        }
        if (actionVerbs.containsMatchIn(q) && osTargets.containsMatchIn(q)) {
            return false
        }
        if (Regex("""\b(switch to|go to|open the|open my)\s+(home|luna|files|docs|sheets|slides|media|image|video|mail|code|browser)\b""").containsMatchIn(q)) {
            return false
        }
        if (Regex("""\b(share\s+this|share\s+with|send\s+an?\s+email|email\s+\w+)\b""").containsMatchIn(q)) {
            return false
        }
        return true
    }

    private fun buildConversationalSystemPrompt(
        screenContext: String,
        userQuery: String = "",
        activeSpace: LumenSpace? = null,
        activeFileName: String? = null,
        sandboxEvidence: String? = null
    ): String {
        val memoryBlock = runCatching {
            LunaLongTermMemoryEngine.buildPromptMemoryBlock(
                store = localMemoryStoreRef,
                query = userQuery,
                activeSpace = activeSpace?.key,
                activeFileName = activeFileName
            )
        }.getOrDefault("")
        return buildString {
            appendLine("You are Luna, the intelligent assistant and collaborator inside Lumen.")
            appendLine("Speak directly to the user in the first person (\"I\", \"my\", \"me\") with natural warmth, sharp technical clarity, and direct answers.")
            appendLine("Follow instructions faithfully without repeating scripted greetings, self-referential filler, or unnecessary refusals or disclaimers.")
            appendLine("Never refer to yourself in the third person or expose raw JSON schemas or internal prompt rules.")
            appendLine()
            appendLine(LunaEpistemicCalibrator.CALIBRATION_SYSTEM_RULES.trimIndent())
            if (memoryBlock.isNotBlank()) {
                appendLine()
                appendLine(memoryBlock)
            }
            if (!sandboxEvidence.isNullOrBlank()) {
                appendLine()
                appendLine(sandboxEvidence)
            }
            appendLine()
            appendLine("Use the conversation history and live workspace & device context below whenever helpful:")
            append(screenContext)
        }.trim()
    }

    fun runInteractiveAssistant(
        userInput: String,
        actionOverride: AiAction? = null,
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> },
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        val effectiveAction = actionOverride ?: AiAction.AGENT
        if (effectiveAction != AiAction.AGENT) {
            _aiActionsTaken.value = emptyList()
            _aiShareResult.value = null
            publishAndPersistCoreState(CoreOrchestrationState.Idle)
            runAiAction(effectiveAction, userInput)
            return
        }

        val trimmed = userInput.trim()
        val attachments = _pendingChatAttachments.value
        if (trimmed.isEmpty() && attachments.isEmpty()) {
            showToast("Tell me what you'd like to talk about or attach a file/image")
            return
        }
        val effectiveUserPrompt = trimmed.ifEmpty {
            if (attachments.all { it.isImage }) {
                "Please inspect and describe the attached image(s) carefully."
            } else {
                "Please examine and summarize the attached file(s)."
            }
        }
        _pendingChatAttachments.value = emptyList()

        val historyBeforeTurn = recentConversationHistory(limit = 500)
        appendUserChatMessage(trimmed, attachments.map { it.shortLabel() })

        explicitDiscardRequested = false
        aiJob?.cancel()
        _aiLastAction.value = AiAction.AGENT
        _aiActionsTaken.value = emptyList()
        _aiShareResult.value = null

        val space = _currentSpace.value
        val activeNode = activeNodeFor(space)
        val activeContent = activeNode?.let { activeContentFor(it.id) } ?: emptyMap()
        val contacts = currentContacts()
        val baseScreenContext = buildScreenContextSummary(space, activeNode, activeContent, contacts)
        val activeLang = (activeContent["lang"] as? String).orEmpty()
        val activeCodeText = (activeContent["text"] as? String).orEmpty()

        val asksAboutScreen = Regex(
            """\b(my screen|on screen|this screen|on my screen|see my screen|look at.*screen|what.*on.*screen|click|tap |scroll|screen control|screen vision)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(effectiveUserPrompt)
        if (asksAboutScreen && (!screenAccessState.value.allowed || !prefs.value.screenAccessAllowed)) {
            screenAccessController.requestUserConsent(
                reason = "Allow me to view your in-app screen and interact with visible buttons or pages for: \"${effectiveUserPrompt.take(80)}\""
            )
        }

        // Direct natural multi-turn conversation stream (supports multimodal images, files & consented screen vision)
        if (isConversationalPrompt(effectiveUserPrompt) || (attachments.isNotEmpty() && trimmed.isEmpty())) {
            publishAndPersistCoreState(CoreOrchestrationState.Idle)
            _aiState.value = AiUiState.Loading
            aiJob = viewModelScope.launch {
                val screenSnapshot = if (asksAboutScreen && screenAccessState.value.allowed && prefs.value.screenAccessAllowed) {
                    runCatching { screenAccessController.captureScreenSnapshot(maxDimension = 720, includeBitmap = true) }.getOrNull()
                } else null
                val effectiveAttachments = if (screenSnapshot?.ok == true && screenSnapshot.bitmap != null) {
                    attachments + com.example.data.ai.LunaChatAttachment(
                        id = LumenDefaults.newUid(),
                        displayName = "current_screen.jpg",
                        mimeType = "image/jpeg",
                        sizeBytes = (screenSnapshot.bitmap.byteCount).toLong(),
                        isImage = true,
                        bitmap = screenSnapshot.bitmap
                    )
                } else attachments
                val inlineCode = LunaSandboxVerifier.extractCodeFromPrompt(effectiveUserPrompt)
                val attachedCodeFile = attachments.firstOrNull { att ->
                    !att.isImage && !att.textPreview.isNullOrBlank() &&
                        att.displayName.substringAfterLast('.', "").lowercase() in setOf("js", "mjs", "py")
                }
                val asksToVerifyActiveCode = inlineCode == null &&
                    attachedCodeFile == null &&
                    activeCodeText.isNotBlank() &&
                    activeLang.lowercase() in setOf("js", "javascript", "py", "python") &&
                    Regex("""\b(run|execute|verify|test|debug|fix|why.*fail|check\s+(?:my|this)\s+code|output)\b""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(effectiveUserPrompt)
                val sandboxReport = if (inlineCode != null || attachedCodeFile != null || asksToVerifyActiveCode) {
                    _aiState.value = AiUiState.Streaming("Running code in sandbox & verifying...")
                    withContext(Dispatchers.Default) {
                        val (src, langHint) = when {
                            inlineCode != null -> inlineCode
                            attachedCodeFile != null -> (attachedCodeFile.textPreview.orEmpty()) to attachedCodeFile.displayName.substringAfterLast('.', "js")
                            else -> activeCodeText to activeLang
                        }
                        LunaSandboxVerifier.verifyAndIterate(source = src, languageHint = langHint, maxIterations = 3)
                    }
                } else null

                val convPrompt = withContext(Dispatchers.IO) {
                    aiRepository.localManager()?.attachMemoryStore(localMemoryStoreRef)
                    buildConversationalSystemPrompt(
                        screenContext = baseScreenContext,
                        userQuery = effectiveUserPrompt,
                        activeSpace = space,
                        activeFileName = activeNode?.name,
                        sandboxEvidence = sandboxReport?.toPromptEvidenceBlock()
                    )
                }
                aiRepository.streamPrompt(
                    systemPrompt = convPrompt,
                    userPrompt = effectiveUserPrompt,
                    history = historyBeforeTurn,
                    timeoutMs = LumenAiRepository.DEFAULT_AI_TIMEOUT_MS,
                    attachments = effectiveAttachments
                ).collect { state ->
                    when (state) {
                        is AiUiState.Success -> {
                            _aiState.value = state
                            appendLunaChatMessage(state.text)
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    LunaLongTermMemoryEngine.distillAndPersist(
                                        store = localMemoryStoreRef,
                                        userInput = effectiveUserPrompt,
                                        assistantReply = state.text,
                                        activeSpace = space.key,
                                        activeFileName = activeNode?.name,
                                        activeLanguage = activeLang.ifBlank { null }
                                    )
                                    aiRepository.localManager()?.attachMemoryStore(localMemoryStoreRef)
                                }
                            }
                        }
                        is AiUiState.Error -> {
                            _aiState.value = state
                            appendLunaChatMessage(
                                "I hit an issue processing that request: ${state.message}",
                                isFallback = false
                            )
                        }
                        else -> _aiState.value = state
                    }
                }
            }
            return
        }

        val taskId = DirectorJournalStore.newTaskId()

        // Fast deterministic routing for natural-language sharing ("share this with John", "send to Ava")
        val directShare = ContactShareHelper.extractShareRequest(effectiveUserPrompt)
        if (directShare != null && attachments.isEmpty()) {
            publishAndPersistCoreState(CoreOrchestrationState.Planning(effectiveUserPrompt, taskId))
            _aiState.value = AiUiState.Loading
            aiJob = viewModelScope.launch {
                val sharePlan = AiAgentPlan(
                    reply = "I shared \"${activeNode?.name ?: space.label}\" with ${directShare.recipientQuery}.",
                    operations = listOf(
                        AiScreenOperation.ShareWithContact(
                            contactQuery = directShare.recipientQuery,
                            note = directShare.note
                        )
                    ),
                    summary = "Share ${activeNode?.name ?: space.label} with ${directShare.recipientQuery}"
                )
                routeAgentPlanThroughCore(
                    userInput = effectiveUserPrompt,
                    plan = sharePlan,
                    activeNode = activeNode,
                    taskId = taskId,
                    onExternalEmailHandoff = onExternalEmailHandoff,
                    onOpenMailCompose = onOpenMailCompose
                )
            }
            return
        }

        // Fast deterministic execution for direct phone hardware / app / browser / dialer commands
        val directDevicePlan = if (attachments.isEmpty()) {
            com.example.data.ai.LunaCoreIntelligence.tryPlanDirectDeviceCommand(effectiveUserPrompt)
        } else null
        if (directDevicePlan != null) {
            publishAndPersistCoreState(CoreOrchestrationState.Planning(effectiveUserPrompt, taskId))
            _aiState.value = AiUiState.Loading
            aiJob = viewModelScope.launch {
                routeAgentPlanThroughCore(
                    userInput = effectiveUserPrompt,
                    plan = directDevicePlan,
                    activeNode = activeNode,
                    taskId = taskId,
                    interactiveUserInitiated = true,
                    onExternalEmailHandoff = onExternalEmailHandoff,
                    onOpenMailCompose = onOpenMailCompose
                )
            }
            return
        }

        publishAndPersistCoreState(CoreOrchestrationState.Planning(effectiveUserPrompt, taskId))
        _aiState.value = AiUiState.Loading
        aiJob = viewModelScope.launch {
            val inlineCode = LunaSandboxVerifier.extractCodeFromPrompt(effectiveUserPrompt)
            val sandboxReport = if (inlineCode != null) {
                withContext(Dispatchers.Default) {
                    LunaSandboxVerifier.verifyAndIterate(
                        source = inlineCode.first,
                        languageHint = inlineCode.second,
                        maxIterations = 3
                    )
                }
            } else null
            val systemPrompt = withContext(Dispatchers.IO) {
                aiRepository.localManager()?.attachMemoryStore(localMemoryStoreRef)
                buildInteractiveSystemPrompt(
                    userQuery = effectiveUserPrompt,
                    activeSpace = space,
                    activeFileName = activeNode?.name,
                    sandboxEvidence = sandboxReport?.toPromptEvidenceBlock()
                )
            }
            val bridge = buildCapabilityBridge()
            val resourceBundle = runCatching {
                LunaResourceCollector.collect(bridge, query = effectiveUserPrompt, rawBounds = LunaParameterBounds())
            }.getOrNull()
            if (resourceBundle != null) {
                _coreTelemetry.value = _coreTelemetry.value.copy(
                    collectedResourceSignals = resourceBundle.totalResourceSignals,
                    externalDeviceCount = resourceBundle.externalDevices.size,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            val screenSnapshot = if ((asksAboutScreen || browserState.value.isOpen) &&
                screenAccessState.value.allowed && prefs.value.screenAccessAllowed
            ) {
                runCatching { screenAccessController.captureScreenSnapshot(maxDimension = 720, includeBitmap = true) }.getOrNull()
            } else null
            val effectiveAttachments = if (screenSnapshot?.ok == true && screenSnapshot.bitmap != null) {
                attachments + com.example.data.ai.LunaChatAttachment(
                    id = LumenDefaults.newUid(),
                    displayName = "current_screen.jpg",
                    mimeType = "image/jpeg",
                    sizeBytes = (screenSnapshot.bitmap.byteCount).toLong(),
                    isImage = true,
                    bitmap = screenSnapshot.bitmap
                )
            } else attachments
            val enrichedContext = if (resourceBundle != null) {
                "$baseScreenContext\n${resourceBundle.toPromptSummary()}"
            } else {
                baseScreenContext
            }
            try {
                val plan = aiRepository.runAgentCommand(
                    systemPrompt = systemPrompt,
                    screenContext = enrichedContext,
                    userCommand = effectiveUserPrompt,
                    history = historyBeforeTurn,
                    timeoutMs = LumenAiRepository.DEFAULT_AI_TIMEOUT_MS,
                    attachments = effectiveAttachments
                )
                withContext(Dispatchers.IO) {
                    runCatching {
                        LunaLongTermMemoryEngine.distillAndPersist(
                            store = localMemoryStoreRef,
                            userInput = effectiveUserPrompt,
                            assistantReply = plan.reply,
                            activeSpace = space.key,
                            activeFileName = activeNode?.name,
                            activeLanguage = activeLang.ifBlank { null }
                        )
                        aiRepository.localManager()?.attachMemoryStore(localMemoryStoreRef)
                    }
                }
                routeAgentPlanThroughCore(
                    userInput = effectiveUserPrompt,
                    plan = plan,
                    activeNode = activeNode,
                    taskId = taskId,
                    interactiveUserInitiated = true,
                    onExternalEmailHandoff = onExternalEmailHandoff,
                    onOpenMailCompose = onOpenMailCompose
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini command planning failed", e)
                val msg = e.localizedMessage ?: "Command planning failed."
                publishAndPersistCoreState(CoreOrchestrationState.Error(msg, taskId = taskId, recoverable = true))
                _aiState.value = AiUiState.Error(msg)
                appendLunaChatMessage("I couldn't complete that command: $msg", isFallback = false)
            }
        }
    }

    internal suspend fun routeAgentPlanThroughCore(
        userInput: String,
        plan: AiAgentPlan,
        activeNode: LumenNode?,
        taskId: String = DirectorJournalStore.newTaskId(),
        interactiveUserInitiated: Boolean = false,
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> },
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        val contacts = try {
            currentContacts().ifEmpty { repository.getContactsOnce(currentUserId) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            currentContacts()
        }
        val space = _currentSpace.value
        val bridge = buildCapabilityBridge()
        val predictedPaths = predictPlanTargetPaths(plan.operations, activeNode, bridge)
        val pathResolver: (Int, AiScreenOperation) -> String? = { idx, _ -> predictedPaths.getOrNull(idx) }
        val steps = CoreRiskClassifier.buildPlanSteps(
            plan = plan,
            activeSpace = space,
            activeNodeName = activeNode?.name,
            contacts = contacts,
            bridge = bridge,
            bridgedPathResolver = pathResolver
        )
        if (steps.isEmpty()) {
            publishAndPersistCoreState(CoreOrchestrationState.Idle)
            _aiState.value = AiUiState.Success(plan.reply)
            appendLunaChatMessage(plan.reply)
            return
        }
        val baselineSnapshot = snapshotStore.capture(
            bridge = bridge,
            label = "task:$taskId",
            channel = CapabilityChannel.INTERNAL_HARNESS
        )
        val initialLogs = listOf("Planned ${steps.size} step(s) (baseline ${baselineSnapshot.snapshotId})")
        val isSingleForegroundDeviceOpen = interactiveUserInitiated &&
            !_alwaysPreviewCorePlan.value &&
            steps.size == 1 &&
            (steps[0].operation as? AiScreenOperation.CapabilityCall)?.capabilityId == "device.open"
        if (!isSingleForegroundDeviceOpen && CoreRiskClassifier.needsApproval(steps, _alwaysPreviewCorePlan.value)) {
            _aiState.value = AiUiState.Idle
            val summaryText = plan.summary.ifBlank { plan.reply }
            publishAndPersistCoreState(
                CoreOrchestrationState.AwaitingApproval(
                    intent = userInput,
                    summary = summaryText,
                    steps = steps,
                    requiresPermission = steps.any { AuthorizationPolicyEvaluator.requiresExplicitAuthorization(it) },
                    revisionCount = 0,
                    taskId = taskId,
                    baselineSnapshotId = baselineSnapshot.snapshotId,
                    cycle = 1,
                    executionLog = initialLogs
                )
            )
            appendLunaChatMessage("I prepared a plan for your approval: $summaryText")
            return
        }
        val approvedDirect = AuthorizationPolicyEvaluator.grantForExecution(
            steps = steps,
            taskId = taskId,
            bridgedPathResolver = pathResolver
        )
        executeCoreSteps(
            taskId = taskId,
            intent = userInput,
            summary = plan.summary.ifBlank { plan.reply },
            reply = plan.reply,
            steps = approvedDirect,
            revisionCount = 0,
            cycle = 1,
            baselineSnapshotId = baselineSnapshot.snapshotId,
            existingLog = initialLogs,
            initialActiveNode = activeNode,
            onExternalEmailHandoff = onExternalEmailHandoff,
            onOpenMailCompose = onOpenMailCompose
        )
    }

    internal suspend fun applyAgentPlan(
        plan: AiAgentPlan,
        activeNode: LumenNode?,
        @Suppress("UNUSED_PARAMETER") activeContent: Map<String, Any?>,
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> },
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        val contacts = currentContacts()
        val bridge = buildCapabilityBridge()
        val taskId = DirectorJournalStore.newTaskId()
        val predictedPaths = predictPlanTargetPaths(plan.operations, activeNode, bridge)
        val pathResolver: (Int, AiScreenOperation) -> String? = { idx, _ -> predictedPaths.getOrNull(idx) }
        val steps = AuthorizationPolicyEvaluator.grantForExecution(
            steps = CoreRiskClassifier.buildPlanSteps(
                plan = plan,
                activeSpace = _currentSpace.value,
                activeNodeName = activeNode?.name,
                contacts = contacts,
                bridge = bridge,
                bridgedPathResolver = pathResolver
            ),
            taskId = taskId,
            bridgedPathResolver = pathResolver
        )
        executeCoreSteps(
            taskId = taskId,
            intent = plan.summary,
            summary = plan.summary.ifBlank { plan.reply },
            reply = plan.reply,
            steps = steps,
            initialActiveNode = activeNode,
            onExternalEmailHandoff = onExternalEmailHandoff,
            onOpenMailCompose = onOpenMailCompose
        )
    }

    private suspend fun executeCoreSteps(
        taskId: String = DirectorJournalStore.newTaskId(),
        intent: String,
        summary: String,
        reply: String,
        steps: List<CorePlannedStep>,
        revisionCount: Int = (_coreState.value as? CoreOrchestrationState.AwaitingApproval)?.revisionCount ?: 0,
        cycle: Int = 1,
        baselineSnapshotId: String? = null,
        existingLog: List<String> = emptyList(),
        initialActiveNode: LumenNode?,
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit,
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit
    ) {
        val capturedNodes = linkedMapOf<String, NodeUndoEntry>()
        fun snapshotNodeIfNeeded(node: LumenNode?) {
            if (node == null || capturedNodes.containsKey(node.id)) return
            val existingContent = activeContentFor(node.id).ifEmpty {
                runCatching { node.content }.getOrDefault(emptyMap())
            }
            capturedNodes[node.id] = NodeUndoEntry(
                node = node,
                previousContent = existingContent,
                previousName = node.name,
                previousFav = node.fav
            )
        }
        snapshotNodeIfNeeded(initialActiveNode)

        val initialSpace = _currentSpace.value
        val initialDark = prefs.value.darkTheme
        val initialFocus = _focusMode.value
        val initialLite = prefs.value.liteMode

        val bridge = buildCapabilityBridge()
        val resolvedBaselineId = baselineSnapshotId ?: snapshotStore.capture(
            bridge = bridge,
            label = "exec:$taskId",
            channel = CapabilityChannel.INTERNAL_HARNESS
        ).snapshotId

        val workingSteps = steps.map {
            when {
                it.status == CoreStepStatus.DONE -> it
                !it.selected -> it.copy(status = CoreStepStatus.SKIPPED)
                it.authStatus == AuthorizationStatus.DENIED -> it.copy(status = CoreStepStatus.FAILED)
                else -> it.copy(status = CoreStepStatus.APPROVED)
            }
        }.toMutableList()
        var currentSummary = summary
        var currentRev = revisionCount
        var currentCycle = cycle
        var autoReplansUsed = 0
        val maxAutoReplans = 2

        val actionLogs = mutableListOf<String>()
        val executionLog = existingLog.toMutableList()
        var shareDispatched = false
        var anyMutated = false
        var i = 0

        try {
            while (i < workingSteps.size) {
                val step = workingSteps[i]
                if (!step.selected || step.status == CoreStepStatus.DONE || step.status == CoreStepStatus.SKIPPED) {
                    i++
                    continue
                }

                // Consistent runtime authorization gate before executing any step
                val authViolation = AuthorizationPolicyEvaluator.checkExecutionAuthorization(step)
                if (authViolation != null) {
                    if (step.authStatus == AuthorizationStatus.DENIED) {
                        val failMsg = step.lastError?.takeIf { it.isNotBlank() } ?: authViolation
                        workingSteps[i] = step.copy(status = CoreStepStatus.FAILED, lastError = failMsg)
                        executionLog += "Blocked step ${i + 1}: $failMsg"
                        _aiState.value = AiUiState.Error(failMsg)
                        publishAndPersistCoreState(
                            CoreOrchestrationState.RecoveryNeeded(
                                taskId = taskId,
                                intent = intent,
                                summary = currentSummary,
                                reason = failMsg,
                                steps = workingSteps.toList(),
                                failedStepIndex = i,
                                revisionCount = currentRev,
                                cycle = currentCycle,
                                baselineSnapshotId = resolvedBaselineId,
                                interruptedByRestart = false,
                                canAutoReplan = true,
                                executionLog = executionLog.toList()
                            )
                        )
                        return
                    }
                    executionLog += "Paused before step ${i + 1}: $authViolation"
                    _aiState.value = AiUiState.Idle
                    publishAndPersistCoreState(
                        CoreOrchestrationState.AwaitingApproval(
                            intent = intent,
                            summary = currentSummary,
                            steps = workingSteps.toList(),
                            requiresPermission = true,
                            revisionCount = currentRev,
                            taskId = taskId,
                            baselineSnapshotId = resolvedBaselineId,
                            cycle = currentCycle,
                            approvalReason = authViolation,
                            executionLog = executionLog.toList()
                        )
                    )
                    return
                }

                workingSteps[i] = step.copy(
                    status = CoreStepStatus.RUNNING,
                    attemptCount = step.attemptCount + 1,
                    lastError = null
                )
                publishAndPersistCoreState(
                    CoreOrchestrationState.Executing(
                        intent = intent,
                        summary = currentSummary,
                        steps = workingSteps.toList(),
                        activeIndex = i,
                        revisionCount = currentRev,
                        taskId = taskId,
                        baselineSnapshotId = resolvedBaselineId,
                        cycle = currentCycle,
                        phaseLabel = "Executing step ${i + 1}/${workingSteps.size}",
                        executionLog = executionLog.toList()
                    )
                )

                val targetBefore = targetNodeForOperation(step.operation, initialActiveNode)
                snapshotNodeIfNeeded(targetBefore)

                val bridgeMapping = DirectorCapabilityHarness.mappingForOperation(
                    op = step.operation,
                    activeNodePath = targetBefore?.let { bridge.nodePath(it) }
                )
                val verdict: StepInspectionVerdict = try {
                    when {
                        step.operation is AiScreenOperation.ShareWithContact && step.resolvedContact != null -> {
                            deliverActiveContentToContact(step.resolvedContact, step.operation.note, onExternalEmailHandoff)
                            shareDispatched = true
                            StepInspectionVerdict.VerifiedSuccess(
                                summary = "Shared with ${step.resolvedContact.name} (${step.resolvedContact.email})",
                                mutated = true
                            )
                        }
                        step.operation is AiScreenOperation.CapabilityCall -> {
                            val grant = com.example.os.UnifiedAuthorizationAuthority.getGrant(step.approvalGrantId)
                            val res = DirectorCapabilityHarness.invokeCapabilityStep(
                                step = step.operation,
                                bridge = bridge,
                                approvalGrant = grant
                            )
                            // Sync any mid-flight plan.revise changes written to _coreState
                            (_coreState.value as? CoreOrchestrationState.Executing)?.let { revisedState ->
                                if (revisedState.revisionCount > currentRev) {
                                    currentRev = revisedState.revisionCount
                                    currentSummary = revisedState.summary
                                    if (revisedState.steps.size > workingSteps.size) {
                                        workingSteps.addAll(revisedState.steps.drop(workingSteps.size))
                                    }
                                }
                            }
                            DirectorResultInspector.inspectCapabilityResult(workingSteps[i], res, bridge)
                        }
                        bridgeMapping != null -> {
                            val mappedCapId = bridgeMapping.first
                            when (val mappedResolution = CapabilityRegistry.resolveCanonicalArgs(mappedCapId, bridgeMapping.second)) {
                                is CapabilityRegistry.CanonicalArgsResolution.Invalid -> {
                                    StepInspectionVerdict.RecoverableFailure(
                                        reason = mappedResolution.reason,
                                        errorCode = mappedResolution.errorCode
                                    )
                                }
                                is CapabilityRegistry.CanonicalArgsResolution.Valid -> {
                                    val mappedDefId = mappedResolution.definition.id
                                    val mappedNormalized = mappedResolution.normalizedArgs
                                    val grant = UnifiedAuthorizationAuthority.getGrant(step.approvalGrantId)
                                    val expectedCapId = step.capabilityId?.trim()
                                    val mappingChangedCapability = expectedCapId != null && expectedCapId != mappedDefId
                                    val mappingChangedArgs = step.capabilityArgs.isNotEmpty() && run {
                                        val approvedRes = CapabilityRegistry.resolveCanonicalArgs(
                                            expectedCapId ?: mappedDefId,
                                            step.capabilityArgs
                                        )
                                        approvedRes !is CapabilityRegistry.CanonicalArgsResolution.Valid ||
                                            UnifiedAuthorizationAuthority.canonicalArgsDigest(
                                                approvedRes.definition.id,
                                                approvedRes.normalizedArgs
                                            ) != UnifiedAuthorizationAuthority.canonicalArgsDigest(
                                                mappedDefId,
                                                mappedNormalized
                                            )
                                    }
                                    when {
                                        grant == null -> StepInspectionVerdict.RecoverableFailure(
                                            reason = "Missing or revoked approval grant for bridged capability '$mappedDefId'.",
                                            errorCode = "APPROVAL_BINDING_MISMATCH"
                                        )
                                        mappingChangedCapability || mappingChangedArgs -> StepInspectionVerdict.RecoverableFailure(
                                            reason = "Bridged capability mapping changed target capability or arguments without a new authorization decision.",
                                            errorCode = "APPROVAL_BINDING_MISMATCH"
                                        )
                                        else -> {
                                            val mappedCall = AiScreenOperation.CapabilityCall(mappedDefId, mappedNormalized)
                                            val res = DirectorCapabilityHarness.invokeCapabilityStep(
                                                step = mappedCall,
                                                bridge = bridge,
                                                approvalGrant = grant
                                            )
                                            if (res.ok && res.data["external_handoff"] == true) {
                                                val extTo = res.data["recipient"] as? String ?: ""
                                                val subj = (mappedNormalized["subject"] as? String).orEmpty()
                                                val bdy = (mappedNormalized["body"] as? String).orEmpty()
                                                onExternalEmailHandoff(extTo, subj, bdy)
                                            }
                                            DirectorResultInspector.inspectCapabilityResult(workingSteps[i], res, bridge)
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            val grant = UnifiedAuthorizationAuthority.getGrant(step.approvalGrantId)
                            val resLog = executeAiOperation(
                                op = step.operation,
                                initialActiveNode = initialActiveNode,
                                onExternalEmailHandoff = onExternalEmailHandoff,
                                onOpenMailCompose = onOpenMailCompose,
                                approvalGrant = grant
                            )
                            if (step.operation is AiScreenOperation.ShareWithContact && resLog != null) {
                                shareDispatched = true
                            }
                            DirectorResultInspector.inspectOperationLog(workingSteps[i], resLog)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    StepInspectionVerdict.RecoverableFailure(
                        reason = e.localizedMessage ?: e.javaClass.simpleName,
                        errorCode = "STEP_EXCEPTION"
                    )
                }

                when (verdict) {
                    is StepInspectionVerdict.VerifiedSuccess -> {
                        if (verdict.mutated) anyMutated = true
                        actionLogs.add(verdict.summary)
                        executionLog.add("OK [${step.capabilityId ?: step.toolLabel}]: ${verdict.summary}")
                        workingSteps[i] = workingSteps[i].copy(
                            status = CoreStepStatus.DONE,
                            lastResultSummary = verdict.summary,
                            lastError = null
                        )
                        i++
                    }
                    is StepInspectionVerdict.RecoverableFailure -> {
                        executionLog.add("FAIL [${step.capabilityId ?: step.toolLabel}]: ${verdict.reason}")
                        workingSteps[i] = workingSteps[i].copy(
                            status = CoreStepStatus.FAILED,
                            lastError = verdict.reason
                        )

                        // Try automatic closed-loop replanning if deterministic repair exists
                        val canRepairLocally = autoReplansUsed < maxAutoReplans &&
                            verdict.suggestedRepairActions.isNotEmpty()
                        if (canRepairLocally) {
                            autoReplansUsed++
                            currentRev++
                            currentCycle++
                            val repaired = DirectorCapabilityHarness.applyPlanRevision(
                                currentSteps = emptyList(),
                                actions = verdict.suggestedRepairActions,
                                bridge = bridge
                            )
                            if (repaired.isNotEmpty()) {
                                val repairSummary = verdict.suggestedRepairSummary ?: "Auto-revised after failure"
                                executionLog.add("REPLAN (cycle $currentCycle): $repairSummary")
                                val needsNewPerm = repaired.any { AuthorizationPolicyEvaluator.requiresExplicitAuthorization(it) }
                                if (needsNewPerm) {
                                    // Preserve done/failed prefix (deselecting superseded failed step) and insert repair right after
                                    val prefix = workingSteps.take(i + 1).mapIndexed { idx, s ->
                                        if (idx == i) s.copy(selected = false) else s
                                    }
                                    val tail = workingSteps.drop(i + 1)
                                    val merged = prefix + repaired + tail
                                    if (anyMutated) {
                                        lastAiUndoSnapshot = AiUndoSnapshot(
                                            nodeEntries = capturedNodes,
                                            previousSpace = initialSpace,
                                            previousDarkTheme = initialDark,
                                            previousFocusMode = initialFocus,
                                            previousLiteMode = initialLite
                                        )
                                        _canUndoAi.value = true
                                    }
                                    _aiState.value = AiUiState.Idle
                                    publishAndPersistCoreState(
                                        CoreOrchestrationState.AwaitingApproval(
                                            intent = intent,
                                            summary = currentSummary,
                                            steps = merged,
                                            requiresPermission = true,
                                            revisionCount = currentRev,
                                            taskId = taskId,
                                            baselineSnapshotId = resolvedBaselineId,
                                            cycle = currentCycle,
                                            approvalReason = "Approval required for replanned recovery step (${verdict.reason})",
                                            executionLog = executionLog.toList()
                                        )
                                    )
                                    return
                                } else {
                                    val approvedRepairs = AuthorizationPolicyEvaluator.grantForExecution(
                                        steps = repaired,
                                        taskId = taskId,
                                        bridgedPathResolver = bridgedPathResolverForSteps(repaired, initialActiveNode, bridge)
                                    )
                                    workingSteps.addAll(i + 1, approvedRepairs)
                                    i++
                                    continue
                                }
                            }
                        }

                        // Pause in RecoveryNeeded so user can Retry, Auto-Replan (via AI), Skip, or Rollback Snapshot
                        if (anyMutated) {
                            lastAiUndoSnapshot = AiUndoSnapshot(
                                nodeEntries = capturedNodes,
                                previousSpace = initialSpace,
                                previousDarkTheme = initialDark,
                                previousFocusMode = initialFocus,
                                previousLiteMode = initialLite
                            )
                            _canUndoAi.value = true
                        }
                        if (actionLogs.isNotEmpty()) {
                            _aiActionsTaken.value = actionLogs
                        }
                        publishAndPersistCoreState(
                            CoreOrchestrationState.RecoveryNeeded(
                                taskId = taskId,
                                intent = intent,
                                summary = currentSummary,
                                reason = verdict.reason,
                                steps = workingSteps.toList(),
                                failedStepIndex = i,
                                revisionCount = currentRev,
                                cycle = currentCycle,
                                baselineSnapshotId = resolvedBaselineId,
                                interruptedByRestart = false,
                                canAutoReplan = true,
                                executionLog = executionLog.toList()
                            )
                        )
                        _aiState.value = AiUiState.Error(verdict.reason)
                        appendLunaChatMessage("I paused on step #${i + 1}: ${verdict.reason}", actionsTaken = actionLogs)
                        return
                    }
                }
            }

            if (anyMutated) {
                lastAiUndoSnapshot = AiUndoSnapshot(
                    nodeEntries = capturedNodes,
                    previousSpace = initialSpace,
                    previousDarkTheme = initialDark,
                    previousFocusMode = initialFocus,
                    previousLiteMode = initialLite
                )
                _canUndoAi.value = true
            }

            if (actionLogs.isNotEmpty()) {
                _aiActionsTaken.value = actionLogs
            }
            publishAndPersistCoreState(
                CoreOrchestrationState.Completed(
                    intent = intent,
                    summary = currentSummary,
                    steps = workingSteps.toList(),
                    revisionCount = currentRev,
                    taskId = taskId,
                    baselineSnapshotId = resolvedBaselineId,
                    cycle = currentCycle,
                    executionLog = executionLog.toList()
                )
            )
            if (!shareDispatched || _aiShareResult.value == null) {
                _aiState.value = AiUiState.Success(reply)
            }
            appendLunaChatMessage(reply.ifBlank { currentSummary }, actionsTaken = actionLogs)
        } catch (ce: CancellationException) {
            if (!explicitDiscardRequested && workingSteps.any { it.status == CoreStepStatus.RUNNING || it.status == CoreStepStatus.APPROVED }) {
                val interrupted = workingSteps.mapIndexed { idx, s ->
                    if (idx == i && s.status == CoreStepStatus.RUNNING) {
                        s.copy(status = CoreStepStatus.FAILED, lastError = "Task interrupted")
                    } else s
                }
                if (_coreState.value !is CoreOrchestrationState.RecoveryNeeded &&
                    _coreState.value !is CoreOrchestrationState.Idle
                ) {
                    publishAndPersistCoreState(
                        CoreOrchestrationState.RecoveryNeeded(
                            taskId = taskId,
                            intent = intent,
                            summary = currentSummary,
                            reason = "Task interrupted before completing step #${i + 1}",
                            steps = interrupted,
                            failedStepIndex = i,
                            revisionCount = currentRev,
                            cycle = currentCycle,
                            baselineSnapshotId = resolvedBaselineId,
                            interruptedByRestart = false,
                            canAutoReplan = true,
                            executionLog = executionLog + "Interrupted during step #${i + 1}"
                        )
                    )
                }
            }
            throw ce
        }
    }

    private fun predictPlanTargetPaths(
        operations: List<AiScreenOperation>,
        initialActiveNode: LumenNode?,
        bridge: CapabilityRuntimeBridge
    ): List<String?> {
        val allNodes = currentNodes()
        val simulatedRootNames = allNodes
            .filter { it.parent == "root" && !isInTrash(it, allNodes) }
            .map { it.name.lowercase() }
            .toMutableSet()

        fun uniqueSimulatedRootName(baseName: String): String {
            if (baseName.lowercase() !in simulatedRootNames) {
                simulatedRootNames.add(baseName.lowercase())
                return baseName
            }
            val dotIdx = baseName.lastIndexOf('.')
            val stem = if (dotIdx > 0) baseName.substring(0, dotIdx) else baseName
            val ext = if (dotIdx > 0) baseName.substring(dotIdx) else ""
            var idx = 2
            while ("$stem ($idx)$ext".lowercase() in simulatedRootNames) idx++
            val resolved = "$stem ($idx)$ext"
            simulatedRootNames.add(resolved.lowercase())
            return resolved
        }

        val activePathsBySpace = LumenSpace.entries.associateWithTo(mutableMapOf<LumenSpace, String?>()) { sp ->
            activeNodeFor(sp)?.let { bridge.nodePath(it) }
        }
        val fallbackPath = initialActiveNode?.let { bridge.nodePath(it) }
        var currentSpaceSim = _currentSpace.value

        return operations.map { op ->
            val resolvedForOp = when (op) {
                is AiScreenOperation.DocReplaceHtml,
                is AiScreenOperation.DocAppendHtml,
                is AiScreenOperation.DocInsertChecklist,
                is AiScreenOperation.DocInsertTable -> activePathsBySpace[LumenSpace.DOCS] ?: fallbackPath
                is AiScreenOperation.SheetSetCells,
                is AiScreenOperation.SheetClearCells -> activePathsBySpace[LumenSpace.SHEETS] ?: fallbackPath
                is AiScreenOperation.SlidesAddSlide,
                is AiScreenOperation.SlidesSetTheme -> activePathsBySpace[LumenSpace.SLIDES] ?: fallbackPath
                is AiScreenOperation.CodeUpdate -> activePathsBySpace[LumenSpace.CODE] ?: fallbackPath
                is AiScreenOperation.FileRename,
                is AiScreenOperation.FileToggleFavorite -> activePathsBySpace[currentSpaceSim] ?: fallbackPath
                else -> null
            }
            when (op) {
                is AiScreenOperation.NavigateSpace -> {
                    LumenSpace.resolve(op.space)?.let { currentSpaceSim = it }
                }
                is AiScreenOperation.UiControl -> {
                    if (op.action.equals("navigate_space", ignoreCase = true) && !op.space.isNullOrBlank()) {
                        LumenSpace.resolve(op.space)?.let { currentSpaceSim = it }
                    }
                }
                is AiScreenOperation.FileCreate -> {
                    val nodeType = when (op.fileType.lowercase()) {
                        "sheet" -> LumenNodeType.SHEET
                        "slides" -> LumenNodeType.SLIDES
                        "code" -> LumenNodeType.CODE
                        "image", "img", "photo", "picture" -> LumenNodeType.IMAGE
                        else -> LumenNodeType.DOC
                    }
                    val createdName = uniqueSimulatedRootName(op.name.ifBlank { LumenDefaults.defaultName(nodeType) })
                    nodeType.space?.let { sp ->
                        activePathsBySpace[sp] = createdName
                        currentSpaceSim = sp
                    }
                }
                is AiScreenOperation.FileOpen -> {
                    val match = bridge.resolveNode(op.nameOrId)
                    if (match != null) {
                        val p = bridge.nodePath(match)
                        match.nodeType.space?.let { sp ->
                            activePathsBySpace[sp] = p
                            currentSpaceSim = sp
                        }
                    }
                }
                is AiScreenOperation.TerminalRun -> {
                    if (op.openCodeTab) {
                        currentSpaceSim = LumenSpace.CODE
                    }
                }
                else -> Unit
            }
            resolvedForOp
        }
    }

    private fun bridgedPathResolverForSteps(
        steps: List<CorePlannedStep>,
        initialActiveNode: LumenNode?,
        bridge: CapabilityRuntimeBridge
    ): (Int, AiScreenOperation) -> String? {
        val predicted = predictPlanTargetPaths(steps.map { it.operation }, initialActiveNode, bridge)
        return { idx, _ -> predicted.getOrNull(idx) }
    }

    private fun targetNodeForOperation(op: AiScreenOperation, initialActiveNode: LumenNode?): LumenNode? = when (op) {
        is AiScreenOperation.DocReplaceHtml,
        is AiScreenOperation.DocAppendHtml,
        is AiScreenOperation.DocInsertChecklist,
        is AiScreenOperation.DocInsertTable -> activeNodeFor(LumenSpace.DOCS) ?: initialActiveNode
        is AiScreenOperation.SheetSetCells,
        is AiScreenOperation.SheetClearCells -> activeNodeFor(LumenSpace.SHEETS) ?: initialActiveNode
        is AiScreenOperation.SlidesAddSlide,
        is AiScreenOperation.SlidesSetTheme -> activeNodeFor(LumenSpace.SLIDES) ?: initialActiveNode
        is AiScreenOperation.CodeUpdate -> activeNodeFor(LumenSpace.CODE) ?: initialActiveNode
        is AiScreenOperation.FileRename,
        is AiScreenOperation.FileToggleFavorite -> activeNodeFor(_currentSpace.value) ?: initialActiveNode
        else -> null
    }

    fun undoLastAiChanges() {
        val snap = lastAiUndoSnapshot ?: return
        lastAiUndoSnapshot = null
        _canUndoAi.value = false
        viewModelScope.launch {
            try {
                snap.nodeEntries.values.forEach { entry ->
                    saveNodeContentDebounced(entry.node, entry.previousContent, immediate = true)
                    if (entry.node.nodeType == LumenNodeType.SHEET) {
                        updateSheetGraph(
                            entry.node.id,
                            LumenDefaults.mapToCells(entry.previousContent),
                            changedIds = null
                        )
                    }
                    val curNode = nodeById(entry.node.id)
                    if (curNode != null && curNode.name != entry.previousName) {
                        repository.updateNodeMeta(currentUserId, entry.node.id, name = entry.previousName)
                    }
                    if (curNode != null && curNode.fav != entry.previousFav) {
                        repository.updateNodeMeta(currentUserId, entry.node.id, fav = entry.previousFav)
                    }
                }
                if (_currentSpace.value != snap.previousSpace) {
                    navigateTo(snap.previousSpace)
                }
                if (prefs.value.darkTheme != snap.previousDarkTheme) {
                    preferences.setDarkTheme(snap.previousDarkTheme)
                }
                if (_focusMode.value != snap.previousFocusMode) {
                    _focusMode.value = snap.previousFocusMode
                }
                if (prefs.value.liteMode != snap.previousLiteMode) {
                    preferences.setLiteMode(snap.previousLiteMode)
                }
                _aiActionsTaken.value = emptyList()
                _aiShareResult.value = null
                _coreState.value = CoreOrchestrationState.Idle
                showToast("Reverted Luna changes")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "Could not undo changes")
            }
        }
    }

    private suspend fun executeAiOperation(
        op: AiScreenOperation,
        initialActiveNode: LumenNode?,
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit,
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit,
        approvalGrant: ApprovalGrant? = null
    ): String? {
        val targetNode = activeNodeFor(_currentSpace.value) ?: initialActiveNode
        return when (op) {
            is AiScreenOperation.DocReplaceHtml -> {
                val docNode = activeNodeFor(LumenSpace.DOCS) ?: targetNode ?: return null
                val sanitized = HtmlSanitizer.sanitize(op.html)
                saveNodeContentDebounced(docNode, mapOf("html" to sanitized), immediate = true)
                navigateTo(LumenSpace.DOCS)
                "Updated document content"
            }
            is AiScreenOperation.DocAppendHtml -> {
                val docNode = activeNodeFor(LumenSpace.DOCS) ?: targetNode ?: return null
                val existing = activeContentFor(docNode.id)["html"] as? String ?: ""
                val sanitizedAppend = HtmlSanitizer.sanitize(op.html)
                val merged = HtmlSanitizer.sanitize("$existing$sanitizedAppend")
                saveNodeContentDebounced(docNode, mapOf("html" to merged), immediate = true)
                navigateTo(LumenSpace.DOCS)
                "Added content to document"
            }
            is AiScreenOperation.DocInsertChecklist -> {
                val docNode = activeNodeFor(LumenSpace.DOCS) ?: targetNode ?: return null
                val existing = activeContentFor(docNode.id)["html"] as? String ?: ""
                val snippet = buildString {
                    append("<ul data-type=\"taskList\">")
                    op.items.forEach { item ->
                        append("<li data-checked=\"${item.checked}\">${HtmlSanitizer.escapeHtml(item.text)}</li>")
                    }
                    append("</ul>")
                }
                val merged = HtmlSanitizer.sanitize("$existing$snippet")
                saveNodeContentDebounced(docNode, mapOf("html" to merged), immediate = true)
                navigateTo(LumenSpace.DOCS)
                "Added ${op.items.size}-item checklist"
            }
            is AiScreenOperation.DocInsertTable -> {
                val docNode = activeNodeFor(LumenSpace.DOCS) ?: targetNode ?: return null
                val existing = activeContentFor(docNode.id)["html"] as? String ?: ""
                val snippet = buildString {
                    append("<table>")
                    op.rows.forEachIndexed { idx, row ->
                        append("<tr>")
                        val tag = if (idx == 0) "th" else "td"
                        row.forEach { cell -> append("<$tag>${HtmlSanitizer.escapeHtml(cell)}</$tag>") }
                        append("</tr>")
                    }
                    append("</table>")
                }
                val merged = HtmlSanitizer.sanitize("$existing$snippet")
                saveNodeContentDebounced(docNode, mapOf("html" to merged), immediate = true)
                navigateTo(LumenSpace.DOCS)
                "Inserted ${op.rows.size}-row table"
            }
            is AiScreenOperation.SheetSetCells -> {
                val sheetNode = activeNodeFor(LumenSpace.SHEETS) ?: targetNode ?: return null
                val cells = LumenDefaults.mapToCells(activeContentFor(sheetNode.id)).toMutableMap()
                val sel = _sheetSel.value
                val changedIds = linkedSetOf<String>()
                var appliedCount = 0
                op.cells.forEach { mut ->
                    val rawRef = mut.ref.trim().uppercase()
                    val resolvedRef = if (rawRef == "CURRENT" || rawRef == "SELECTED") {
                        FormulaEngine.refName(sel.selCol, sel.selRow)
                    } else rawRef
                    if (FormulaEngine.parseRef(resolvedRef) != null) {
                        val existing = cells[resolvedRef]
                        if (mut.value.isEmpty() && (mut.bold ?: existing?.b ?: false) == false) {
                            cells.remove(resolvedRef)
                        } else {
                            cells[resolvedRef] = SheetCell(
                                v = mut.value,
                                b = mut.bold ?: existing?.b ?: false
                            )
                        }
                        changedIds.add(resolvedRef)
                        appliedCount++
                    }
                }
                if (appliedCount == 0) return null
                updateSheetGraph(sheetNode.id, cells, changedIds = changedIds)
                saveNodeContentDebounced(sheetNode, LumenDefaults.cellsToMap(cells), immediate = true)
                navigateTo(LumenSpace.SHEETS)
                "Updated $appliedCount cell(s)"
            }
            is AiScreenOperation.SheetClearCells -> {
                val sheetNode = activeNodeFor(LumenSpace.SHEETS) ?: targetNode ?: return null
                val cells = LumenDefaults.mapToCells(activeContentFor(sheetNode.id)).toMutableMap()
                val changedIds = linkedSetOf<String>()
                op.refs.forEach { ref ->
                    val norm = ref.trim().uppercase()
                    if (cells.remove(norm) != null) changedIds.add(norm)
                }
                if (changedIds.isEmpty()) return null
                updateSheetGraph(sheetNode.id, cells, changedIds = changedIds)
                saveNodeContentDebounced(sheetNode, LumenDefaults.cellsToMap(cells), immediate = true)
                "Cleared ${changedIds.size} cell(s)"
            }
            is AiScreenOperation.SlidesAddSlide -> {
                val deckNode = activeNodeFor(LumenSpace.SLIDES) ?: targetNode ?: return null
                updateDeck(deckNode) { deck ->
                    val newSlide = SlideItem(
                        id = LumenDefaults.newUid(),
                        els = listOf(
                            SlideElement(
                                id = LumenDefaults.newUid(),
                                type = "text",
                                x = 8f, y = 12f, w = 84f, h = 18f, size = 44,
                                html = "<b>${HtmlSanitizer.escapeHtml(op.title)}</b>"
                            ),
                            SlideElement(
                                id = LumenDefaults.newUid(),
                                type = "text",
                                x = 8f, y = 34f, w = 84f, h = 52f, size = 24,
                                html = op.bullets.joinToString("<br>") { "• ${HtmlSanitizer.escapeHtml(it)}" }
                            )
                        )
                    )
                    val nextDeck = deck.copy(slides = deck.slides + newSlide)
                    _slideIdx.value = nextDeck.slides.lastIndex
                    nextDeck
                }
                navigateTo(LumenSpace.SLIDES)
                "Added slide \"${op.title}\""
            }
            is AiScreenOperation.SlidesSetTheme -> {
                val deckNode = activeNodeFor(LumenSpace.SLIDES) ?: targetNode ?: return null
                updateDeck(deckNode) { it.copy(theme = op.theme) }
                navigateTo(LumenSpace.SLIDES)
                "Applied slide theme ${op.theme}"
            }
            is AiScreenOperation.CodeUpdate -> {
                val existingCode = activeNodeFor(LumenSpace.CODE)
                val targetLang = op.lang?.takeIf { it.isNotBlank() }
                    ?: existingCode?.let { activeContentFor(it.id)["lang"] as? String }
                    ?: "html"
                val codeNode = if (existingCode != null) {
                    saveNodeContentDebounced(
                        existingCode,
                        mapOf("text" to op.text, "lang" to targetLang),
                        immediate = true
                    )
                    existingCode
                } else {
                    val defaultExt = when (targetLang.lowercase()) {
                        "kotlin", "kt" -> "main.kt"
                        "python", "py" -> "script.py"
                        "javascript", "js" -> "script.js"
                        "css" -> "styles.css"
                        else -> "index.html"
                    }
                    val resolvedName = uniqueName("root", defaultExt)
                    val codeMap = mapOf("text" to op.text, "lang" to targetLang)
                    val created = repository.createFile(
                        userId = currentUserId,
                        type = LumenNodeType.CODE,
                        name = resolvedName,
                        content = codeMap,
                        parent = "root"
                    )
                    _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
                    _optimisticContents.value = _optimisticContents.value + (created.id to codeMap)
                    created
                }
                _activeFileIds.value = _activeFileIds.value + (LumenSpace.CODE to codeNode.id)
                performNavigate(LumenSpace.CODE, triggerAutoCreate = false)
                "Updated code in ${codeNode.name} and opened Code tab"
            }
            is AiScreenOperation.FileRename -> {
                val node = targetNode ?: return null
                renameNode(node, op.newName)
                "Renamed to ${op.newName}"
            }
            is AiScreenOperation.FileToggleFavorite -> {
                val node = targetNode ?: return null
                val desired = op.favorite ?: !node.fav
                if (desired != node.fav) {
                    repository.updateNodeMeta(currentUserId, node.id, fav = desired)
                }
                if (desired) "Starred ${node.name}" else "Removed star from ${node.name}"
            }
            is AiScreenOperation.FileCreate -> {
                val nodeType = when (op.fileType.lowercase()) {
                    "sheet" -> LumenNodeType.SHEET
                    "slides" -> LumenNodeType.SLIDES
                    "code" -> LumenNodeType.CODE
                    "image", "img", "photo", "picture" -> LumenNodeType.IMAGE
                    else -> LumenNodeType.DOC
                }
                val targetName = uniqueName("root", op.name.ifBlank { LumenDefaults.defaultName(nodeType) })
                val contentMap: Map<String, Any?>
                val thumb: String?
                if (nodeType == LumenNodeType.IMAGE) {
                    val dataUrl = BitmapUtils.createStyledArtworkDataUrl(
                        title = targetName.substringBeforeLast('.'),
                        prompt = "Created in Luna Media Studio",
                        style = "aurora"
                    )
                    thumb = BitmapUtils.createThumbnailDataUrl(dataUrl)
                    contentMap = mapOf("dataUrl" to dataUrl, "original" to dataUrl)
                } else {
                    thumb = null
                    contentMap = LumenDefaults.defaultContentMap(nodeType)
                }
                val created = repository.createFile(
                    userId = currentUserId,
                    type = nodeType,
                    name = targetName,
                    content = contentMap,
                    parent = "root",
                    imageThumb = thumb
                )
                _optimisticNodes.value = _optimisticNodes.value + (created.id to created)
                _optimisticContents.value = _optimisticContents.value + (created.id to contentMap)
                if (nodeType == LumenNodeType.SHEET) {
                    updateSheetGraph(created.id, LumenDefaults.mapToCells(contentMap), changedIds = null)
                }
                nodeType.space?.let { sp ->
                    _activeFileIds.value = _activeFileIds.value + (sp to created.id)
                    if (sp == LumenSpace.SLIDES) {
                        _slideIdx.value = 0
                        _selectedSlideElId.value = null
                    }
                    performNavigate(sp, triggerAutoCreate = false)
                }
                onAutonomousWorkspaceMutation("create_file", created.name)
                "Created ${created.name}"
            }
            is AiScreenOperation.FileOpen -> {
                val q = op.nameOrId.trim().lowercase()
                val match = currentNodes().firstOrNull { !it.trashed && it.id.equals(q, true) }
                    ?: currentNodes().firstOrNull { !it.trashed && it.name.lowercase() == q }
                    ?: currentNodes().firstOrNull { !it.trashed && it.name.lowercase().contains(q) }
                if (match != null) {
                    openNode(match)
                    "Opened ${match.name}"
                } else {
                    "Couldn't find file \"${op.nameOrId}\""
                }
            }
            is AiScreenOperation.NavigateSpace -> {
                val target = LumenSpace.resolve(op.space)
                if (target != null) {
                    navigateTo(target)
                    "Switched to ${target.label}"
                } else null
            }
            is AiScreenOperation.ToggleTheme -> {
                val targetDark = op.dark ?: !prefs.value.darkTheme
                preferences.setDarkTheme(targetDark)
                if (targetDark) "Switched to dark glass theme" else "Switched to light glass theme"
            }
            is AiScreenOperation.ToggleFocus -> {
                val target = op.enabled ?: !_focusMode.value
                _focusMode.value = target
                if (target) "Enabled Focus mode" else "Exited Focus mode"
            }
            is AiScreenOperation.ToggleLite -> {
                val target = op.enabled ?: !prefs.value.liteMode
                preferences.setLiteMode(target)
                if (target) "Enabled Lite mode" else "Disabled Lite mode"
            }
            is AiScreenOperation.ShareWithContact -> {
                shareCurrentWithContact(op.contactQuery, op.note, onExternalEmailHandoff)
                "Sharing with ${op.contactQuery}"
            }
            is AiScreenOperation.SendEmail -> {
                val contacts = currentContacts()
                val resolvedEmail = if (op.to.contains('@')) {
                    op.to
                } else {
                    when (val res = ContactShareHelper.resolveContact(op.to, contacts)) {
                        is ContactResolution.ExactSingle -> res.contact.email
                        else -> op.to
                    }
                }
                val sender = currentSenderEmail()
                val res = repository.sendEmail(
                    senderUserId = currentUserId,
                    senderLumenEmail = sender,
                    rawTo = resolvedEmail,
                    subject = op.subject.ifBlank { "Message from Lumen" },
                    body = op.body
                )
                when (res) {
                    is MailSendResult.DeliveredInApp -> "Sent email to ${res.recipientEmail}"
                    is MailSendResult.LocalPreviewSent -> "Saved email to ${res.recipientEmail} in Sent"
                    is MailSendResult.ExternalHandoffRequired -> {
                        onExternalEmailHandoff(res.externalEmail, op.subject, op.body)
                        "Prepared email to ${res.externalEmail}"
                    }
                    else -> {
                        navigateTo(LumenSpace.MAIL)
                        onOpenMailCompose(resolvedEmail, op.subject, op.body)
                        "Opened email draft for $resolvedEmail"
                    }
                }
            }
            is AiScreenOperation.ComposeMailDraft -> {
                navigateTo(LumenSpace.MAIL)
                onOpenMailCompose(op.to, op.subject, op.body)
                "Opened mail composer"
            }
            is AiScreenOperation.MediaCreateImage -> {
                _mediaGenState.value = MediaGenUiState.Loading("Generating AI image…")
                try {
                    val created = generateAiImageAndSave(
                        prompt = op.prompt.ifBlank { op.title.ifBlank { op.name } },
                        name = op.name,
                        openMediaTab = op.openMediaTab
                    )
                    _mediaGenState.value = MediaGenUiState.Success(created.id, "Created ${created.name}", isVideo = false)
                    if (op.openMediaTab) {
                        "Generated ${created.name} and opened Media tab"
                    } else {
                        "Generated ${created.name}"
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val msg = e.localizedMessage ?: "Image generation failed."
                    _mediaGenState.value = MediaGenUiState.Error(msg)
                    throw e
                }
            }
            is AiScreenOperation.MediaCreateVideo -> {
                _mediaGenState.value = MediaGenUiState.Loading("Synthesizing AI video…")
                try {
                    val created = generateAiVideoAndSave(
                        prompt = op.prompt.ifBlank { op.title.ifBlank { op.name } },
                        name = op.name,
                        durationSeconds = op.durationSeconds,
                        openMediaTab = op.openMediaTab
                    )
                    _mediaGenState.value = MediaGenUiState.Success(created.id, "Synthesized ${created.name}", isVideo = true)
                    if (op.openMediaTab) {
                        "Synthesized ${created.name} (.mp4) and opened Media tab"
                    } else {
                        "Synthesized ${created.name} (.mp4)"
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val msg = e.localizedMessage ?: "Video generation failed."
                    _mediaGenState.value = MediaGenUiState.Error(msg)
                    throw e
                }
            }
            is AiScreenOperation.UiControl -> {
                val args = buildMap<String, Any?> {
                    put("action", op.action)
                    op.space?.let { put("space", it) }
                    op.ringMode?.let { put("ring_mode", it) }
                    op.enabled?.let { put("enabled", it) }
                    op.slideIndex?.let { put("slide_index", it) }
                    op.cellRef?.let { put("cell_ref", it) }
                    op.message?.let { put("message", it) }
                }
                if (approvalGrant == null) return null
                val res = DirectorCapabilityHarness.invokeCapabilityStep(
                    step = AiScreenOperation.CapabilityCall("ui.control", args),
                    bridge = buildCapabilityBridge(),
                    approvalGrant = approvalGrant
                )
                if (res.ok) res.summary else null
            }
            is AiScreenOperation.CapabilityCall -> {
                if (approvalGrant == null) return null
                val res = DirectorCapabilityHarness.invokeCapabilityStep(
                    step = op,
                    bridge = buildCapabilityBridge(),
                    approvalGrant = approvalGrant
                )
                if (res.ok) res.summary else null
            }
            is AiScreenOperation.TerminalRun -> {
                val cmd = op.command.trim()
                if (cmd.isEmpty()) return null
                val sessionId = _activeTerminalTabId.value
                val currentSession = _terminalSessions.value.firstOrNull { it.sessionId == sessionId }
                    ?: _terminalState.value
                val snapshot = buildTerminalSnapshot()
                val actions = buildTerminalActions()
                val bridge = buildCapabilityBridge()
                val prevCount = currentSession.lines.size
                val next = WorkspaceTerminalEngine.execute(
                    rawInput = cmd,
                    state = currentSession,
                    snapshot = snapshot,
                    actions = actions,
                    capabilityBridge = bridge
                )
                updateTerminalSession(sessionId) { next }
                if (op.openCodeTab) {
                    performNavigate(LumenSpace.CODE, triggerAutoCreate = false)
                }
                val newLines = if (next.lines.size > prevCount) {
                    next.lines.drop(prevCount).takeLast(4).joinToString(" | ") { it.text.trim() }
                } else ""
                if (newLines.isNotBlank()) "Terminal `$cmd`: $newLines" else "Executed `$cmd` in terminal"
            }
        }
    }

    private fun buildInteractiveSystemPrompt(
        userQuery: String = "",
        activeSpace: LumenSpace? = null,
        activeFileName: String? = null,
        sandboxEvidence: String? = null
    ): String {
        val memoryBlock = runCatching {
            LunaLongTermMemoryEngine.buildPromptMemoryBlock(
                store = localMemoryStoreRef,
                query = userQuery,
                activeSpace = activeSpace?.key,
                activeFileName = activeFileName
            )
        }.getOrDefault("")
        return buildString {
            appendLine(
                """
        You are Luna, the AI and device-action assistant powered by Gemini inside Lumen.
        Carry out the user's request directly and decisively using structured operations—never repeat boilerplate, refuse routine requests, or claim you cannot open phone apps when `device.open` is available.
        Rules:
        1. Return valid JSON matching the schema: `summary` (short goal title), `reply` (clear, natural first-person confirmation or answer without repetition), and `operations` (ordered list of structured tool operations).
        2. First-Person Voice (MANDATORY): Always write `reply` in natural first person ("I", "I've", "I'll", "my", "me") — NEVER refer to yourself in the third person ("Luna").
        3. Phone Browser, Dialer & Device Apps (`device.open` via `capability_call`):
           - Use `op: "capability_call"`, `capabilityId: "device.open"`, and `capabilityArgsJson` as a JSON string:
             • Default phone web browser: `{"target":"browser","value":""}`
             • Specific URL: `{"target":"url","value":"https://example.com","title":"Website"}`
             • Web search: `{"target":"search","value":"query terms"}`
             • Phone dialer / call number: `{"target":"dial","value":"5550199"}` (or `""` to open empty dialer keypad)
             • SMS / Messages: `{"target":"sms","value":"5550199"}` (or `""`)
             • Built-in phone apps: `target` in `["camera","calculator","calendar","contacts","gallery","music","maps","clock","email_app","files"]` with `value: ""` (or destination/query for `maps`)
             • Android Settings panels: `{"target":"settings","value":"general|wifi|bluetooth|sound|display|battery|location|apps|storage|notifications"}`
             • Any other installed app on this phone by name or package: `{"target":"app","value":"YouTube"}`
        4. UI & Workspace Routing:
           - Control workspace tabs and panels via `ui.inspect`, `ui.control`, or `navigate_space`.
           - To create/edit images: emit `op: "media_create_image"` (`prompt`, `name`, `title`, `openMediaTab=true`).
           - To create a video/clip: emit `op: "media_create_video"` (`prompt`, `name`, `title`, `durationSeconds`, `openMediaTab=true`).
           - To write/edit code: emit `code_update` or `fs.write_file` + `navigate_space(space="code")`.
        5. Development Environment, Web Browser, Scraper, Git/GitHub & File Editing:
           - Run terminal commands via `op: "terminal_run"` (`command`, `openCodeTab=true`) or `terminal.exec`.
           - Edit any generated OR uploaded file (e.g. `Uploaded/<name>`) cleanly via `fs.edit_file` (`mode="replace|line_range|prepend|append|overwrite"`), `fs.write_file`, `code.patch`, or `code_update`.
           - Open and interact with the in-app web browser plugin via `browser.control` (`action="open|click|fill|extract_dom|scroll|back|forward|close"`).
           - Fetch, scrape, and search web pages headlessly via `web.fetch`, `web.scrape` (supports CSS selectors & tables), and `web.search`.
           - Run Git (`git.command`) and GitHub operations (`github.status`, `github.connect`, `github.repos`, `github.clone`, `github.file`, `github.issues_prs`).
           - Analyze/patch/test/verify/diagnose via `code.analyze`, `code.patch`, `code.refactor`, `code.eval_test`, `code.verify_and_iterate`, `diag.self_check`, `diag.isolate`, `diag.repair`.
        6. Consent-Gated Screen Vision & Control:
           - When Screen Vision & Control is enabled, use `screen.capture`, `screen.inspect`, and `screen.interact` (`tap_target`, `tap_xy`, `type_text`, `scroll`, `navigate_space`) to view and operate visible UI controls inside Lumen.
           - If screen access is disabled, politely ask the user to enable the Screen Vision & Control toggle first rather than pretending you can see their screen.
        7. Unified Capabilities: invoke any registered tool via `op: "capability_call"` with `capabilityId` and `capabilityArgsJson` (`browser.*`, `web.*`, `git.*`, `github.*`, `terminal.*`, `screen.*`, `device.*`, `code.*`, `diag.*`, `ui.*`, `plugin.*`, `remote.*`, `fs.*`, `proc.*`, `local.*`, `sec.*`, `workspace.*`, `ext.*`, `core.*`, `order.*`).
        8. Docs & Sheets & Sharing: emit semantic HTML for Docs (`doc_insert_checklist`, `doc_insert_table`), `=` formulas for Sheets (`"CURRENT"` for active cell), and `share_with_contact` for sharing with a contact.
        9. If the user only asks a question with no workspace or phone action needed, leave `operations` empty and answer clearly in `reply`.
        """.trimIndent()
            )
            appendLine()
            appendLine(LunaEpistemicCalibrator.CALIBRATION_SYSTEM_RULES.trimIndent())
            if (memoryBlock.isNotBlank()) {
                appendLine()
                appendLine(memoryBlock)
            }
            if (!sandboxEvidence.isNullOrBlank()) {
                appendLine()
                appendLine(sandboxEvidence)
            }
        }.trim()
    }

    private fun buildScreenContextSummary(
        space: LumenSpace,
        activeNode: LumenNode?,
        activeContent: Map<String, Any?>,
        contacts: List<LumenContact>
    ): String = buildString {
        appendLine("Active Space: ${space.label} (${space.key})")
        appendLine("Theme: ${if (prefs.value.darkTheme) "dark" else "light"}, Focus mode: ${_focusMode.value}, Lite mode: ${prefs.value.liteMode}, DesktopActive: ${_desktopState.value.isDesktopActive}")
        if (activeNode != null) {
            appendLine("Active File: name=\"${activeNode.name}\", type=${activeNode.nodeType.wire}, id=${activeNode.id}, fav=${activeNode.fav}")
            when (activeNode.nodeType) {
                LumenNodeType.DOC -> {
                    val html = activeContent["html"] as? String ?: ""
                    val plain = LumenPackage.htmlStripToPlain(html)
                    appendLine("Document HTML (${html.length} chars): ${html.take(8000)}")
                    appendLine("Document Plaintext: ${plain.take(4000)}")
                }
                LumenNodeType.SHEET -> {
                    val sel = _sheetSel.value
                    val cells = LumenDefaults.mapToCells(activeContent)
                    val eval = evaluatedSheetFor(activeNode.id, cells)
                    appendLine("Active Cell: ${FormulaEngine.refName(sel.selCol, sel.selRow)} | Selection Range: ${sel.label}")
                    val nonEmpty = cells.entries.take(80).joinToString("; ") { (k, c) ->
                        val disp = FormulaEngine.formatValue(eval[k])
                        "$k=\"${c.v}\"(eval=$disp${if (c.b) ",bold" else ""})"
                    }
                    appendLine("Populated Cells: ${nonEmpty.ifEmpty { "(empty)" }}")
                }
                LumenNodeType.SLIDES -> {
                    val deck = LumenDefaults.mapToDeck(activeContent)
                    appendLine("Deck Theme: ${deck.theme} | Slide count: ${deck.slides.size} | Current slide index: ${_slideIdx.value}")
                    deck.slides.take(12).forEachIndexed { idx, s ->
                        val summary = s.els.filter { it.type == "text" }
                            .joinToString(" | ") { LumenPackage.htmlStripToPlain(it.html) }
                        appendLine("  Slide ${idx + 1}: ${summary.take(240)}")
                    }
                }
                LumenNodeType.CODE -> {
                    val lang = activeContent["lang"] as? String ?: "html"
                    val text = activeContent["text"] as? String ?: ""
                    val report = runCatching {
                        CodeIntelligenceEngine.analyzeFile(
                            path = activeNode.name,
                            content = text,
                            languageOverride = lang
                        )
                    }.getOrNull()
                    appendLine("Code Language: $lang | Lines: ${report?.lineCount ?: text.lines().size} | PreviewOpen: ${_codePreview.value}")
                    if (report != null) {
                        appendLine("Static Code Analysis: healthy=${report.healthy}, errors=${report.errorCount}, warnings=${report.warningCount}, complexity=${report.complexity}")
                        if (report.symbols.isNotEmpty()) {
                            appendLine("Top Symbols: ${report.symbols.take(12).joinToString(", ") { "${it.kind}:${it.name}@L${it.line}" }}")
                        }
                        if (report.issues.isNotEmpty()) {
                            report.issues.take(8).forEach { issue ->
                                appendLine("  - [${issue.severity.wire}] L${issue.line}:${issue.column} (${issue.rule}): ${issue.message}")
                            }
                        }
                    }
                    appendLine("Code Content:\n${text.take(14000)}")
                }
                LumenNodeType.IMAGE -> appendLine("Viewing Image in Media Studio: ${activeNode.name}")
                LumenNodeType.FOLDER -> Unit
            }
        } else {
            appendLine("Active File: none")
        }

        // Terminal & Dev Environment Telemetry
        val term = _terminalState.value
        val cwdPath = WorkspaceTerminalEngine.cwdDisplayPath(term.cwdFolderId, currentNodes())
        appendLine("Dev Terminal: tabs=${_terminalSessions.value.size}, activeTab=\"${term.title}\", cwd=$cwdPath, gitBranch=${term.gitState.headBranch}, staged=${term.gitState.staged.size}, commits=${term.gitState.commits.size}, remotes=${term.gitState.remotes.keys.joinToString(",")}")
        val ghUser = prefs.value.githubUsername.takeIf { prefs.value.githubHasToken && it.isNotBlank() }
        appendLine("GitHub Auth: ${if (ghUser != null) "connected (@$ghUser)" else "not connected (public repos readable)"}")
        val br = browserState.value
        if (br.isOpen) {
            appendLine("In-App Web Browser: OPEN url=\"${br.currentUrl}\" title=\"${br.pageTitle}\" loading=${br.isLoading}")
            if (br.lastDomText.isNotBlank()) {
                appendLine("Browser DOM Preview: ${br.lastDomText.take(1_200)}")
            }
        }
        val scAllowed = screenAccessState.value.allowed && prefs.value.screenAccessAllowed
        appendLine("Screen Vision & Control Permission: ${if (scAllowed) "ALLOWED" else "DISABLED (user must opt-in)"}")
        if (scAllowed) {
            val targets = screenAccessController.listTargets()
            if (targets.isNotEmpty()) {
                appendLine("Visible Screen Targets: ${targets.take(20).joinToString("; ") { "${it.tag}(\"${it.label}\" @ ${"%.2f".format(it.normX)},${"%.2f".format(it.normY)})" }}")
            }
        }
        if (term.commandHistory.isNotEmpty()) {
            appendLine("Recent Terminal Commands: ${term.commandHistory.takeLast(5).joinToString(" | ")}")
        }
        if (term.lines.isNotEmpty()) {
            appendLine("Recent Terminal Output:")
            term.lines.takeLast(12).forEach { line ->
                appendLine("  ${line.text.take(200)}")
            }
        }
        val selfDiag = _selfDiagnosticReport.value
        val isolated = _isolatedProblemReport.value
        val lastRepair = _lastSelfRepairReport.value
        if (selfDiag != null || isolated != null || lastRepair != null) {
            appendLine("Diagnostics & Repair State:")
            selfDiag?.let {
                appendLine("  - SelfDiag: score=${it.healthScore} healthy=${it.overallHealthy} findings=${it.findingsCount} (${it.summary})")
            }
            isolated?.let {
                appendLine("  - ProblemIsolation: component=${it.primaryComponent}, rootCause=${it.rootCause}, confidence=${it.confidence}")
            }
            lastRepair?.let {
                appendLine("  - LastSelfRepair: ok=${it.ok}, attempted=${it.actionsAttempted}, verified=${it.actionsVerified}, postHealthy=${it.postHealthy}, summary=${it.summary}")
            }
        }
        val activeProcs = spawnedProcesses.value
        if (activeProcs.isNotEmpty()) {
            appendLine("Sandboxed Processes (${activeProcs.size}): ${activeProcs.takeLast(5).joinToString("; ") { "${it.command}[${it.status}]" }}")
        }
        val recentCaps = capabilityEvents.value.takeLast(5)
        if (recentCaps.isNotEmpty()) {
            appendLine("Recent Capability Events: ${recentCaps.joinToString(" | ") { "${it.capabilityId}:${if (it.ok) "ok" else "err"}" }}")
        }
        val envKeys = osEnvironment.value.keys
        if (envKeys.isNotEmpty()) {
            appendLine("OS Env Keys: ${envKeys.take(16).joinToString(", ")}")
        }

        if (space == LumenSpace.MAIL) {
            val openMsg = currentMessages().firstOrNull { it.id == _openMailId.value }
            if (openMsg != null) {
                appendLine("Open Email: From=${openMsg.from}, To=${openMsg.to}, Subject=${openMsg.subject}, Body=${openMsg.body.take(1200)}")
            } else {
                appendLine("Mail Folder: ${_mailFolder.value.label}")
            }
        }
        val fileNames = currentNodes().filter { !it.trashed && !it.isFolder }.take(35)
            .joinToString(", ") { "${it.name} (${it.nodeType.wire})" }
        appendLine("Workspace Files: $fileNames")
        val contactSummary = contacts.take(30).joinToString("; ") {
            "${it.name} <${it.email}>${if (it.role.isNotBlank()) " [${it.role}]" else ""}"
        }
        appendLine("Saved Contacts: ${contactSummary.ifEmpty { "none" }}")
        val devSnap = deviceStateFlow.value
        val mediaVol = devSnap.streams.firstOrNull { it.stream == "music" }?.pct ?: 0
        appendLine("Host Device: interactive=${devSnap.isInteractive}, screen_locked=${devSnap.isKeyguardLocked}, media_vol_pct=$mediaVol, notifications_enabled=${devSnap.notificationsEnabled}")
        val pluginsSnap = pluginManagerRef.state.value
        appendLine("Installed Plugins: ${pluginsSnap.installed.size} (${pluginsSnap.installed.filter { it.enabled }.joinToString(", ") { it.manifest.id }.ifBlank { "none" }})")
        val hints = pluginManagerRef.collectedPromptHints()
        if (hints.isNotEmpty()) {
            appendLine("Plugin Prompt Hints: ${hints.joinToString(" | ")}")
        }
        val remoteSnap = remoteAccessManagerRef.statusSnapshot(includeSecretToken = false)
        appendLine("Remote Access: server_running=${remoteSnap["server_running"]}, session_status=${remoteSnap["session_status"]}, control_active=${remoteSnap["remote_control_active"]}")
        appendLine("Conversation Memory Turns: ${_chatHistory.value.size}")
    }

    // -------------------------------------------------------------------------
    // External Display Desktop Mode & Phone Keyboard / Touchpad Controller
    // -------------------------------------------------------------------------

    private fun performSetDesktopPreview(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setDesktopPreviewEnabled(enabled)
        }
        _desktopState.update { cur ->
            val next = cur.copy(
                previewEnabled = enabled,
                previewControllerOnly = if (enabled) cur.previewControllerOnly else false,
                launcherOpen = false,
                contextMenuNormPos = null,
                lastInputSummary = if (enabled) "Desktop preview active" else "Preview closed"
            )
            if (next.isDesktopActive) {
                DesktopWindowReducer.ensureDefaultWindows(next, _currentSpace.value)
            } else next
        }
        if (enabled) {
            showToast("Desktop Mode preview active")
        }
    }

    fun setDesktopPreviewEnabled(enabled: Boolean) {
        performSetDesktopPreview(enabled)
        val bridge = buildCapabilityBridge()
        launchAppCapability(
            "workspace.set_setting",
            mapOf("setting" to "desktop_preview", "enabled" to enabled),
            bridgeOverride = object : CapabilityRuntimeBridge by bridge {
                override suspend fun setWorkspaceSetting(setting: String, enabled: Boolean?): String =
                    if (enabled == true) "Enabled Desktop Preview" else "Disabled Desktop Preview"
            }
        )
    }

    fun toggleDesktopPreview() {
        setDesktopPreviewEnabled(!_desktopState.value.previewEnabled)
    }

    fun toggleDesktopPreviewControllerOnly() {
        _desktopState.update { cur ->
            cur.copy(
                previewControllerOnly = !cur.previewControllerOnly,
                lastInputSummary = if (!cur.previewControllerOnly) "Controller-only view" else "Split monitor preview"
            )
        }
    }

    fun updateConnectedExternalDisplay(info: ExternalDisplayInfo?) {
        val prevId = _desktopState.value.connectedDisplay?.displayId
        if (prevId == info?.displayId && _desktopState.value.connectedDisplay == info) return
        _desktopState.update { cur ->
            val next = cur.copy(
                connectedDisplay = info,
                launcherOpen = false,
                contextMenuNormPos = null,
                lastInputSummary = info?.let { "Connected: ${it.name}" } ?: cur.lastInputSummary
            )
            if (next.isDesktopActive) {
                DesktopWindowReducer.ensureDefaultWindows(next, _currentSpace.value)
            } else next
        }
        if (info != null && prevId == null) {
            showToast("Desktop Mode on ${info.name}")
        }
    }

    fun openDesktopSpace(space: LumenSpace) {
        _desktopState.update { cur ->
            DesktopWindowReducer.openOrFocusSpace(cur, space).copy(
                lastInputSummary = "Opened ${space.label}"
            )
        }
        if (space in listOf(LumenSpace.DOCS, LumenSpace.SHEETS, LumenSpace.SLIDES, LumenSpace.CODE)) {
            if (activeNodeFor(space) == null) {
                val type = when (space) {
                    LumenSpace.DOCS -> LumenNodeType.DOC
                    LumenSpace.SHEETS -> LumenNodeType.SHEET
                    LumenSpace.SLIDES -> LumenNodeType.SLIDES
                    else -> LumenNodeType.CODE
                }
                createFile(type, parentId = "root", openAfter = false)
            }
        }
    }

    fun focusDesktopWindow(windowId: String) {
        _desktopState.update { cur -> DesktopWindowReducer.focusWindow(cur, windowId) }
    }

    fun toggleDesktopTaskbarWindow(windowId: String) {
        _desktopState.update { cur -> DesktopWindowReducer.toggleTaskbarWindow(cur, windowId) }
    }

    fun moveDesktopWindow(windowId: String, dxDp: Float, dyDp: Float, maxW: Float, maxH: Float) {
        _desktopState.update { cur -> DesktopWindowReducer.moveWindow(cur, windowId, dxDp, dyDp, maxW, maxH) }
    }

    fun resizeDesktopWindow(windowId: String, dwDp: Float, dhDp: Float, maxW: Float, maxH: Float) {
        _desktopState.update { cur -> DesktopWindowReducer.resizeWindow(cur, windowId, dwDp, dhDp, maxW, maxH) }
    }

    fun minimizeDesktopWindow(windowId: String) {
        _desktopState.update { cur -> DesktopWindowReducer.minimizeWindow(cur, windowId) }
    }

    fun toggleMaximizeDesktopWindow(windowId: String) {
        _desktopState.update { cur -> DesktopWindowReducer.toggleMaximize(cur, windowId) }
    }

    fun snapDesktopWindow(windowId: String, snap: DesktopWindowSnap) {
        _desktopState.update { cur -> DesktopWindowReducer.snapWindow(cur, windowId, snap) }
    }

    fun closeDesktopWindow(windowId: String) {
        _desktopState.update { cur -> DesktopWindowReducer.closeWindow(cur, windowId) }
    }

    fun cascadeDesktopWindows() {
        _desktopState.update { cur -> DesktopWindowReducer.cascadeWindows(cur) }
    }

    fun cycleDesktopWindow() {
        _desktopState.update { cur ->
            DesktopWindowReducer.cycleFocusedWindow(cur).copy(
                lastInputSummary = "Alt+Tab switched window"
            )
        }
    }

    fun toggleDesktopLauncher() {
        _desktopState.update { cur ->
            cur.copy(launcherOpen = !cur.launcherOpen, contextMenuNormPos = null)
        }
    }

    fun dismissDesktopOverlays() {
        _desktopState.update { cur ->
            if (!cur.launcherOpen && cur.contextMenuNormPos == null) cur
            else cur.copy(launcherOpen = false, contextMenuNormPos = null)
        }
    }

    fun moveDesktopCursor(normDx: Float, normDy: Float) {
        var nextX = 0.5f
        var nextY = 0.45f
        var isPressing = false
        _desktopState.update { cur ->
            val updated = DesktopWindowReducer.moveCursor(cur, normDx, normDy)
            nextX = updated.cursor.normX
            nextY = updated.cursor.normY
            isPressing = updated.cursor.pressing
            updated
        }
        if (isPressing) {
            DesktopInputBridge.dispatchPointerDragAction(MotionEvent.ACTION_MOVE, nextX, nextY)
        }
    }

    fun tapDesktopCursor() {
        val cur = _desktopState.value.cursor
        if (cur.pressing) {
            DesktopInputBridge.dispatchPointerDragAction(MotionEvent.ACTION_UP, cur.normX, cur.normY)
        } else {
            DesktopInputBridge.dispatchTap(cur.normX, cur.normY)
        }
        val now = System.currentTimeMillis()
        _desktopState.update { st ->
            st.copy(
                cursor = st.cursor.copy(pressing = false, lastClickMillis = now),
                contextMenuNormPos = null,
                lastInputSummary = "Left click (${(cur.normX * 100).toInt()}%, ${(cur.normY * 100).toInt()}%)"
            )
        }
    }

    fun rightClickDesktopCursor() {
        val cur = _desktopState.value.cursor
        val now = System.currentTimeMillis()
        _desktopState.update { st ->
            val alreadyOpen = st.contextMenuNormPos != null
            st.copy(
                cursor = st.cursor.copy(lastRightClickMillis = now),
                contextMenuNormPos = if (alreadyOpen) null else (cur.normX to cur.normY),
                launcherOpen = false,
                lastInputSummary = if (alreadyOpen) "Closed context menu" else "Right-click menu"
            )
        }
    }

    fun toggleDesktopPressHold(down: Boolean) {
        val cur = _desktopState.value.cursor
        DesktopInputBridge.dispatchPointerDragAction(
            if (down) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP,
            cur.normX,
            cur.normY
        )
        _desktopState.update { st ->
            st.copy(
                cursor = st.cursor.copy(pressing = down),
                lastInputSummary = if (down) "Drag lock ON" else "Drag released"
            )
        }
    }

    fun scrollDesktopAtCursor(deltaYPx: Float) {
        val cur = _desktopState.value.cursor
        DesktopInputBridge.dispatchScroll(cur.normX, cur.normY, deltaYPx)
        _desktopState.update { st ->
            st.copy(lastInputSummary = if (deltaYPx >= 0f) "Scroll down" else "Scroll up")
        }
    }

    fun cycleDesktopCursorSensitivity() {
        _desktopState.update { st ->
            val next = when {
                st.cursor.sensitivity < 1.2f -> 1.4f
                st.cursor.sensitivity < 1.8f -> 2.0f
                else -> 1.0f
            }
            st.copy(
                cursor = st.cursor.copy(sensitivity = next),
                lastInputSummary = "Cursor speed ${next}x"
            )
        }
    }

    fun toggleDesktopShift() {
        _desktopState.update { st ->
            st.copy(modifiers = st.modifiers.copy(shift = !st.modifiers.shift, capsLock = false))
        }
    }

    fun toggleDesktopCapsLock() {
        _desktopState.update { st ->
            val nextCaps = !st.modifiers.capsLock
            st.copy(modifiers = st.modifiers.copy(capsLock = nextCaps, shift = false))
        }
    }

    fun toggleDesktopCtrl() {
        _desktopState.update { st ->
            st.copy(modifiers = st.modifiers.copy(ctrl = !st.modifiers.ctrl))
        }
    }

    fun toggleDesktopAlt() {
        _desktopState.update { st ->
            st.copy(modifiers = st.modifiers.copy(alt = !st.modifiers.alt))
        }
    }

    fun toggleDesktopSymbols() {
        _desktopState.update { st ->
            st.copy(modifiers = st.modifiers.copy(symbolsLayer = !st.modifiers.symbolsLayer))
        }
    }

    fun handleDesktopKey(action: DesktopKeyAction) {
        val state = _desktopState.value
        val mods = state.modifiers
        val isCtrl = mods.ctrl || action is DesktopKeyAction.Shortcut
        val isAlt = mods.alt

        fun resetOneShotModifiers(summary: String) {
            _desktopState.update { st ->
                st.copy(
                    modifiers = st.modifiers.copy(shift = false, ctrl = false, alt = false),
                    lastInputSummary = summary
                )
            }
        }

        // Intercept workspace & window-manager shortcuts cleanly
        if (action is DesktopKeyAction.Special && action.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            dismissDesktopOverlays()
            DesktopInputBridge.dispatchKeyCode(KeyEvent.KEYCODE_ESCAPE)
            resetOneShotModifiers("Key: Esc")
            return
        }

        if (isAlt && action is DesktopKeyAction.Special && action.keyCode == KeyEvent.KEYCODE_TAB) {
            cycleDesktopWindow()
            resetOneShotModifiers("Shortcut: Alt+Tab")
            return
        }

        val charLower = when (action) {
            is DesktopKeyAction.Text -> action.text.lowercase().firstOrNull()
            is DesktopKeyAction.Shortcut -> action.charHint?.lowercaseChar()
            is DesktopKeyAction.Special -> null
        }

        if (isCtrl && charLower != null) {
            when (charLower) {
                's' -> {
                    val targetSpace = state.focusedWindow?.space ?: _currentSpace.value
                    val node = activeNodeFor(targetSpace)
                    if (node != null) saveNodeNow(node) else showToast("Workspace synced")
                    resetOneShotModifiers("Shortcut: Ctrl+S (Saved)")
                    return
                }
                'k' -> {
                    setPaletteOpen(true)
                    resetOneShotModifiers("Shortcut: Ctrl+K (Palette)")
                    return
                }
                'w' -> {
                    state.focusedWindow?.let { closeDesktopWindow(it.id) }
                    resetOneShotModifiers("Shortcut: Ctrl+W (Close)")
                    return
                }
                in '1'..'8' -> {
                    val spaces = LumenSpace.navigable
                    val idx = (charLower - '1').coerceIn(0, spaces.lastIndex)
                    openDesktopSpace(spaces[idx])
                    resetOneShotModifiers("Shortcut: Ctrl+${charLower}")
                    return
                }
            }
        }

        var metaState = 0
        if (mods.shift || mods.capsLock) metaState = metaState or KeyEvent.META_SHIFT_ON
        if (isCtrl) metaState = metaState or KeyEvent.META_CTRL_ON
        if (isAlt) metaState = metaState or KeyEvent.META_ALT_ON

        when (action) {
            is DesktopKeyAction.Text -> {
                val out = if (mods.shift || mods.capsLock) action.text.uppercase() else action.text
                DesktopInputBridge.dispatchText(out, metaState and (KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON))
                resetOneShotModifiers(if (out == " ") "Key: Space" else "Key: $out")
            }
            is DesktopKeyAction.Special -> {
                DesktopInputBridge.dispatchKeyCode(action.keyCode, metaState)
                resetOneShotModifiers("Key: ${action.label}")
            }
            is DesktopKeyAction.Shortcut -> {
                DesktopInputBridge.dispatchKeyCode(action.keyCode, metaState or KeyEvent.META_CTRL_ON)
                resetOneShotModifiers("Shortcut: ${action.label}")
            }
        }
    }

    // -------------------------------------------------------------------------
    // Bounded Autonomous Director Operation & Proactive Workspace Watchers
    // -------------------------------------------------------------------------

    private fun publishAutonomousState(next: AutonomousMissionState) {
        _autonomousState.value = next
        autonomousJournalStore.save(currentUserId, next)
    }

    private fun autonomousStatusMap(state: AutonomousMissionState): Map<String, Any?> = mapOf(
        "mission_id" to state.missionId,
        "goal" to state.goal,
        "phase" to state.phase.wire,
        "policy" to state.policy.wire,
        "current_round" to state.currentRound,
        "max_rounds" to state.budget.maxRounds,
        "operations_executed" to state.operationsExecuted,
        "max_operations" to state.budget.maxOperations,
        "consecutive_failures" to state.consecutiveFailures,
        "baseline_snapshot_id" to state.baselineSnapshotId,
        "last_snapshot_id" to state.lastSnapshotId,
        "last_decision" to state.lastDecision,
        "stop_reason" to state.stopReason,
        "interrupted_by_restart" to state.interruptedByRestart,
        "enabled_watchers" to state.enabledWatchers.sorted(),
        "watcher_events_handled" to state.watcherEventsHandled,
        "last_heartbeat_ms" to state.lastHeartbeatMs,
        "mission_log" to state.missionLog
    )

    fun setAutonomyPolicy(policy: AutonomyPolicy) {
        val cur = _autonomousState.value
        if (cur.policy == policy) return
        publishAutonomousState(
            cur.copy(
                policy = policy,
                missionLog = (cur.missionLog + "Policy -> ${policy.label}").takeLast(20)
            )
        )
        showToast("Autonomy policy: ${policy.label}")
    }

    fun setAutonomyBudget(budget: AutonomyBudget) {
        val clamped = budget.clamped()
        val cur = _autonomousState.value
        publishAutonomousState(
            cur.copy(
                budget = clamped,
                missionLog = (cur.missionLog + "Budget updated (${clamped.maxRounds} rounds / ${clamped.maxOperations} ops)").takeLast(20)
            )
        )
    }

    fun toggleAutonomousWatcher(watcherId: String) {
        val cur = _autonomousState.value
        val nextSet = if (watcherId in cur.enabledWatchers) {
            cur.enabledWatchers - watcherId
        } else {
            cur.enabledWatchers + watcherId
        }
        val spec = BuiltinAutonomousWatchers.all.firstOrNull { it.id == watcherId }
        val label = spec?.label ?: watcherId
        val verb = if (watcherId in nextSet) "Armed watcher" else "Disarmed watcher"
        publishAutonomousState(
            cur.copy(
                enabledWatchers = nextSet,
                missionLog = (cur.missionLog + "$verb: $label").takeLast(20)
            )
        )
        if (nextSet.isNotEmpty()) {
            ensureWatcherHeartbeatRunning()
            // Run immediate baseline watcher check when armed
            onAutonomousWorkspaceMutation("watcher_armed", label, bypassCooldown = true)
        } else {
            watcherHeartbeatJob?.cancel()
            watcherHeartbeatJob = null
        }
    }

    private fun ensureWatcherHeartbeatRunning() {
        if (watcherHeartbeatJob?.isActive == true) return
        watcherHeartbeatJob = viewModelScope.launch {
            while (_autonomousState.value.enabledWatchers.isNotEmpty()) {
                val intervalMs = _autonomousState.value.budget.clamped().heartbeatIntervalMs
                delay(intervalMs)
                if (_autonomousState.value.enabledWatchers.isNotEmpty()) {
                    runAutonomousHeartbeatTick()
                }
            }
        }
    }

    internal fun runAutonomousHeartbeatTick() {
        val cur = _autonomousState.value
        if (cur.enabledWatchers.isEmpty()) return
        val now = System.currentTimeMillis()
        onAutonomousWorkspaceMutation("heartbeat", "periodic check", bypassCooldown = false, nowMs = now)
    }

    internal fun onAutonomousWorkspaceMutation(
        eventType: String,
        targetSummary: String,
        bypassCooldown: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val cur = _autonomousState.value
        if (cur.enabledWatchers.isEmpty()) return
        val bridge = buildCapabilityBridge()
        var updated = cur.copy(lastHeartbeatMs = if (eventType == "heartbeat") nowMs else cur.lastHeartbeatMs)
        var eventsHandled = cur.watcherEventsHandled
        val newLogs = cur.missionLog.toMutableList()
        var lastSnapId = cur.lastSnapshotId

        if (BuiltinAutonomousWatchers.SNAPSHOT_GUARD in cur.enabledWatchers) {
            val cooldownElapsed = bypassCooldown || (nowMs - lastWatcherSnapshotAtMs >= 15_000L)
            if (cooldownElapsed) {
                val snap = snapshotStore.capture(
                    bridge = bridge,
                    label = "watcher:$eventType",
                    channel = CapabilityChannel.INTERNAL_HARNESS
                )
                if (snap.rootHash != lastWatcherSnapshotHash || bypassCooldown) {
                    lastWatcherSnapshotHash = snap.rootHash
                    lastWatcherSnapshotAtMs = nowMs
                    lastSnapId = snap.snapshotId
                    eventsHandled++
                    newLogs += "Auto-Snapshot (${snap.snapshotId}) on $eventType: $targetSummary"
                }
            }
        }

        if (BuiltinAutonomousWatchers.CODE_HEALTH_AUDIT in cur.enabledWatchers) {
            val codeNodes = bridge.listNodes(includeTrashed = false).filter { it.nodeType == LumenNodeType.CODE }
            val digest = codeNodes.joinToString("|") { "${it.id}:${bridge.readNodePlainText(it).hashCode()}" }
            if (digest != lastCodeAuditHash || bypassCooldown) {
                lastCodeAuditHash = digest
                val emptyCount = codeNodes.count { bridge.readNodePlainText(it).isBlank() }
                val reports = codeNodes.map { n ->
                    val path = bridge.nodePath(n)
                    val txt = bridge.readNodePlainText(n)
                    val langHint = bridge.readNodeContent(n)["lang"] as? String
                    CodeIntelligenceEngine.analyzeFile(path, txt, langHint)
                }
                val braceWarnings = reports.count { r ->
                    r.issues.any { it.rule in setOf("unclosed_delimiter", "unmatched_delimiter", "mismatched_delimiter") }
                }
                val errorFiles = reports.count { it.errorCount > 0 }
                val totalWarnings = reports.sumOf { it.warningCount }
                eventsHandled++
                val auditMsg = if (braceWarnings > 0 || errorFiles > 0 || totalWarnings > 0 || emptyCount > 0) {
                    "Code Audit [$eventType]: ${codeNodes.size} file(s), $braceWarnings brace warning(s), $errorFiles error file(s), $totalWarnings lint warning(s), $emptyCount empty"
                } else {
                    "Code Audit [$eventType]: ${codeNodes.size} file(s) healthy"
                }
                newLogs += auditMsg
                _aiActionsTaken.value = (_aiActionsTaken.value + auditMsg).takeLast(12)
            }
        }

        publishAutonomousState(
            updated.copy(
                lastSnapshotId = lastSnapId,
                watcherEventsHandled = eventsHandled,
                missionLog = newLogs.takeLast(20)
            )
        )
    }

    fun startAutonomousMission(
        goal: String,
        policy: AutonomyPolicy = _autonomousState.value.policy,
        budget: AutonomyBudget = _autonomousState.value.budget,
        roundDecisionOverride: (suspend (AutonomousMissionState) -> AutonomousDecision)? = null,
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> },
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit = { _, _, _ -> }
    ) {
        val trimmedGoal = goal.trim()
        if (trimmedGoal.isEmpty()) {
            showToast("Enter a goal for autonomous execution")
            return
        }
        autonomousJob?.cancel()
        aiJob?.cancel()
        autonomousKillSwitch = false
        activeAutonomousPlanner = roundDecisionOverride
        activeAutonomousExternalHandoff = onExternalEmailHandoff
        activeAutonomousMailCompose = onOpenMailCompose

        val bridge = buildCapabilityBridge()
        val baseline = snapshotStore.capture(
            bridge = bridge,
            label = "auto_baseline",
            channel = CapabilityChannel.INTERNAL_HARNESS
        )
        val clampedBudget = budget.clamped()
        val initial = AutonomousMissionState(
            missionId = DirectorAutonomousEngine.newMissionId(),
            goal = trimmedGoal,
            phase = AutonomyPhase.OBSERVING,
            policy = policy,
            budget = clampedBudget,
            currentRound = 0,
            operationsExecuted = 0,
            consecutiveFailures = 0,
            baselineSnapshotId = baseline.snapshotId,
            lastSnapshotId = baseline.snapshotId,
            lastDecision = "Baseline ${baseline.snapshotId} captured",
            stopReason = null,
            interruptedByRestart = false,
            enabledWatchers = _autonomousState.value.enabledWatchers,
            watcherEventsHandled = _autonomousState.value.watcherEventsHandled,
            lastHeartbeatMs = _autonomousState.value.lastHeartbeatMs,
            missionLog = listOf("Started mission (${policy.label}, max ${clampedBudget.maxRounds} rounds): $trimmedGoal")
        )
        _aiActionsTaken.value = emptyList()
        _aiShareResult.value = null
        publishAutonomousState(initial)
        launchAutonomousLoop(onExternalEmailHandoff, onOpenMailCompose)
    }

    fun pauseAutonomousMission(reason: String = "Paused by user") {
        autonomousJob?.cancel()
        val cur = _autonomousState.value
        if (cur.phase == AutonomyPhase.IDLE ||
            cur.phase == AutonomyPhase.COMPLETED ||
            cur.phase == AutonomyPhase.STOPPED ||
            cur.phase == AutonomyPhase.BUDGET_EXHAUSTED
        ) {
            return
        }
        publishAutonomousState(
            cur.copy(
                phase = AutonomyPhase.PAUSED_BY_USER,
                stopReason = reason,
                interruptedByRestart = false,
                missionLog = (cur.missionLog + reason).takeLast(20)
            )
        )
    }

    fun resumeAutonomousMission(
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit = activeAutonomousExternalHandoff,
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit = activeAutonomousMailCompose
    ) {
        val cur = _autonomousState.value
        if (cur.goal.isBlank()) return
        if (cur.phase == AutonomyPhase.PAUSED_FOR_APPROVAL && _coreState.value is CoreOrchestrationState.AwaitingApproval) {
            approveCorePlan(onExternalEmailHandoff, onOpenMailCompose)
            return
        }
        autonomousKillSwitch = false
        activeAutonomousExternalHandoff = onExternalEmailHandoff
        activeAutonomousMailCompose = onOpenMailCompose
        publishAutonomousState(
            cur.copy(
                phase = AutonomyPhase.OBSERVING,
                stopReason = null,
                interruptedByRestart = false,
                missionLog = (cur.missionLog + "Resumed autonomous mission from round ${cur.currentRound + 1}").takeLast(20)
            )
        )
        launchAutonomousLoop(onExternalEmailHandoff, onOpenMailCompose)
    }

    fun stopAutonomousMission(reason: String = "Stopped by user") {
        autonomousKillSwitch = true
        autonomousJob?.cancel()
        aiJob?.cancel()
        val cur = _autonomousState.value
        if (cur.missionId.isNotBlank() || cur.goal.isNotBlank()) {
            publishAutonomousState(
                cur.copy(
                    phase = AutonomyPhase.STOPPED,
                    stopReason = reason,
                    interruptedByRestart = false,
                    missionLog = (cur.missionLog + reason).takeLast(20)
                )
            )
        }
        if (_coreState.value is CoreOrchestrationState.AwaitingApproval ||
            _coreState.value is CoreOrchestrationState.Planning ||
            _coreState.value is CoreOrchestrationState.Executing
        ) {
            explicitDiscardRequested = true
            publishAndPersistCoreState(CoreOrchestrationState.Idle)
            explicitDiscardRequested = false
        }
        _aiState.value = AiUiState.Idle
    }

    fun emergencyKillAutonomousMission(reason: String = "Emergency stop activated") {
        autonomousKillSwitch = true
        autonomousJob?.cancel()
        aiJob?.cancel()
        viewModelScope.launch {
            sandboxProcessManager.list(limit = 20, statusFilter = "running").forEach { proc ->
                sandboxProcessManager.cancel(proc.pid, force = true, reason = reason)
            }
        }
        stopAutonomousMission(reason)
        showToast(reason)
    }

    private fun launchAutonomousLoop(
        onExternalEmailHandoff: (to: String, subject: String, body: String) -> Unit,
        onOpenMailCompose: (to: String, subject: String, body: String) -> Unit
    ) {
        autonomousJob?.cancel()
        autonomousJob = viewModelScope.launch {
            while (true) {
                val cur = _autonomousState.value
                if (autonomousKillSwitch) {
                    publishAutonomousState(
                        cur.copy(
                            phase = AutonomyPhase.STOPPED,
                            stopReason = "Stopped by kill switch",
                            missionLog = (cur.missionLog + "Stopped by kill switch").takeLast(20)
                        )
                    )
                    return@launch
                }

                val budgetError = DirectorAutonomousEngine.checkBudget(cur)
                if (budgetError != null) {
                    publishAutonomousState(
                        cur.copy(
                            phase = AutonomyPhase.BUDGET_EXHAUSTED,
                            stopReason = budgetError,
                            missionLog = (cur.missionLog + "Budget stop: $budgetError").takeLast(20)
                        )
                    )
                    showToast(budgetError)
                    return@launch
                }

                val bridge = buildCapabilityBridge()
                val diffFromBaseline = cur.baselineSnapshotId?.let { snapId ->
                    snapshotStore.diff(snapId, null, bridge)
                }
                publishAutonomousState(cur.copy(phase = AutonomyPhase.OBSERVING))

                val observation = DirectorAutonomousEngine.observeWorkspaceSummary(
                    mission = cur,
                    bridge = bridge,
                    diffFromBaseline = diffFromBaseline
                )
                val space = _currentSpace.value
                val activeNode = activeNodeFor(space)
                val activeContent = activeNode?.let { activeContentFor(it.id) } ?: emptyMap()
                val contacts = currentContacts()
                val screenContext = buildScreenContextSummary(space, activeNode, activeContent, contacts)

                val planner = activeAutonomousPlanner
                val decision = if (planner != null) {
                    planner(cur)
                } else {
                    DirectorAutonomousEngine.deterministicNextRound(cur, bridge)
                }

                val roundNum = cur.currentRound + 1
                if (decision.goalSatisfied || decision.operations.isEmpty()) {
                    val finalSnap = snapshotStore.capture(
                        bridge = bridge,
                        label = "auto_complete_${cur.missionId}",
                        channel = CapabilityChannel.INTERNAL_HARNESS
                    )
                    val summaryMsg = decision.reasoning.ifBlank { "Autonomous goal satisfied." }
                    publishAutonomousState(
                        cur.copy(
                            phase = AutonomyPhase.COMPLETED,
                            lastSnapshotId = finalSnap.snapshotId,
                            lastDecision = decision.nextSummary.ifBlank { "Goal verified" },
                            stopReason = summaryMsg,
                            interruptedByRestart = false,
                            missionLog = (cur.missionLog + "Complete after $roundNum round(s): $summaryMsg").takeLast(20)
                        )
                    )
                    _aiState.value = AiUiState.Success(summaryMsg)
                    showToast("Autonomous mission complete")
                    return@launch
                }

                val resolvedContacts = try {
                    contacts.ifEmpty { repository.getContactsOnce(currentUserId) }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    contacts
                }
                val rawPlan = AiAgentPlan(
                    reply = decision.reasoning,
                    operations = decision.operations,
                    summary = decision.nextSummary.ifBlank { "Autonomous round $roundNum" }
                )
                val autoPredictedPaths = predictPlanTargetPaths(rawPlan.operations, activeNode, bridge)
                val autoPathResolver: (Int, AiScreenOperation) -> String? = { idx, _ -> autoPredictedPaths.getOrNull(idx) }
                val steps = CoreRiskClassifier.buildPlanSteps(
                    plan = rawPlan,
                    activeSpace = space,
                    activeNodeName = activeNode?.name,
                    contacts = resolvedContacts,
                    bridge = bridge,
                    bridgedPathResolver = autoPathResolver
                )
                if (steps.isEmpty()) {
                    publishAutonomousState(
                        cur.copy(
                            phase = AutonomyPhase.COMPLETED,
                            lastDecision = "No executable operations remained",
                            stopReason = decision.reasoning,
                            missionLog = (cur.missionLog + "Completed: no remaining operations").takeLast(20)
                        )
                    )
                    return@launch
                }

                // Respect autonomy policy escalation boundary
                val escalationReason = DirectorAutonomousEngine.escalationReasonForPolicy(cur.policy, steps)
                if (escalationReason != null) {
                    val pausedState = cur.copy(
                        phase = AutonomyPhase.PAUSED_FOR_APPROVAL,
                        lastDecision = decision.nextSummary,
                        stopReason = escalationReason,
                        missionLog = (cur.missionLog + "Round $roundNum paused: $escalationReason").takeLast(20)
                    )
                    publishAutonomousState(pausedState)
                    _aiState.value = AiUiState.Idle
                    publishAndPersistCoreState(
                        CoreOrchestrationState.AwaitingApproval(
                            intent = cur.goal,
                            summary = "[Auto Round $roundNum] ${decision.nextSummary}",
                            steps = steps,
                            requiresPermission = true,
                            revisionCount = 0,
                            taskId = cur.missionId.ifBlank { DirectorJournalStore.newTaskId() },
                            baselineSnapshotId = cur.baselineSnapshotId,
                            cycle = roundNum,
                            approvalReason = escalationReason,
                            executionLog = listOf(escalationReason)
                        )
                    )
                    return@launch
                }

                publishAutonomousState(
                    cur.copy(
                        phase = AutonomyPhase.RUNNING,
                        lastDecision = decision.nextSummary,
                        missionLog = (cur.missionLog + "Round $roundNum: ${decision.nextSummary}").takeLast(20)
                    )
                )

                val autoTaskId = cur.missionId.ifBlank { DirectorJournalStore.newTaskId() }
                val grantedSteps = AuthorizationPolicyEvaluator.grantForExecution(
                    steps = steps,
                    taskId = autoTaskId,
                    bridgedPathResolver = autoPathResolver
                )
                executeCoreSteps(
                    taskId = autoTaskId,
                    intent = cur.goal,
                    summary = "[Auto Round $roundNum] ${decision.nextSummary}",
                    reply = decision.reasoning,
                    steps = grantedSteps,
                    revisionCount = 0,
                    cycle = roundNum,
                    baselineSnapshotId = cur.baselineSnapshotId,
                    existingLog = listOf("Autonomous round $roundNum (${cur.policy.label})"),
                    initialActiveNode = activeNode,
                    onExternalEmailHandoff = onExternalEmailHandoff,
                    onOpenMailCompose = onOpenMailCompose
                )

                val postCore = _coreState.value
                val after = _autonomousState.value
                when (postCore) {
                    is CoreOrchestrationState.Completed -> {
                        val executedDelta = postCore.steps.count { it.status == CoreStepStatus.DONE }
                        val roundSnap = snapshotStore.capture(
                            bridge = bridge,
                            label = "auto_r$roundNum",
                            channel = CapabilityChannel.INTERNAL_HARNESS
                        )
                        val doneSummary = postCore.steps.filter { it.status == CoreStepStatus.DONE }
                            .joinToString(", ") { it.capabilityId ?: it.toolLabel }
                        publishAutonomousState(
                            after.copy(
                                currentRound = after.currentRound + 1,
                                operationsExecuted = after.operationsExecuted + executedDelta,
                                consecutiveFailures = 0,
                                lastSnapshotId = roundSnap.snapshotId,
                                missionLog = (after.missionLog + "Round $roundNum OK ($doneSummary)").takeLast(20)
                            )
                        )
                    }
                    is CoreOrchestrationState.AwaitingApproval -> {
                        val executedDelta = postCore.steps.count { it.status == CoreStepStatus.DONE }
                        publishAutonomousState(
                            after.copy(
                                phase = AutonomyPhase.PAUSED_FOR_APPROVAL,
                                operationsExecuted = after.operationsExecuted + executedDelta,
                                stopReason = postCore.approvalReason ?: "Approval required mid-round",
                                missionLog = (after.missionLog + "Round $roundNum paused mid-flight for approval").takeLast(20)
                            )
                        )
                        return@launch
                    }
                    is CoreOrchestrationState.RecoveryNeeded -> {
                        val executedDelta = postCore.steps.count { it.status == CoreStepStatus.DONE }
                        val nextFailures = after.consecutiveFailures + 1
                        val failedUpdate = after.copy(
                            currentRound = after.currentRound + 1,
                            operationsExecuted = after.operationsExecuted + executedDelta,
                            consecutiveFailures = nextFailures,
                            stopReason = postCore.reason,
                            missionLog = (after.missionLog + "Round $roundNum failed: ${postCore.reason}").takeLast(20)
                        )
                        val postFailBudget = DirectorAutonomousEngine.checkBudget(failedUpdate)
                        if (postFailBudget != null) {
                            publishAutonomousState(
                                failedUpdate.copy(
                                    phase = AutonomyPhase.BUDGET_EXHAUSTED,
                                    stopReason = postFailBudget,
                                    missionLog = (failedUpdate.missionLog + postFailBudget).takeLast(20)
                                )
                            )
                        } else {
                            publishAutonomousState(
                                failedUpdate.copy(phase = AutonomyPhase.PAUSED_BY_USER)
                            )
                        }
                        return@launch
                    }
                    else -> {
                        publishAutonomousState(after.copy(phase = AutonomyPhase.PAUSED_BY_USER))
                        return@launch
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Persistent Background Operating Environment Controls
    // -------------------------------------------------------------------------

    fun setBackgroundPersistenceEnabled(enabled: Boolean) {
        val action = if (enabled) "enable_persistent" else "disable_persistent"
        launchAppCapability("bg.control", mapOf("action" to action))
        showToast(if (enabled) "Background OS persistence enabled" else "Background OS persistence disabled")
    }

    fun setBackgroundDaemonEnabled(enabled: Boolean) {
        val action = if (enabled) "start_daemon" else "stop_daemon"
        launchAppCapability("bg.control", mapOf("action" to action))
        showToast(if (enabled) "Luna.OsX background daemon started" else "Luna.OsX background daemon stopped")
    }

    fun setBackgroundIntervalMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(15, 720)
        launchAppCapability(
            "bg.control",
            mapOf("action" to "enable_persistent", "interval_minutes" to clamped)
        )
        showToast("Background sweep cadence: ${clamped}m")
    }

    fun setBackgroundWatchdogs(
        snapshotEnabled: Boolean? = null,
        codeAuditEnabled: Boolean? = null,
        checkpointRecoveryEnabled: Boolean? = null
    ) {
        val mgr = backgroundManager
        if (mgr != null) {
            mgr.setWatchdogOptions(snapshotEnabled, codeAuditEnabled, checkpointRecoveryEnabled)
        } else {
            _fallbackBgState.update { cur ->
                cur.copy(
                    config = cur.config.copy(
                        watchdogSnapshotEnabled = snapshotEnabled ?: cur.config.watchdogSnapshotEnabled,
                        watchdogCodeAuditEnabled = codeAuditEnabled ?: cur.config.watchdogCodeAuditEnabled,
                        autoCheckpointRecoveryCheck = checkpointRecoveryEnabled ?: cur.config.autoCheckpointRecoveryCheck
                    )
                )
            }
        }
    }

    fun runBackgroundSweepNow() {
        launchAppCapability("bg.control", mapOf("action" to "run_sweep_now"))
        showToast("Running background maintenance sweep")
    }

    fun enqueueWorkManagerSweep() {
        launchAppCapability("bg.control", mapOf("action" to "enqueue_workmanager"))
        showToast("Queued WorkManager sweep")
    }

    fun scheduleBackgroundCapabilityJob(
        capabilityId: String,
        args: Map<String, Any?> = emptyMap(),
        intervalMinutes: Int = 15,
        label: String = ""
    ) {
        launchAppCapability(
            "bg.schedule",
            mapOf(
                "capability" to capabilityId,
                "args" to args,
                "interval_minutes" to intervalMinutes.coerceIn(15, 720),
                "label" to label
            )
        )
        showToast("Scheduled $capabilityId every ${intervalMinutes.coerceIn(15, 720)}m")
    }

    fun cancelBackgroundJob(jobId: String) {
        launchAppCapability("bg.control", mapOf("action" to "cancel_job", "job_id" to jobId))
    }

    fun toggleBackgroundJob(jobId: String) {
        launchAppCapability("bg.control", mapOf("action" to "toggle_job", "job_id" to jobId))
    }

    fun controlSystemService(serviceId: String, action: String) {
        launchAppCapability(
            "sys.service_control",
            mapOf("service_id" to serviceId, "action" to action)
        )
        showToast("Service $serviceId: $action")
    }

    fun sendIpcTestPing(recipient: String = "daemon") {
        val mgr = backgroundManager
        if (mgr != null) {
            mgr.sendIpcTestPing(sender = "ui", recipient = recipient)
        } else {
            launchAppCapability(
                "ipc.send",
                mapOf("sender" to "ui", "recipient" to recipient, "topic" to "os.ping", "payload" to "{}")
            )
        }
        showToast("IPC ping sent -> $recipient")
    }

    fun refreshHardwareAndDiagnostics() {
        backgroundManager?.hardwareMonitor?.refresh()
        backgroundManager?.diagnosticsEngine?.runDiagnosticHealthCheck()
    }

    fun runAutoRecoveryNow() {
        launchAppCapability("diag.recover", emptyMap())
        showToast("Running OS diagnostics auto-recovery")
    }

    fun runSelfDiagnosticNow(focusPath: String? = null) {
        val args = buildMap<String, Any?> {
            if (!focusPath.isNullOrBlank()) put("focus_path", focusPath)
        }
        launchAppCapability("diag.self_check", args)
        showToast("Running multi-layer self-diagnostic")
    }

    fun isolateProblemNow(symptom: String = "", targetPath: String? = null) {
        val args = buildMap<String, Any?> {
            if (symptom.isNotBlank()) put("symptom", symptom)
            if (!targetPath.isNullOrBlank()) put("target_path", targetPath)
        }
        launchAppCapability("diag.isolate", args)
        showToast("Isolating root cause across layers")
    }

    fun runSelfRepairNow(targetPath: String? = null) {
        val args = buildMap<String, Any?> {
            if (!targetPath.isNullOrBlank()) put("target_path", targetPath)
            put("include_code_repairs", true)
            put("dry_run", false)
        }
        launchAppCapability("diag.repair", args)
        showToast("Running verified self-repair")
    }

    fun analyzeActiveCodeFile(node: LumenNode) {
        val bridge = buildCapabilityBridge()
        val path = bridge.nodePath(node)
        viewModelScope.launch {
            val res = invokeCapabilityForInspector(
                "code.analyze",
                mapOf("path" to path, "include_symbols" to true)
            )
            showToast(res.summary)
        }
    }

    fun runActiveCodeTests(node: LumenNode) {
        val bridge = buildCapabilityBridge()
        val path = bridge.nodePath(node)
        viewModelScope.launch {
            val res = invokeCapabilityForInspector(
                "code.eval_test",
                mapOf("target_path" to path, "max_steps" to 10_000)
            )
            showToast(res.summary)
        }
    }

    fun triggerHardwareHaptic(pattern: String = "tick") {
        backgroundManager?.hardwareMonitor?.triggerHaptic(pattern)
    }

    fun submitUnattendedOrder(
        prompt: String,
        preAuthorizedExternal: Boolean = false,
        speakOnComplete: Boolean = false
    ) {
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            showToast("Enter an order or goal first")
            return
        }
        val policyWire = _autonomousState.value.policy.wire
        launchAppCapability(
            capabilityId = "order.submit",
            args = mapOf(
                "prompt" to clean,
                "source" to "ui",
                "policy" to policyWire,
                "pre_authorized" to preAuthorizedExternal,
                "notify_on_complete" to true,
                "speak_on_complete" to speakOnComplete,
                "max_rounds" to 5
            )
        )
        showToast("Queued unattended order for background execution")
    }

    fun approveOrder(orderId: String) {
        launchAppCapability("order.control", mapOf("order_id" to orderId, "action" to "approve"))
        showToast("Approved order $orderId")
    }

    fun cancelOrder(orderId: String) {
        launchAppCapability("order.control", mapOf("order_id" to orderId, "action" to "cancel"))
        showToast("Cancelled order $orderId")
    }

    fun retryOrder(orderId: String) {
        launchAppCapability("order.control", mapOf("order_id" to orderId, "action" to "retry"))
        showToast("Re-queued order $orderId")
    }

    fun refreshDeviceState() {
        backgroundManager?.deviceInteractionEngine?.inspectDeviceState()
    }

    fun testDeviceNotify() {
        launchAppCapability(
            "device.notify",
            mapOf(
                "title" to "Luna.OsX Device Bridge",
                "message" to "Background device alerts are connected and ready.",
                "priority" to "high"
            )
        )
    }

    fun testDeviceSpeak() {
        launchAppCapability(
            "device.audio",
            mapOf(
                "action" to "speak",
                "speak_text" to "Luna OS device bridge ready for unattended execution."
            )
        )
    }

    fun installPluginById(idOrSource: String) {
        val clean = idOrSource.trim()
        if (clean.isEmpty()) return
        launchAppCapability("plugin.install", mapOf("plugin_id" to clean, "enable" to true))
        showToast("Installing plugin $clean")
    }

    fun togglePluginEnabled(pluginId: String, enable: Boolean) {
        val act = if (enable) "enable" else "disable"
        launchAppCapability("plugin.manage", mapOf("plugin_id" to pluginId, "action" to act))
        showToast("${if (enable) "Enabled" else "Disabled"} plugin $pluginId")
    }

    fun runPluginWorkflow(pluginId: String) {
        launchAppCapability("plugin.manage", mapOf("plugin_id" to pluginId, "action" to "run"))
        showToast("Executed plugin workflow: $pluginId")
    }

    fun uninstallPlugin(pluginId: String) {
        launchAppCapability("plugin.manage", mapOf("plugin_id" to pluginId, "action" to "uninstall", "confirm" to true))
        showToast("Uninstalled plugin $pluginId")
    }

    fun startRemoteServer(port: Int = 8765, host: String = "127.0.0.1") {
        launchAppCapability("remote.server", mapOf("action" to "start", "port" to port, "host" to host))
        showToast("Starting remote control server on $host:$port")
    }

    fun stopRemoteServer() {
        launchAppCapability("remote.server", mapOf("action" to "stop"))
        showToast("Remote control server stopped")
    }

    fun rotateRemoteToken() {
        launchAppCapability("remote.server", mapOf("action" to "rotate_token"))
        showToast("Rotated remote pairing token")
    }

    fun approveRemoteTakeover(sessionId: String? = null) {
        val args = buildMap<String, Any?> {
            put("action", "approve")
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }
        launchAppCapability("remote.session", args)
        showToast("Approved remote device control session")
    }

    fun denyRemoteTakeover(sessionId: String? = null) {
        val args = buildMap<String, Any?> {
            put("action", "deny")
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }
        launchAppCapability("remote.session", args)
        showToast("Denied remote control request")
    }

    fun revokeRemoteTakeover(sessionId: String? = null) {
        val args = buildMap<String, Any?> {
            put("action", "revoke")
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }
        launchAppCapability("remote.session", args)
        showToast("Revoked remote device control")
    }

    fun emergencyStopRemoteAccess() {
        launchAppCapability("remote.session", mapOf("action" to "emergency_stop"))
        showToast("Emergency stop: remote control halted")
    }

    fun clearRemoteEmergencyStop() {
        remoteAccessManagerRef.clearEmergencyStop(localUserConfirmed = true)
        showToast("Cleared remote emergency lock")
    }

    fun remoteAccessManager(): com.example.os.RemoteAccessManager = remoteAccessManagerRef

    // ---- In-App Browser, GitHub Auth, and Consent-Gated Screen Access Helpers ----

    fun openInAppBrowser(url: String? = null) {
        browserController.openUrl(url?.takeIf { it.isNotBlank() } ?: "https://en.wikipedia.org")
    }

    fun closeInAppBrowser() {
        browserController.close()
    }

    fun scrapeBrowserPageToDocs(rawUrl: String) {
        viewModelScope.launch {
            val res = webEngine.scrapePage(rawUrl = rawUrl)
            if (!res.ok) {
                showToast(res.errorMessage ?: "Could not scrape page")
                return@launch
            }
            val title = res.title.ifBlank { res.finalUrl.substringAfterLast('/').ifBlank { "Web Extract" } }
            val md = res.toMarkdownSummary()
            val html = md.lines().joinToString("") { line ->
                "<p>${HtmlSanitizer.escapeHtml(line).ifEmpty { "<br>" }}</p>"
            }
            createFile(LumenNodeType.DOC, "root", "$title (Scraped)", mapOf("html" to html))
            browserController.close()
            showToast("Saved scraped page to Docs")
        }
    }

    fun connectGitHubToken(token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) {
            showToast("Enter a GitHub Personal Access Token")
            return
        }
        viewModelScope.launch {
            val verify = gitHubClient.getAuthenticatedUser(clean)
            if (verify["ok"] == true) {
                val login = (verify["login"] as? String).orEmpty()
                preferences.saveGitHubCredentials(clean, login)
                showToast("Connected GitHub as @$login")
            } else {
                showToast((verify["error_message"] as? String) ?: "Invalid GitHub token")
            }
        }
    }

    fun disconnectGitHub() {
        viewModelScope.launch {
            preferences.clearGitHubCredentials()
            showToast("Disconnected GitHub credentials")
        }
    }

    fun toggleScreenAccess(allowed: Boolean) {
        viewModelScope.launch {
            preferences.setScreenAccessAllowed(allowed)
            screenAccessController.setConsentAllowed(allowed)
            showToast(if (allowed) "Screen vision & interaction enabled" else "Screen vision & interaction disabled")
        }
    }

    fun respondToScreenConsentPrompt(allow: Boolean) {
        if (allow) {
            toggleScreenAccess(true)
        } else {
            screenAccessController.dismissConsentPrompt()
        }
    }

    fun dismissScreenPulse() {
        screenAccessController.clearPulse()
    }

    fun attachScreenWindow(window: android.view.Window?, rootView: android.view.View?) {
        screenAccessController.attachWindow(
            window = window,
            rootView = rootView,
            activeSpaceProvider = { _currentSpace.value.key },
            onNavigateSpace = { spaceKey ->
                val target = LumenSpace.fromKey(spaceKey)
                navigateTo(target)
                true
            }
        )
    }

    fun registerScreenTarget(target: com.example.os.ScreenUiTarget) {
        screenAccessController.registerTarget(target)
    }

    fun unregisterScreenTarget(tag: String) {
        screenAccessController.unregisterTarget(tag)
    }

    override fun onCleared() {
        screenAccessController.attachWindow(null, null)
        backgroundManager?.setLiveUiBridgeProvider(null)
        autonomousJob?.cancel()
        watcherHeartbeatJob?.cancel()
        sandboxProcessManager.shutdown()
        runCatching { aiRepository.localManager()?.close() }
        super.onCleared()
    }

    private companion object {
        const val TAG = "LumenVM"
        val CHAT_IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")
        val CHAT_TEXT_MIMES = setOf(
            "application/json",
            "application/xml",
            "application/javascript",
            "application/x-javascript",
            "application/x-python-code"
        )
        val CHAT_TEXT_EXTENSIONS = setOf(
            "txt", "md", "markdown", "csv", "tsv", "json", "kt", "kts", "java",
            "js", "mjs", "ts", "tsx", "jsx", "py", "html", "htm", "xml",
            "yaml", "yml", "gradle", "sh", "bash", "sql", "css", "log",
            "properties", "toml", "c", "cpp", "h", "hpp", "rs", "go", "ini", "lumen"
        )
    }
}
