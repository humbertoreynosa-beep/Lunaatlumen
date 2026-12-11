package com.example.domain

import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.capabilities.DirectorCapabilityHarness
import com.example.data.ai.AiAgentPlan
import com.example.data.ai.AiScreenOperation
import com.example.data.model.LumenContact
import com.example.data.model.LumenSpace

enum class CoreRiskLevel(val label: String) {
    SAFE_LOCAL("Safe Local"),
    PERMISSION_REQUIRED("Needs Permission")
}

enum class AuthorizationCategory(val wire: String, val label: String) {
    SAFE_LOCAL("safe_local", "Safe Local"),
    SENSITIVE_ACTION("sensitive_action", "Sensitive"),
    EXTERNAL_ACCESS("external_access", "External Access"),
    DESTRUCTIVE("destructive", "Destructive")
}

enum class AuthorizationStatus(val wire: String, val label: String) {
    NOT_REQUIRED("not_required", "Auto-Allowed"),
    PENDING("pending", "Pending Approval"),
    GRANTED("granted", "Approved"),
    DENIED("denied", "Denied")
}

enum class CoreStepStatus {
    PENDING,
    APPROVED,
    RUNNING,
    DONE,
    SKIPPED,
    FAILED
}

data class CorePlannedStep(
    val id: String,
    val operation: AiScreenOperation,
    val title: String,
    val detail: String,
    val toolLabel: String,
    val spaceHint: LumenSpace? = null,
    val riskLevel: CoreRiskLevel = CoreRiskLevel.SAFE_LOCAL,
    val permissionReason: String? = null,
    val selected: Boolean = true,
    val status: CoreStepStatus = CoreStepStatus.PENDING,
    val contactResolution: ContactResolution? = null,
    val resolvedContact: LumenContact? = null,
    val capabilityId: String? = null,
    val capabilityArgs: Map<String, Any?> = emptyMap(),
    val readOnlyHint: Boolean = false,
    val destructiveHint: Boolean = false,
    val preconditionIssues: List<String> = emptyList(),
    val authCategory: AuthorizationCategory = if (riskLevel == CoreRiskLevel.SAFE_LOCAL) {
        AuthorizationCategory.SAFE_LOCAL
    } else if (destructiveHint) {
        AuthorizationCategory.DESTRUCTIVE
    } else {
        AuthorizationCategory.SENSITIVE_ACTION
    },
    val authStatus: AuthorizationStatus = if (riskLevel == CoreRiskLevel.SAFE_LOCAL) {
        AuthorizationStatus.NOT_REQUIRED
    } else {
        AuthorizationStatus.PENDING
    },
    val attemptCount: Int = 0,
    val lastError: String? = null,
    val lastResultSummary: String? = null,
    val approvalGrantId: String? = null
)

sealed interface CoreOrchestrationState {
    data object Idle : CoreOrchestrationState

    data class Planning(
        val intent: String,
        val taskId: String = ""
    ) : CoreOrchestrationState

    data class AwaitingApproval(
        val intent: String,
        val summary: String,
        val steps: List<CorePlannedStep>,
        val requiresPermission: Boolean,
        val revisionCount: Int = 0,
        val taskId: String = "",
        val baselineSnapshotId: String? = null,
        val cycle: Int = 1,
        val approvalReason: String? = null,
        val executionLog: List<String> = emptyList()
    ) : CoreOrchestrationState

    data class Executing(
        val intent: String,
        val summary: String,
        val steps: List<CorePlannedStep>,
        val activeIndex: Int,
        val revisionCount: Int = 0,
        val taskId: String = "",
        val baselineSnapshotId: String? = null,
        val cycle: Int = 1,
        val phaseLabel: String = "Executing",
        val executionLog: List<String> = emptyList()
    ) : CoreOrchestrationState

