package com.example.capabilities

import com.example.data.ai.AiScreenOperation
import com.example.domain.AuthorizationCategory
import com.example.domain.AuthorizationPolicyEvaluator
import com.example.domain.AuthorizationStatus
import com.example.domain.CorePlannedStep
import com.example.domain.CoreRiskLevel
import com.example.domain.CoreStepStatus

/**
 * Internal Harness adapter connecting Luna.OsX's director loop (`LumenCore`)
 * directly to `CapabilityRegistry` as the single source of truth.
 */
object DirectorCapabilityHarness {

    fun mappingForOperation(
        op: AiScreenOperation,
        activeNodePath: String? = null
    ): Pair<String, Map<String, Any?>>? = when (op) {
        is AiScreenOperation.CapabilityCall -> op.capabilityId to op.args
        is AiScreenOperation.FileOpen -> "workspace.open_file" to mapOf("path" to op.nameOrId)
        is AiScreenOperation.NavigateSpace -> "workspace.navigate" to mapOf("space" to op.space)
        is AiScreenOperation.ToggleTheme -> "workspace.set_setting" to buildMap {
            put("setting", "dark_theme")
            op.dark?.let { put("enabled", it) }
        }
        is AiScreenOperation.ToggleFocus -> "workspace.set_setting" to buildMap {
            put("setting", "focus_mode")
            op.enabled?.let { put("enabled", it) }
        }
        is AiScreenOperation.ToggleLite -> "workspace.set_setting" to buildMap {
            put("setting", "lite_mode")
            op.enabled?.let { put("enabled", it) }
        }
        is AiScreenOperation.DocReplaceHtml -> "doc.edit" to buildMap {
            if (!activeNodePath.isNullOrBlank()) put("path", activeNodePath)
            put("mode", "replace")
            put("html", op.html)
        }
        is AiScreenOperation.DocAppendHtml -> "doc.edit" to buildMap {
            if (!activeNodePath.isNullOrBlank()) put("path", activeNodePath)
            put("mode", "append")
            put("html", op.html)
        }
        is AiScreenOperation.DocInsertChecklist -> {
            val snippet = buildString {
                append("<ul data-type=\"taskList\">")
                op.items.forEach { item ->
                    append("<li data-checked=\"${item.checked}\">${com.example.domain.HtmlSanitizer.escapeHtml(item.text)}</li>")
                }
                append("</ul>")
            }
            "doc.edit" to buildMap {
                if (!activeNodePath.isNullOrBlank()) put("path", activeNodePath)
                put("mode", "append")
                put("html", snippet)
            }
        }
        is AiScreenOperation.DocInsertTable -> {
            val snippet = buildString {
                append("<table>")
                op.rows.forEachIndexed { idx, row ->
                    append("<tr>")
                    val tag = if (idx == 0) "th" else "td"
                    row.forEach { cell -> append("<$tag>${com.example.domain.HtmlSanitizer.escapeHtml(cell)}</$tag>") }
                    append("</tr>")
                }
                append("</table>")
            }
            "doc.edit" to buildMap {
                if (!activeNodePath.isNullOrBlank()) put("path", activeNodePath)
                put("mode", "append")
                put("html", snippet)
            }
        }
        is AiScreenOperation.SheetSetCells -> {
            val hasSpecialRefOrBold = op.cells.any {
                it.bold != null ||
                    it.ref.equals("CURRENT", ignoreCase = true) ||
                    it.ref.equals("SELECTED", ignoreCase = true)
            }
            if (hasSpecialRefOrBold) {
                null
            } else {
                "sheet.edit" to buildMap {
                    if (!activeNodePath.isNullOrBlank()) put("path", activeNodePath)
                    put("cells", op.cells.associate { it.ref to it.value })
                }
            }
        }
        is AiScreenOperation.SheetClearCells -> "sheet.edit" to buildMap {
            if (!activeNodePath.isNullOrBlank()) put("path", activeNodePath)
            put("clear_refs", op.refs)
        }
        is AiScreenOperation.SlidesAddSlide -> "slides.edit" to buildMap {
            if (!activeNodePath.isNullOrBlank()) put("path", activeNodePath)
            put("action", "add_slide")
            put("title", op.title)
            put("bullets", op.bullets)
        }
        is AiScreenOperation.SlidesSetTheme -> "slides.edit" to buildMap {
            if (!activeNodePath.isNullOrBlank()) put("path", activeNodePath)
            put("action", "set_theme")
            put("theme", op.theme)
        }
        is AiScreenOperation.CodeUpdate -> if (!activeNodePath.isNullOrBlank()) {
            "fs.write_file" to mapOf("path" to activeNodePath, "content" to op.text)
        } else null
        is AiScreenOperation.FileRename -> if (!activeNodePath.isNullOrBlank()) {
            "fs.move_rename" to mapOf("source_path" to activeNodePath, "target_path" to op.newName)
        } else null
        is AiScreenOperation.FileToggleFavorite -> if (!activeNodePath.isNullOrBlank()) {
            "fs.toggle_favorite" to buildMap {
                put("path", activeNodePath)
                op.favorite?.let { put("favorite", it) }
            }
        } else null
        is AiScreenOperation.UiControl -> "ui.control" to buildMap {
            put("action", op.action)
            op.space?.let { put("space", it) }
            op.ringMode?.let { put("ring_mode", it) }
            op.enabled?.let { put("enabled", it) }
            op.slideIndex?.let { put("slide_index", it) }
            op.cellRef?.let { put("cell_ref", it) }
            op.message?.let { put("message", it) }
        }
        else -> null
    }

