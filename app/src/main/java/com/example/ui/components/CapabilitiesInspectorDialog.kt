package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Schema
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.background.BackgroundRuntimeSnapshot
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityDefinition
import com.example.capabilities.CapabilityInvocationEvent
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityResult
import com.example.capabilities.CapabilityRiskLevel
import com.example.capabilities.McpCapabilityServer
import com.example.capabilities.SpawnedProcessRecord
import com.example.capabilities.jsonObjectToMap
import com.example.os.DiagnosticHealthReport
import com.example.os.HardwareTelemetrySnapshot
import com.example.os.IpcBusStatusSnapshot
import com.example.os.LunaPluginManager
import com.example.os.ManagedServiceRecord
import com.example.os.MountedExternalDevice
import com.example.os.PluginRegistrySnapshot
import com.example.os.RemoteAccessSnapshot
import com.example.os.RemoteSessionStatus
import com.example.os.ServiceLifecycleState
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.launch
import org.json.JSONObject

private enum class InspectorTab(val label: String) {
    SPEC("Spec"),
    CLI("CLI"),
    MCP("MCP"),
    BUS("Bus"),
    BG("BG"),
    OS("OS")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CapabilitiesInspectorDialog(
    spawnedProcesses: List<SpawnedProcessRecord>,
    onInvokeCapability: suspend (String, Map<String, Any?>, CapabilityChannel) -> CapabilityResult,
    onRunCli: suspend (String) -> String,
    onExecuteMcp: suspend (String) -> String,
    onRunInTerminal: (String) -> Unit,
    onCancelProcess: suspend (Int) -> Unit = {},
    capabilityEvents: List<CapabilityInvocationEvent> = emptyList(),
    osEnvironment: Map<String, String> = emptyMap(),
    backgroundState: BackgroundRuntimeSnapshot = BackgroundRuntimeSnapshot(),
    initialTab: String? = null,
    onSetBgPersistence: (Boolean) -> Unit = {},
    onSetBgDaemon: (Boolean) -> Unit = {},
    onSetBgInterval: (Int) -> Unit = {},
    onToggleWatchdog: (snapshot: Boolean?, codeAudit: Boolean?) -> Unit = { _, _ -> },
    onRunBgSweepNow: () -> Unit = {},
    onScheduleBgJob: (capabilityId: String, intervalMinutes: Int, label: String) -> Unit = { _, _, _ -> },
    onCancelBgJob: (String) -> Unit = {},
    systemServices: List<ManagedServiceRecord> = emptyList(),
    ipcStatus: IpcBusStatusSnapshot = IpcBusStatusSnapshot(),
    hardwareTelemetry: HardwareTelemetrySnapshot = HardwareTelemetrySnapshot(),
    diagnosticReport: DiagnosticHealthReport = DiagnosticHealthReport(overallHealthy = true, checkedAtMs = 0L),
    onControlService: (serviceId: String, action: String) -> Unit = { _, _ -> },
    onSendIpcPing: () -> Unit = {},
    onRefreshOsTelemetry: () -> Unit = {},
    onRunAutoRecovery: () -> Unit = {},
    deviceState: com.example.os.DeviceStateSnapshot = com.example.os.DeviceStateSnapshot(),
    unattendedOrders: List<com.example.os.LumenOrderRecord> = emptyList(),
    onTestDeviceNotify: () -> Unit = {},
    onTestDeviceSpeak: () -> Unit = {},
    onRefreshDeviceState: () -> Unit = {},
    externalDevices: List<MountedExternalDevice> = emptyList(),
    onRefreshExternalDevices: () -> Unit = {},
    onRequestExternalMount: (String) -> Unit = {},
    pluginRegistry: PluginRegistrySnapshot = PluginRegistrySnapshot(),
    remoteAccess: RemoteAccessSnapshot = RemoteAccessSnapshot(),
    onInstallPlugin: (String) -> Unit = {},
    onTogglePlugin: (String, Boolean) -> Unit = { _, _ -> },
    onRunPlugin: (String) -> Unit = {},
    onUninstallPlugin: (String) -> Unit = {},
    onStartRemoteServer: (Int, String) -> Unit = { _, _ -> },
    onStopRemoteServer: () -> Unit = {},
    onRotateRemoteToken: () -> Unit = {},
    onApproveRemoteSession: (String?) -> Unit = {},
    onDenyRemoteSession: (String?) -> Unit = {},
    onRevokeRemoteSession: (String?) -> Unit = {},
    onEmergencyStopRemote: () -> Unit = {},
    onClearRemoteEmergencyStop: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val ext = LocalLumenColors.current
    val scope = rememberCoroutineScope()
    val allCaps = remember { CapabilityRegistry.all() }

    var selectedId by remember { mutableStateOf("fs.read_tree") }
    var activeTab by remember(initialTab) {
        mutableStateOf(
            InspectorTab.entries.firstOrNull { it.name.equals(initialTab, ignoreCase = true) }
                ?: InspectorTab.SPEC
        )
    }
    var busChannelFilter by remember { mutableStateOf<CapabilityChannel?>(null) }
    var bgScheduleInterval by remember { mutableIntStateOf(15) }
    var bgJobLabel by remember { mutableStateOf("") }
    var cliInput by remember(selectedId) { mutableStateOf(defaultCliExampleFor(selectedId)) }
    var mcpCallArgsJson by remember(selectedId) { mutableStateOf(defaultArgsJsonFor(selectedId)) }
    var mcpListPreview by remember { mutableStateOf(true) }
    var liveOutput by remember { mutableStateOf("") }
    var runningCount by remember { mutableIntStateOf(0) }

    val selectedCap: CapabilityDefinition = remember(selectedId) {
        CapabilityRegistry.get(selectedId) ?: allCaps.first()
    }

    LaunchedEffect(activeTab, mcpListPreview, selectedId) {
        if (activeTab == InspectorTab.MCP && mcpListPreview && liveOutput.isBlank()) {
            liveOutput = McpCapabilityServer.buildToolsListJsonRpc(1).toString(2)
        }
    }

    LumenGlassDialog(
        onDismissRequest = onDismiss,
        maxWidth = 700.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("capabilities_inspector_dialog"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Hub,
                    contentDescription = null,
                    tint = LumenCyan,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "capabilities/ ← Single Source of Truth",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${allCaps.size} capabilities · Apps · CLI · Harness · MCP · Background OS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("caps_inspector_close")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close Capabilities Inspector")
                }
            }

            // Consumer Switch Tabs (Spec / CLI / MCP / Bus / BG)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                InspectorTab.entries.forEach { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = {
                            activeTab = tab
                            if (tab == InspectorTab.MCP && mcpListPreview) {
                                liveOutput = McpCapabilityServer.buildToolsListJsonRpc(1).toString(2)
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = when (tab) {
                                    InspectorTab.SPEC -> Icons.Rounded.Schema
                                    InspectorTab.CLI -> Icons.Rounded.Terminal
                                    InspectorTab.MCP -> Icons.Rounded.AutoAwesome
                                    InspectorTab.BUS -> Icons.Rounded.Bolt
                                    InspectorTab.BG -> Icons.Rounded.Schedule
                                    InspectorTab.OS -> Icons.Rounded.Memory
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag("caps_tab_${tab.name.lowercase()}")
                    )
                }
            }