    data class RecoveryNeeded(
        val taskId: String,
        val intent: String,
        val summary: String,
        val reason: String,
        val steps: List<CorePlannedStep>,
        val failedStepIndex: Int? = null,
        val revisionCount: Int = 0,
        val cycle: Int = 1,
        val baselineSnapshotId: String? = null,
        val interruptedByRestart: Boolean = false,
        val canAutoReplan: Boolean = true,
        val executionLog: List<String> = emptyList()
    ) : CoreOrchestrationState

    data class Completed(
        val intent: String,
        val summary: String,
        val steps: List<CorePlannedStep>,
        val revisionCount: Int = 0,
        val taskId: String = "",
        val baselineSnapshotId: String? = null,
        val cycle: Int = 1,
        val executionLog: List<String> = emptyList()
    ) : CoreOrchestrationState

    data class Error(
        val message: String,
        val taskId: String = "",
        val recoverable: Boolean = false
    ) : CoreOrchestrationState
}

object CoreRiskClassifier {

    fun buildPlanSteps(
        plan: AiAgentPlan,
        activeSpace: LumenSpace,
        activeNodeName: String?,
        contacts: List<LumenContact>,
        bridge: CapabilityRuntimeBridge? = null,
        bridgedPathResolver: ((Int, AiScreenOperation) -> String?)? = null
    ): List<CorePlannedStep> = plan.operations.mapIndexed { index, op ->
        val raw = classifyOperation(
            id = "step_${index}_${op.javaClass.simpleName}",
            op = op,
            activeSpace = activeSpace,
            activeNodeName = activeNodeName,
            contacts = contacts,
            bridge = bridge
        )
        val capId = raw.capabilityId ?: DirectorCapabilityHarness.capabilityIdForStep(op)
        val authCategory = AuthorizationPolicyEvaluator.classifyCategory(op, capId)
        val resolvedTargetPath = bridgedPathResolver?.invoke(index, op)
            ?: bridge?.activeNode?.let { bridge.nodePath(it) }
        val bridgedMapping = if (op !is AiScreenOperation.CapabilityCall) {
            DirectorCapabilityHarness.mappingForOperation(op, resolvedTargetPath)
        } else null

        var finalCapId = capId
        var finalArgs = raw.capabilityArgs
        var extraIssues = raw.preconditionIssues
        if (bridgedMapping != null) {
            when (val resolution = CapabilityRegistry.resolveCanonicalArgs(bridgedMapping.first, bridgedMapping.second)) {
                is CapabilityRegistry.CanonicalArgsResolution.Valid -> {
                    finalCapId = resolution.definition.id
                    finalArgs = resolution.normalizedArgs
                }
                is CapabilityRegistry.CanonicalArgsResolution.Invalid -> {
                    finalCapId = bridgedMapping.first
                    finalArgs = bridgedMapping.second
                    extraIssues = (extraIssues + resolution.reason).distinct()
                }
            }
        }

        val effectiveRisk = if (authCategory == AuthorizationCategory.SAFE_LOCAL && raw.riskLevel == CoreRiskLevel.SAFE_LOCAL) {
            CoreRiskLevel.SAFE_LOCAL
        } else {
            CoreRiskLevel.PERMISSION_REQUIRED
        }
        val effectiveAuthStatus = if (effectiveRisk == CoreRiskLevel.SAFE_LOCAL) {
            AuthorizationStatus.NOT_REQUIRED
        } else {
            AuthorizationStatus.PENDING
        }
        raw.copy(
            capabilityId = finalCapId,
            capabilityArgs = finalArgs,
            preconditionIssues = extraIssues,
            riskLevel = effectiveRisk,
            authCategory = authCategory,
            authStatus = effectiveAuthStatus
        )
    }

    fun needsApproval(steps: List<CorePlannedStep>, alwaysPreview: Boolean = false): Boolean {
        if (steps.isEmpty()) return false
        return alwaysPreview ||
            steps.size > 1 ||
            steps.any {
                it.riskLevel == CoreRiskLevel.PERMISSION_REQUIRED ||
                    it.authCategory != AuthorizationCategory.SAFE_LOCAL ||
                    it.preconditionIssues.isNotEmpty()
            }
    }

