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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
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
import com.example.background.BackgroundRuntimeSnapshot
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationEvent
import com.example.capabilities.SpawnedProcessRecord
import com.example.domain.AutonomousMissionState
import com.example.domain.AutonomyPhase
import com.example.domain.CoreOrchestrationState
import com.example.domain.CoreStepStatus
import com.example.os.DiagnosticHealthReport
import com.example.os.HardwareTelemetrySnapshot
import com.example.os.IpcBusStatusSnapshot
import com.example.os.LumenOrderRecord
import com.example.os.ManagedServiceRecord
import com.example.os.MountedExternalDevice
import com.example.os.OrderStatus
import com.example.os.ProblemIsolationReport
import com.example.os.RemoteAccessSnapshot
import com.example.os.RemoteSessionStatus
import com.example.os.SelfDiagnosticReport
import com.example.os.SelfRepairReport
import com.example.os.ServiceLifecycleState
import com.example.ui.components.GlassCard
import com.example.ui.theme.FolderGradStart
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TelemetryFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ActivityTab(val label: String, val tag: String) {
    ALL("All", "all"),
    TASKS("Tasks", "tasks"),
    PROCESSES("Processes", "processes"),
    EVENTS("Activity", "events")
}

@Composable
fun SystemActivityScreen(
    coreState: CoreOrchestrationState,
    autonomousState: AutonomousMissionState,
    unattendedOrders: List<LumenOrderRecord>,
    spawnedProcesses: List<SpawnedProcessRecord>,
    capabilityEvents: List<CapabilityInvocationEvent>,
    backgroundState: BackgroundRuntimeSnapshot,
    systemServices: List<ManagedServiceRecord>,
    ipcStatus: IpcBusStatusSnapshot,
    hardwareTelemetry: HardwareTelemetrySnapshot,
    diagnosticReport: DiagnosticHealthReport,
    externalDevices: List<MountedExternalDevice> = emptyList(),
    remoteAccess: RemoteAccessSnapshot = RemoteAccessSnapshot(),
    onOpenLuna: () -> Unit = {},
    onOpenInspector: () -> Unit = {},
    onRefreshTelemetry: () -> Unit = {},
    onApproveCorePlan: () -> Unit = {},
    onCancelCorePlan: () -> Unit = {},
    onResumeCorePlan: () -> Unit = {},
    onReplanCorePlan: () -> Unit = {},
    onSkipCoreStep: () -> Unit = {},
    onRollbackCore: () -> Unit = {},
    onDismissRecovery: () -> Unit = {},
    onPauseAutonomous: () -> Unit = {},
    onResumeAutonomous: () -> Unit = {},
    onKillAutonomous: () -> Unit = {},
    onApproveOrder: (String) -> Unit = {},
    onRetryOrder: (String) -> Unit = {},
    onCancelOrder: (String) -> Unit = {},
    onCancelProcess: (Int) -> Unit = {},
    onRunSweepNow: () -> Unit = {},
    onCancelBgJob: (String) -> Unit = {},
    onControlService: (serviceId: String, action: String) -> Unit = { _, _ -> },
    onRunAutoRecovery: () -> Unit = {},
    selfDiagnosticReport: SelfDiagnosticReport? = null,
    isolatedProblemReport: ProblemIsolationReport? = null,
    lastSelfRepairReport: SelfRepairReport? = null,
    onRunSelfCheck: () -> Unit = {},
    onIsolateProblem: () -> Unit = {},
    onRunSelfRepair: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableStateOf(ActivityTab.ALL) }
    var channelFilter by remember { mutableStateOf<CapabilityChannel?>(null) }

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
    val healthyServiceCount = remember(systemServices) {
        systemServices.count { it.state == ServiceLifecycleState.RUNNING }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("activity_screen_root")
    ) {
        val isWideBoard = maxWidth >= 720.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top Activity Header Strip
            GlassCard(
                tier = GlassTier.ELEVATED,
                accentColor = LumenCyan,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = LumenCyan,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tasks, Processes & Activity",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "$activeTaskCount active tasks · $runningProcessCount/${spawnedProcesses.size} procs · $healthyServiceCount/${systemServices.size} services · ${capabilityEvents.size} events",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onRefreshTelemetry,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("activity_refresh_btn")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh telemetry", tint = LumenCyan)
                    }
                    OutlinedButton(
                        onClick = onOpenInspector,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("activity_open_inspector_btn")
                    ) {
                        Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("CLI / MCP", style = MaterialTheme.typography.labelMedium)
                    }
                    Button(
                        onClick = onOpenLuna,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LumenCyan,
                            contentColor = Color(0xFF041423)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("activity_open_luna_btn")
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Luna", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            if (isWideBoard) {
                // Multi-column Telemetry Board for External Display, Desktop Window, or Tablet
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("activity_section_tasks"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 84.dp)
                    ) {
                        item {
                            TasksSectionContent(
                                coreState = coreState,
                                autonomousState = autonomousState,
                                unattendedOrders = unattendedOrders,
                                onOpenLuna = onOpenLuna,
                                onApproveCorePlan = onApproveCorePlan,
                                onCancelCorePlan = onCancelCorePlan,
                                onResumeCorePlan = onResumeCorePlan,
                                onReplanCorePlan = onReplanCorePlan,
                                onSkipCoreStep = onSkipCoreStep,
                                onRollbackCore = onRollbackCore,
                                onDismissRecovery = onDismissRecovery,
                                onPauseAutonomous = onPauseAutonomous,
                                onResumeAutonomous = onResumeAutonomous,
                                onKillAutonomous = onKillAutonomous,
                                onApproveOrder = onApproveOrder,
                                onRetryOrder = onRetryOrder,
                                onCancelOrder = onCancelOrder
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("activity_section_processes"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 84.dp)
                    ) {
                        item {
                            ProcessesAndRuntimeSection(
                                spawnedProcesses = spawnedProcesses,
                                backgroundState = backgroundState,
                                systemServices = systemServices,
                                hardwareTelemetry = hardwareTelemetry,
                                diagnosticReport = diagnosticReport,
                                externalDevices = externalDevices,
                                selfDiagnosticReport = selfDiagnosticReport,
                                isolatedProblemReport = isolatedProblemReport,
                                lastSelfRepairReport = lastSelfRepairReport,
                                onCancelProcess = onCancelProcess,
                                onRunSweepNow = onRunSweepNow,
                                onCancelBgJob = onCancelBgJob,
                                onControlService = onControlService,
                                onRunAutoRecovery = onRunAutoRecovery,
                                onRunSelfCheck = onRunSelfCheck,
                                onIsolateProblem = onIsolateProblem,
                                onRunSelfRepair = onRunSelfRepair
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("activity_section_events"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 84.dp)
                    ) {
                        item {
                            SystemEventsSection(
                                capabilityEvents = capabilityEvents,
                                ipcStatus = ipcStatus,
                                remoteAccess = remoteAccess,
                                channelFilter = channelFilter,
                                onSelectFilter = { channelFilter = it }
                            )
                        }
                    }
                }
            } else {
                // Phone Compact Layout with clean Switchable Tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ActivityTab.entries.forEach { tab ->
                        FilterChip(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            label = { Text(tab.label) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("activity_tab_${tab.tag}")
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 88.dp)
                ) {
                    if (selectedTab == ActivityTab.ALL || selectedTab == ActivityTab.TASKS) {
                        item(key = "tasks_section") {
                            Box(modifier = Modifier.testTag("activity_section_tasks")) {
                                TasksSectionContent(
                                    coreState = coreState,
                                    autonomousState = autonomousState,
                                    unattendedOrders = unattendedOrders,
                                    onOpenLuna = onOpenLuna,
                                    onApproveCorePlan = onApproveCorePlan,
                                    onCancelCorePlan = onCancelCorePlan,
                                    onResumeCorePlan = onResumeCorePlan,
                                    onReplanCorePlan = onReplanCorePlan,
                                    onSkipCoreStep = onSkipCoreStep,
                                    onRollbackCore = onRollbackCore,
                                    onDismissRecovery = onDismissRecovery,
                                    onPauseAutonomous = onPauseAutonomous,
                                    onResumeAutonomous = onResumeAutonomous,
                                    onKillAutonomous = onKillAutonomous,
                                    onApproveOrder = onApproveOrder,
                                    onRetryOrder = onRetryOrder,
                                    onCancelOrder = onCancelOrder
                                )
                            }
                        }
                    }
                    if (selectedTab == ActivityTab.ALL || selectedTab == ActivityTab.PROCESSES) {
                        item(key = "processes_section") {
                            Box(modifier = Modifier.testTag("activity_section_processes")) {
                                ProcessesAndRuntimeSection(
                                    spawnedProcesses = spawnedProcesses,
                                    backgroundState = backgroundState,
                                    systemServices = systemServices,
                                    hardwareTelemetry = hardwareTelemetry,
                                    diagnosticReport = diagnosticReport,
                                    externalDevices = externalDevices,
                                    selfDiagnosticReport = selfDiagnosticReport,
                                    isolatedProblemReport = isolatedProblemReport,
                                    lastSelfRepairReport = lastSelfRepairReport,
                                    onCancelProcess = onCancelProcess,
                                    onRunSweepNow = onRunSweepNow,
                                    onCancelBgJob = onCancelBgJob,
                                    onControlService = onControlService,
                                    onRunAutoRecovery = onRunAutoRecovery,
                                    onRunSelfCheck = onRunSelfCheck,
                                    onIsolateProblem = onIsolateProblem,
                                    onRunSelfRepair = onRunSelfRepair
                                )
                            }
                        }
                    }
                    if (selectedTab == ActivityTab.ALL || selectedTab == ActivityTab.EVENTS) {
                        item(key = "events_section") {
                            Box(modifier = Modifier.testTag("activity_section_events")) {
                                SystemEventsSection(
                                    capabilityEvents = capabilityEvents,
                                    ipcStatus = ipcStatus,
                                    remoteAccess = remoteAccess,
                                    channelFilter = channelFilter,
                                    onSelectFilter = { channelFilter = it }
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
private fun TasksSectionContent(
    coreState: CoreOrchestrationState,
    autonomousState: AutonomousMissionState,
    unattendedOrders: List<LumenOrderRecord>,
    onOpenLuna: () -> Unit,
    onApproveCorePlan: () -> Unit,
    onCancelCorePlan: () -> Unit,
    onResumeCorePlan: () -> Unit,
    onReplanCorePlan: () -> Unit,
    onSkipCoreStep: () -> Unit,
    onRollbackCore: () -> Unit,
    onDismissRecovery: () -> Unit,
    onPauseAutonomous: () -> Unit,
    onResumeAutonomous: () -> Unit,
    onKillAutonomous: () -> Unit,
    onApproveOrder: (String) -> Unit,
    onRetryOrder: (String) -> Unit,
    onCancelOrder: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("TASKS & ORCHESTRATION", LumenCyan)

        // Director Orchestration State Card
        GlassCard(
            tier = GlassTier.STANDARD,
            accentColor = when (coreState) {
                is CoreOrchestrationState.AwaitingApproval, is CoreOrchestrationState.RecoveryNeeded -> LumenCoral
                is CoreOrchestrationState.Planning, is CoreOrchestrationState.Executing -> LumenCyan
                is CoreOrchestrationState.Completed -> LumenMint
                else -> LumenViolet
            },
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (coreState) {
                    CoreOrchestrationState.Idle -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Director Pipeline", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "No active multi-step plan queued. Issue an objective through Luna.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = onOpenLuna,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Command")
                            }
                        }
                    }
                    is CoreOrchestrationState.Planning -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = LumenCyan)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Planning Execution", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(coreState.intent, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    is CoreOrchestrationState.AwaitingApproval -> {
                        Text(
                            if (coreState.requiresPermission) "Permission Gate · Review Required" else "Plan Ready",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = FolderGradStart
                        )
                        Text(coreState.summary, style = MaterialTheme.typography.bodySmall)
                        coreState.steps.forEach { step ->
                            Text(
                                "• [${step.toolLabel}] ${step.title}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onApproveCorePlan,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("activity_core_approve_btn")
                            ) { Text("Approve & Run") }
                            OutlinedButton(
                                onClick = onCancelCorePlan,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Cancel") }
                        }
                    }
                    is CoreOrchestrationState.Executing -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = LumenCyan)
                            Text("${coreState.phaseLabel}: ${coreState.summary}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        coreState.steps.forEach { step ->
                            Text(
                                "${step.status.name.lowercase()} · ${step.title}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (step.status == CoreStepStatus.RUNNING) LumenCyan else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    is CoreOrchestrationState.RecoveryNeeded -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = LumenCoral, modifier = Modifier.size(18.dp))
                            Text("Recovery Needed · Cycle ${coreState.cycle}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = LumenCoral)
                        }
                        Text(coreState.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onResumeCorePlan, modifier = Modifier.heightIn(min = 48.dp)) { Text("Retry") }
                            OutlinedButton(onClick = onReplanCorePlan, modifier = Modifier.heightIn(min = 48.dp)) { Text("Replan") }
                            OutlinedButton(onClick = onSkipCoreStep, modifier = Modifier.heightIn(min = 48.dp)) { Text("Skip") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!coreState.baselineSnapshotId.isNullOrBlank()) {
                                OutlinedButton(onClick = onRollbackCore, modifier = Modifier.heightIn(min = 48.dp)) { Text("Rollback") }
                            }
                            TextButton(onClick = onDismissRecovery, modifier = Modifier.heightIn(min = 48.dp)) { Text("Discard") }
                        }
                    }
                    is CoreOrchestrationState.Completed -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = LumenMint, modifier = Modifier.size(18.dp))
                            Text("Completed: ${coreState.summary}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is CoreOrchestrationState.Error -> {
                        Text("Orchestration Error: ${coreState.message}", style = MaterialTheme.typography.bodySmall, color = LumenCoral)
                    }
                }
            }
        }

        // Autonomous Director & Watchers Card
        GlassCard(
            tier = GlassTier.STANDARD,
            accentColor = LumenViolet,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Autonomous Runtime", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    StatusBadge(
                        text = autonomousState.phase.label,
                        color = if (autonomousState.phase.isActiveLoop) LumenCyan else LumenViolet
                    )
                }
                Text(
                    text = "Policy: ${autonomousState.policy.label} · Round ${autonomousState.currentRound}/${autonomousState.budget.maxRounds} · Ops ${autonomousState.operationsExecuted}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (autonomousState.goal.isNotBlank()) {
                    Text("Goal: ${autonomousState.goal}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (autonomousState.phase.isActiveLoop || autonomousState.phase == AutonomyPhase.PAUSED_BY_USER) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (autonomousState.phase.isActiveLoop) {
                            OutlinedButton(onClick = onPauseAutonomous, modifier = Modifier.heightIn(min = 48.dp)) { Text("Pause") }
                        } else {
                            Button(onClick = onResumeAutonomous, modifier = Modifier.heightIn(min = 48.dp)) { Text("Resume") }
                        }
                        OutlinedButton(onClick = onKillAutonomous, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Kill", color = LumenCoral)
                        }
                    }
                }
            }
        }

        // Unattended Background Orders Card
        GlassCard(
            tier = GlassTier.STANDARD,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Background Orders (${unattendedOrders.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (unattendedOrders.isEmpty()) {
                    Text(
                        text = "No queued unattended orders.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    unattendedOrders.take(6).forEach { ord ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.48f),
                            border = BorderStroke(0.75.dp, LumenViolet.copy(alpha = 0.28f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ord.prompt, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${ord.status.wire} · ops=${ord.operationsExecuted}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (ord.status == OrderStatus.AWAITING_APPROVAL) {
                                    TextButton(onClick = { onApproveOrder(ord.orderId) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Approve") }
                                } else if (ord.status == OrderStatus.FAILED || ord.status == OrderStatus.CANCELLED) {
                                    TextButton(onClick = { onRetryOrder(ord.orderId) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Retry") }
                                }
                                if (ord.status.isActiveOrPending || ord.status == OrderStatus.AWAITING_APPROVAL) {
                                    TextButton(onClick = { onCancelOrder(ord.orderId) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text("Cancel", color = LumenCoral)
                                    }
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
private fun ProcessesAndRuntimeSection(
    spawnedProcesses: List<SpawnedProcessRecord>,
    backgroundState: BackgroundRuntimeSnapshot,
    systemServices: List<ManagedServiceRecord>,
    hardwareTelemetry: HardwareTelemetrySnapshot,
    diagnosticReport: DiagnosticHealthReport,
    externalDevices: List<MountedExternalDevice>,
    selfDiagnosticReport: SelfDiagnosticReport?,
    isolatedProblemReport: ProblemIsolationReport?,
    lastSelfRepairReport: SelfRepairReport?,
    onCancelProcess: (Int) -> Unit,
    onRunSweepNow: () -> Unit,
    onCancelBgJob: (String) -> Unit,
    onControlService: (String, String) -> Unit,
    onRunAutoRecovery: () -> Unit,
    onRunSelfCheck: () -> Unit,
    onIsolateProblem: () -> Unit,
    onRunSelfRepair: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("PROCESSES & SERVICES", LumenMint)

        // Multi-Layer Self-Diagnostic, Problem Isolation & Verified Repair Card
        val selfHealthy = selfDiagnosticReport?.overallHealthy ?: diagnosticReport.overallHealthy
        val selfScore = selfDiagnosticReport?.healthScore ?: if (diagnosticReport.overallHealthy) 100 else 65
        GlassCard(
            tier = GlassTier.STANDARD,
            accentColor = if (selfHealthy) LumenCyan else LumenCoral,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Self-Diagnostic & Repair",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    StatusBadge(
                        text = "Score $selfScore/100",
                        color = if (selfScore >= 85) LumenMint else LumenCoral
                    )
                }
                Text(
                    text = selfDiagnosticReport?.summary
                        ?: "Run multi-layer scan across OS, code syntax, formulas, orchestration, and security.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (isolatedProblemReport != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.50f),
                        border = BorderStroke(0.75.dp, LumenViolet.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Isolated: ${isolatedProblemReport.primaryComponent} (${isolatedProblemReport.primaryLayer})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = LumenViolet
                            )
                            Text(
                                text = isolatedProblemReport.rootCause,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (isolatedProblemReport.blastRadius.isNotEmpty()) {
                                Text(
                                    text = "Blast radius: ${isolatedProblemReport.blastRadius.joinToString(", ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                if (lastSelfRepairReport != null) {
                    Text(
                        text = lastSelfRepairReport.summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (lastSelfRepairReport.ok) LumenMint else LumenCoral,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onRunSelfCheck,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("activity_self_check_btn")
                    ) {
                        Text("Self-Check")
                    }
                    OutlinedButton(
                        onClick = onIsolateProblem,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("activity_isolate_btn")
                    ) {
                        Text("Isolate")
                    }
                    Button(
                        onClick = onRunSelfRepair,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("activity_self_repair_btn")
                    ) {
                        Text("Auto-Repair")
                    }
                }
            }
        }

        // Spawned Sandbox Processes
        GlassCard(
            tier = GlassTier.STANDARD,
            accentColor = LumenMint,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Terminal, contentDescription = null, tint = LumenMint, modifier = Modifier.size(16.dp))
                        Text("Spawned Processes (${spawnedProcesses.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (spawnedProcesses.isEmpty()) {
                    Text(
                        text = "No active or recent sandbox processes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    spawnedProcesses.takeLast(6).reversed().forEach { proc ->
                        val isRunning = proc.status.equals("running", ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.48f),
                            border = BorderStroke(0.75.dp, (if (isRunning) LumenCyan else LumenMint).copy(alpha = 0.30f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("activity_proc_${proc.pid}")
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "PID ${proc.pid} · ${proc.command}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = MonoFontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${proc.status} · exit=${proc.exitCode} · ${proc.durationMs}ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isRunning) LumenCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isRunning) {
                                    OutlinedButton(
                                        onClick = { onCancelProcess(proc.pid) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("activity_kill_proc_${proc.pid}")
                                    ) {
                                        Icon(Icons.Rounded.Stop, contentDescription = "Kill process ${proc.pid}", tint = LumenCoral, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Kill", color = LumenCoral)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Background Daemon & Scheduled Jobs
        GlassCard(
            tier = GlassTier.STANDARD,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Schedule, contentDescription = null, tint = LumenCyan, modifier = Modifier.size(16.dp))
                            Text("Background Runtime", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            text = "${if (backgroundState.daemonRunning) "Daemon Live" else "Standby"} · ${backgroundState.sweepCount} sweeps · ${backgroundState.jobs.size} jobs",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = onRunSweepNow,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("activity_sweep_now_btn")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sweep")
                    }
                }
                backgroundState.jobs.take(4).forEach { job ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(job.label.ifBlank { job.capabilityId }, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Every ${job.intervalMinutes}m · ${job.lastStatus}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { onCancelBgJob(job.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Remove", color = LumenCoral)
                        }
                    }
                }
            }
        }

        // System Services & Hardware Telemetry
        GlassCard(
            tier = GlassTier.STANDARD,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("System Services & Health", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "${if (diagnosticReport.overallHealthy) "Healthy" else "${diagnosticReport.issues.size} issues"} · Battery ${hardwareTelemetry.batteryLevelPct}% · ${hardwareTelemetry.networkTransport} · ${externalDevices.size} ext devs",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (diagnosticReport.overallHealthy) LumenMint else LumenCoral,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!diagnosticReport.overallHealthy) {
                        OutlinedButton(onClick = onRunAutoRecovery, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Recover")
                        }
                    }
                }
                systemServices.forEach { svc ->
                    val running = svc.state == ServiceLifecycleState.RUNNING
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (running) LumenMint else LumenCoral)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(svc.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${svc.state.wire} · ${svc.lastHealthDetail}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(
                            onClick = { onControlService(svc.id, if (running) "restart" else "start") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(if (running) "Restart" else "Start", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SystemEventsSection(
    capabilityEvents: List<CapabilityInvocationEvent>,
    ipcStatus: IpcBusStatusSnapshot,
    remoteAccess: RemoteAccessSnapshot,
    channelFilter: CapabilityChannel?,
    onSelectFilter: (CapabilityChannel?) -> Unit
) {
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val filtered = remember(capabilityEvents, channelFilter) {
        val base = if (channelFilter == null) capabilityEvents else capabilityEvents.filter { it.channel == channelFilter }
        base.takeLast(25).reversed()
    }
    val effRemote = remoteAccess.activeSession?.effectiveStatus() ?: RemoteSessionStatus.NONE

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("SYSTEM ACTIVITY & BUS", LumenViolet)

        GlassCard(
            tier = GlassTier.STANDARD,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "IPC Bus: ${ipcStatus.totalEnvelopes} envelopes (${ipcStatus.deadLetterCount} DLQ) · Remote: ${if (remoteAccess.serverRunning) effRemote.wire else "off"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = channelFilter == null,
                        onClick = { onSelectFilter(null) },
                        label = { Text("All") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    listOf(
                        CapabilityChannel.INTERNAL_HARNESS to "Luna",
                        CapabilityChannel.CLI to "CLI",
                        CapabilityChannel.MCP to "MCP",
                        CapabilityChannel.APP to "App",
                        CapabilityChannel.BACKGROUND_WORKER to "BG"
                    ).forEach { (ch, label) ->
                        FilterChip(
                            selected = channelFilter == ch,
                            onClick = { onSelectFilter(if (channelFilter == ch) null else ch) },
                            label = { Text(label) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }

                if (filtered.isEmpty()) {
                    Text(
                        text = "No capability or bus activity recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    filtered.forEach { ev ->
                        val tint = if (ev.ok) LumenMint else LumenCoral
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
                            border = BorderStroke(0.75.dp, tint.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                        Icon(Icons.Rounded.Bolt, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
                                        Text(
                                            text = ev.capabilityId,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = MonoFontFamily,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "${ev.channel.name.lowercase()} · ${ev.durationMs}ms · ${timeFormatter.format(Date(ev.timestampMs))}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = ev.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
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
private fun SectionLabel(text: String, accent: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontFamily = TelemetryFontFamily,
        color = accent,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun StatusBadge(text: String, color: Color) {
    Surface(
        shape = CircleShape,
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(0.75.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
