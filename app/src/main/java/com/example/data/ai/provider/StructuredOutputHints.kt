package com.example.data.ai.provider

/**
 * Plain-language descriptions of the JSON the app's agent loop expects.
 *
 * Gemini enforces these shapes through a response schema. A generic OpenAI-compatible endpoint can only
 * be asked for "a JSON object", so for those models we spell the shape out in the system prompt. These
 * strings mirror `LumenAiRepository.agentPlanSchema`, `autonomousDecisionSchema` and `storyboardSchema`
 * and the parser in `LumenAiRepository.parseAgentPlan`; keep them in sync when operations change.
 */
object StructuredOutputHints {

    private const val OPERATIONS = """
"operations" is an array of operation objects. Every operation has an "op" string plus only the fields that op uses:
- "code_update": "text" (the COMPLETE new file content), optional "lang"
- "file_create": "name" (e.g. "main.py"), "fileType" ("code" for source files)
- "file_open": "name"            - "file_rename": "name"          - "file_toggle_favorite": optional "enabled" (boolean)
- "terminal_run": "command" (a shell/terminal line to run in the workspace), optional "openCodeTab" (boolean)
- "capability_call": "capabilityId" (e.g. "fs.read_file", "code.analyze", "code.patch", "code.eval_test"), "capabilityArgsJson" (a JSON object encoded as a STRING)
- "navigate_space": "space" ("home", "code", "files", "activity", "docs", "sheets", "slides", "media", "mail")
- "ui_control": "action", optional "space", "ringMode", "enabled", "message"
- "toggle_theme" | "toggle_focus" | "toggle_lite": optional "enabled" (boolean)
- "doc_replace_html" | "doc_append_html": "html"
- "doc_insert_checklist": "checklistItems" [{"text": string, "checked": boolean}]
- "doc_insert_table": "tableRows" (array of arrays of strings)
- "sheet_set_cells": "cells" [{"ref": "A1", "value": string, "bold": boolean}]   - "sheet_clear_cells": "refs" (array of strings)
- "slides_add_slide": "title", "bullets" (array of strings)   - "slides_set_theme": "theme"
- "share_with_contact": "contactQuery", optional "note"
- "send_email" | "compose_mail_draft": "to", "subject", "body"
- "media_create_image": "prompt", optional "title", "name", "style"   - "media_create_video": "prompt", optional "title", "name", "durationSeconds"
Prefer code/file/terminal/capability operations for software work. Use an empty array when nothing needs doing.
"""

    val AGENT_PLAN: String = """
OUTPUT FORMAT (strict): respond with ONE JSON object and nothing else - no markdown fences, no commentary.
{
  "summary": "one-line description of the plan (optional)",
  "reply": "what to tell the user",
  "operations": [ ... ]
}
$OPERATIONS
""".trimIndent()

    val AUTONOMOUS_DECISION: String = """
OUTPUT FORMAT (strict): respond with ONE JSON object and nothing else - no markdown fences, no commentary.
{
  "goalSatisfied": true or false,
  "reasoning": "why you are done, or what you are doing next",
  "nextSummary": "short summary of the next round (optional)",
  "operations": [ ... ]
}
Set "goalSatisfied" to true only when the goal is verifiably complete, and then "operations" must be [].
$OPERATIONS
""".trimIndent()

    val STORYBOARD: String = """
OUTPUT FORMAT (strict): respond with ONE JSON object and nothing else.
{ "scenes": [ { "visualPrompt": "detailed image prompt", "caption": "short caption" } ] }
""".trimIndent()

    val GENERIC: String =
        "OUTPUT FORMAT (strict): respond with ONE valid JSON object and nothing else - no markdown fences, no commentary."
}
