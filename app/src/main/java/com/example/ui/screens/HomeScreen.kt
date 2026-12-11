package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.background.BackgroundRuntimeSnapshot
import com.example.capabilities.CapabilityInvocationEvent
import com.example.capabilities.SpawnedProcessRecord
import com.example.data.ai.AiUiState
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.domain.AutonomousMissionState
import com.example.domain.CoreOrchestrationState
import com.example.os.LumenOrderRecord
import com.example.os.ManagedServiceRecord
import com.example.os.OrderStatus
import com.example.os.SelfDiagnosticReport
import com.example.os.ServiceLifecycleState
import com.example.ui.LunaChatMessage
import com.example.ui.UiState
import com.example.ui.components.GlassCard
import com.example.ui.components.LunaSyntheticHumanoidStage
import com.example.ui.components.spaceIcon
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TelemetryFontFamily

@Composable
fun HomeScreen(
    nodesState: UiState<List<LumenNode>>,
    unreadMailCount: Int,
    onOpenNode: (LumenNode) -> Unit,
    onCreateFile: (LumenNodeType) -> Unit,
    onNavigate: (LumenSpace) -> Unit,
    onImportDevice: () -> Unit,
    onOpenLuna: () -> Unit = {},
    onOpenSpaces: () -> Unit = {},
    aiState: AiUiState = AiUiState.Idle,
    coreState: CoreOrchestrationState = CoreOrchestrationState.Idle,
    chatHistory: List<LunaChatMessage> = emptyList(),
    actionsTaken: List<String> = emptyList(),
    canUndoAi: Boolean = false,
    installedPluginCount: Int = 0,
    remoteStatusLabel: String? = null,
    onSendMessage: (String) -> Unit = {},
    onStopAi: () -> Unit = {},
    onUndoAi: () -> Unit = {},
    onClearChat: () -> Unit = {},
    onApproveCorePlan: () -> Unit = {},
    onCancelCorePlan: () -> Unit = {},
    onResumeCorePlan: () -> Unit = {},
    onReplanCorePlan: () -> Unit = {},
    onSkipCoreStep: () -> Unit = {},
    onRollbackCore: () -> Unit = {},
    onDismissRecovery: () -> Unit = {},
    onOpenLunaTools: () -> Unit = onOpenLuna,
    autonomousState: AutonomousMissionState = AutonomousMissionState(),
    unattendedOrders: List<LumenOrderRecord> = emptyList(),
    spawnedProcesses: List<SpawnedProcessRecord> = emptyList(),
    capabilityEvents: List<CapabilityInvocationEvent> = emptyList(),
    backgroundState: BackgroundRuntimeSnapshot = BackgroundRuntimeSnapshot(),
    systemServices: List<ManagedServiceRecord> = emptyList(),
    onOpenPalette: () -> Unit = {},
    onOpenFan: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenInspector: () -> Unit = {},
    onToggleDesktopPreview: () -> Unit = {},
    liteMode: Boolean = false,
    activeCodeFile: String? = null,
    gitBranch: String = "main",
    selfDiagnosticReport: SelfDiagnosticReport? = null,
    modifier: Modifier = Modifier
) {
    val ext = LocalLumenColors.current
    var menuOpen by remember { mutableStateOf(false) }

    val isBusy = aiState is AiUiState.Loading ||
        aiState is AiUiState.Streaming ||
        coreState is CoreOrchestrationState.Planning ||
        coreState is CoreOrchestrationState.Executing ||
        autonomousState.phase.isActiveLoop

    val needsAttention = coreState is CoreOrchestrationState.AwaitingApproval ||
        coreState is CoreOrchestrationState.RecoveryNeeded ||
        unattendedOrders.any { it.status == OrderStatus.AWAITING_APPROVAL }

    val activeTaskCount = remember(coreState, autonomousState, unattendedOrders) {
        val coreActive = if (coreState !is CoreOrchestrationState.Idle) 1 else 0
        val autoActive = if (autonomousState.phase.isActiveLoop) 1 else 0
        val orderActive = unattendedOrders.count {
            it.status.isActiveOrPending || it.status == OrderStatus.AWAITING_APPROVAL
        }
        coreActive + autoActive + orderActive
    }
    val runningProcessCount = remember(spawnedProcesses) {
        spawnedProcesses.count { it.status.equals("running", ignoreCase = true) }
    }
    val stageBg = if (ext.isDark) Color.Black else MaterialTheme.colorScheme.background
    val cornerBtnBg = if (ext.isDark) Color(0xFF1D1E22).copy(alpha = 0.86f) else ext.glassChromeSurface
    val cornerBtnContent = Color.White

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(stageBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("home_welcome_stage")
    ) {
        val isExpandedDeck = maxWidth >= 840.dp

        if (isExpandedDeck) {
            // Adaptive Landscape / External Display / Tablet Layout:
            // Pure optical Luna Core stage on left + dedicated Tasks/Processes/Activity pane on right
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1.1f)
                        .fillMaxHeight()
                ) {
                    TopCornerControls(
                        cornerBtnBg = cornerBtnBg,
                        cornerBtnContent = cornerBtnContent,
                        menuOpen = menuOpen,
                        onOpenSpaces = onOpenSpaces,
                        onToggleMenu = { menuOpen = it },
                        onOpenActivity = { onNavigate(LumenSpace.ACTIVITY) },
                        onOpenPalette = onOpenPalette,
                        onOpenFan = onOpenFan,
                        onToggleDesktopPreview = onToggleDesktopPreview,
                        onOpenInspector = onOpenInspector,
                        onOpenSettings = onOpenSettings
                    )

                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        LunaSyntheticHumanoidStage(
                            isBusy = isBusy,
                            needsAttention = needsAttention,
                            liteMode = liteMode,
                            size = 244.dp,
                            testTagName = "home_ask_luna_btn",
                            onClick = onOpenLuna
                        )
                        LunaCorePresenceChip(
                            isBusy = isBusy,
                            needsAttention = needsAttention,
                            remoteStatusLabel = remoteStatusLabel,
                            onClick = onOpenLuna
                        )
                        TalkToLunaPortBar(
                            onClick = onOpenLuna,
                            modifier = Modifier.widthIn(max = 360.dp)
                        )
                    }
                }

                // Right dedicated visual space for live Tasks, Processes & System Activity
                HomeSystemActivityPane(
                    coreState = coreState,
                    autonomousState = autonomousState,
                    unattendedOrders = unattendedOrders,
                    spawnedProcesses = spawnedProcesses,
                    capabilityEvents = capabilityEvents,
                    backgroundState = backgroundState,
                    systemServices = systemServices,
                    unreadMailCount = unreadMailCount,
                    installedPluginCount = installedPluginCount,
                    activeCodeFile = activeCodeFile,
                    gitBranch = gitBranch,
                    selfDiagnosticReport = selfDiagnosticReport,
                    onOpenActivitySpace = { onNavigate(LumenSpace.ACTIVITY) },
                    onNavigateSpace = onNavigate,
                    onApproveCorePlan = onApproveCorePlan,
                    onCancelCorePlan = onCancelCorePlan,
                    onResumeCorePlan = onResumeCorePlan,
                    modifier = Modifier
                        .weight(0.95f)
                        .widthIn(max = 520.dp)
                        .fillMaxHeight()
                )
            }
        } else {
            // Compact Phone Welcome Screen with dedicated Luna Communication Port
            Column(modifier = Modifier.fillMaxSize()) {
                TopCornerControls(
                    cornerBtnBg = cornerBtnBg,
                    cornerBtnContent = cornerBtnContent,
                    menuOpen = menuOpen,
                    onOpenSpaces = onOpenSpaces,
                    onToggleMenu = { menuOpen = it },
                    onOpenActivity = { onNavigate(LumenSpace.ACTIVITY) },
                    onOpenPalette = onOpenPalette,
                    onOpenFan = onOpenFan,
                    onToggleDesktopPreview = onToggleDesktopPreview,
                    onOpenInspector = onOpenInspector,
                    onOpenSettings = onOpenSettings
                )

                // Centerpiece Synthetic Humanoid Core — Luna
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LunaSyntheticHumanoidStage(
                            isBusy = isBusy,
                            needsAttention = needsAttention,
                            liteMode = liteMode,
                            size = 220.dp,
                            testTagName = "home_ask_luna_btn",
                            onClick = onOpenLuna
                        )
                        LunaCorePresenceChip(
                            isBusy = isBusy,
                            needsAttention = needsAttention,
                            remoteStatusLabel = remoteStatusLabel,
                            onClick = onOpenLuna
                        )
                    }
                }

                // Clear docked Communication Port + Activity & Spaces navigation pills
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TalkToLunaPortBar(
                        onClick = onOpenLuna,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 440.dp)
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val dotColor = when {
                            needsAttention -> LumenCoral
                            isBusy || runningProcessCount > 0 || backgroundState.daemonRunning -> LumenCyan
                            else -> LumenMint
                        }
                        val activityText = when {
                            needsAttention -> "Action Required"
                            activeTaskCount > 0 || runningProcessCount > 0 ->
                                buildString {
                                    if (activeTaskCount > 0) append("$activeTaskCount tasks")
                                    if (activeTaskCount > 0 && runningProcessCount > 0) append(" · ")
                                    if (runningProcessCount > 0) append("$runningProcessCount proc")
                                }
                            else -> "Activity"
                        }
                        Surface(
                            onClick = { onNavigate(LumenSpace.ACTIVITY) },
                            shape = CircleShape,
                            color = cornerBtnBg,
                            border = BorderStroke(
                                0.8.dp,
                                if (needsAttention) LumenCoral.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f)
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("home_activity_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                Text(
                                    text = activityText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    maxLines = 1
                                )
                            }
                        }

                        Surface(
                            onClick = onOpenSpaces,
                            shape = CircleShape,
                            color = cornerBtnBg,
                            border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.14f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("home_spaces_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GridView,
                                    contentDescription = null,
                                    tint = LumenCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Spaces",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopCornerControls(
    cornerBtnBg: Color,
    cornerBtnContent: Color,
    menuOpen: Boolean,
    onOpenSpaces: () -> Unit,
    onToggleMenu: (Boolean) -> Unit,
    onOpenActivity: () -> Unit,
    onOpenPalette: () -> Unit,
    onOpenFan: () -> Unit,
    onToggleDesktopPreview: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onOpenSpaces,
            shape = CircleShape,
            color = cornerBtnBg,
            border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.10f)),
            modifier = Modifier
                .size(48.dp)
                .testTag("home_spaces_btn")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.GridView,
                    contentDescription = "Open workspaces",
                    tint = cornerBtnContent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Box {
            Surface(
                onClick = { onToggleMenu(true) },
                shape = CircleShape,
                color = cornerBtnBg,
                border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.10f)),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("home_menu_btn")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "System menu",
                        tint = cornerBtnContent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { onToggleMenu(false) }
            ) {
                DropdownMenuItem(
                    text = { Text("Tasks & Activity") },
                    leadingIcon = { Icon(Icons.Rounded.Memory, contentDescription = null) },
                    onClick = { onToggleMenu(false); onOpenActivity() }
                )
                DropdownMenuItem(
                    text = { Text("All Spaces Overview") },
                    leadingIcon = { Icon(Icons.Rounded.Layers, contentDescription = null) },
                    onClick = { onToggleMenu(false); onOpenFan() }
                )
                DropdownMenuItem(
                    text = { Text("Command Palette") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    onClick = { onToggleMenu(false); onOpenPalette() }
                )
                DropdownMenuItem(
                    text = { Text("Desktop / Display Mode") },
                    leadingIcon = { Icon(Icons.Rounded.DesktopWindows, contentDescription = null) },
                    onClick = { onToggleMenu(false); onToggleDesktopPreview() }
                )
                DropdownMenuItem(
                    text = { Text("CLI / MCP Inspector") },
                    leadingIcon = { Icon(Icons.Rounded.Build, contentDescription = null) },
                    onClick = { onToggleMenu(false); onOpenInspector() }
                )
                DropdownMenuItem(
                    text = { Text("Settings") },
                    leadingIcon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    onClick = { onToggleMenu(false); onOpenSettings() }
                )
            }
        }
    }
}