    fun capabilityIdForStep(op: AiScreenOperation): String = when (op) {
        is AiScreenOperation.CapabilityCall -> op.capabilityId
        is AiScreenOperation.DocReplaceHtml,
        is AiScreenOperation.DocAppendHtml,
        is AiScreenOperation.DocInsertChecklist,
        is AiScreenOperation.DocInsertTable -> "doc.edit"
        is AiScreenOperation.SheetSetCells,
        is AiScreenOperation.SheetClearCells -> "sheet.edit"
        is AiScreenOperation.SlidesAddSlide,
        is AiScreenOperation.SlidesSetTheme -> "slides.edit"
        is AiScreenOperation.CodeUpdate,
        is AiScreenOperation.FileCreate -> "fs.write_file"
        is AiScreenOperation.FileRename -> "fs.move_rename"
        is AiScreenOperation.FileToggleFavorite -> "fs.toggle_favorite"
        is AiScreenOperation.FileOpen -> "workspace.open_file"
        is AiScreenOperation.NavigateSpace -> "workspace.navigate"
        is AiScreenOperation.ToggleTheme,
        is AiScreenOperation.ToggleFocus,
        is AiScreenOperation.ToggleLite -> "workspace.set_setting"
        is AiScreenOperation.ShareWithContact -> "mail.share_contact"
        is AiScreenOperation.SendEmail -> "mail.send"
        is AiScreenOperation.ComposeMailDraft -> "mail.compose"
        is AiScreenOperation.MediaCreateImage,
        is AiScreenOperation.MediaCreateVideo -> "media.create_image"
        is AiScreenOperation.UiControl -> "ui.control"
        is AiScreenOperation.TerminalRun -> "proc.spawn"
    }

    fun riskFromAnnotations(ann: CapabilityAnnotations?): CoreRiskLevel {
        if (ann == null) return CoreRiskLevel.SAFE_LOCAL
        return if (ann.requiresApproval || ann.destructiveHint || ann.openWorldHint || ann.riskLevel != CapabilityRiskLevel.SAFE_LOCAL) {
            CoreRiskLevel.PERMISSION_REQUIRED
        } else {
            CoreRiskLevel.SAFE_LOCAL
        }
    }

    fun buildCapabilityStep(
        id: String,
        capabilityId: String,
        args: Map<String, Any?>,
        bridge: CapabilityRuntimeBridge? = null
    ): CorePlannedStep {
        val def = CapabilityRegistry.get(capabilityId)
        val op = AiScreenOperation.CapabilityCall(capabilityId = capabilityId, args = args)
        if (def == null) {
            return CorePlannedStep(
                id = id,
                operation = op,
                title = "Unknown capability: $capabilityId",
                detail = "Not registered in capabilities/",
                toolLabel = "Capabilities",
                riskLevel = CoreRiskLevel.PERMISSION_REQUIRED,
                permissionReason = "Capability '$capabilityId' is missing from CapabilityRegistry",
                capabilityId = capabilityId,
                capabilityArgs = args,
                preconditionIssues = listOf("Capability '$capabilityId' is not registered"),
                authCategory = AuthorizationCategory.SENSITIVE_ACTION,
                authStatus = AuthorizationStatus.PENDING
            )
        }

        val (normalized, validationErr) = CapabilityRegistry.normalizeAndValidateArgs(def, args)
        val preIssues = buildList {
            if (validationErr != null) add(validationErr)
            if (bridge != null && validationErr == null) {
                val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)
                def.preconditions.forEach { rule ->
                    rule.check(ctx, normalized)?.let { failure ->
                        add("${rule.id}: $failure")
                    }
                }
            }
        }