            // Registered Capabilities Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                allCaps.forEach { cap ->
                    FilterChip(
                        selected = cap.id == selectedCap.id,
                        onClick = {
                            selectedId = cap.id
                            if (activeTab == InspectorTab.MCP && !mcpListPreview) {
                                liveOutput = ""
                            }
                        },
                        label = {
                            Text(
                                text = cap.id,
                                fontFamily = MonoFontFamily,
                                fontSize = 11.sp
                            )
                        },
                        modifier = Modifier.testTag("caps_chip_${cap.id}")
                    )
                }
            }

            // Scrollable Detail + Execution Area
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (activeTab) {
                    InspectorTab.SPEC -> {
                        GlassCard(
                            tier = GlassTier.STANDARD,
                            shape = RoundedCornerShape(16.dp),
                            accentColor = when (selectedCap.annotations.riskLevel) {
                                CapabilityRiskLevel.DESTRUCTIVE -> LumenCoral
                                CapabilityRiskLevel.PERMISSION_REQUIRED -> LumenViolet
                                CapabilityRiskLevel.SAFE_LOCAL -> LumenMint
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = selectedCap.id,
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = LumenCyan
                                )
                                Text(
                                    text = selectedCap.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    AnnotationPill("readOnly=${selectedCap.annotations.readOnlyHint}", LumenMint)
                                    AnnotationPill("destructive=${selectedCap.annotations.destructiveHint}", LumenCoral)
                                    AnnotationPill("idempotent=${selectedCap.annotations.idempotentHint}", LumenCyan)
                                    AnnotationPill("risk=${selectedCap.annotations.riskLevel.wire}", LumenViolet)
                                }
                            }
                        }

                        // {params, returns, preconditions} breakdown
                        SchemaSectionCard("params", selectedCap.params.map { p ->
                            val req = if (p.required) " (required)" else ""
                            val def = p.defaultValue?.let { " [default=$it]" } ?: ""
                            "${p.name}: ${p.type.jsonSchemaType}$req$def — ${p.description}"
                        })
                        SchemaSectionCard("preconditions", selectedCap.preconditions.map { rule ->
                            "${rule.id}: ${rule.description}"
                        })
                        SchemaSectionCard("returns", selectedCap.returns.fields.map { f ->
                            "${f.name}: ${f.type.jsonSchemaType} — ${f.description}"
                        })

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        val args = parseArgsSafe(mcpCallArgsJson)
                                        val res = onInvokeCapability(
                                            selectedCap.id,
                                            args,
                                            CapabilityChannel.INTERNAL_HARNESS
                                        )
                                        liveOutput = res.toJsonObject().toString(2)
                                        runningCount++
                                    }
                                },
                                modifier = Modifier.testTag("caps_run_harness_btn")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Invoke via Harness")
                            }
                            if (spawnedProcesses.isNotEmpty()) {
                                val running = spawnedProcesses.count { it.status == "running" || it.status == "queued" }
                                Surface(
                                    shape = CircleShape,
                                    color = LumenViolet.copy(alpha = 0.2f),
                                    border = BorderStroke(0.75.dp, LumenViolet.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = "${spawnedProcesses.size} proc ($running live)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }

                        if (spawnedProcesses.isNotEmpty()) {
                            ProcessTableCard(
                                processes = spawnedProcesses.take(6),
                                onCancel = { pid ->
                                    scope.launch { onCancelProcess(pid) }
                                }
                            )
                        }
                    }

                    InspectorTab.CLI -> {
                        OutlinedTextField(
                            value = cliInput,
                            onValueChange = { cliInput = it },
                            label = { Text("CLI Invocation (app cap ...)") },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(
                                fontFamily = MonoFontFamily,
                                fontSize = 12.sp
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("caps_cli_input")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        liveOutput = onRunCli(cliInput)
                                        runningCount++
                                    }
                                },
                                modifier = Modifier.testTag("caps_run_cli_btn")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Execute CLI")
                            }
                            OutlinedButton(
                                onClick = {
                                    onRunInTerminal(cliInput)
                                    onDismiss()
                                },
                                modifier = Modifier.testTag("caps_send_terminal_btn")
                            ) {
                                Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Run in Terminal")
                            }
                        }
                    }

                    InspectorTab.MCP -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = mcpListPreview,
                                onClick = {
                                    mcpListPreview = true
                                    scope.launch {
                                        val req = JSONObject()
                                            .put("jsonrpc", "2.0")
                                            .put("id", 1)
                                            .put("method", "tools/list")
                                            .toString()
                                        liveOutput = onExecuteMcp(req)
                                        runningCount++
                                    }
                                },
                                label = { Text("tools/list", fontFamily = MonoFontFamily, fontSize = 11.sp) },
                                modifier = Modifier.testTag("caps_mcp_list_btn")
                            )
                            FilterChip(
                                selected = !mcpListPreview,
                                onClick = { mcpListPreview = false },
                                label = { Text("tools/call", fontFamily = MonoFontFamily, fontSize = 11.sp) },
                                modifier = Modifier.testTag("caps_mcp_call_tab")
                            )
                        }
                        if (!mcpListPreview) {
                            OutlinedTextField(
                                value = mcpCallArgsJson,
                                onValueChange = { mcpCallArgsJson = it },
                                label = { Text("MCP arguments JSON for ${selectedCap.id}") },
                                minLines = 2,
                                maxLines = 4,
                                textStyle = androidx.compose.ui.text.TextStyle(
                                    fontFamily = MonoFontFamily,
                                    fontSize = 12.sp
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("caps_mcp_args_input")
                            )
                            Button(
                                onClick = {
                                    scope.launch {
                                        val argsObj = runCatching { JSONObject(mcpCallArgsJson) }.getOrDefault(JSONObject())
                                        val req = JSONObject()
                                            .put("jsonrpc", "2.0")
                                            .put("id", runningCount + 1)
                                            .put("method", "tools/call")
                                            .put(
                                                "params",
                                                JSONObject()
                                                    .put("name", selectedCap.id)
                                                    .put("arguments", argsObj)
                                            )
                                            .toString()
                                        liveOutput = onExecuteMcp(req)
                                        runningCount++
                                    }
                                },
                                modifier = Modifier.testTag("caps_mcp_call_run_btn")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Invoke MCP tools/call")
                            }
                        }
                    }

                    InspectorTab.BUS -> {
                        // Channel filter chips
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = busChannelFilter == null,
                                onClick = { busChannelFilter = null },
                                label = { Text("All (${capabilityEvents.size})", fontSize = 11.sp) },
                                modifier = Modifier.testTag("caps_bus_channel_all")
                            )
                            CapabilityChannel.entries.forEach { ch ->
                                val count = capabilityEvents.count { it.channel == ch }
                                FilterChip(
                                    selected = busChannelFilter == ch,
                                    onClick = { busChannelFilter = ch },
                                    label = { Text("${ch.wire} ($count)", fontFamily = MonoFontFamily, fontSize = 10.sp) },
                                    modifier = Modifier.testTag("caps_bus_channel_${ch.wire}")
                                )
                            }
                        }

                        val filteredEvents = remember(capabilityEvents, busChannelFilter) {
                            val list = if (busChannelFilter == null) {
                                capabilityEvents
                            } else {
                                capabilityEvents.filter { it.channel == busChannelFilter }
                            }
                            list.take(30)
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                                .testTag("caps_bus_event_list"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "unified_capability_bus (${filteredEvents.size} event(s))",
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                color = LumenCyan
                            )
                            if (filteredEvents.isEmpty()) {
                                Text(
                                    text = "No capability invocations recorded yet for this filter. Use any app, terminal command, Director mission, or MCP tool.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                filteredEvents.forEach { ev ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        AnnotationPill(
                                            label = ev.channel.wire,
                                            tint = when (ev.channel) {
                                                CapabilityChannel.APP -> LumenCyan
                                                CapabilityChannel.CLI -> LumenMint
                                                CapabilityChannel.INTERNAL_HARNESS -> LumenViolet
                                                CapabilityChannel.MCP -> Color(0xFFFFB74D)
                                                CapabilityChannel.BACKGROUND_WORKER -> Color(0xFF64B5F6)
                                                CapabilityChannel.INSPECTOR -> LumenCoral
                                            }
                                        )
                                        AnnotationPill(
                                            label = if (ev.ok) "OK" else (ev.errorCode ?: "ERR"),
                                            tint = if (ev.ok) LumenMint else LumenCoral
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${ev.capabilityId} · ${ev.durationMs}ms",
                                                fontFamily = MonoFontFamily,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = ev.summary,
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (osEnvironment.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                    .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                    .padding(10.dp)
                                    .testTag("caps_env_card"),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "shared os_environment (${osEnvironment.size} vars)",
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = LumenMint
                                )
                                osEnvironment.entries.take(12).forEach { (k, v) ->
                                    Text(
                                        text = "$k=$v",
                                        fontFamily = MonoFontFamily,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }

                    InspectorTab.BG -> {
                        GlassCard(
                            tier = GlassTier.STANDARD,
                            accentColor = if (backgroundState.config.persistentEnabled) LumenMint else LumenCyan,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Persistent WorkManager OS",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = backgroundState.lastSweepSummary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = backgroundState.config.persistentEnabled,
                                        onCheckedChange = { onSetBgPersistence(it) },
                                        modifier = Modifier.testTag("caps_bg_enable_switch")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Foreground DataSync Daemon",
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = if (backgroundState.daemonRunning) {
                                                "LunaDaemonService active (notifications & live sweeps)"
                                            } else {
                                                "Start foreground service for continuous operation"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = backgroundState.config.daemonEnabled,
                                        onCheckedChange = { onSetBgDaemon(it) },
                                        modifier = Modifier.testTag("caps_bg_daemon_switch")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Cadence:",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    listOf(15, 30, 60).forEach { mins ->
                                        FilterChip(
                                            selected = backgroundState.config.intervalMinutes == mins,
                                            onClick = { onSetBgInterval(mins) },
                                            label = { Text("${mins}m", fontSize = 11.sp) },
                                            modifier = Modifier.testTag("caps_bg_interval_$mins")
                                        )
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Button(
                                        onClick = onRunBgSweepNow,
                                        modifier = Modifier.testTag("caps_bg_sweep_btn")
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Sweep Now", fontSize = 12.sp)
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Snapshot Guard", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                                        Switch(
                                            checked = backgroundState.config.watchdogSnapshotEnabled,
                                            onCheckedChange = { onToggleWatchdog(it, null) },
                                            modifier = Modifier.testTag("caps_bg_watchdog_snap")
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Code Audit", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                                        Switch(
                                            checked = backgroundState.config.watchdogCodeAuditEnabled,
                                            onCheckedChange = { onToggleWatchdog(null, it) },
                                            modifier = Modifier.testTag("caps_bg_watchdog_audit")
                                        )
                                    }
                                }
                            }
                        }

                        // Schedule Selected Capability as Recurring Background Job
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Schedule Job (${selectedCap.id})",
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                color = LumenCyan
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = bgJobLabel,
                                    onValueChange = { bgJobLabel = it },
                                    label = { Text("Job label (optional)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        onScheduleBgJob(
                                            selectedCap.id,
                                            bgScheduleInterval,
                                            bgJobLabel.trim().ifEmpty { selectedCap.id }
                                        )
                                        bgJobLabel = ""
                                    },
                                    enabled = selectedCap.id != "bg.schedule",
                                    modifier = Modifier.testTag("caps_bg_schedule_btn")
                                ) {
                                    Text("Schedule")
                                }
                            }
                        }

                        // Scheduled Jobs
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                                .testTag("caps_bg_jobs_list"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "scheduled_jobs (${backgroundState.jobs.size}) · sweeps=${backgroundState.sweepCount}",
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                color = LumenMint
                            )
                            if (backgroundState.jobs.isEmpty()) {
                                Text(
                                    text = "No scheduled jobs yet. Pick a capability pill above and tap Schedule.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                backgroundState.jobs.forEach { job ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        AnnotationPill(job.lastStatus.uppercase(), if (job.enabled) LumenMint else LumenCoral)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${job.label} (${job.capabilityId} · ${job.intervalMinutes}m)",
                                                fontFamily = MonoFontFamily,
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "runs=${job.runCount} · ${job.lastSummary}",
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = { onCancelBgJob(job.id) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = "Cancel background job",
                                                tint = LumenCoral
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Recent Background Executions
                        if (backgroundState.executions.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                    .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                    .padding(10.dp)
                                    .testTag("caps_bg_executions_list"),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "recent_background_executions",
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = LumenViolet
                                )
                                backgroundState.executions.take(8).forEach { exec ->
                                    Text(
                                        text = "[${exec.source}] ${exec.capabilityId}: ${exec.summary}",
                                        fontFamily = MonoFontFamily,
                                        fontSize = 10.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (exec.ok) MaterialTheme.colorScheme.onSurface else LumenCoral
                                    )
                                }
                            }
                        }
                    }

                    InspectorTab.OS -> {
                        // Hardware & Device Telemetry Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                                .testTag("caps_os_hw_card"),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "device_hardware_monitor",
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = LumenCyan,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = onRefreshOsTelemetry,
                                    modifier = Modifier.testTag("caps_os_refresh_btn")
                                ) {
                                    Text("Refresh", fontSize = 11.sp)
                                }
                            }
                            Text(
                                text = "Battery: ${if (hardwareTelemetry.batteryLevelPct >= 0) "${hardwareTelemetry.batteryLevelPct}%" else "n/a"} (${hardwareTelemetry.chargeSource}) · Thermal: ${hardwareTelemetry.thermalStatus} · Net: ${hardwareTelemetry.networkTransport} (${if (hardwareTelemetry.isNetworkOnline) "online" else "offline"})",
                                fontFamily = MonoFontFamily,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "RAM: ${hardwareTelemetry.ramAvailMb}/${hardwareTelemetry.ramTotalMb}MB free · Disk: ${hardwareTelemetry.internalFreeMb}/${hardwareTelemetry.internalTotalMb}MB · Displays=${hardwareTelemetry.displayCount} · KB=${hardwareTelemetry.hardwareKeyboardAttached} · Sensors=${hardwareTelemetry.sensorCount}",
                                fontFamily = MonoFontFamily,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Host Device Bridge & Unattended Order Telemetry Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                                .testTag("caps_os_device_card"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "host_device_bridge",
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = LumenViolet,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = onRefreshDeviceState,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caps_device_refresh_btn")
                                ) {
                                    Text("Poll", fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = onTestDeviceNotify,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caps_device_notify_btn")
                                ) {
                                    Text("Notify", fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = onTestDeviceSpeak,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caps_device_speak_btn")
                                ) {
                                    Text("Speak", fontSize = 10.sp)
                                }
                            }
                            val mediaVol = deviceState.streams.firstOrNull { it.stream == "music" }?.pct ?: 0
                            val activeOrders = unattendedOrders.count { it.status.isActiveOrPending }
                            val approvalOrders = unattendedOrders.count { it.status == com.example.os.OrderStatus.AWAITING_APPROVAL }
                            Text(
                                text = "interactive=${deviceState.isInteractive} · locked=${deviceState.isKeyguardLocked} · fg=${deviceState.isAppInForeground} · media=${mediaVol}% · notif=${deviceState.notificationsEnabled}",
                                fontFamily = MonoFontFamily,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "clip=${deviceState.clipboardCharCount}ch · tts=${deviceState.ttsReady} · orders=${unattendedOrders.size} (active=$activeOrders, approval=$approvalOrders) · ${deviceState.lastActionSummary}",
                                fontFamily = MonoFontFamily,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // External USB-C (MTP / Flash) & Local Storage Mounts Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                                .testTag("caps_os_external_storage_card"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "external_storage_and_usb (${externalDevices.count { it.readable }}/${externalDevices.size} ready)",
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = LumenCyan,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = onRefreshExternalDevices,
                                    modifier = Modifier.testTag("caps_ext_scan_btn")
                                ) {
                                    Text("Scan USB", fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = { onRequestExternalMount("local") },
                                    modifier = Modifier.testTag("caps_ext_mount_local_btn")
                                ) {
                                    Text("Mount Local", fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = { onRequestExternalMount("saf") },
                                    modifier = Modifier.testTag("caps_ext_mount_saf_btn")
                                ) {
                                    Text("Add SAF", fontSize = 10.sp)
                                }
                            }
                            if (externalDevices.isEmpty()) {
                                Text(
                                    text = "No mounted devices yet. Tap Scan USB or Mount Local.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                externalDevices.forEach { dev ->
                                    val tone = if (dev.readable) LumenMint else Color(0xFFFFC857)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        AnnotationPill(
                                            label = if (dev.readable) {
                                                if (dev.writable) "READY · RW" else "READY · RO"
                                            } else "GRANT",
                                            tint = tone
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${dev.mountPath} · ${dev.label} (${dev.filesystem})",
                                                fontFamily = MonoFontFamily,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "${dev.transport} · ${dev.detail}",
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (dev.requiresGrant && !dev.readable) {
                                            OutlinedButton(
                                                onClick = { onRequestExternalMount(dev.deviceId) },
                                                modifier = Modifier.testTag("caps_ext_grant_${dev.deviceId}")
                                            ) {
                                                Text("Grant", fontSize = 10.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // System Services Supervisor Table
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                                .testTag("caps_os_services_list"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val runningCount = systemServices.count { it.state == ServiceLifecycleState.RUNNING }
                            Text(
                                text = "system_services ($runningCount/${systemServices.size} running)",
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                color = LumenMint
                            )
                            if (systemServices.isEmpty()) {
                                Text(
                                    text = "No managed services registered in this session.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                systemServices.forEach { svc ->
                                    val tone = when (svc.state) {
                                        ServiceLifecycleState.RUNNING -> LumenMint
                                        ServiceLifecycleState.DEGRADED, ServiceLifecycleState.FAILED -> LumenCoral
                                        else -> LumenViolet
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        AnnotationPill(svc.state.wire.uppercase(), tone)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${svc.id} · ${svc.title}",
                                                fontFamily = MonoFontFamily,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "restarts=${svc.restartCount} · ${svc.lastHealthDetail}",
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val action = if (svc.state == ServiceLifecycleState.STOPPED) "start" else "restart"
                                                onControlService(svc.id, action)
                                            },
                                            modifier = Modifier.testTag("caps_svc_action_${svc.id}")
                                        ) {
                                            Text(
                                                text = if (svc.state == ServiceLifecycleState.STOPPED) "Start" else "Restart",
                                                fontSize = 10.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Reliable IPC Bus Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                                .testTag("caps_os_ipc_card"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "reliable_ipc_bus (seq=${ipcStatus.nextSeq}, bound=${ipcStatus.boundServiceConnected})",
                                        fontFamily = MonoFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.sp,
                                        color = LumenViolet
                                    )
                                    Text(
                                        text = "total=${ipcStatus.totalEnvelopes} · pending=${ipcStatus.pendingCount} · ack=${ipcStatus.acknowledgedCount} · dead=${ipcStatus.deadLetterCount}",
                                        fontFamily = MonoFontFamily,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(
                                    onClick = onSendIpcPing,
                                    modifier = Modifier.testTag("caps_ipc_ping_btn")
                                ) {
                                    Text("Ping IPC", fontSize = 11.sp)
                                }
                            }
                            ipcStatus.recentEnvelopes.take(4).forEach { env ->
                                Text(
                                    text = "#${env.seq} [${env.status.wire}] ${env.sender}->${env.recipient} (${env.topic})",
                                    fontFamily = MonoFontFamily,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        // Diagnostics & Auto-Recovery Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ext.glassSurface, RoundedCornerShape(12.dp))
                                .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                                .testTag("caps_os_diag_card"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val diagTone = if (diagnosticReport.overallHealthy) LumenMint else LumenCoral
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "diagnostics_and_recovery",
                                            fontFamily = MonoFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 11.sp,
                                            color = diagTone
                                        )
                                        AnnotationPill(
                                            if (diagnosticReport.overallHealthy) "HEALTHY" else "${diagnosticReport.issues.size} ISSUES",
                                            diagTone
                                        )
                                    }
                                    Text(
                                        text = "corrupt=${diagnosticReport.corruptFileCount} · tmp=${diagnosticReport.orphanTempCount} · sandboxes=${diagnosticReport.orphanSandboxDirCount} · crashes=${diagnosticReport.crashBreadcrumbsCount}",
                                        fontFamily = MonoFontFamily,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Button(
                                    onClick = onRunAutoRecovery,
                                    modifier = Modifier.testTag("caps_diag_recover_btn")
                                ) {
                                    Text("Auto-Recover", fontSize = 11.sp)
                                }
                            }
                            diagnosticReport.issues.take(5).forEach { issue ->
                                Text(
                                    text = "! $issue",
                                    fontFamily = MonoFontFamily,
                                    fontSize = 10.sp,
                                    color = LumenCoral
                                )
                            }
                        }

                        // Remote Access Gateway & Takeover Control
                    val activeRemote = remoteAccess.activeSession
                    val effRemoteStatus = activeRemote?.effectiveStatus() ?: RemoteSessionStatus.NONE
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ext.glassSurface, RoundedCornerShape(12.dp))
                            .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                            .testTag("caps_os_remote_card"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Remote Access & Takeover (${if (remoteAccess.serverRunning) "ONLINE" else "OFFLINE"})",
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = if (remoteAccess.serverRunning) LumenMint else LumenCyan
                                )
                                Text(
                                    text = if (remoteAccess.serverRunning) {
                                        "${remoteAccess.bindUrl} · token=${remoteAccess.pairingTokenHint}"
                                    } else {
                                        "Server stopped · token=${remoteAccess.pairingTokenHint} · kill=${remoteAccess.emergencyStopped}"
                                    },
                                    fontFamily = MonoFontFamily,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Button(
                                onClick = {
                                    if (remoteAccess.serverRunning) onStopRemoteServer()
                                    else onStartRemoteServer(8765, "127.0.0.1")
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("caps_remote_server_toggle_btn")
                            ) {
                                Text(if (remoteAccess.serverRunning) "Stop" else "Start", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = onRotateRemoteToken,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("caps_remote_rotate_btn")
                            ) {
                                Text("Rotate", fontSize = 11.sp)
                            }
                        }

                        if (activeRemote != null) {
                            Text(
                                text = "Session ${activeRemote.sessionId}: ${effRemoteStatus.wire} · controller=${activeRemote.controllerName} · cmds=${activeRemote.commandsExecuted}",
                                fontFamily = MonoFontFamily,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (effRemoteStatus == RemoteSessionStatus.PENDING_APPROVAL) {
                                Button(
                                    onClick = { onApproveRemoteSession(activeRemote?.sessionId) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caps_remote_approve_btn")
                                ) {
                                    Text("Approve Takeover", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { onDenyRemoteSession(activeRemote?.sessionId) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caps_remote_deny_btn")
                                ) {
                                    Text("Deny", fontSize = 11.sp)
                                }
                            }
                            if (effRemoteStatus == RemoteSessionStatus.ACTIVE) {
                                OutlinedButton(
                                    onClick = { onRevokeRemoteSession(activeRemote?.sessionId) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caps_remote_revoke_btn")
                                ) {
                                    Text("Revoke Session", fontSize = 11.sp)
                                }
                            }
                            OutlinedButton(
                                onClick = onEmergencyStopRemote,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("caps_remote_kill_btn")
                            ) {
                                Text("Kill Switch", fontSize = 11.sp, color = LumenCoral)
                            }
                            if (remoteAccess.emergencyStopped) {
                                Button(
                                    onClick = onClearRemoteEmergencyStop,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caps_remote_clear_kill_btn")
                                ) {
                                    Text(
                                        androidx.compose.ui.res.stringResource(com.example.R.string.remote_banner_clear_lock),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }

                    // Declarative Plugins Registry & Quick Catalog
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ext.glassSurface, RoundedCornerShape(12.dp))
                            .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                            .testTag("caps_os_plugins_card"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Declarative Plugins (${pluginRegistry.installed.size} installed · ${pluginRegistry.activeAliasCount} aliases · ${pluginRegistry.activeMacroCount} macros)",
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            color = LumenViolet
                        )

                        if (pluginRegistry.installed.isEmpty()) {
                            Text(
                                text = "No plugins installed yet. Quick-install a Play-compliant declarative pack:",
                                fontFamily = MonoFontFamily,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            pluginRegistry.installed.forEach { rec ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${rec.manifest.name} (${rec.manifest.id} v${rec.manifest.version})",
                                            fontFamily = MonoFontFamily,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${rec.manifest.aliases.size} aliases · ${rec.manifest.macros.size} macros · ${rec.manifest.workflows.size} steps · runs=${rec.runCount}",
                                            fontFamily = MonoFontFamily,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onTogglePlugin(rec.manifest.id, !rec.enabled) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("caps_plugin_toggle_${rec.manifest.id}")
                                    ) {
                                        Text(if (rec.enabled) "Disable" else "Enable", fontSize = 10.sp)
                                    }
                                    if (rec.manifest.workflows.isNotEmpty()) {
                                        OutlinedButton(
                                            onClick = { onRunPlugin(rec.manifest.id) },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("caps_plugin_run_${rec.manifest.id}")
                                        ) {
                                            Text("Run", fontSize = 10.sp)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { onUninstallPlugin(rec.manifest.id) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("caps_plugin_uninstall_${rec.manifest.id}")
                                    ) {
                                        Text("Remove", fontSize = 10.sp, color = LumenCoral)
                                    }
                                }
                            }
                        }

                        val availableCatalog = LunaPluginManager.BUILTIN_CATALOG.filter { entry ->
                            pluginRegistry.installed.none { it.manifest.id == entry.id }
                        }.take(4)
                        if (availableCatalog.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                availableCatalog.forEach { catPlugin ->
                                    OutlinedButton(
                                        onClick = { onInstallPlugin(catPlugin.id) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("caps_plugin_quick_install_${catPlugin.id}")
                                    ) {
                                        Text("+ ${catPlugin.name}", fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                    }
                }

                if (liveOutput.isNotEmpty() && activeTab != InspectorTab.BUS && activeTab != InspectorTab.BG && activeTab != InspectorTab.OS) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ext.glassConsoleSurface,
                        border = BorderStroke(1.dp, ext.rimFor(GlassTier.STANDARD, LumenCyan)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("caps_live_output")
                    ) {
                        Text(
                            text = liveOutput,
                            fontFamily = MonoFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = Color(0xFFDCE4FF),
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnnotationPill(label: String, tint: Color) {
    Surface(
        shape = CircleShape,
        color = tint.copy(alpha = 0.16f),
        border = BorderStroke(0.75.dp, tint.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            fontFamily = MonoFontFamily,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun SchemaSectionCard(title: String, items: List<String>) {
    val ext = LocalLumenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ext.glassSurface, RoundedCornerShape(12.dp))
            .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = title,
            fontFamily = MonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            color = LumenMint
        )
        if (items.isEmpty()) {
            Text(
                text = "(none)",
                fontFamily = MonoFontFamily,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            items.forEach { item ->
                Text(
                    text = "• $item",
                    fontFamily = MonoFontFamily,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun ProcessTableCard(
    processes: List<SpawnedProcessRecord>,
    onCancel: (Int) -> Unit
) {
    val ext = LocalLumenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ext.glassSurface, RoundedCornerShape(12.dp))
            .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(12.dp))
            .padding(10.dp)
            .testTag("caps_process_table"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "sandbox_processes (pid · os_pid · status · limits)",
            fontFamily = MonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            color = LumenCyan
        )
        processes.forEach { rec ->
            val tone = when (rec.status) {
                "exited" -> LumenMint
                "running", "queued" -> LumenCyan
                "timed_out", "limit_exceeded", "failed", "cancelled" -> LumenCoral
                else -> LumenViolet
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AnnotationPill(rec.status.uppercase(), tone)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "#${rec.pid} (os=${rec.osPid ?: "n/a"}) · ${rec.command}",
                        fontFamily = MonoFontFamily,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "code=${rec.exitCode} · ${rec.stdoutBytes}B/${rec.stderrBytes}B · ${rec.durationMs}ms · ${rec.snapshotId ?: "-"}",
                        fontFamily = MonoFontFamily,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (rec.status == "running" || rec.status == "queued") {
                    OutlinedButton(
                        onClick = { onCancel(rec.pid) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("caps_cancel_proc_${rec.pid}")
                    ) {
                        Text("Cancel", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

private fun defaultCliExampleFor(capId: String): String = when (capId) {
    "fs.read_tree" -> "app cap fs.read_tree --json"
    "fs.read_file" -> "app cap fs.read_file --path=index.html --json"
    "fs.write_file" -> "app cap fs.write_file path=notes.md content=\"# Luna\" --json"
    "fs.delete_file" -> "app cap fs.delete_file path=notes.md confirm=false --json"
    "fs.mkdir" -> "app cap fs.mkdir path=scripts --json"
    "fs.move_rename" -> "app cap fs.move_rename source_path=notes.md target_path=notes_v2.md --json"
    "fs.toggle_favorite" -> "app cap fs.toggle_favorite path=index.html --json"
    "fs.grep" -> "app cap fs.grep pattern=Luna --json"
    "doc.edit" -> "app cap doc.edit mode=append html=\"<p>Added via CLI</p>\" --json"
    "sheet.edit" -> "app cap sheet.edit cells='{\"A1\":\"Q1\"}' --json"
    "slides.edit" -> "app cap slides.edit action=add_slide title=\"Update\" --json"
    "mail.list" -> "app cap mail.list folder=all --json"
    "mail.send" -> "app cap mail.send to=team@lumen.com subject=\"Status\" body=\"All green\" --json"
    "bg.schedule" -> "app cap bg.schedule capability=sys.status interval_minutes=15 label=\"Health\" --json"
    "bg.list" -> "app cap bg.list --json"
    "bg.control" -> "app cap bg.control action=run_sweep_now --json"
    "sys.status" -> "app cap sys.status --json"
    "sys.services" -> "app cap sys.services --json"
    "sys.service_control" -> "app cap sys.service_control service_id=ipc.bus action=probe --json"
    "ipc.send" -> "app cap ipc.send recipient=daemon topic=os.ping payload='{}' --json"
    "ipc.poll" -> "app cap ipc.poll recipient=daemon --json"
    "ipc.status" -> "app cap ipc.status --json"
    "hw.status" -> "app cap hw.status --json"
    "hw.sensors" -> "app cap hw.sensors --json"
    "hw.haptics" -> "app cap hw.haptics pattern=tick --json"
    "diag.status" -> "app cap diag.status --json"
    "diag.recover" -> "app cap diag.recover --json"
    "proc.spawn" -> "app cap proc.spawn command=\"ls -l\" --json"
    "proc.status" -> "app cap proc.status pid=101 --json"
    "proc.cancel" -> "app cap proc.cancel pid=101 --json"
    "proc.list" -> "app cap proc.list --json"
    "plan.revise" -> "app cap plan.revise reason=\"Inspect active director plan\" --inspect_only --json"
    "workspace.snapshot_create" -> "app cap workspace.snapshot_create label=checkpoint --json"
    "workspace.snapshot_list" -> "app cap workspace.snapshot_list --json"
    "workspace.snapshot_diff" -> "app cap workspace.snapshot_diff from_snapshot_id=snap_0001 --json"
    "workspace.snapshot_restore" -> "app cap workspace.snapshot_restore snapshot_id=snap_0001 confirm=false --json"
    "workspace.context" -> "app cap workspace.context --json"
    "device.state" -> "app cap device.state --json"
    "device.clipboard" -> "app cap device.clipboard action=write text=\"Hello from Luna.OsX\" --json"
    "device.notify" -> "app cap device.notify title=\"Luna Alert\" message=\"Task ready\" priority=high --json"
    "device.audio" -> "app cap device.audio action=status --json"
    "device.open" -> "app cap device.open target=settings value=wifi --json"
    "order.submit" -> "app cap order.submit prompt=\"Audit workspace and write report.md\" --json"
    "order.list" -> "app cap order.list --json"
    "order.control" -> "app cap order.control action=run_pending --json"
    "ext.devices" -> "app cap ext.devices --json"
    "ext.ls" -> "app cap ext.ls device_id=local_primary path=/ --json"
    "ext.read" -> "app cap ext.read device_id=local_primary path=/notes.txt --json"
    "ext.write" -> "app cap ext.write device_id=local_primary path=/AppExternal/luna_note.txt content=\"Hello external storage\" --json"
    "ext.mkdir" -> "app cap ext.mkdir device_id=local_primary path=/AppExternal/luna_exports --json"
    "ext.delete" -> "app cap ext.delete device_id=local_primary path=/AppExternal/luna_note.txt confirm=false --json"
    "ext.mount" -> "app cap ext.mount action=scan target=local_primary --json"
    "ext.import" -> "app cap ext.import device_id=local_primary source_path=/notes.txt dest_path=imported.txt --json"
    "ext.export" -> "app cap ext.export workspace_path=index.html device_id=local_primary dest_path=/AppExternal/index.html --json"
    "core.collect_resources" -> "app cap core.collect_resources query=\"workspace report\" --json"
    "core.reason" -> "app cap core.reason goal=\"Audit workspace and sync external report\" --json"
    "core.delegate_agent" -> "app cap core.delegate_agent role=researcher task=\"Inspect workspace files\" --json"
    "core.execute_objective" -> "app cap core.execute_objective objective=\"Collect resources and generate summary report\" --json"
    "core.resume_objective" -> "app cap core.resume_objective --json"
    "core.explain" -> "app cap core.explain --json"
    "core.agent_status" -> "app cap core.agent_status --json"
    "ui.inspect" -> "app cap ui.inspect --json"
    "ui.control" -> "app cap ui.control action=navigate_space space=media --json"
    "media.create_image" -> "app cap media.create_image name=\"AuroraBanner.png\" title=\"Aurora Banner\" style=aurora open_media_tab=true --json"
    "plugin.search" -> "app cap plugin.search query=\"kotlin\" --json"
    "plugin.list" -> "app cap plugin.list --json"
    "plugin.install" -> "app cap plugin.install plugin_id=kotlin-compose-pack enable=true --json"
    "plugin.manage" -> "app cap plugin.manage plugin_id=kotlin-compose-pack action=run --json"
    "remote.status" -> "app cap remote.status --json"
    "remote.server" -> "app cap remote.server action=start port=8765 host=127.0.0.1 --json"
    "remote.session" -> "app cap remote.session action=request_takeover controller_name=\"Remote Operator\" --json"
    "remote.execute" -> "app cap remote.execute capability=ui.inspect --json"
    "code.analyze" -> "app cap code.analyze path=/ include_symbols=true --json"
    "code.patch" -> "app cap code.patch path=index.html find_text=\"Luna\" replace_text=\"Luna.OsX\" --json"
    "code.refactor" -> "app cap code.refactor action=extract_diagnostics_summary path=/ --json"
    "code.eval_test" -> "app cap code.eval_test script=\"test('ok', () => { expect(2+2).toBe(4); });\" --json"
    "diag.self_check" -> "app cap diag.self_check --json"
    "diag.isolate" -> "app cap diag.isolate symptom=\"Inspect subsystem health\" --json"
    "diag.repair" -> "app cap diag.repair include_code_repairs=true dry_run=true --json"
    "local.status" -> "app cap local.status --json"
    "local.search" -> "app cap local.search query=\"Luna\" scope=all --json"
    "local.memory" -> "app cap local.memory action=list --json"
    "local.export_bundle" -> "app cap local.export_bundle action=export include_memory=true --json"
    "sec.pentest_workspace" -> "app cap sec.pentest_workspace path=/ --json"
    "sec.pentest_remote_gateway" -> "app cap sec.pentest_remote_gateway start_ephemeral_if_stopped=true --json"
    "sec.pentest_app_posture" -> "app cap sec.pentest_app_posture --json"
    else -> "app cap $capId --json"
}

private fun defaultArgsJsonFor(capId: String): String = when (capId) {
    "fs.read_tree" -> "{\n  \"path\": \"/\",\n  \"max_depth\": 4\n}"
    "fs.read_file" -> "{\n  \"path\": \"index.html\"\n}"
    "fs.write_file" -> "{\n  \"path\": \"scratch.txt\",\n  \"content\": \"Hello from MCP!\"\n}"
    "fs.delete_file" -> "{\n  \"path\": \"scratch.txt\",\n  \"confirm\": false\n}"
    "fs.mkdir" -> "{\n  \"path\": \"workspace_scripts\"\n}"
    "fs.move_rename" -> "{\n  \"source_path\": \"scratch.txt\",\n  \"target_path\": \"scratch_v2.txt\"\n}"
    "fs.toggle_favorite" -> "{\n  \"path\": \"index.html\"\n}"
    "fs.grep" -> "{\n  \"pattern\": \"Luna\",\n  \"ignore_case\": true\n}"
    "doc.edit" -> "{\n  \"mode\": \"append\",\n  \"html\": \"<p>Summary note via MCP</p>\"\n}"
    "sheet.edit" -> "{\n  \"cells\": {\n    \"A1\": \"Metric\",\n    \"B1\": \"42\"\n  }\n}"
    "slides.edit" -> "{\n  \"action\": \"add_slide\",\n  \"title\": \"Roadmap\",\n  \"bullets\": [\"Unified Capabilities\", \"Persistent Background OS\"]\n}"
    "mail.list" -> "{\n  \"folder\": \"all\",\n  \"limit\": 10\n}"
    "mail.send" -> "{\n  \"to\": \"team@lumen.com\",\n  \"subject\": \"Status\",\n  \"body\": \"Workspace healthy.\"\n}"
    "bg.schedule" -> "{\n  \"capability\": \"sys.status\",\n  \"interval_minutes\": 15,\n  \"label\": \"Health check\"\n}"
    "bg.list" -> "{}"
    "bg.control" -> "{\n  \"action\": \"run_sweep_now\"\n}"
    "sys.status", "sys.services", "ipc.status", "hw.status", "hw.sensors", "diag.status", "diag.recover", "device.state", "ext.devices" -> "{}"
    "sys.service_control" -> "{\n  \"service_id\": \"ipc.bus\",\n  \"action\": \"probe\"\n}"
    "ipc.send" -> "{\n  \"recipient\": \"daemon\",\n  \"topic\": \"os.ping\",\n  \"payload\": \"{}\"\n}"
    "ipc.poll" -> "{\n  \"recipient\": \"daemon\",\n  \"limit\": 10\n}"
    "hw.haptics" -> "{\n  \"pattern\": \"tick\"\n}"
    "device.clipboard" -> "{\n  \"action\": \"read\"\n}"
    "device.notify" -> "{\n  \"title\": \"Luna Alert\",\n  \"message\": \"Order completed in background\",\n  \"priority\": \"high\"\n}"
    "device.audio" -> "{\n  \"action\": \"status\",\n  \"stream\": \"music\"\n}"
    "device.open" -> "{\n  \"target\": \"settings\",\n  \"value\": \"wifi\",\n  \"title\": \"Wi-Fi Settings\"\n}"
    "order.submit" -> "{\n  \"prompt\": \"Inspect workspace files and write unattended_report.md\",\n  \"pre_authorized\": false,\n  \"notify_on_complete\": true\n}"
    "order.list" -> "{\n  \"limit\": 10\n}"
    "order.control" -> "{\n  \"action\": \"run_pending\"\n}"
    "ext.ls" -> "{\n  \"device_id\": \"local_primary\",\n  \"path\": \"/\"\n}"
    "ext.read" -> "{\n  \"device_id\": \"local_primary\",\n  \"path\": \"/notes.txt\",\n  \"max_bytes\": 65536\n}"
    "ext.write" -> "{\n  \"device_id\": \"local_primary\",\n  \"path\": \"/AppExternal/luna_note.txt\",\n  \"content\": \"Written via Luna external bridge\",\n  \"create_dirs\": true\n}"
    "ext.mkdir" -> "{\n  \"device_id\": \"local_primary\",\n  \"path\": \"/AppExternal/luna_exports\"\n}"
    "ext.delete" -> "{\n  \"device_id\": \"local_primary\",\n  \"path\": \"/AppExternal/luna_note.txt\",\n  \"confirm\": false\n}"
    "ext.mount" -> "{\n  \"action\": \"scan\",\n  \"target\": \"local_primary\"\n}"
    "ext.import" -> "{\n  \"device_id\": \"local_primary\",\n  \"source_path\": \"/notes.txt\",\n  \"dest_path\": \"imported.txt\"\n}"
    "ext.export" -> "{\n  \"workspace_path\": \"index.html\",\n  \"device_id\": \"local_primary\",\n  \"dest_path\": \"/AppExternal/index.html\"\n}"
    "core.collect_resources" -> "{\n  \"query\": \"workspace\",\n  \"max_files_scanned\": 25,\n  \"include_external\": true\n}"
    "core.reason" -> "{\n  \"goal\": \"Audit workspace health and export summary\",\n  \"max_sub_steps\": 8\n}"
    "core.delegate_agent" -> "{\n  \"role\": \"researcher\",\n  \"task\": \"Inspect workspace files and devices\",\n  \"idempotency_key\": \"\"\n}"
    "core.execute_objective" -> "{\n  \"objective\": \"Analyze workspace and summarize status in luna_summary.md\",\n  \"max_sub_steps\": 10,\n  \"max_rounds\": 4\n}"
    "core.resume_objective" -> "{\n  \"objective_id\": \"\"\n}"
    "core.explain" -> "{\n  \"objective_id\": \"\",\n  \"limit\": 20\n}"
    "core.agent_status" -> "{}"
    "proc.spawn" -> "{\n  \"command\": \"ls -l\"\n}"
    "proc.status" -> "{\n  \"pid\": 101\n}"
    "proc.cancel" -> "{\n  \"pid\": 101,\n  \"force\": true\n}"
    "proc.list" -> "{\n  \"limit\": 10\n}"
    "plan.revise" -> "{\n  \"reason\": \"Verify workspace plan\",\n  \"inspect_only\": true\n}"
    "workspace.snapshot_create" -> "{\n  \"label\": \"inspector-checkpoint\"\n}"
    "workspace.snapshot_list" -> "{\n  \"limit\": 10\n}"
    "workspace.snapshot_diff" -> "{\n  \"from_snapshot_id\": \"snap_0001\"\n}"
    "workspace.snapshot_restore" -> "{\n  \"snapshot_id\": \"snap_0001\",\n  \"confirm\": false\n}"
    "ui.inspect", "plugin.list", "remote.status" -> "{}"
    "ui.control" -> "{\n  \"action\": \"navigate_space\",\n  \"space\": \"media\"\n}"
    "media.create_image" -> "{\n  \"name\": \"AuroraBanner.png\",\n  \"title\": \"Aurora Banner\",\n  \"prompt\": \"Luminous neon waves\",\n  \"style\": \"aurora\",\n  \"open_media_tab\": true\n}"
    "plugin.search" -> "{\n  \"query\": \"\",\n  \"category\": \"all\"\n}"
    "plugin.install" -> "{\n  \"plugin_id\": \"kotlin-compose-pack\",\n  \"enable\": true\n}"
    "plugin.manage" -> "{\n  \"plugin_id\": \"kotlin-compose-pack\",\n  \"action\": \"run\"\n}"
    "remote.server" -> "{\n  \"action\": \"start\",\n  \"port\": 8765,\n  \"host\": \"127.0.0.1\"\n}"
    "remote.session" -> "{\n  \"action\": \"request_takeover\",\n  \"controller_name\": \"Remote Operator\",\n  \"reason\": \"Requested remote UI control\",\n  \"lease_minutes\": 15\n}"
    "remote.execute" -> "{\n  \"capability\": \"ui.control\",\n  \"args\": {\n    \"action\": \"navigate_space\",\n    \"space\": \"code\"\n  }\n}"
    "code.analyze" -> "{\n  \"path\": \"/\",\n  \"include_symbols\": true\n}"
    "code.patch" -> "{\n  \"path\": \"index.html\",\n  \"find_text\": \"Luna\",\n  \"replace_text\": \"Luna.OsX\"\n}"
    "code.refactor" -> "{\n  \"action\": \"extract_diagnostics_summary\",\n  \"path\": \"/\"\n}"
    "code.eval_test" -> "{\n  \"script\": \"test('sanity', () => { expect(1 + 1).toBe(2); });\",\n  \"max_steps\": 10000\n}"
    "diag.self_check", "local.status", "sec.pentest_app_posture" -> "{}"
    "diag.isolate" -> "{\n  \"symptom\": \"Inspect workspace and runtime fault surface\"\n}"
    "diag.repair" -> "{\n  \"include_code_repairs\": true,\n  \"dry_run\": true\n}"
    "local.search" -> "{\n  \"query\": \"Luna\",\n  \"scope\": \"all\",\n  \"max_results\": 20\n}"
    "local.memory" -> "{\n  \"action\": \"save\",\n  \"key\": \"project_goal\",\n  \"value\": \"100% offline Luna workspace\"\n}"
    "local.export_bundle" -> "{\n  \"action\": \"export\",\n  \"workspace_path\": \"luna_offline_bundle.lumen.json\",\n  \"include_memory\": true\n}"
    "sec.pentest_workspace" -> "{\n  \"path\": \"/\",\n  \"max_files\": 60\n}"
    "sec.pentest_remote_gateway" -> "{\n  \"start_ephemeral_if_stopped\": true\n}"
    else -> "{}"
}

private fun parseArgsSafe(rawJson: String): Map<String, Any?> {
    return runCatching { jsonObjectToMap(JSONObject(rawJson)) }.getOrDefault(emptyMap())
}