@Composable
private fun LunaCorePresenceChip(
    isBusy: Boolean,
    needsAttention: Boolean,
    remoteStatusLabel: String?,
    onClick: () -> Unit
) {
    val accent = when {
        needsAttention -> LumenCoral
        isBusy -> LumenCyan
        else -> LumenMint
    }
    val label = when {
        needsAttention -> "LUNA · APPROVAL NEEDED"
        isBusy -> "LUNA · THINKING"
        !remoteStatusLabel.isNullOrBlank() -> "LUNA · ${remoteStatusLabel.uppercase()}"
        else -> "LUNA · TAP TO CHAT"
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color(0xFF141820).copy(alpha = 0.85f),
        border = BorderStroke(0.8.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("home_luna_presence_chip")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = TelemetryFontFamily,
                color = Color.White,
                letterSpacing = 1.2.sp
            )
        }
    }
}

@Composable
private fun TalkToLunaPortBar(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = Color(0xFF121A28).copy(alpha = 0.92f),
        border = BorderStroke(1.dp, LumenCyan.copy(alpha = 0.55f)),
        modifier = modifier
            .heightIn(min = 52.dp)
            .testTag("home_talk_to_luna_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = "Open Luna chat",
                tint = LumenCyan,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Talk to Luna",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1
                )
                Text(
                    text = "Plan, write, run and fix code with your AI agent (Gemini, your own model, or on-device)",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = "Open chat port",
                tint = LumenCyan,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun HomeSystemActivityPane(
    coreState: CoreOrchestrationState,
    autonomousState: AutonomousMissionState,
    unattendedOrders: List<LumenOrderRecord>,
    spawnedProcesses: List<SpawnedProcessRecord>,
    capabilityEvents: List<CapabilityInvocationEvent>,
    backgroundState: BackgroundRuntimeSnapshot,
    systemServices: List<ManagedServiceRecord>,
    unreadMailCount: Int,
    installedPluginCount: Int,
    activeCodeFile: String? = null,
    gitBranch: String = "main",
    selfDiagnosticReport: SelfDiagnosticReport? = null,
    onOpenActivitySpace: () -> Unit,
    onNavigateSpace: (LumenSpace) -> Unit,
    onApproveCorePlan: () -> Unit,
    onCancelCorePlan: () -> Unit,
    onResumeCorePlan: () -> Unit,
    modifier: Modifier = Modifier
) {
    val runningProcs = spawnedProcesses.count { it.status.equals("running", ignoreCase = true) }
    val healthySvcs = systemServices.count { it.state == ServiceLifecycleState.RUNNING }

    GlassCard(
        tier = GlassTier.CANVAS,
        accentColor = LumenCyan,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier.testTag("home_activity_pane")
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SYSTEM ACTIVITY",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = TelemetryFontFamily,
                            color = LumenCyan,
                            letterSpacing = 1.5.sp
                        )
                        Text(
                            text = "Tasks, Processes & Runtime",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenActivitySpace,
                        shape = CircleShape,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("home_open_activity_space_btn")
                    ) {
                        Text("Open Space", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactTelemetryMetric("PROCS", "$runningProcs/${spawnedProcesses.size}", LumenCyan, Modifier.weight(1f))
                    CompactTelemetryMetric("SERVICES", "$healthySvcs/${systemServices.size}", LumenMint, Modifier.weight(1f))
                    CompactTelemetryMetric("EVENTS", "${capabilityEvents.size}", LumenViolet, Modifier.weight(1f))
                }
            }

            item {
                val diagScore = selfDiagnosticReport?.healthScore
                val diagHealthy = selfDiagnosticReport?.overallHealthy ?: true
                val devAccent = if (diagHealthy) LumenCyan else LumenCoral
                Surface(
                    onClick = { onNavigateSpace(LumenSpace.CODE) },
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF0E1422).copy(alpha = 0.68f),
                    border = BorderStroke(0.8.dp, devAccent.copy(alpha = 0.30f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_dev_env_card")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "DEV ENV · git:$gitBranch",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = TelemetryFontFamily,
                                color = devAccent
                            )
                            Text(
                                text = buildString {
                                    append(activeCodeFile ?: "Workspace Terminal Ready")
                                    if (diagScore != null) {
                                        append(" · Diag $diagScore%")
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Code →",
                            style = MaterialTheme.typography.labelMedium,
                            color = devAccent
                        )
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF0E1422).copy(alpha = 0.72f),
                    border = BorderStroke(0.8.dp, LumenCyan.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "ACTIVE ORCHESTRATION",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = TelemetryFontFamily,
                            color = LumenCyan
                        )
                        when (coreState) {
                            CoreOrchestrationState.Idle -> {
                                Text(
                                    text = "Autonomous: ${autonomousState.phase.label} · Orders: ${unattendedOrders.size} · Daemon: ${if (backgroundState.daemonRunning) "Live" else "Standby"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            is CoreOrchestrationState.AwaitingApproval -> {
                                Text(coreState.summary, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = onApproveCorePlan, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text("Approve")
                                    }
                                    OutlinedButton(onClick = onCancelCorePlan, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text("Cancel")
                                    }
                                }
                            }
                            is CoreOrchestrationState.RecoveryNeeded -> {
                                Text(coreState.reason, style = MaterialTheme.typography.bodySmall, color = LumenCoral)
                                Button(onClick = onResumeCorePlan, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("Retry Plan")
                                }
                            }
                            is CoreOrchestrationState.Executing -> {
                                Text("Executing: ${coreState.summary}", style = MaterialTheme.typography.bodySmall, color = LumenCyan)
                            }
                            is CoreOrchestrationState.Planning -> {
                                Text("Planning: ${coreState.intent}", style = MaterialTheme.typography.bodySmall, color = LumenCyan)
                            }
                            is CoreOrchestrationState.Completed -> {
                                Text("Completed: ${coreState.summary}", style = MaterialTheme.typography.bodySmall, color = LumenMint)
                            }
                            is CoreOrchestrationState.Error -> {
                                Text(coreState.message, style = MaterialTheme.typography.bodySmall, color = LumenCoral)
                            }
                        }
                    }
                }
            }

            if (capabilityEvents.isNotEmpty()) {
                item {
                    Text(
                        text = "RECENT EVENTS",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = TelemetryFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(capabilityEvents.takeLast(5).reversed(), key = { it.id }) { ev ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = if (ev.ok) LumenMint else LumenCoral,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "${ev.capabilityId} · ${ev.summary}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            item {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "WORKSPACES · $installedPluginCount plugins",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = TelemetryFontFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LumenSpace.navigable.filter { it != LumenSpace.HOME }.forEach { sp ->
                        Surface(
                            onClick = { onNavigateSpace(sp) },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.52f),
                            border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.16f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("home_env_${sp.key}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(spaceIcon(sp), contentDescription = null, tint = LumenCyan, modifier = Modifier.size(15.dp))
                                Text(sp.label, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactTelemetryMetric(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E1422).copy(alpha = 0.68f),
        border = BorderStroke(0.75.dp, accent.copy(alpha = 0.28f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(value, style = MaterialTheme.typography.titleSmall, fontFamily = TelemetryFontFamily, color = accent)
            Text(label, style = MaterialTheme.typography.labelSmall, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