    fun classifyOperation(
        id: String,
        op: AiScreenOperation,
        activeSpace: LumenSpace,
        activeNodeName: String?,
        contacts: List<LumenContact>,
        bridge: CapabilityRuntimeBridge? = null
    ): CorePlannedStep = when (op) {
        is AiScreenOperation.DocReplaceHtml -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Rewrite document content",
            detail = "Replace HTML body in ${activeNodeName ?: "active document"}",
            toolLabel = "Docs",
            spaceHint = LumenSpace.DOCS,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.DocAppendHtml -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Append to document",
            detail = "Insert formatted section into ${activeNodeName ?: "active document"}",
            toolLabel = "Docs",
            spaceHint = LumenSpace.DOCS,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.DocInsertChecklist -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Insert ${op.items.size}-item checklist",
            detail = op.items.take(3).joinToString(" · ") { it.text },
            toolLabel = "Docs",
            spaceHint = LumenSpace.DOCS,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.DocInsertTable -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Insert ${op.rows.size}-row table",
            detail = "Add structured table to ${activeNodeName ?: "document"}",
            toolLabel = "Docs",
            spaceHint = LumenSpace.DOCS,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.SheetSetCells -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Update ${op.cells.size} spreadsheet cell(s)",
            detail = op.cells.take(3).joinToString(", ") { "${it.ref}=${it.value}" },
            toolLabel = "Sheets",
            spaceHint = LumenSpace.SHEETS,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.SheetClearCells -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Clear ${op.refs.size} cell(s)",
            detail = op.refs.take(4).joinToString(", "),
            toolLabel = "Sheets",
            spaceHint = LumenSpace.SHEETS,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.SlidesAddSlide -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Add slide \"${op.title}\"",
            detail = "${op.bullets.size} bullet point(s)",
            toolLabel = "Slides",
            spaceHint = LumenSpace.SLIDES,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.SlidesSetTheme -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Apply slide theme",
            detail = "Set deck theme to ${op.theme}",
            toolLabel = "Slides",
            spaceHint = LumenSpace.SLIDES,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.CodeUpdate -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Update source code",
            detail = "Edit ${activeNodeName ?: "code file"}${op.lang?.let { " ($it)" } ?: ""}",
            toolLabel = "Code",
            spaceHint = LumenSpace.CODE,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.FileToggleFavorite -> CorePlannedStep(
            id = id,
            operation = op,
            title = if (op.favorite == false) "Remove star" else "Star active file",
            detail = activeNodeName ?: "Current file",
            toolLabel = "Files",
            spaceHint = LumenSpace.FILES,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.FileOpen -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Open \"${op.nameOrId}\"",
            detail = "Switch to matching workspace file",
            toolLabel = "Files",
            spaceHint = LumenSpace.FILES,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.NavigateSpace -> {
            val sp = LumenSpace.entries.firstOrNull { it.key.equals(op.space, ignoreCase = true) }
            CorePlannedStep(
                id = id,
                operation = op,
                title = "Switch to ${sp?.label ?: op.space}",
                detail = "Navigate workspace canvas",
                toolLabel = "Spaces",
                spaceHint = sp,
                riskLevel = CoreRiskLevel.SAFE_LOCAL,
                authCategory = AuthorizationCategory.SAFE_LOCAL,
                authStatus = AuthorizationStatus.NOT_REQUIRED
            )
        }
        is AiScreenOperation.ToggleTheme -> CorePlannedStep(
            id = id,
            operation = op,
            title = when (op.dark) {
                true -> "Switch to dark glass theme"
                false -> "Switch to light glass theme"
                null -> "Toggle glass theme"
            },
            detail = "Workspace appearance setting",
            toolLabel = "Workspace",
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.ToggleFocus -> CorePlannedStep(
            id = id,
            operation = op,
            title = when (op.enabled) {
                true -> "Enable Focus mode"
                false -> "Exit Focus mode"
                null -> "Toggle Focus mode"
            },
            detail = "Hide or restore workspace chrome",
            toolLabel = "Workspace",
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.ToggleLite -> CorePlannedStep(
            id = id,
            operation = op,
            title = when (op.enabled) {
                true -> "Enable Lite mode"
                false -> "Disable Lite mode"
                null -> "Toggle Lite mode"
            },
            detail = "Performance & visual FX preference",
            toolLabel = "Workspace",
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.FileRename -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Rename file to \"${op.newName}\"",
            detail = "Updates workspace metadata for ${activeNodeName ?: "active file"}",
            toolLabel = "Files",
            spaceHint = LumenSpace.FILES,
            riskLevel = CoreRiskLevel.PERMISSION_REQUIRED,
            permissionReason = "Will rename \"${activeNodeName ?: "active file"}\" to \"${op.newName}\"",
            authCategory = AuthorizationCategory.SENSITIVE_ACTION,
            authStatus = AuthorizationStatus.PENDING
        )
        is AiScreenOperation.FileCreate -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Create ${op.fileType.uppercase()} file${if (op.name.isNotBlank()) " \"${op.name}\"" else ""}",
            detail = "Creates a new file and opens it",
            toolLabel = "Files",
            spaceHint = LumenSpace.FILES,
            riskLevel = CoreRiskLevel.PERMISSION_REQUIRED,
            permissionReason = "Will create a new ${op.fileType} file in your workspace",
            authCategory = AuthorizationCategory.SENSITIVE_ACTION,
            authStatus = AuthorizationStatus.PENDING
        )
        is AiScreenOperation.ShareWithContact -> {
            val resolution = ContactShareHelper.resolveContact(op.contactQuery, contacts)
            val resolved = (resolution as? ContactResolution.ExactSingle)?.contact
                ?: if (op.contactQuery.contains('@') && LumenDefaults.isValidExternalEmail(op.contactQuery.trim())) {
                    LumenContact(name = op.contactQuery.trim(), email = op.contactQuery.trim())
                } else null
            val targetLabel = resolved?.let { "${it.name} <${it.email}>" } ?: op.contactQuery
            val reason = when {
                resolved != null ->
                    "Will send \"${activeNodeName ?: activeSpace.label}\" to ${resolved.name} (${resolved.email})" +
                        if (op.note.isNotBlank()) " with note: \"${op.note}\"" else ""
                resolution is ContactResolution.Ambiguous ->
                    "${resolution.candidates.size} contacts match \"${op.contactQuery}\" — select recipient below before approving"
                else ->
                    "\"${op.contactQuery}\" is not in saved Contacts yet — add their address below to share"
            }
            CorePlannedStep(
                id = id,
                operation = op,
                title = "Share with $targetLabel",
                detail = if (op.note.isNotBlank()) "Note: ${op.note}" else "Send active ${activeSpace.label} snapshot",
                toolLabel = "Mail & Contacts",
                spaceHint = LumenSpace.MAIL,
                riskLevel = CoreRiskLevel.PERMISSION_REQUIRED,
                permissionReason = reason,
                contactResolution = resolution,
                resolvedContact = resolved,
                authCategory = AuthorizationCategory.EXTERNAL_ACCESS,
                authStatus = AuthorizationStatus.PENDING
            )
        }
        is AiScreenOperation.SendEmail -> {
            val resolved = if (op.to.contains('@')) null else {
                (ContactShareHelper.resolveContact(op.to, contacts) as? ContactResolution.ExactSingle)?.contact
            }
            val dest = resolved?.let { "${it.name} (${it.email})" } ?: op.to
            CorePlannedStep(
                id = id,
                operation = op,
                title = "Send email to $dest",
                detail = "Subject: ${op.subject.ifBlank { "Message from Lumen" }}",
                toolLabel = "Mail",
                spaceHint = LumenSpace.MAIL,
                riskLevel = CoreRiskLevel.PERMISSION_REQUIRED,
                permissionReason = "Will transmit an email to $dest",
                resolvedContact = resolved,
                authCategory = AuthorizationCategory.EXTERNAL_ACCESS,
                authStatus = AuthorizationStatus.PENDING
            )
        }
        is AiScreenOperation.ComposeMailDraft -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Open email draft",
            detail = "To: ${op.to.ifBlank { "(choose recipient)" }} · ${op.subject.ifBlank { "Draft" }}",
            toolLabel = "Mail",
            spaceHint = LumenSpace.MAIL,
            riskLevel = CoreRiskLevel.PERMISSION_REQUIRED,
            permissionReason = "Will open Mail composer with drafted recipient, subject, and body",
            authCategory = AuthorizationCategory.EXTERNAL_ACCESS,
            authStatus = AuthorizationStatus.PENDING
        )
        is AiScreenOperation.MediaCreateImage -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Create image \"${op.name.ifBlank { "Luna Artwork.png" }}\"",
            detail = "Generates AI artwork and opens the Media tab",
            toolLabel = "Media",
            spaceHint = LumenSpace.MEDIA,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.MediaCreateVideo -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Create video \"${op.name.ifBlank { "Luna Video.mp4" }}\"",
            detail = "Synthesizes AI storyboard & keyframes to .mp4 and opens the Media tab",
            toolLabel = "Media",
            spaceHint = LumenSpace.MEDIA,
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.UiControl -> CorePlannedStep(
            id = id,
            operation = op,
            title = "Control UI (${op.action})",
            detail = op.space?.let { "Navigate/update UI ($it)" } ?: "Update live Compose UI",
            toolLabel = "UI",
            spaceHint = op.space?.let { LumenSpace.fromKey(it) },
            riskLevel = CoreRiskLevel.SAFE_LOCAL,
            authCategory = AuthorizationCategory.SAFE_LOCAL,
            authStatus = AuthorizationStatus.NOT_REQUIRED
        )
        is AiScreenOperation.CapabilityCall -> DirectorCapabilityHarness.buildCapabilityStep(
            id = id,
            capabilityId = op.capabilityId,
            args = op.args,
            bridge = bridge
        )
        is AiScreenOperation.TerminalRun -> {
            val isReadOnlyCmd = isReadOnlyWorkspaceShellCommand(op.command)
            CorePlannedStep(
                id = id,
                operation = op,
                title = "Run terminal: ${op.command.take(48)}",
                detail = if (isReadOnlyCmd) "Inspects workspace / environment via terminal" else "Executes shell command in workspace terminal",
                toolLabel = "Terminal",
                spaceHint = LumenSpace.CODE,
                riskLevel = if (isReadOnlyCmd) CoreRiskLevel.SAFE_LOCAL else CoreRiskLevel.PERMISSION_REQUIRED,
                permissionReason = if (isReadOnlyCmd) null else "Will execute '${op.command}' inside the workspace shell",
                authCategory = if (isReadOnlyCmd) AuthorizationCategory.SAFE_LOCAL else AuthorizationCategory.SENSITIVE_ACTION,
                authStatus = if (isReadOnlyCmd) AuthorizationStatus.NOT_REQUIRED else AuthorizationStatus.PENDING
            )
        }
    }
}

internal fun isReadOnlyWorkspaceShellCommand(command: String): Boolean {
    val trimmed = command.trim().lowercase()
    val head = trimmed.split(Regex("\\s+")).firstOrNull().orEmpty()
    if (head in setOf("ls", "pwd", "cat", "head", "tail", "grep", "find", "wc", "env", "echo", "whoami", "uname", "date", "help", "diag", "analyze", "ps", "stat", "tree", "which")) {
        return true
    }
    if (head == "git") {
        val sub = trimmed.split(Regex("\\s+")).getOrNull(1).orEmpty()
        return sub in setOf("status", "log", "diff", "branch", "show", "rev-parse")
    }
    return false
}