        val resolvedReason = def.annotations.permissionReasonTemplate?.let { template ->
            var text = template
            normalized.forEach { (k, v) ->
                text = text.replace("{$k}", v?.toString().orEmpty())
            }
            text
        }

        val argSummary = normalized.entries.take(3).joinToString(", ") { "${it.key}=${it.value}" }
            .ifBlank { def.summary }

        val authCategory = AuthorizationPolicyEvaluator.classifyCapability(def.id)
        val riskLevel = riskFromAnnotations(def.annotations)
        val authStatus = if (riskLevel == CoreRiskLevel.SAFE_LOCAL && authCategory == AuthorizationCategory.SAFE_LOCAL) {
            AuthorizationStatus.NOT_REQUIRED
        } else {
            AuthorizationStatus.PENDING
        }

        return CorePlannedStep(
            id = id,
            operation = op,
            title = "${def.annotations.title} (${def.id})",
            detail = argSummary,
            toolLabel = def.annotations.toolLabel,
            spaceHint = def.annotations.spaceHint,
            riskLevel = riskLevel,
            permissionReason = resolvedReason,
            capabilityId = def.id,
            capabilityArgs = normalized,
            readOnlyHint = def.annotations.readOnlyHint,
            destructiveHint = def.annotations.destructiveHint,
            preconditionIssues = preIssues,
            authCategory = authCategory,
            authStatus = authStatus
        )
    }

    suspend fun invokeCapabilityStep(
        step: AiScreenOperation.CapabilityCall,
        bridge: CapabilityRuntimeBridge,
        approvalGrant: com.example.os.ApprovalGrant? = null
    ): CapabilityResult {
        val ctx = CapabilityInvocationContext(
            channel = CapabilityChannel.INTERNAL_HARNESS,
            bridge = bridge,
            approvalGrant = approvalGrant
        )
        return CapabilityRegistry.invoke(step.capabilityId, step.args, ctx)
    }

    /**
     * Applies structured `plan.revise` actions to a current `CorePlannedStep` list, recalculating
     * risk, authorization categories, and preconditions against `CapabilityRegistry`.
     */
    fun applyPlanRevision(
        currentSteps: List<CorePlannedStep>,
        actions: List<PlanRevisionAction>,
        bridge: CapabilityRuntimeBridge? = null
    ): List<CorePlannedStep> {
        val working = currentSteps.toMutableList()
        actions.forEachIndexed { idx, act ->
            when (act.action.lowercase()) {
                "add" -> {
                    val capId = act.capabilityId ?: return@forEachIndexed
                    val built = buildCapabilityStep(
                        id = act.stepId ?: "rev_${System.nanoTime()}_$idx",
                        capabilityId = capId,
                        args = act.args,
                        bridge = bridge
                    ).let { step ->
                        step.copy(
                            title = act.title ?: step.title,
                            detail = act.detail ?: step.detail,
                            selected = act.selected ?: true
                        )
                    }
                    val pos = act.insertAt?.coerceIn(0, working.size) ?: working.size
                    working.add(pos, built)
                }
                "remove" -> {
                    val targetId = act.stepId ?: return@forEachIndexed
                    working.removeAll { it.id == targetId }
                }
                "toggle" -> {
                    val targetId = act.stepId ?: return@forEachIndexed
                    val index = working.indexOfFirst { it.id == targetId }
                    if (index >= 0) {
                        val existing = working[index]
                        val nextSelected = act.selected ?: !existing.selected
                        working[index] = existing.copy(
                            selected = nextSelected,
                            status = if (nextSelected) CoreStepStatus.PENDING else CoreStepStatus.SKIPPED
                        )
                    }
                }
                "reorder" -> {
                    val targetId = act.stepId ?: return@forEachIndexed
                    val curIdx = working.indexOfFirst { it.id == targetId }
                    val dstIdx = act.insertAt
                    if (curIdx >= 0 && dstIdx != null && dstIdx in working.indices) {
                        val item = working.removeAt(curIdx)
                        working.add(dstIdx, item)
                    }
                }
                "retry_failed" -> {
                    for (i in working.indices) {
                        if (working[i].status == CoreStepStatus.FAILED) {
                            working[i] = working[i].copy(
                                selected = true,
                                status = CoreStepStatus.PENDING,
                                lastError = null
                            )
                        }
                    }
                }
                "reset_step" -> {
                    val targetId = act.stepId ?: return@forEachIndexed
                    val index = working.indexOfFirst { it.id == targetId }
                    if (index >= 0) {
                        working[index] = working[index].copy(
                            selected = true,
                            status = CoreStepStatus.PENDING,
                            lastError = null
                        )
                    }
                }
            }
        }
        return working
    }
}
