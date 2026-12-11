package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ai.AiAction
import com.example.data.ai.AiUiState
import com.example.data.ai.LunaChatAttachment
import com.example.data.ai.local.AiEngineMode
import com.example.data.ai.local.InstalledLocalModel
import com.example.data.ai.local.LocalInferenceStatus
import com.example.data.model.LumenContact
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.model.ShareContentResult
import com.example.domain.AuthorizationCategory
import com.example.domain.AutonomousMissionState
import com.example.domain.AutonomyPhase
import com.example.domain.AutonomyPolicy
import com.example.domain.BuiltinAutonomousWatchers
import com.example.domain.ContactResolution
import com.example.domain.CoreOrchestrationState
import com.example.domain.CorePlannedStep
import com.example.domain.CoreRiskLevel
import com.example.domain.CoreStepStatus
import com.example.domain.LunaCoreTelemetrySnapshot
import com.example.domain.SpecialistAgentRole
import com.example.os.LumenOrderRecord
import com.example.os.OrderStatus
import com.example.ui.LunaChatMessage
import com.example.ui.RingMode
import com.example.ui.theme.CodeGradEnd
import com.example.ui.theme.CodeGradStart
import com.example.ui.theme.DocGradEnd
import com.example.ui.theme.DocGradStart
import com.example.ui.theme.FolderGradEnd
import com.example.ui.theme.FolderGradStart
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet
import com.example.ui.theme.MailGradEnd
import com.example.ui.theme.MailGradStart
import com.example.ui.theme.MediaGradEnd
import com.example.ui.theme.MediaGradStart
import com.example.ui.theme.SheetGradEnd
import com.example.ui.theme.SheetGradStart
import com.example.ui.theme.SlidesGradEnd
import com.example.ui.theme.SlidesGradStart
import com.example.ui.theme.TelemetryFontFamily

private data class FloatingSpaceTile(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val gradient: List<Color>,
    val active: Boolean = false,
    val onClick: () -> Unit
)

private fun spaceGradient(space: LumenSpace): List<Color> = when (space) {
    LumenSpace.HOME -> listOf(LumenViolet, LumenCyan)
    LumenSpace.ACTIVITY -> listOf(LumenCyan, LumenMint)
    LumenSpace.FILES -> listOf(FolderGradStart, FolderGradEnd)
    LumenSpace.DOCS -> listOf(DocGradStart, DocGradEnd)
    LumenSpace.SHEETS -> listOf(SheetGradStart, SheetGradEnd)
    LumenSpace.SLIDES -> listOf(SlidesGradStart, SlidesGradEnd)
    LumenSpace.MEDIA -> listOf(MediaGradStart, MediaGradEnd)
    LumenSpace.MAIL -> listOf(MailGradStart, MailGradEnd)
    LumenSpace.CODE -> listOf(CodeGradStart, CodeGradEnd)
}

@Composable
fun LumenFloatingSpacesOverlay(
    mode: RingMode,
    currentSpace: LumenSpace,
    spaceFileSummary: (LumenSpace) -> String,
    activeFileName: String?,
    activeCellRef: String,
    coreState: CoreOrchestrationState,
    aiState: AiUiState,
    aiLastAction: AiAction?,
    actionsTaken: List<String>,
    canUndoAi: Boolean,
    alwaysPreviewPlan: Boolean,
    shareResult: ShareContentResult?,
    contacts: List<LumenContact>,
    onDismiss: () -> Unit,
    onSwitchMode: (RingMode) -> Unit,
    onNavigate: (LumenSpace) -> Unit,
    onCreateFile: (LumenNodeType) -> Unit,
    onImportDevice: () -> Unit,
    onComposeMail: () -> Unit,
    onOpenPalette: () -> Unit,
    onOpenFan: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCapabilitiesInspector: () -> Unit = {},
    onRunAction: (AiAction, String) -> Unit,
    onStopAi: () -> Unit,
    onApplyAiResult: () -> Unit,
    onUndoAi: () -> Unit,
    onToggleAlwaysPreview: (Boolean) -> Unit,
    onToggleCoreStep: (String) -> Unit,
    onSelectCoreStepContact: (String, LumenContact) -> Unit,
    onQuickAddCoreContact: (String, String, String) -> Unit,
    onApproveCorePlan: () -> Unit,
    onCancelCorePlan: () -> Unit,
    onResumeCorePlan: () -> Unit = {},
    onReplanCorePlan: () -> Unit = {},
    onSkipCoreStepAndResume: () -> Unit = {},
    onRollbackCoreSnapshot: () -> Unit = {},
    onDismissRecovery: () -> Unit = {},
    onPickShareContact: (LumenContact, String) -> Unit,
    onQuickAddAndShare: (String, String, String) -> Unit,
    onShareViaDeviceApps: (String, String) -> Unit,
    onUpdateContactEmailAndRetry: (LumenContact, String, String) -> Unit,
    onClearShareResult: () -> Unit,
    onAddTray: (String) -> Unit,
    autonomousState: AutonomousMissionState = AutonomousMissionState(),
    onSetAutonomyPolicy: (AutonomyPolicy) -> Unit = {},
    onStartAutonomousMission: (String) -> Unit = {},
    onPauseAutonomousMission: () -> Unit = {},
    onResumeAutonomousMission: () -> Unit = {},
    onEmergencyKillAutonomous: () -> Unit = {},
    onToggleAutonomousWatcher: (String) -> Unit = {},
    unattendedOrders: List<LumenOrderRecord> = emptyList(),
    onSubmitUnattendedOrder: (prompt: String, preAuthorized: Boolean, speakOnComplete: Boolean) -> Unit = { _, _, _ -> },
    onApproveOrder: (String) -> Unit = {},
    onCancelOrder: (String) -> Unit = {},
    onRetryOrder: (String) -> Unit = {},
    coreTelemetry: LunaCoreTelemetrySnapshot = LunaCoreTelemetrySnapshot(),
    onRunLunaObjective: (String) -> Unit = {},
    onCollectLunaResources: () -> Unit = {},
    onResumeLunaObjective: () -> Unit = {},
    onExplainLuna: () -> Unit = {},
    pluginRegistry: com.example.os.PluginRegistrySnapshot = com.example.os.PluginRegistrySnapshot(),
    remoteAccess: com.example.os.RemoteAccessSnapshot = com.example.os.RemoteAccessSnapshot(),
    onApproveRemoteSession: (String?) -> Unit = {},
    onRevokeRemoteSession: (String?) -> Unit = {},
    onEmergencyStopRemote: () -> Unit = {},
    onOpenPluginsAndRemoteInspector: () -> Unit = {},
    chatHistory: List<LunaChatMessage> = emptyList(),
    onClearChatHistory: () -> Unit = {},
    aiEngineMode: AiEngineMode = AiEngineMode.AUTO,
    localInferenceStatus: LocalInferenceStatus = LocalInferenceStatus(),
    installedLocalModels: List<InstalledLocalModel> = emptyList(),
    onSetAiEngineMode: (AiEngineMode) -> Unit = {},
    onImportLocalModel: () -> Unit = {},
    onLoadLocalModel: (String) -> Unit = {},
    onUnloadLocalModel: () -> Unit = {},
    onDeleteLocalModel: (String) -> Unit = {},
    longTermMemories: List<com.example.os.LocalMemoryEntry> = emptyList(),
    onDeleteLongTermMemory: (String) -> Unit = {},
    pendingAttachments: List<LunaChatAttachment> = emptyList(),
    onPickChatImage: () -> Unit = {},
    onPickChatFile: () -> Unit = {},
    onRemovePendingAttachment: (String) -> Unit = {},
    screenAccessAllowed: Boolean = false,
    githubUsername: String = "",
    githubConnected: Boolean = false,
    onOpenInAppBrowser: (String?) -> Unit = {},
    onToggleScreenAccess: (Boolean) -> Unit = {},
    onConnectGitHub: (String) -> Unit = {},
    onDisconnectGitHub: () -> Unit = {}
) {
    val ext = LocalLumenColors.current
    val backdropInteraction = remember { MutableInteractionSource() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        ext.glassModalScrim,
                        ext.glassModalScrim.copy(alpha = (ext.glassModalScrim.alpha * 0.88f).coerceIn(0.24f, 0.72f)),
                        ext.glassModalScrim.copy(alpha = (ext.glassModalScrim.alpha * 1.12f).coerceIn(0.32f, 0.78f))
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        val isWide = maxWidth >= 560.dp

        // Dedicated backdrop tap layer behind floating cards (avoids merging descendant semantics)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = backdropInteraction,
                    indication = null,
                    onClick = onDismiss
                )
        )

        // Top Floating Mode Switcher (Spaces · Create · Luna)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp, start = 16.dp, end = 16.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            GlassCard(
                tier = GlassTier.ELEVATED,
                shape = CircleShape,
                modifier = Modifier.pointerInput(Unit) { detectTapGestures {} }
            ) {
                Row(
                    modifier = Modifier.padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ModePillTab(
                        label = "Spaces",
                        icon = Icons.Rounded.GridView,
                        selected = mode == RingMode.SPACES,
                        accent = LumenCyan,
                        modifier = Modifier.testTag("ring_mode_spaces"),
                        onClick = { onSwitchMode(RingMode.SPACES) }
                    )
                    ModePillTab(
                        label = "+ Create",
                        icon = null,
                        selected = mode == RingMode.CREATE,
                        accent = LumenMint,
                        modifier = Modifier.testTag("ring_mode_toggle"),
                        onClick = { onSwitchMode(if (mode == RingMode.CREATE) RingMode.SPACES else RingMode.CREATE) }
                    )
                    ModePillTab(
                        label = "Luna",
                        icon = Icons.Rounded.AutoAwesome,
                        selected = mode == RingMode.CORE,
                        accent = LumenViolet,
                        modifier = Modifier.testTag("orb_mode_core"),
                        onClick = { onSwitchMode(RingMode.CORE) }
                    )
                }
            }
        }

        // Elevated Floating Spatial Grid for SPACES & CREATE (positioned high in upper-center canvas)
        if (mode == RingMode.SPACES || mode == RingMode.CREATE) {
            var revealed by remember(mode) { mutableStateOf(false) }
            LaunchedEffect(mode) { revealed = true }

            val gridAlpha by animateFloatAsState(
                targetValue = if (revealed) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                label = "spatialGridAlpha"
            )
            val gridLift by animateFloatAsState(
                targetValue = if (revealed) 0f else -28f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
                label = "spatialGridLift"
            )

            val tiles = remember(mode, currentSpace) {
                if (mode == RingMode.SPACES) {
                    LumenSpace.navigable.map { sp ->
                        FloatingSpaceTile(
                            id = "go_${sp.key}",
                            title = sp.label,
                            subtitle = spaceFileSummary(sp),
                            icon = spaceIcon(sp),
                            gradient = spaceGradient(sp),
                            active = sp == currentSpace,
                            onClick = { onNavigate(sp) }
                        )
                    }
                } else {
                    listOf(
                        FloatingSpaceTile("new_doc", "New Doc", "Rich editor canvas", Icons.Rounded.Description, listOf(DocGradStart, DocGradEnd)) {
                            onCreateFile(LumenNodeType.DOC)
                        },
                        FloatingSpaceTile("new_sheet", "New Sheet", "Formulas & grid", Icons.Rounded.TableChart, listOf(SheetGradStart, SheetGradEnd)) {
                            onCreateFile(LumenNodeType.SHEET)
                        },
                        FloatingSpaceTile("new_slides", "New Deck", "Visual presentation", Icons.Rounded.Slideshow, listOf(SlidesGradStart, SlidesGradEnd)) {
                            onCreateFile(LumenNodeType.SLIDES)
                        },
                        FloatingSpaceTile("new_code", "New Code", "Live source preview", Icons.Rounded.Code, listOf(CodeGradStart, CodeGradEnd)) {
                            onCreateFile(LumenNodeType.CODE)
                        },
                        FloatingSpaceTile("ring_import", "Import File", "Sanitized .lumen / doc", Icons.Rounded.FileUpload, listOf(LumenCyan, LumenViolet)) {
                            onImportDevice()
                        },
                        FloatingSpaceTile("ring_mail", "Compose Mail", "Send via @lumen.com", Icons.Rounded.Mail, listOf(MailGradStart, MailGradEnd)) {
                            onComposeMail()
                        },
                        FloatingSpaceTile("ring_img", "Media Studio", "Crop, rotate, polish", Icons.Rounded.Crop, listOf(MediaGradStart, MediaGradEnd)) {
                            onNavigate(LumenSpace.MEDIA)
                        },
                        FloatingSpaceTile("ring_files", "Browse Files", "Workspace folders", Icons.Rounded.Folder, listOf(FolderGradStart, FolderGradEnd)) {
                            onNavigate(LumenSpace.FILES)
                        }
                    )
                }
            }

            val cols = if (isWide) 4 else 2
            val rows = remember(tiles, cols) { tiles.chunked(cols) }

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = if (isWide) 720.dp else 460.dp)
                    .fillMaxWidth()
                    .padding(top = 64.dp, start = 16.dp, end = 16.dp)
                    .verticalScroll(rememberScrollState())
                    .graphicsLayer {
                        alpha = gridAlpha
                        translationY = gridLift
                    }
                    .pointerInput(Unit) { detectTapGestures {} },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (mode == RingMode.SPACES) "FLOATING SPACES" else "CREATE NEW",
                    style = MaterialTheme.typography.labelLarge,
                    letterSpacing = 3.sp,
                    color = if (ext.isDark) Color.White.copy(alpha = 0.90f) else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (mode == RingMode.SPACES) {
                        "Choose a workspace"
                    } else {
                        "Start a canvas or import a file"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ext.isDark) Color.White.copy(alpha = 0.68f) else MaterialTheme.colorScheme.onSurfaceVariant
                )

                rows.forEachIndexed { rowIdx, rowTiles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowTiles.forEachIndexed { colIdx, tile ->
                            val staggerY = if ((colIdx + rowIdx) % 2 == 1) 4.dp else 0.dp
                            FloatingSpatialGlassTile(
                                tile = tile,
                                modifier = Modifier
                                    .weight(1f)
                                    .offset(y = staggerY)
                            )
                        }
                        if (rowTiles.size < cols) {
                            repeat(cols - rowTiles.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(72.dp))
            }
        }

        // Luna Orchestration Deck expanding smoothly with clean frosted glass
        AnimatedVisibility(
            visible = mode == RingMode.CORE,
            enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom) + scaleIn(initialScale = 0.94f),
            exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom) + scaleOut(targetScale = 0.94f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(top = 64.dp, start = 12.dp, end = 12.dp, bottom = 14.dp)
        ) {
            LumenCoreOrbPanel(
                currentSpace = currentSpace,
                activeFileName = activeFileName,
                activeCellRef = activeCellRef,
                coreState = coreState,
                aiState = aiState,
                aiLastAction = aiLastAction,
                actionsTaken = actionsTaken,
                canUndoAi = canUndoAi,
                alwaysPreviewPlan = alwaysPreviewPlan,
                shareResult = shareResult,
                contacts = contacts,
                onRunAction = onRunAction,
                onStopAi = onStopAi,
                onApplyAiResult = onApplyAiResult,
                onUndoAi = onUndoAi,
                onToggleAlwaysPreview = onToggleAlwaysPreview,
                onToggleCoreStep = onToggleCoreStep,
                onSelectCoreStepContact = onSelectCoreStepContact,
                onQuickAddCoreContact = onQuickAddCoreContact,
                onApproveCorePlan = onApproveCorePlan,
                onCancelCorePlan = onCancelCorePlan,
                onResumeCorePlan = onResumeCorePlan,
                onReplanCorePlan = onReplanCorePlan,
                onSkipCoreStepAndResume = onSkipCoreStepAndResume,
                onRollbackCoreSnapshot = onRollbackCoreSnapshot,
                onDismissRecovery = onDismissRecovery,
                onPickShareContact = onPickShareContact,
                onQuickAddAndShare = onQuickAddAndShare,
                onShareViaDeviceApps = onShareViaDeviceApps,
                onUpdateContactEmailAndRetry = onUpdateContactEmailAndRetry,
                onClearShareResult = onClearShareResult,
                onAddTray = onAddTray,
                onOpenCapabilitiesInspector = onOpenCapabilitiesInspector,
                autonomousState = autonomousState,
                onSetAutonomyPolicy = onSetAutonomyPolicy,
                onStartAutonomousMission = onStartAutonomousMission,
                onPauseAutonomousMission = onPauseAutonomousMission,
                onResumeAutonomousMission = onResumeAutonomousMission,
                onEmergencyKillAutonomous = onEmergencyKillAutonomous,
                onToggleAutonomousWatcher = onToggleAutonomousWatcher,
                unattendedOrders = unattendedOrders,
                onSubmitUnattendedOrder = onSubmitUnattendedOrder,
                onApproveOrder = onApproveOrder,
                onCancelOrder = onCancelOrder,
                onRetryOrder = onRetryOrder,
                coreTelemetry = coreTelemetry,
                onRunLunaObjective = onRunLunaObjective,
                onCollectLunaResources = onCollectLunaResources,
                onResumeLunaObjective = onResumeLunaObjective,
                onExplainLuna = onExplainLuna,
                pluginRegistry = pluginRegistry,
                remoteAccess = remoteAccess,
                onApproveRemoteSession = onApproveRemoteSession,
                onRevokeRemoteSession = onRevokeRemoteSession,
                onEmergencyStopRemote = onEmergencyStopRemote,
                onOpenPluginsAndRemoteInspector = onOpenPluginsAndRemoteInspector,
                chatHistory = chatHistory,
                onClearChatHistory = onClearChatHistory,
                aiEngineMode = aiEngineMode,
                localInferenceStatus = localInferenceStatus,
                installedLocalModels = installedLocalModels,
                onSetAiEngineMode = onSetAiEngineMode,
                onImportLocalModel = onImportLocalModel,
                onLoadLocalModel = onLoadLocalModel,
                onUnloadLocalModel = onUnloadLocalModel,
                onDeleteLocalModel = onDeleteLocalModel,
                longTermMemories = longTermMemories,
                onDeleteLongTermMemory = onDeleteLongTermMemory,
                pendingAttachments = pendingAttachments,
                onPickChatImage = onPickChatImage,
                onPickChatFile = onPickChatFile,
                onRemovePendingAttachment = onRemovePendingAttachment,
                screenAccessAllowed = screenAccessAllowed,
                githubUsername = githubUsername,
                githubConnected = githubConnected,
                onOpenInAppBrowser = onOpenInAppBrowser,
                onToggleScreenAccess = onToggleScreenAccess,
                onConnectGitHub = onConnectGitHub,
                onDisconnectGitHub = onDisconnectGitHub,
                onOpenActivity = { onNavigate(LumenSpace.ACTIVITY) },
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
private fun ModePillTab(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val ext = LocalLumenColors.current
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) accent.copy(alpha = if (ext.isDark) 0.24f else 0.20f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, ext.rimFor(GlassTier.ELEVATED, accent)) else null,
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FloatingSpatialGlassTile(
    tile: FloatingSpaceTile,
    modifier: Modifier = Modifier
) {
    val ext = LocalLumenColors.current
    val primaryGlow = tile.gradient.firstOrNull() ?: LumenCyan
    Surface(
        onClick = tile.onClick,
        shape = RoundedCornerShape(22.dp),
        color = if (tile.active) {
            primaryGlow.copy(alpha = if (ext.isDark) 0.16f else 0.24f)
        } else {
            ext.glassSurface.copy(alpha = if (ext.isDark) 0.12f else 0.48f)
        },
        border = BorderStroke(
            width = if (tile.active) 1.4.dp else 1.dp,
            brush = ext.rimFor(
                tier = GlassTier.ELEVATED,
                accent = if (tile.active) primaryGlow else null
            )
        ),
        shadowElevation = 0.dp,
        modifier = modifier
            .heightIn(min = 60.dp)
            .testTag("ring_item_${tile.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .specularTopSheen(
                    accent = if (tile.active) primaryGlow else null,
                    tier = GlassTier.ELEVATED
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(tile.gradient))
                    .border(1.dp, Color.White.copy(alpha = 0.42f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = tile.icon,
                    contentDescription = tile.title,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = tile.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (tile.active) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(LumenMint)
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = tile.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun LumenCoreOrbPanel(
    currentSpace: LumenSpace,
    activeFileName: String?,
    activeCellRef: String,
    coreState: CoreOrchestrationState,
    aiState: AiUiState,
    aiLastAction: AiAction?,
    actionsTaken: List<String>,
    canUndoAi: Boolean,
    alwaysPreviewPlan: Boolean,
    shareResult: ShareContentResult?,
    contacts: List<LumenContact>,
    onRunAction: (AiAction, String) -> Unit,
    onStopAi: () -> Unit,
    onApplyAiResult: () -> Unit,
    onUndoAi: () -> Unit,
    onToggleAlwaysPreview: (Boolean) -> Unit,
    onToggleCoreStep: (String) -> Unit,
    onSelectCoreStepContact: (String, LumenContact) -> Unit,
    onQuickAddCoreContact: (String, String, String) -> Unit,
    onApproveCorePlan: () -> Unit,
    onCancelCorePlan: () -> Unit,
    onResumeCorePlan: () -> Unit = {},
    onReplanCorePlan: () -> Unit = {},
    onSkipCoreStepAndResume: () -> Unit = {},
    onRollbackCoreSnapshot: () -> Unit = {},
    onDismissRecovery: () -> Unit = {},
    onPickShareContact: (LumenContact, String) -> Unit,
    onQuickAddAndShare: (String, String, String) -> Unit,
    onShareViaDeviceApps: (String, String) -> Unit,
    onUpdateContactEmailAndRetry: (LumenContact, String, String) -> Unit,
    onClearShareResult: () -> Unit,
    onAddTray: (String) -> Unit,
    onOpenCapabilitiesInspector: () -> Unit = {},
    autonomousState: AutonomousMissionState = AutonomousMissionState(),
    onSetAutonomyPolicy: (AutonomyPolicy) -> Unit = {},
    onStartAutonomousMission: (String) -> Unit = {},
    onPauseAutonomousMission: () -> Unit = {},
    onResumeAutonomousMission: () -> Unit = {},
    onEmergencyKillAutonomous: () -> Unit = {},
    onToggleAutonomousWatcher: (String) -> Unit = {},
    unattendedOrders: List<LumenOrderRecord> = emptyList(),
    onSubmitUnattendedOrder: (prompt: String, preAuthorized: Boolean, speakOnComplete: Boolean) -> Unit = { _, _, _ -> },
    onApproveOrder: (String) -> Unit = {},
    onCancelOrder: (String) -> Unit = {},
    onRetryOrder: (String) -> Unit = {},
    coreTelemetry: LunaCoreTelemetrySnapshot = LunaCoreTelemetrySnapshot(),
    onRunLunaObjective: (String) -> Unit = {},
    onCollectLunaResources: () -> Unit = {},
    onResumeLunaObjective: () -> Unit = {},
    onExplainLuna: () -> Unit = {},
    pluginRegistry: com.example.os.PluginRegistrySnapshot = com.example.os.PluginRegistrySnapshot(),
    remoteAccess: com.example.os.RemoteAccessSnapshot = com.example.os.RemoteAccessSnapshot(),
    onApproveRemoteSession: (String?) -> Unit = {},
    onRevokeRemoteSession: (String?) -> Unit = {},
    onEmergencyStopRemote: () -> Unit = {},
    onOpenPluginsAndRemoteInspector: () -> Unit = {},
    chatHistory: List<LunaChatMessage> = emptyList(),
    onClearChatHistory: () -> Unit = {},
    aiEngineMode: AiEngineMode = AiEngineMode.AUTO,
    localInferenceStatus: LocalInferenceStatus = LocalInferenceStatus(),
    installedLocalModels: List<InstalledLocalModel> = emptyList(),
    onSetAiEngineMode: (AiEngineMode) -> Unit = {},
    onImportLocalModel: () -> Unit = {},
    onLoadLocalModel: (String) -> Unit = {},
    onUnloadLocalModel: () -> Unit = {},
    onDeleteLocalModel: (String) -> Unit = {},
    longTermMemories: List<com.example.os.LocalMemoryEntry> = emptyList(),
    onDeleteLongTermMemory: (String) -> Unit = {},
    pendingAttachments: List<LunaChatAttachment> = emptyList(),
    onPickChatImage: () -> Unit = {},
    onPickChatFile: () -> Unit = {},
    onRemovePendingAttachment: (String) -> Unit = {},
    screenAccessAllowed: Boolean = false,
    githubUsername: String = "",
    githubConnected: Boolean = false,
    onOpenInAppBrowser: (String?) -> Unit = {},
    onToggleScreenAccess: (Boolean) -> Unit = {},
    onConnectGitHub: (String) -> Unit = {},
    onDisconnectGitHub: () -> Unit = {},
    onOpenActivity: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val ext = LocalLumenColors.current
    val clipboard = LocalClipboardManager.current
    var promptText by remember { mutableStateOf("") }
    var attachMenuOpen by remember { mutableStateOf(false) }
    var toolsExpanded by remember { mutableStateOf(false) }
    var shareBarOpen by remember { mutableStateOf(false) }
    var autonomyDockOpen by remember { mutableStateOf(false) }
    var auditExpanded by remember { mutableStateOf(false) }

    val quickActions = remember(currentSpace) {
        when (currentSpace) {
            LumenSpace.DOCS -> listOf(
                AiAction.SUMMARIZE, AiAction.REWRITE, AiAction.GRAMMAR,
                AiAction.OFFLINE_SUMMARY, AiAction.OFFLINE_COUNT
            )
            LumenSpace.SHEETS -> listOf(AiAction.FORMULA, AiAction.OFFLINE_FORMULA)
            LumenSpace.MAIL -> listOf(AiAction.EMAIL, AiAction.OFFLINE_EMAIL)
            LumenSpace.SLIDES -> listOf(AiAction.OUTLINE, AiAction.OFFLINE_OUTLINE)
            LumenSpace.CODE -> listOf(AiAction.EXPLAIN, AiAction.OFFLINE_EXPLAIN)
            else -> listOf(AiAction.ASK, AiAction.OFFLINE_COUNT)
        }
    }

    val starterPrompts = remember(currentSpace, activeFileName) {
        when (currentSpace) {
            LumenSpace.DOCS -> if (activeFileName != null) {
                listOf("Summarize $activeFileName", "Polish clarity and grammar", "Share this with a contact")
            } else {
                listOf("Draft a project brief", "Write meeting notes", "Create a checklist doc")
            }
            LumenSpace.CODE -> if (activeFileName != null) {
                listOf("Explain $activeFileName", "Refactor and add tests", "Audit code health")
            } else {
                listOf("Write a Python script", "Create an HTML landing page", "Open files overview")
            }
            LumenSpace.MEDIA -> listOf("Create an aurora abstract image", "Generate a minimalist poster", "Inspect image library")
            LumenSpace.SHEETS -> listOf("Add totals row in B7", "Analyze trends in this sheet", "Export summary")
            LumenSpace.SLIDES -> listOf("Add a Q4 roadmap slide", "Outline a 5-slide pitch", "Switch theme to aurora")
            LumenSpace.MAIL -> listOf("Draft a status update email", "Summarize unread messages", "Show contacts")
            else -> listOf(
                "Open my phone's web browser",
                "Open the phone dialer",
                "Create an image of a neon skyline",
                "Audit & organize my files"
            )
        }
    }

    val placeholder = when (currentSpace) {
        LumenSpace.DOCS -> "Ask Gemini or command doc edits & sharing…"
        LumenSpace.SHEETS -> "Ask Gemini for formulas, analysis, or export…"
        LumenSpace.SLIDES -> "Command deck outline or slide theme…"
        LumenSpace.MAIL -> "Draft an email or check unread mail…"
        LumenSpace.CODE -> "Write/fix code, run tests, or terminal…"
        LumenSpace.ACTIVITY -> "Run workspace task or inspect background queue…"
        else -> "Message Luna (e.g. \"open browser\", \"call 555-0199\", or ask anything)…"
    }

    val isBusy = coreState is CoreOrchestrationState.Planning ||
        coreState is CoreOrchestrationState.Executing ||
        aiState is AiUiState.Loading ||
        aiState is AiUiState.Streaming

    val hasActiveOrders = unattendedOrders.any {
        it.status.isActiveOrPending || it.status == OrderStatus.AWAITING_APPROVAL
    }
    val showAutoCard = autonomyDockOpen ||
        autonomousState.phase != AutonomyPhase.IDLE ||
        autonomousState.enabledWatchers.isNotEmpty() ||
        hasActiveOrders

    val activeRemote = remoteAccess.activeSession
    val effRemote = activeRemote?.effectiveStatus() ?: com.example.os.RemoteSessionStatus.NONE
    val hasAttentionRemote = !remoteAccess.emergencyStopped &&
        (effRemote == com.example.os.RemoteSessionStatus.PENDING_APPROVAL ||
            effRemote == com.example.os.RemoteSessionStatus.ACTIVE)

    GlassCard(
        tier = GlassTier.ELEVATED,
        shape = RoundedCornerShape(28.dp),
        accentColor = LumenCyan,
        borderWidth = 1.2.dp,
        modifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures {} }
            .testTag("lumen_core_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1) Focused Luna Core Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LunaInteractionOrb(
                    isBusy = isBusy,
                    needsAttention = coreState is CoreOrchestrationState.AwaitingApproval ||
                        coreState is CoreOrchestrationState.RecoveryNeeded ||
                        hasAttentionRemote,
                    size = 36.dp,
                    testTagName = "luna_panel_orb_badge",
                    onClick = {}
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Luna",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = buildString {
                            append(currentSpace.label)
                            if (!activeFileName.isNullOrBlank()) append(" · $activeFileName")
                            val engineTag = when (aiEngineMode) {
                                AiEngineMode.LOCAL_LLM ->
                                    if (localInferenceStatus.externalModelLoaded) {
                                        "Local LLM (${localInferenceStatus.externalModelName})"
                                    } else {
                                        "Local Neural LM (INT8 BPE)"
                                    }
                                AiEngineMode.GEMINI_CLOUD -> "Cloud model"
                                AiEngineMode.AUTO -> "Auto (Gemini + Local LM)"
                            }
                            append(" · $engineTag")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (canUndoAi) {
                    TextButton(
                        onClick = onUndoAi,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("ai_undo_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo AI changes", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Undo")
                    }
                }
                if (currentSpace != LumenSpace.ACTIVITY) {
                    IconButton(
                        onClick = onOpenActivity,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("luna_open_activity_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = "Open Tasks & System Activity",
                            tint = LumenCyan
                        )
                    }
                }
                FilterChip(
                    selected = toolsExpanded,
                    onClick = { toolsExpanded = !toolsExpanded },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    },
                    label = { Text(if (toolsExpanded) "Hide Tools" else "Tools") },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("luna_tools_toggle_btn")
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close Luna")
                }
            }

            // 2) Focused Conversation & Active Execution Feed
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Active Plan / Approval / Recovery / Execution Status
                when (coreState) {
                    is CoreOrchestrationState.Planning -> {
                        GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Column {
                                    Text("Planning steps…", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        coreState.intent,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    is CoreOrchestrationState.AwaitingApproval -> {
                        CoreApprovalPlanCard(
                            state = coreState,
                            onToggleStep = onToggleCoreStep,
                            onSelectStepContact = onSelectCoreStepContact,
                            onQuickAddCoreContact = onQuickAddCoreContact,
                            onApprove = onApproveCorePlan,
                            onCancel = onCancelCorePlan
                        )
                    }
                    is CoreOrchestrationState.Executing -> {
                        CoreExecutionProgressCard(
                            summary = coreState.summary,
                            steps = coreState.steps,
                            running = true,
                            phaseLabel = coreState.phaseLabel,
                            cycle = coreState.cycle
                        )
                    }
                    is CoreOrchestrationState.RecoveryNeeded -> {
                        CoreRecoveryCard(
                            state = coreState,
                            onResume = onResumeCorePlan,
                            onReplan = onReplanCorePlan,
                            onSkipStep = onSkipCoreStepAndResume,
                            onRollback = onRollbackCoreSnapshot,
                            onDismiss = onDismissRecovery
                        )
                    }
                    is CoreOrchestrationState.Completed -> {
                        CoreExecutionProgressCard(
                            summary = coreState.summary,
                            steps = coreState.steps,
                            running = false,
                            phaseLabel = "Completed",
                            cycle = coreState.cycle
                        )
                    }
                    is CoreOrchestrationState.Error -> {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                                Text(
                                    text = coreState.message,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                    CoreOrchestrationState.Idle -> Unit
                }

                // Remote control gate surfaced only when active or pending approval
                if (hasAttentionRemote) {
                    GlassCard(
                        tier = GlassTier.STANDARD,
                        accentColor = if (effRemote == com.example.os.RemoteSessionStatus.PENDING_APPROVAL) LumenCoral else LumenMint,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (effRemote == com.example.os.RemoteSessionStatus.PENDING_APPROVAL) {
                                    "Remote request: ${activeRemote?.controllerName ?: "Client"}"
                                } else {
                                    "Remote active: ${activeRemote?.controllerName ?: "Client"}"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (effRemote == com.example.os.RemoteSessionStatus.PENDING_APPROVAL) {
                                Button(
                                    onClick = { onApproveRemoteSession(activeRemote?.sessionId) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Approve") }
                            } else {
                                TextButton(
                                    onClick = { onRevokeRemoteSession(activeRemote?.sessionId) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Revoke") }
                                TextButton(
                                    onClick = onEmergencyStopRemote,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Kill", color = LumenCoral) }
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = showAutoCard) {
                    CoreAutonomyControlCard(
                        state = autonomousState,
                        promptText = promptText,
                        onSelectPolicy = onSetAutonomyPolicy,
                        onToggleWatcher = onToggleAutonomousWatcher,
                        onStart = {
                            val goal = promptText.trim().ifEmpty {
                                "Inspect workspace, verify code health, and write auto_report.md"
                            }
                            onStartAutonomousMission(goal)
                        },
                        onPause = onPauseAutonomousMission,
                        onResume = onResumeAutonomousMission,
                        onEmergencyStop = onEmergencyKillAutonomous,
                        unattendedOrders = unattendedOrders,
                        onQueueUnattendedOrder = { preAuth, speak ->
                            val orderPrompt = promptText.trim().ifEmpty {
                                "Audit workspace, inspect host device state, and write order_report.md"
                            }
                            onSubmitUnattendedOrder(orderPrompt, preAuth, speak)
                            promptText = ""
                        },
                        onApproveOrder = onApproveOrder,
                        onCancelOrder = onCancelOrder,
                        onRetryOrder = onRetryOrder
                    )
                }

                if (shareResult != null) {
                    ShareResultCard(
                        result = shareResult,
                        onPickContact = { c, note -> onPickShareContact(c, note) },
                        onQuickAddAndShare = onQuickAddAndShare,
                        onShareDeviceApps = onShareViaDeviceApps,
                        onUpdateEmailRetry = onUpdateContactEmailAndRetry,
                        onDismiss = onClearShareResult
                    )
                }

                // Clean System Command & Quick-Objective Strip when thread is empty
                if (chatHistory.isEmpty() &&
                    coreState is CoreOrchestrationState.Idle &&
                    aiState is AiUiState.Idle &&
                    !toolsExpanded
                ) {
                    GlassCard(
                        tier = GlassTier.STANDARD,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("luna_starter_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "System Command & Dialogue",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Chat with Gemini, edit files & code, or open your phone's browser, dialer, and installed apps.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            starterPrompts.forEach { commandPrompt ->
                                Surface(
                                    onClick = { onRunAction(AiAction.AGENT, commandPrompt) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = ext.glassSurface.copy(alpha = if (ext.isDark) 0.24f else 0.56f),
                                    border = BorderStroke(0.8.dp, ext.glassRimBrush),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = LumenCyan,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = commandPrompt,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (chatHistory.isNotEmpty()) {
                    LunaConversationHistoryCard(
                        messages = chatHistory,
                        onClear = onClearChatHistory
                    )
                }

                // Executed operations summary only if not already rendered inside latest Luna chat turn
                val alreadyInChat = chatHistory.any { !it.isUser && it.actionsTaken == actionsTaken && actionsTaken.isNotEmpty() }
                if (actionsTaken.isNotEmpty() && !alreadyInChat) {
                    GlassCard(
                        tier = GlassTier.STANDARD,
                        accentColor = LumenMint,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_actions_taken_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = LumenMint,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    "What I ran",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                if (canUndoAi) {
                                    TextButton(onClick = onUndoAi) { Text("Undo") }
                                }
                            }
                            actionsTaken.forEach { step ->
                                Text(
                                    text = "• $step",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Live AI state (Working / Streaming / Apply Actions / Error — deduplicated against chatHistory)
                when (aiState) {
                    AiUiState.Idle -> Unit
                    AiUiState.Loading -> if (coreState is CoreOrchestrationState.Idle) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Processing…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    is AiUiState.Streaming -> {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = aiState.text + " ▍",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    is AiUiState.Success -> {
                        if (coreState !is CoreOrchestrationState.AwaitingApproval) {
                            val renderedInHistory = chatHistory.any { !it.isUser && it.text == aiState.text }
                            if (!renderedInHistory) {
                                GlassCard(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = aiState.text,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                            if (aiLastAction != null &&
                                aiLastAction != AiAction.AGENT &&
                                aiLastAction != AiAction.OFFLINE_COUNT &&
                                aiLastAction != AiAction.OFFLINE_EXPLAIN
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val insertLbl = when (aiLastAction) {
                                        AiAction.FORMULA, AiAction.OFFLINE_FORMULA -> "Put in cell"
                                        AiAction.EMAIL, AiAction.OFFLINE_EMAIL -> "Open compose"
                                        AiAction.OUTLINE, AiAction.OFFLINE_OUTLINE -> "Create slides"
                                        AiAction.REWRITE, AiAction.GRAMMAR -> "Apply"
                                        else -> "Insert"
                                    }
                                    Button(
                                        onClick = onApplyAiResult,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("ai_apply_button")
                                    ) {
                                        Text(insertLbl)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(aiState.text))
                                            onAddTray(aiState.text)
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("ai_copy_button")
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Copy")
                                    }
                                }
                            }
                        }
                    }
                    is AiUiState.Error -> if (
                        coreState !is CoreOrchestrationState.Error &&
                        coreState !is CoreOrchestrationState.RecoveryNeeded
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = aiState.message,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }

                // 3) Organized, Self-Explanatory Tools Drawer (every tool clearly labeled & described)
                AnimatedVisibility(visible = toolsExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("luna_tools_drawer"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "QUICK PHONE LAUNCHERS",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = TelemetryFontFamily,
                            color = LumenCyan,
                            letterSpacing = 1.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = { onRunAction(AiAction.AGENT, "Open my web browser") },
                                shape = RoundedCornerShape(14.dp),
                                color = ext.glassSurface.copy(alpha = if (ext.isDark) 0.28f else 0.56f),
                                border = BorderStroke(0.8.dp, LumenCyan.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .testTag("luna_quick_browser_btn")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Rounded.Public, contentDescription = "Open phone web browser", tint = LumenCyan, modifier = Modifier.size(15.dp))
                                        Text("Browser", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    }
                                    Text("Open web browser", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Surface(
                                onClick = { onRunAction(AiAction.AGENT, "Open the phone dialer") },
                                shape = RoundedCornerShape(14.dp),
                                color = ext.glassSurface.copy(alpha = if (ext.isDark) 0.28f else 0.56f),
                                border = BorderStroke(0.8.dp, LumenMint.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .testTag("luna_quick_dialer_btn")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Rounded.Call, contentDescription = "Open phone dialer", tint = LumenMint, modifier = Modifier.size(15.dp))
                                        Text("Dialer", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    }
                                    Text("Open phone keypad", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Surface(
                                onClick = { onRunAction(AiAction.AGENT, "Open phone settings") },
                                shape = RoundedCornerShape(14.dp),
                                color = ext.glassSurface.copy(alpha = if (ext.isDark) 0.28f else 0.56f),
                                border = BorderStroke(0.8.dp, ext.glassRimBrush),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .testTag("luna_quick_settings_btn")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Rounded.Settings, contentDescription = "Open Android settings", tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(15.dp))
                                        Text("Settings", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    }
                                    Text("Android Settings", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        Text(
                            text = "${currentSpace.label.uppercase()} ACTIONS",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = TelemetryFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.sp
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            quickActions.forEach { act ->
                                val selected = aiLastAction == act
                                val accent = if (act.isOffline) LumenMint else LumenCyan
                                Surface(
                                    onClick = { onRunAction(act, promptText) },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (selected) accent.copy(alpha = 0.16f) else ext.glassSurface.copy(alpha = if (ext.isDark) 0.24f else 0.54f),
                                    border = BorderStroke(0.85.dp, if (selected) accent.copy(alpha = 0.70f) else accent.copy(alpha = 0.28f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("ai_chip_${act.wire}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = act.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = act.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = accent.copy(alpha = 0.15f)
                                        ) {
                                            Text(
                                                text = if (act.isOffline) "Offline" else "Cloud",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = accent,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Text(
                            text = "AI ENGINE & LOCAL WEIGHTS",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = TelemetryFontFamily,
                            color = LumenMint,
                            letterSpacing = 1.sp
                        )
                        GlassCard(
                            tier = GlassTier.STANDARD,
                            accentColor = LumenMint,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("luna_local_lm_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    AiEngineMode.entries.forEach { modeOption ->
                                        val isModeSelected = aiEngineMode == modeOption
                                        FilterChip(
                                            selected = isModeSelected,
                                            onClick = { onSetAiEngineMode(modeOption) },
                                            label = {
                                                Text(
                                                    text = when (modeOption) {
                                                        AiEngineMode.AUTO -> "Auto"
                                                        AiEngineMode.LOCAL_LLM -> "Local LM"
                                                        AiEngineMode.GEMINI_CLOUD -> "Cloud"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("ai_mode_${modeOption.wire}")
                                        )
                                    }
                                }
                                Text(
                                    text = aiEngineMode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.48f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "Runtime: ${localInferenceStatus.activeRuntimeLabel}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Framework: ${localInferenceStatus.mediaPipeDependency}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = LumenCyan
                                        )
                                        Text(
                                            text = "Tokenizer: ${localInferenceStatus.tokenizerSummary}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "Weights: ${localInferenceStatus.weightsSummary} · ${localInferenceStatus.knowledgeFramesCount} knowledge frames",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (localInferenceStatus.lastPromptTokens > 0) {
                                            Text(
                                                text = "Last pass: intent=${localInferenceStatus.lastDetectedIntent} · ${localInferenceStatus.lastPromptTokens}+${localInferenceStatus.lastGeneratedTokens} tok · ${localInferenceStatus.lastInferenceTimeMs}ms",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = LumenMint
                                            )
                                        }
                                        val memoryTotal = maxOf(longTermMemories.size, localInferenceStatus.longTermMemoryCount)
                                        Text(
                                            text = "Memory & Calibration: $memoryTotal persisted · certainty=${localInferenceStatus.lastCertaintyTier}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = LumenCyan
                                        )
                                        localInferenceStatus.lastVerificationSummary?.let { verSummary ->
                                            Text(
                                                text = "Sandbox: $verSummary",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = LumenMint,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = onImportLocalModel,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("luna_import_local_model_btn")
                                ) {
                                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Import .task / .bin Local LLM")
                                }
                                if (installedLocalModels.isNotEmpty()) {
                                    installedLocalModels.forEach { mdl ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = mdl.displayName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${mdl.format} · ${mdl.sizeBytes / (1024 * 1024)} MB",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (mdl.isLoaded) {
                                                TextButton(
                                                    onClick = onUnloadLocalModel,
                                                    modifier = Modifier.heightIn(min = 48.dp)
                                                ) { Text("Unload") }
                                            } else {
                                                TextButton(
                                                    onClick = { onLoadLocalModel(mdl.filePath) },
                                                    modifier = Modifier.heightIn(min = 48.dp)
                                                ) { Text("Load") }
                                            }
                                            TextButton(
                                                onClick = { onDeleteLocalModel(mdl.filePath) },
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            ) { Text("Remove", color = LumenCoral) }
                                        }
                                    }
                                }
                            }
                        }

                        Text(
                            text = "PERSISTENT MEMORY & SANDBOX",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = TelemetryFontFamily,
                            color = LumenCyan,
                            letterSpacing = 1.sp
                        )
                        GlassCard(
                            tier = GlassTier.STANDARD,
                            accentColor = LumenCyan,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("luna_long_term_memory_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val displayedMemories = remember(longTermMemories) {
                                    longTermMemories
                                        .sortedWith(
                                            compareByDescending<com.example.os.LocalMemoryEntry> { it.pinned }
                                                .thenByDescending { it.updatedAtMs }
                                        )
                                        .take(6)
                                }
                                Text(
                                    text = "Remembers preferences, active projects, quirks & episodic sessions across months; verifies code live in sandbox before answering.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (displayedMemories.isEmpty()) {
                                    Text(
                                        text = "No long-term memories yet. Tell Luna what you prefer or say \"Remember that...\" to persist across sessions.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    displayedMemories.forEach { mem ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.48f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Surface(
                                                            shape = CircleShape,
                                                            color = LumenCyan.copy(alpha = 0.16f)
                                                        ) {
                                                            Text(
                                                                text = mem.category.uppercase(),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = LumenCyan,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                        Text(
                                                            text = mem.key,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    Text(
                                                        text = mem.value,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { onDeleteLongTermMemory(mem.key) },
                                                    modifier = Modifier
                                                        .size(48.dp)
                                                        .testTag("luna_forget_mem_${mem.key}")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = "Forget memory ${mem.key}",
                                                        tint = LumenCoral,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Text(
                            text = "ASSISTANT CONTROLS & SAFETY",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = TelemetryFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 1.sp
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LunaDescriptiveControlRow(
                                title = "Background Autopilot",
                                description = "Run multi-round goals & queued unattended background orders automatically.",
                                selected = showAutoCard,
                                icon = Icons.Rounded.AutoAwesome,
                                testTagName = "core_autonomy_toggle_chip",
                                badge = if (showAutoCard) "Shown" else "Open",
                                onClick = { autonomyDockOpen = !autonomyDockOpen }
                            )
                            LunaDescriptiveControlRow(
                                title = "Share Current File",
                                description = "Send the active ${activeFileName ?: currentSpace.label} directly to a saved contact or another app.",
                                selected = shareBarOpen,
                                icon = Icons.Rounded.Share,
                                testTagName = "ai_chip_share_contacts",
                                badge = if (shareBarOpen) "Shown" else "Pick",
                                onClick = { shareBarOpen = !shareBarOpen }
                            )
                            LunaDescriptiveControlRow(
                                title = "Always Confirm Plan First",
                                description = "Pause before running edits or actions so you can review and toggle each step.",
                                selected = alwaysPreviewPlan,
                                icon = Icons.Rounded.Shield,
                                testTagName = "core_preview_toggle",
                                badge = if (alwaysPreviewPlan) "ON" else "OFF",
                                onClick = { onToggleAlwaysPreview(!alwaysPreviewPlan) }
                            )
                            LunaDescriptiveControlRow(
                                title = "In-App Web Browser",
                                description = "Browse pages, extract live DOM, and scrape content straight to Docs.",
                                selected = false,
                                icon = Icons.Rounded.Language,
                                testTagName = "luna_inapp_browser_btn",
                                badge = "Open",
                                onClick = {
                                    toolsExpanded = false
                                    onDismiss()
                                    onOpenInAppBrowser(null)
                                }
                            )
                            LunaDescriptiveControlRow(
                                title = "Screen Vision & Control",
                                description = "Allow Luna to view captured in-app frames and tap, scroll, or type inside Luna.OsX & browser.",
                                selected = screenAccessAllowed,
                                icon = if (screenAccessAllowed) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                testTagName = "luna_screen_access_toggle",
                                badge = if (screenAccessAllowed) "ON" else "OFF",
                                onClick = { onToggleScreenAccess(!screenAccessAllowed) }
                            )
                            LunaDescriptiveControlRow(
                                title = "All Tools & MCP Explorer",
                                description = "View and test every built-in file, terminal, web, git, screen, and phone capability.",
                                selected = false,
                                icon = Icons.Rounded.Build,
                                testTagName = "core_open_caps_btn",
                                badge = "Inspect",
                                onClick = onOpenCapabilitiesInspector
                            )
                        }

                        var patInput by remember { mutableStateOf("") }
                        var showPat by remember { mutableStateOf(false) }
                        Text(
                            text = "GIT & GITHUB INTEGRATION",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = TelemetryFontFamily,
                            color = LumenCyan,
                            letterSpacing = 1.sp
                        )
                        GlassCard(
                            tier = GlassTier.STANDARD,
                            accentColor = LumenCyan,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("luna_github_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Code,
                                        contentDescription = null,
                                        tint = if (githubConnected) LumenMint else LumenCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (githubConnected) {
                                                "Connected as @${githubUsername.ifBlank { "github" }}"
                                            } else {
                                                "GitHub REST API & Git Remotes"
                                            },
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Public repos work anytime; add a PAT (AES-GCM encrypted) for private repos, commits & PRs.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = (if (githubConnected) LumenMint else LumenCyan).copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = if (githubConnected) "LIVE" else "PUBLIC",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (githubConnected) LumenMint else LumenCyan,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                if (githubConnected) {
                                    OutlinedButton(
                                        onClick = onDisconnectGitHub,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("luna_github_disconnect_btn")
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = null, tint = LumenCoral, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Disconnect GitHub Token", color = LumenCoral)
                                    }
                                } else {
                                    OutlinedTextField(
                                        value = patInput,
                                        onValueChange = { patInput = it },
                                        singleLine = true,
                                        label = { Text("GitHub Personal Access Token") },
                                        visualTransformation = if (showPat) VisualTransformation.None else PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        trailingIcon = {
                                            IconButton(
                                                onClick = { showPat = !showPat },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (showPat) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                    contentDescription = if (showPat) "Hide token" else "Show token"
                                                )
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("luna_github_token_input")
                                    )
                                    Button(
                                        onClick = {
                                            val candidate = patInput.trim()
                                            if (candidate.isNotEmpty()) {
                                                onConnectGitHub(candidate)
                                                patInput = ""
                                            }
                                        },
                                        enabled = patInput.isNotBlank(),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("luna_github_connect_btn")
                                    ) {
                                        Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Connect GitHub")
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = shareBarOpen && contacts.isNotEmpty()) {
                            GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "Share active ${activeFileName ?: currentSpace.label} with:",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        contacts.forEach { contact ->
                                            FilterChip(
                                                selected = false,
                                                onClick = {
                                                    shareBarOpen = false
                                                    onPickShareContact(contact, "")
                                                },
                                                label = { Text(contact.name) },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("ai_quick_share_${contact.id}")
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Multi-Step Team Runner & Extensions
                        GlassCard(
                            tier = GlassTier.STANDARD,
                            shape = RoundedCornerShape(16.dp),
                            accentColor = LumenViolet,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("luna_squad_telemetry_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Multi-Step Team Runner (${coreTelemetry.agentsAvailable} specialists)",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Coordinates planner, coder, reviewer & device ops (${coreTelemetry.collectedResourceSignals} context signals · ${coreTelemetry.externalDeviceCount} storage mounts).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TextButton(
                                        onClick = onCollectLunaResources,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("luna_collect_resources_btn")
                                    ) {
                                        Text("Scan Context", style = MaterialTheme.typography.labelSmall)
                                    }
                                    TextButton(
                                        onClick = {
                                            auditExpanded = !auditExpanded
                                            if (auditExpanded) onExplainLuna()
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("luna_audit_toggle_btn")
                                    ) {
                                        Text(if (auditExpanded) "Hide Log" else "Run History", style = MaterialTheme.typography.labelSmall)
                                    }
                                    if (coreTelemetry.hasUnfinishedObjective) {
                                        OutlinedButton(
                                            onClick = onResumeLunaObjective,
                                            enabled = !isBusy,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("luna_resume_objective_btn")
                                        ) {
                                            Text("Continue Last", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    Button(
                                        onClick = { onRunLunaObjective(promptText) },
                                        enabled = !isBusy,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("luna_deep_squad_btn")
                                    ) {
                                        Text("Run Multi-Step Goal", style = MaterialTheme.typography.labelSmall)
                                    }
                                }

                                AnimatedVisibility(visible = auditExpanded) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.52f),
                                        border = BorderStroke(0.75.dp, LumenViolet.copy(alpha = 0.35f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("luna_accountability_card")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "Action Accountability (${coreTelemetry.latestActionRecords.size} recorded)",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (coreTelemetry.lastObjective.isNotBlank()) {
                                                Text(
                                                    text = "Objective [${coreTelemetry.lastObjectiveId.ifBlank { "latest" }}]: ${coreTelemetry.lastObjective}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (coreTelemetry.latestActionRecords.isEmpty()) {
                                                Text(
                                                    text = coreTelemetry.latestAccountabilitySummary.ifBlank {
                                                        "No specialist actions recorded yet for the current session."
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            } else {
                                                coreTelemetry.latestActionRecords.takeLast(4).forEach { rec ->
                                                    Column(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(top = 4.dp),
                                                        verticalArrangement = Arrangement.spacedBy(1.dp)
                                                    ) {
                                                        Text(
                                                            text = "#${rec.stepIndex} ${rec.specialistLabel} (${rec.capabilityId})",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                        Text(
                                                            text = "Resources: ${rec.resourcesAccessed.joinToString(", ").ifBlank { "none" }}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                        Text(
                                                            text = "Auth: ${if (rec.authorizationPermitted) "Permitted" else "Denied"} (${rec.authorizationCategory} via ${rec.authorizationChannel}) — ${rec.authorizationBasis}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                        Text(
                                                            text = "Changed: ${if (rec.mutated) "Yes" else "No"} — ${rec.changesSummary}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                        Text(
                                                            text = "Verified: ${if (rec.verified) "Verified" else "Unverified"} — ${rec.verificationDetail}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = if (rec.verified) LumenMint else LumenCoral
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                text = if (coreTelemetry.unfinishedStepsSummary.isNotEmpty()) {
                                                    "Unfinished (${coreTelemetry.unfinishedStepsSummary.size}): ${coreTelemetry.unfinishedStepsSummary.joinToString("; ")}"
                                                } else {
                                                    "Unfinished: None"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (coreTelemetry.unfinishedStepsSummary.isNotEmpty()) LumenCoral else LumenMint
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("luna_hub_plugins_remote_strip"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Extensions: ${pluginRegistry.installed.size} · Remote Gateway: ${if (remoteAccess.serverRunning) effRemote.wire else "off"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (!remoteAccess.emergencyStopped && effRemote == com.example.os.RemoteSessionStatus.PENDING_APPROVAL) {
                                        TextButton(
                                            onClick = { onApproveRemoteSession(activeRemote?.sessionId) },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("luna_remote_approve_btn")
                                        ) {
                                            Text("Approve", style = MaterialTheme.typography.labelSmall)
                                        }
                                    } else if (!remoteAccess.emergencyStopped && effRemote == com.example.os.RemoteSessionStatus.ACTIVE) {
                                        TextButton(
                                            onClick = { onRevokeRemoteSession(activeRemote?.sessionId) },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("luna_remote_revoke_btn")
                                        ) {
                                            Text("Revoke", style = MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton(
                                            onClick = onEmergencyStopRemote,
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("luna_remote_kill_btn")
                                        ) {
                                            Text("Kill", style = MaterialTheme.typography.labelSmall, color = LumenCoral)
                                        }
                                    }
                                    TextButton(
                                        onClick = onOpenPluginsAndRemoteInspector,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("luna_open_plugins_remote_btn")
                                    ) {
                                        Text("Extensions & Remote", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4) Staged Attachment Previews + Single-Row Prompt Composer with + Upload Button
            if (pendingAttachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("luna_pending_attachments_bar"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    pendingAttachments.forEach { att ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = ext.glassSurface.copy(alpha = if (ext.isDark) 0.34f else 0.72f),
                            border = BorderStroke(0.9.dp, LumenCyan.copy(alpha = 0.55f)),
                            modifier = Modifier.testTag("luna_pending_attachment_${att.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val thumb = remember(att.id, att.bitmap) { att.bitmap?.asImageBitmap() }
                                if (att.isImage && thumb != null) {
                                    Image(
                                        bitmap = thumb,
                                        contentDescription = att.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (att.isImage) Icons.Rounded.Image else Icons.Rounded.AttachFile,
                                        contentDescription = null,
                                        tint = LumenCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = att.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 150.dp)
                                    )
                                    val sizeLabel = when {
                                        att.sizeBytes >= 1024L * 1024L -> "${att.sizeBytes / (1024L * 1024L)} MB"
                                        att.sizeBytes >= 1024L -> "${att.sizeBytes / 1024L} KB"
                                        else -> "${att.sizeBytes} B"
                                    }
                                    Text(
                                        text = "${if (att.isImage) "Image" else "File"} · $sizeLabel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { onRemovePendingAttachment(att.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("luna_remove_attachment_${att.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove ${att.displayName}",
                                        tint = LumenCoral,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    Surface(
                        onClick = { attachMenuOpen = true },
                        shape = CircleShape,
                        color = ext.glassSurface.copy(alpha = if (ext.isDark) 0.28f else 0.64f),
                        border = if (pendingAttachments.isNotEmpty()) {
                            BorderStroke(0.9.dp, LumenCyan.copy(alpha = 0.75f))
                        } else {
                            BorderStroke(0.9.dp, ext.glassRimBrush)
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("luna_chat_attach_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Attach image or file",
                                tint = if (pendingAttachments.isNotEmpty()) LumenCyan else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = attachMenuOpen,
                        onDismissRequest = { attachMenuOpen = false },
                        modifier = Modifier.testTag("luna_attach_menu")
                    ) {
                        DropdownMenuItem(
                            text = { Text("Upload Image") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Image,
                                    contentDescription = null,
                                    tint = LumenCyan
                                )
                            },
                            onClick = {
                                attachMenuOpen = false
                                onPickChatImage()
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("luna_attach_image_option")
                        )
                        DropdownMenuItem(
                            text = { Text("Upload File") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.AttachFile,
                                    contentDescription = null,
                                    tint = LumenViolet
                                )
                            },
                            onClick = {
                                attachMenuOpen = false
                                onPickChatFile()
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("luna_attach_file_option")
                        )
                    }
                }

                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    minLines = 1,
                    maxLines = 3,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_prompt_input")
                )
                if (isBusy) {
                    Surface(
                        onClick = onStopAi,
                        shape = CircleShape,
                        color = LumenCoral.copy(alpha = 0.20f),
                        contentColor = LumenCoral,
                        border = BorderStroke(1.dp, LumenCoral.copy(alpha = 0.60f)),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("ai_stop_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop Luna",
                                tint = LumenCoral,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        onClick = {
                            val outgoing = promptText
                            promptText = ""
                            onRunAction(AiAction.AGENT, outgoing)
                        },
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(LumenViolet, LumenCyan)))
                            .testTag("ai_run_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Send to Luna",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LunaDescriptiveControlRow(
    title: String,
    description: String,
    selected: Boolean,
    icon: ImageVector,
    testTagName: String,
    badge: String,
    onClick: () -> Unit
) {
    val ext = LocalLumenColors.current
    val accent = if (selected) LumenCyan else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) LumenCyan.copy(alpha = 0.14f) else ext.glassSurface.copy(alpha = if (ext.isDark) 0.22f else 0.50f),
        border = if (selected) {
            BorderStroke(0.8.dp, LumenCyan.copy(alpha = 0.65f))
        } else {
            BorderStroke(0.8.dp, ext.glassRimBrush)
        },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(testTagName)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                shape = CircleShape,
                color = accent.copy(alpha = 0.14f)
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun LunaConversationHistoryCard(
    messages: List<LunaChatMessage>,
    onClear: () -> Unit
) {
    val ext = LocalLumenColors.current
    val clipboardManager = LocalClipboardManager.current
    var showAllHistory by remember { mutableStateOf(false) }
    val hiddenCount = (messages.size - 20).coerceAtLeast(0)
    val visibleMessages = if (showAllHistory || hiddenCount == 0) {
        messages
    } else {
        messages.takeLast(20)
    }

    GlassCard(
        tier = GlassTier.STANDARD,
        accentColor = LumenViolet,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("luna_chat_history")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = "Session thread",
                    tint = LumenCyan,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Conversation Thread (${messages.size})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onClear,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("luna_chat_clear_btn")
                ) {
                    Text("Clear", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (hiddenCount > 0) {
                TextButton(
                    onClick = { showAllHistory = !showAllHistory },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("luna_chat_expand_btn")
                ) {
                    Text(
                        text = if (showAllHistory) "Collapse earlier messages" else "Show $hiddenCount earlier message(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumenCyan
                    )
                }
            }
            visibleMessages.forEach { msg ->
                val isUser = msg.isUser
                val accentTint = if (isUser) LumenCyan else LumenViolet
                val surfaceTint = accentTint.copy(alpha = if (ext.isDark) 0.10f else 0.08f)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = surfaceTint,
                    border = BorderStroke(0.75.dp, accentTint.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .heightIn(min = 18.dp)
                                .background(accentTint, RoundedCornerShape(2.dp))
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (isUser) "You" else "Luna",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = accentTint
                                )
                                if (!isUser && msg.isFallback) {
                                    Text(
                                        text = "Local",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LumenMint
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(
                                    onClick = { clipboardManager.setText(AnnotatedString(msg.text)) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy message",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            if (msg.attachmentLabels.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .testTag("luna_msg_attachments_${msg.id}"),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    msg.attachmentLabels.forEach { label ->
                                        Surface(
                                            shape = CircleShape,
                                            color = accentTint.copy(alpha = 0.16f),
                                            border = BorderStroke(0.6.dp, accentTint.copy(alpha = 0.45f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (label.startsWith("Image:")) Icons.Rounded.Image else Icons.Rounded.AttachFile,
                                                    contentDescription = null,
                                                    tint = accentTint,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Text(
                                text = msg.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (msg.actionsTaken.isNotEmpty()) {
                                msg.actionsTaken.forEach { act ->
                                    Text(
                                        text = "• $act",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoreApprovalPlanCard(
    state: CoreOrchestrationState.AwaitingApproval,
    onToggleStep: (String) -> Unit,
    onSelectStepContact: (String, LumenContact) -> Unit,
    onQuickAddCoreContact: (String, String, String) -> Unit,
    onApprove: () -> Unit,
    onCancel: () -> Unit
) {
    val ext = LocalLumenColors.current
    val selectedCount = state.steps.count { it.selected }
    val bannerColor = if (state.requiresPermission) FolderGradStart else LumenCyan

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = bannerColor.copy(alpha = if (ext.isDark) 0.11f else 0.14f),
        border = BorderStroke(1.dp, ext.rimFor(GlassTier.ELEVATED, bannerColor)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("core_approval_card")
    ) {
        Column(
            modifier = Modifier
                .specularTopSheen(accent = bannerColor, tier = GlassTier.ELEVATED)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (state.requiresPermission) Icons.Rounded.Shield else Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = bannerColor,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.requiresPermission) "Permission Gate · Review Plan" else "Coordinated Plan Ready",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = state.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.cycle > 1 || state.revisionCount > 0 || !state.baselineSnapshotId.isNullOrBlank()) {
                        Text(
                            text = buildString {
                                append("Cycle ${state.cycle}")
                                if (state.revisionCount > 0) append(" · Rev ${state.revisionCount}")
                                state.baselineSnapshotId?.let { append(" · Baseline $it") }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = LumenCyan
                        )
                    }
                }
            }

            if (!state.approvalReason.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = LumenCoral.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = state.approvalReason,
                        style = MaterialTheme.typography.labelSmall,
                        color = LumenCoral,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            state.steps.forEach { step ->
                CorePlannedStepRow(
                    step = step,
                    onToggle = { onToggleStep(step.id) },
                    onPickContact = { c -> onSelectStepContact(step.id, c) },
                    onQuickAddContact = { name, email -> onQuickAddCoreContact(step.id, name, email) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onApprove,
                    enabled = selectedCount > 0,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.requiresPermission) LumenCyan else MaterialTheme.colorScheme.primary,
                        contentColor = if (state.requiresPermission) Color(0xFF041423) else Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("core_approve_run_btn")
                ) {
                    Text(
                        text = if (state.requiresPermission) "Approve & Run ($selectedCount)" else "Run Plan ($selectedCount)",
                        fontWeight = FontWeight.SemiBold
                    )
                }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("core_cancel_plan_btn")
                ) {
                    Text("Cancel")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CorePlannedStepRow(
    step: CorePlannedStep,
    onToggle: () -> Unit,
    onPickContact: (LumenContact) -> Unit,
    onQuickAddContact: (String, String) -> Unit
) {
    val ext = LocalLumenColors.current
    val isPerm = step.riskLevel == CoreRiskLevel.PERMISSION_REQUIRED
    val riskColor = if (isPerm) LumenCoral else LumenMint

    GlassCard(
        tier = GlassTier.STANDARD,
        shape = RoundedCornerShape(14.dp),
        accentColor = if (isPerm) LumenCoral else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("core_step_${step.id}")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Checkbox(
                    checked = step.selected,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("core_step_toggle_${step.id}")
                )
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                        ) {
                            Text(
                                text = step.toolLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = riskColor.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = step.riskLevel.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = riskColor,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        if (step.authCategory != AuthorizationCategory.SAFE_LOCAL) {
                            val authColor = when (step.authCategory) {
                                AuthorizationCategory.DESTRUCTIVE -> LumenCoral
                                AuthorizationCategory.EXTERNAL_ACCESS -> FolderGradStart
                                AuthorizationCategory.SENSITIVE_ACTION -> LumenViolet
                                AuthorizationCategory.SAFE_LOCAL -> LumenMint
                            }
                            Surface(
                                shape = CircleShape,
                                color = authColor.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = step.authCategory.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = authColor,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        step.capabilityId?.let { cid ->
                            Surface(
                                shape = CircleShape,
                                color = LumenCyan.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = cid,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LumenCyan,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = step.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    if (step.detail.isNotBlank()) {
                        Text(
                            text = step.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (step.preconditionIssues.isNotEmpty()) {
                Text(
                    text = "Precondition: ${step.preconditionIssues.joinToString("; ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumenCoral
                )
            }

            if (!step.permissionReason.isNullOrBlank()) {
                Text(
                    text = step.permissionReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (step.resolvedContact != null) LumenMint else FolderGradStart
                )
            }

            // Inline Contact Pre-Resolution UI before executing ShareWithContact
            val resolution = step.contactResolution
            if (step.resolvedContact == null && resolution is ContactResolution.Ambiguous) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    resolution.candidates.forEach { cand ->
                        FilterChip(
                            selected = false,
                            onClick = { onPickContact(cand) },
                            label = { Text("${cand.name} (${cand.email})") },
                            modifier = Modifier.testTag("core_step_pick_${cand.id}")
                        )
                    }
                }
            } else if (step.resolvedContact == null && resolution is ContactResolution.NotFound) {
                var nameDraft by remember(resolution.query) {
                    mutableStateOf(resolution.query.replaceFirstChar { it.uppercase() })
                }
                var emailDraft by remember(resolution.query) {
                    mutableStateOf(
                        "${resolution.query.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "")}@lumen.com"
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("Contact name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("core_step_add_name")
                    )
                    OutlinedTextField(
                        value = emailDraft,
                        onValueChange = { emailDraft = it },
                        label = { Text("Email address") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("core_step_add_email")
                    )
                    OutlinedButton(
                        onClick = { onQuickAddContact(nameDraft, emailDraft) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("core_step_add_save")
                    ) {
                        Text("Resolve & Save Contact")
                    }
                }
            }
        }
    }
}

@Composable
private fun CoreRecoveryCard(
    state: CoreOrchestrationState.RecoveryNeeded,
    onResume: () -> Unit,
    onReplan: () -> Unit,
    onSkipStep: () -> Unit,
    onRollback: () -> Unit,
    onDismiss: () -> Unit
) {
    val ext = LocalLumenColors.current
    val accent = if (state.interruptedByRestart) FolderGradStart else LumenCoral
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = accent.copy(alpha = if (ext.isDark) 0.12f else 0.15f),
        border = BorderStroke(1.dp, ext.rimFor(GlassTier.ELEVATED, accent)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("core_recovery_card")
    ) {
        Column(
            modifier = Modifier
                .specularTopSheen(accent = accent, tier = GlassTier.ELEVATED)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (state.interruptedByRestart) Icons.Rounded.History else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.interruptedByRestart) {
                            "Interrupted Task · Ready to Resume"
                        } else {
                            "Recovery Needed · Cycle ${state.cycle}"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = state.summary.ifBlank { state.intent },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = state.reason,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            if (state.steps.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.steps.forEach { step ->
                        val statusLabel = when (step.status) {
                            CoreStepStatus.DONE -> "Done"
                            CoreStepStatus.FAILED -> "Failed"
                            CoreStepStatus.SKIPPED -> "Skipped"
                            else -> "Pending"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "• ${step.title}",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!step.lastError.isNullOrBlank()) {
                                    Text(
                                        text = step.lastError,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LumenCoral,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = when (step.status) {
                                    CoreStepStatus.DONE -> LumenMint
                                    CoreStepStatus.FAILED -> LumenCoral
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onResume,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LumenCyan,
                        contentColor = Color(0xFF041423)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("core_recover_retry_btn")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (state.interruptedByRestart) "Resume" else "Retry",
                        fontWeight = FontWeight.SemiBold
                    )
                }
                OutlinedButton(
                    onClick = onReplan,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("core_recover_replan_btn")
                ) {
                    Text("Replan")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.steps.any { it.status == CoreStepStatus.FAILED }) {
                    OutlinedButton(
                        onClick = onSkipStep,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("core_recover_skip_btn")
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Skip Failed")
                    }
                }
                if (!state.baselineSnapshotId.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onRollback,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("core_recover_rollback_btn")
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Rollback")
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("core_recover_discard_btn")
                ) {
                    Text("Discard")
                }
            }
        }
    }
}

@Composable
private fun CoreExecutionProgressCard(
    summary: String,
    steps: List<CorePlannedStep>,
    running: Boolean,
    phaseLabel: String = if (running) "Executing" else "Completed",
    cycle: Int = 1
) {
    GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (running) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = LumenMint, modifier = Modifier.size(18.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$phaseLabel · Cycle $cycle",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            steps.forEach { step ->
                val statusLabel = when (step.status) {
                    CoreStepStatus.DONE -> "Done"
                    CoreStepStatus.RUNNING -> "Running…"
                    CoreStepStatus.SKIPPED -> "Skipped"
                    CoreStepStatus.FAILED -> "Failed"
                    else -> "Queued"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "• ${step.title}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = when (step.status) {
                            CoreStepStatus.DONE -> LumenMint
                            CoreStepStatus.RUNNING -> LumenCyan
                            CoreStepStatus.FAILED -> LumenCoral
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CoreAutonomyControlCard(
    state: AutonomousMissionState,
    promptText: String,
    onSelectPolicy: (AutonomyPolicy) -> Unit,
    onToggleWatcher: (String) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEmergencyStop: () -> Unit,
    unattendedOrders: List<LumenOrderRecord> = emptyList(),
    onQueueUnattendedOrder: (preAuthorized: Boolean, speakOnComplete: Boolean) -> Unit = { _, _ -> },
    onApproveOrder: (String) -> Unit = {},
    onCancelOrder: (String) -> Unit = {},
    onRetryOrder: (String) -> Unit = {}
) {
    var orderPreAuthorized by remember { mutableStateOf(false) }
    var orderSpeakOnComplete by remember { mutableStateOf(false) }
    val ext = LocalLumenColors.current
    val accent = when (state.phase) {
        AutonomyPhase.RUNNING, AutonomyPhase.OBSERVING -> LumenCyan
        AutonomyPhase.PAUSED_FOR_APPROVAL, AutonomyPhase.PAUSED_BY_USER -> FolderGradStart
        AutonomyPhase.COMPLETED -> LumenMint
        AutonomyPhase.BUDGET_EXHAUSTED, AutonomyPhase.STOPPED -> LumenCoral
        AutonomyPhase.IDLE -> LumenViolet
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = accent.copy(alpha = if (ext.isDark) 0.11f else 0.14f),
        border = BorderStroke(1.dp, ext.rimFor(GlassTier.ELEVATED, accent)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("core_autonomy_card")
    ) {
        Column(
            modifier = Modifier
                .specularTopSheen(accent = accent, tier = GlassTier.ELEVATED)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.phase.isActiveLoop) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = accent)
                } else {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Autonomous Director",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Round ${state.currentRound}/${state.budget.maxRounds} · Ops ${state.operationsExecuted}/${state.budget.maxOperations}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = accent.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = state.phase.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (state.goal.isNotBlank()) {
                Text(
                    text = "Goal: ${state.goal}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!state.stopReason.isNullOrBlank()) {
                Text(
                    text = state.stopReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Policy Selector Chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                AutonomyPolicy.entries.forEach { policy ->
                    FilterChip(
                        selected = state.policy == policy,
                        onClick = { onSelectPolicy(policy) },
                        label = { Text(policy.label) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("autonomy_policy_${policy.wire}")
                    )
                }
            }

            // Proactive Workspace Watchers
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                BuiltinAutonomousWatchers.all.forEach { watcher ->
                    val armed = watcher.id in state.enabledWatchers
                    FilterChip(
                        selected = armed,
                        onClick = { onToggleWatcher(watcher.id) },
                        leadingIcon = if (armed) {
                            { Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(14.dp)) }
                        } else null,
                        label = { Text(if (armed) "${watcher.label} ON" else watcher.label) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("autonomy_watcher_${watcher.id}")
                    )
                }
            }

            // Mission Controls: Start / Pause-Resume / Emergency Stop
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onStart,
                    enabled = !state.phase.isActiveLoop,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LumenCyan,
                        contentColor = Color(0xFF041423)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("autonomy_start_btn")
                ) {
                    Text(
                        text = if (promptText.isNotBlank()) "Run Autonomous" else "Run Auto Audit",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                if (state.phase.isActiveLoop) {
                    OutlinedButton(
                        onClick = onPause,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("autonomy_pause_resume_btn")
                    ) {
                        Text("Pause")
                    }
                } else if (state.phase == AutonomyPhase.PAUSED_BY_USER || state.phase == AutonomyPhase.PAUSED_FOR_APPROVAL) {
                    OutlinedButton(
                        onClick = onResume,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("autonomy_pause_resume_btn")
                    ) {
                        Text("Resume")
                    }
                }

                if (state.phase != AutonomyPhase.IDLE && state.phase != AutonomyPhase.STOPPED) {
                    OutlinedButton(
                        onClick = onEmergencyStop,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("autonomy_stop_btn")
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = "Emergency Stop", tint = LumenCoral, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Kill", color = LumenCoral)
                    }
                }
            }

            if (state.missionLog.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    state.missionLog.takeLast(3).forEach { entry ->
                        Text(
                            text = "• $entry",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Durable Unattended Background Orders Section
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ext.glassSurface.copy(alpha = if (ext.isDark) 0.22f else 0.50f),
                border = BorderStroke(0.75.dp, ext.rimFor(GlassTier.STANDARD, LumenViolet)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Unattended Background Orders (${unattendedOrders.size})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = orderPreAuthorized,
                            onClick = { orderPreAuthorized = !orderPreAuthorized },
                            label = { Text("Pre-auth External") },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("core_order_preauth_chip")
                        )
                        FilterChip(
                            selected = orderSpeakOnComplete,
                            onClick = { orderSpeakOnComplete = !orderSpeakOnComplete },
                            label = { Text("Speak Done") },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("core_order_speak_chip")
                        )
                        OutlinedButton(
                            onClick = { onQueueUnattendedOrder(orderPreAuthorized, orderSpeakOnComplete) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("core_order_submit_btn")
                        ) {
                            Text("Queue Order", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    unattendedOrders.take(3).forEach { ord ->
                        val ordTone = when (ord.status) {
                            OrderStatus.COMPLETED -> LumenMint
                            OrderStatus.AWAITING_APPROVAL -> FolderGradStart
                            OrderStatus.FAILED, OrderStatus.CANCELLED -> LumenCoral
                            else -> LumenCyan
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${ord.orderId} · ${ord.status.label} (r${ord.round}/${ord.maxRounds})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ordTone,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                Text(
                                    text = ord.pendingApprovalReason ?: ord.resultSummary.ifBlank { ord.prompt },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (ord.status == OrderStatus.AWAITING_APPROVAL) {
                                Button(
                                    onClick = { onApproveOrder(ord.orderId) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("order_approve_${ord.orderId}")
                                ) {
                                    Text("Approve")
                                }
                            }
                            if (!ord.status.isTerminal) {
                                OutlinedButton(
                                    onClick = { onCancelOrder(ord.orderId) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("order_cancel_${ord.orderId}")
                                ) {
                                    Text("Cancel")
                                }
                            } else if (ord.status == OrderStatus.FAILED || ord.status == OrderStatus.CANCELLED) {
                                OutlinedButton(
                                    onClick = { onRetryOrder(ord.orderId) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("order_retry_${ord.orderId}")
                                ) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
