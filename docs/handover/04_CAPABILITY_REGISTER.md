# 04 — Capability Register: Luna.OsX (All 94 Registered Capabilities)

**Revision Date:** 2026-12-03  
**Source of Truth:** `app/src/main/java/com/example/capabilities/` (`BuiltinCapabilities.createAll()`)  
**Total Registered Capabilities:** **94** across 10 Kotlin definition modules.

**Channel Exposure:** Every registered capability is uniformly queryable and invokable across all 6 `CapabilityChannel` values (`APP`, `CLI` via `app cap <id>`, `MCP` via JSON-RPC `tools/call`, `INTERNAL_HARNESS` via `DirectorCapabilityHarness`, `BACKGROUND_WORKER` via `HeadlessCapabilityBridge`, and `INSPECTOR` UI), subject to `UnifiedAuthorizationAuthority` rules.

**Legend:** `*` = `required = true`; `=val` = schema default injected by `CapabilityRegistry.normalizeAndValidateArgs`; `RO` = `readOnlyHint`; `DEST` = `destructiveHint`; `OW` = `openWorldHint`; `APP` = `requiresApproval`.

---

## 1. Built-in Core Workspace, Process, Planning & Autonomy (`BuiltinCapabilities.kt` — 22 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 01 | `fs.read_tree` | Filesystem | `SAFE_LOCAL` | `RO` | `path="/"`, `max_depth=4`, `include_trashed=false`, `type_filter="all"` | `root_exists_and_is_dir`, `max_depth_valid` |
| 02 | `fs.read_file` | Filesystem | `SAFE_LOCAL` | `RO` | `path*` | `node_exists`, `not_folder` |
| 03 | `fs.write_file` | Filesystem | `PERMISSION_REQUIRED` | `APP` | `path*`, `content*`, `create_if_missing=true`, `overwrite=true`, `append=false` | target folder / file validity |
| 04 | `fs.delete_file` | Filesystem | `DESTRUCTIVE` | `DEST`, `APP` | `path*`, `permanent=false`, `confirm=false` | `node_exists`, `confirm_permanent` |
| 05 | `proc.spawn` | Process | `PERMISSION_REQUIRED` | `APP` | `command*`, `cwd="."`, `timeout_ms=5000`, `max_stdout_bytes=65536`, `max_stderr_bytes=32768`, `max_output_lines=500`, `background=false`, `sync_back=false` | `command_allowed_policy`, `bounds_valid` |
| 06 | `proc.status` | Process | `SAFE_LOCAL` | `RO` | `pid*` | `pid_non_blank` |
| 07 | `proc.cancel` | Process | `SAFE_LOCAL` | — | `pid*`, `force=true`, `reason="Cancelled by caller"` | `pid_non_blank` |
| 08 | `proc.list` | Process | `SAFE_LOCAL` | `RO` | `limit=20`, `status="all"` | none |
| 09 | `plan.create` | Director | `SAFE_LOCAL` | — | `intent*`, `summary`, `steps` | `steps_valid` |
| 10 | `plan.inspect` | Director | `SAFE_LOCAL` | `RO` | none | none |
| 11 | `plan.revise` | Director | `SAFE_LOCAL` | — | `reason*`, `summary`, `actions=[]`, `inspect_only=false` | `active_task_or_inspect` |
| 12 | `workspace.context` | Workspace | `SAFE_LOCAL` | `RO` | none | none |
| 13 | `workspace.navigate` | Workspace | `SAFE_LOCAL` | — | `space*` | `valid_space` |
| 14 | `workspace.open_file` | Workspace | `SAFE_LOCAL` | — | `path*` | `node_exists` |
| 15 | `workspace.set_setting` | Workspace | `SAFE_LOCAL` | — | `setting*`, `enabled` | `valid_setting` |
| 16 | `workspace.snapshot_create` | Snapshots | `SAFE_LOCAL` | — | `label="manual"`, `materialize=false` | none |
| 17 | `workspace.snapshot_list` | Snapshots | `SAFE_LOCAL` | `RO` | `limit=20` | none |
| 18 | `workspace.snapshot_diff` | Snapshots | `SAFE_LOCAL` | `RO` | `from_snapshot_id*`, `to_snapshot_id` | `from_snapshot_exists` |
| 19 | `workspace.snapshot_restore` | Snapshots | `DESTRUCTIVE` | `DEST`, `APP` | `snapshot_id*`, `dry_run=false`, `confirm=false` | `snapshot_exists`, `confirm_restore` |
| 20 | `autonomous.start` | Autonomous | `PERMISSION_REQUIRED` | `APP` | `goal*`, `policy="bounded_workspace"`, `max_rounds=5`, `max_operations=18` | `goal_non_blank` |
| 21 | `autonomous.status` | Autonomous | `SAFE_LOCAL` | `RO` | none | none |
| 22 | `autonomous.control` | Autonomous | `SAFE_LOCAL` | — | `action*`, `watcher_id`, `reason` | `valid_control_action` |

---

## 2. Extended Workspace, Editors, Mail, Background & System Status (`ExtendedCapabilities.kt` — 13 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 23 | `fs.mkdir` | Filesystem | `SAFE_LOCAL` | — | `path*` | target valid |
| 24 | `fs.move_rename` | Filesystem | `PERMISSION_REQUIRED` | `APP` | `source_path*`, `target_path*` | source exists / target valid |
| 25 | `fs.toggle_favorite` | Filesystem | `SAFE_LOCAL` | — | `path*`, `favorite` | target node exists |
| 26 | `fs.grep` | Filesystem | `SAFE_LOCAL` | `RO` | `pattern*`, `path`, `regex=false`, `ignore_case=false`, `max_results=50` | valid pattern / regex |
| 27 | `doc.edit` | Apps | `SAFE_LOCAL` | — | `path`, `mode="append"`, `html*` | doc node resolvable |
| 28 | `sheet.edit` | Apps | `SAFE_LOCAL` | — | `path`, `cells={}`, `clear_refs=[]` | sheet node resolvable |
| 29 | `slides.edit` | Apps | `SAFE_LOCAL` | — | `path`, `action="add_slide"`, `title`, `bullets=[]`, `theme` | slides node resolvable |
| 30 | `mail.list` | Apps | `SAFE_LOCAL` | `RO` | `folder="all"`, `limit=20` | none |
| 31 | `mail.send` | Apps | `PERMISSION_REQUIRED` | `OW`, `APP` | `to*`, `subject*`, `body*` | non-empty recipient/subject |
| 32 | `bg.schedule` | Background | `SAFE_LOCAL` | — | `capability*`, `args={}`, `interval_minutes=15`, `label=""` | capability registered |
| 33 | `bg.list` | Background | `SAFE_LOCAL` | `RO` | none | none |
| 34 | `bg.control` | Background | `SAFE_LOCAL` | — | `action*`, `job_id`, `interval_minutes`, `daemon_enabled` | valid action |
| 35 | `sys.status` | System | `SAFE_LOCAL` | `RO` | none | none |

---

## 3. Device Interaction & Unattended Orders (`DeviceInteractionCapabilities.kt` — 8 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 36 | `device.state` | Device | `SAFE_LOCAL` | `RO` | none | none |
| 37 | `device.clipboard` | Device | `PERMISSION_REQUIRED` | — | `action*="read"`, `text=""`, `label="Luna.OsX"` | `write_requires_text` |
| 38 | `device.notify` | Device | `SAFE_LOCAL` | — | `title*`, `message*`, `priority="default"` | `notification_non_blank` |
| 39 | `device.audio` | Device | `PERMISSION_REQUIRED` | — | `action*="status"`, `stream="music"`, `volume_pct`, `speak_text` | `valid_audio_args` |
| 40 | `device.open` | Device | `PERMISSION_REQUIRED` | `OW`, `APP` | `target*`, `value*`, `title=""` | `value_valid_for_target` |
| 41 | `order.submit` | Orders | `SAFE_LOCAL` | — | `prompt*`, `source="capability"`, `policy="bounded_workspace"`, `pre_authorized=false`, `notify_on_complete=true`, `speak_on_complete=false`, `max_rounds=5` | `order_prompt_valid` |
| 42 | `order.list` | Orders | `SAFE_LOCAL` | `RO` | `status`, `limit=25` | none |
| 43 | `order.control` | Orders | `SAFE_LOCAL` | — | `order_id=""`, `action*` | `order_id_required_for_target_action` |

---

## 4. External Storage, SAF, USB & FAT32 (`ExternalStorageCapabilities.kt` — 9 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 44 | `ext.devices` | External Storage | `SAFE_LOCAL` | `RO` | none | none |
| 45 | `ext.ls` | External Storage | `SAFE_LOCAL` | `RO` | `device_id="local_primary"`, `path="/"` | bridge validates device/path |
| 46 | `ext.read` | External Storage | `SAFE_LOCAL` | `RO` | `device_id="local_primary"`, `path*`, `max_bytes=262144` | none |
| 47 | `ext.mount` | External Storage | `PERMISSION_REQUIRED` | — | `action*="refresh"`, `target="local_primary"` | `UnifiedAuthorizationAuthority` restricts remote & untrusted plugins |
| 48 | `ext.import` | External Storage | `PERMISSION_REQUIRED` | `APP` | `device_id="local_primary"`, `source_path*`, `dest_path=""` | none |
| 49 | `ext.write` | External Storage | `PERMISSION_REQUIRED` | `APP` | `device_id="local_primary"`, `path*`, `content*`, `append=false`, `create_dirs=true` | none |
| 50 | `ext.mkdir` | External Storage | `PERMISSION_REQUIRED` | `APP` | `device_id="local_primary"`, `path*` | none |
| 51 | `ext.delete` | External Storage | `DESTRUCTIVE` | `DEST`, `APP` | `device_id="local_primary"`, `path*`, `confirm=true` | `confirm` validated |
| 52 | `ext.export` | External Storage | `PERMISSION_REQUIRED` | `APP` | `workspace_path*`, `device_id="local_primary"`, `dest_path=""` | none |

---

## 5. UI Control, Media, Plugins & Remote Gateway (`LunaControlCapabilities.kt` — 11 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 53 | `ui.inspect` | UI | `SAFE_LOCAL` | `RO` | none | none |
| 54 | `ui.control` | UI | `SAFE_LOCAL` | — | `action*`, `space`, `ring_mode="spaces"`, `enabled`, `slide_index`, `cell_ref`, `tab`, `message` | `UnifiedAuthorizationAuthority` enforces remote/plugin rules |
| 55 | `media.create_image` | Apps | `SAFE_LOCAL` | — | `name="Luna Artwork.png"`, `title="Luna Artwork"`, `prompt="Glass aurora artwork"`, `style="aurora"`, `open_media_tab=true` | none |
| 56 | `plugin.search` | Plugins | `SAFE_LOCAL` | `RO` | `query=""`, `category="all"` | none |
| 57 | `plugin.list` | Plugins | `SAFE_LOCAL` | `RO` | none | none |
| 58 | `plugin.install` | Plugins | `PERMISSION_REQUIRED` | `APP` | `plugin_id`, `workspace_path`, `url`, `manifest_json`, `enable=true` | signature + trust checks |
| 59 | `plugin.manage` | Plugins | `SAFE_LOCAL` | — | `plugin_id*`, `action*`, `confirm=false` | `PLUGIN_ALWAYS_BLOCKED` |
| 60 | `remote.status` | Remote | `SAFE_LOCAL` | `RO` | `include_token=false` | token suppressed for non-local callers |
| 61 | `remote.server` | Remote | `PERMISSION_REQUIRED` | `APP` | `action*`, `port=8765`, `host="127.0.0.1"` | local-only enforced by `UnifiedAuthorizationAuthority` |
| 62 | `remote.session` | Remote | `PERMISSION_REQUIRED` | `APP` | `action*`, `controller_name="Remote Operator"`, `reason="Requested remote device control"`, `session_id`, `lease_minutes=15`, `allow_ui_control=true`, `allow_device_control=true`, `auto_approve=false` | local-only approve/deny/auto_approve |
| 63 | `remote.execute` | Remote | `PERMISSION_REQUIRED` | `APP` | `capability`, `args={}`, `prompt` | active lease + anti-escalation enforced |

---

## 6. Luna Core Multi-Agent Orchestration & Ledger (`LunaCoreCapabilities.kt` — 7 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 64 | `core.collect_resources` | Luna | `SAFE_LOCAL` | `RO` | `query=""`, `max_files_scanned=40`, `max_bytes_per_read=65536`, `include_external=true` | none |
| 65 | `core.reason` | Luna | `SAFE_LOCAL` | `RO` | `goal*`, `max_sub_steps=12`, `allow_external_write=true`, `allow_external_comms=false`, `allow_destructive=false` | none |
| 66 | `core.delegate_agent` | Luna | `PERMISSION_REQUIRED` | — | `role*`, `task*`, `capability_id=""`, `capability_args={}`, `idempotency_key=""`, `allow_external_write=true`, `allow_external_comms=false`, `allow_destructive=false` | role allowlist check |
| 67 | `core.execute_objective` | Luna | `PERMISSION_REQUIRED` | — | `objective*`, `objective_id=""`, `max_sub_steps=12`, `max_rounds=4`, `max_files_scanned=40`, `max_external_writes=4`, `allow_external_write=true`, `allow_external_comms=false`, `allow_destructive=false` | blocked for remote & plugin callers |
| 68 | `core.resume_objective` | Luna | `PERMISSION_REQUIRED` | — | `objective_id=""`, `max_sub_steps=12`, `max_rounds=4`, `allow_external_write=true`, `allow_external_comms=false`, `allow_destructive=false` | blocked for remote & plugin callers |
| 69 | `core.explain` | Luna | `SAFE_LOCAL` | `RO` | `objective_id=""`, `limit=20` | none |
| 70 | `core.agent_status` | Luna | `SAFE_LOCAL` | `RO` | none | none |

---

## 7. System OS Services, IPC, Hardware Telemetry & Diagnostics (`SystemOsCapabilities.kt` — 10 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 71 | `sys.services` | System | `SAFE_LOCAL` | `RO` | none | none |
| 72 | `sys.service_control` | System | `SAFE_LOCAL` | — | `service_id*`, `action*` | `non_blank_service_id` (blocked for remote/plugin) |
| 73 | `ipc.send` | IPC | `SAFE_LOCAL` | — | `recipient*`, `topic*`, `payload="{}"`, `sender="capability"`, `correlation_id` | `valid_ipc_routing` |
| 74 | `ipc.poll` | IPC | `SAFE_LOCAL` | `—` | `recipient`, `topic`, `ack_id`, `limit=20` | none |
| 75 | `ipc.status` | IPC | `SAFE_LOCAL` | `RO` | none | none |
| 76 | `hw.status` | Hardware | `SAFE_LOCAL` | `RO` | none | none |
| 77 | `hw.sensors` | Hardware | `SAFE_LOCAL` | `RO` | none | none |
| 78 | `hw.haptics` | Hardware | `SAFE_LOCAL` | — | `pattern="tick"` | none |
| 79 | `diag.status` | Diagnostics | `SAFE_LOCAL` | `RO` | none | none |
| 80 | `diag.recover` | Diagnostics | `SAFE_LOCAL` | — | none | none |

---

## 8. Advanced Coding & Self-Diagnostic Repair (`CodingAndDiagnosticsCapabilities.kt` — 7 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 81 | `code.analyze` | Coding | `SAFE_LOCAL` | `RO` | `path="/"`, `include_symbols=true`, `max_files=40` | `max_files_valid` |
| 82 | `code.patch` | Coding | `PERMISSION_REQUIRED` | `APP` | `path*`, `find`, `replace`, `replace_all=false`, `start_line`, `end_line`, `replacement`, `edits`, `dry_run=false`, `create_snapshot=true` | `target_file_exists`, `patch_edits_present` |
| 83 | `code.refactor` | Coding | `PERMISSION_REQUIRED` | `APP` | `action*`, `path="/"`, `old_name`, `new_name`, `allow_collision=false`, `dry_run=false` | `action_valid`, `rename_params_present` |
| 84 | `code.eval_test` | Coding | `SAFE_LOCAL` | `RO` | `script`, `target_path`, `tests_script`, `max_steps=10000` | `script_or_target_present`, `max_steps_bounds` |
| 85 | `diag.self_check` | Diagnostics | `SAFE_LOCAL` | `RO` | `focus_path` | none |
| 86 | `diag.isolate` | Diagnostics | `SAFE_LOCAL` | `RO` | `symptom`, `target_path`, `capability_id`, `layer` | none |
| 87 | `diag.repair` | Diagnostics | `PERMISSION_REQUIRED` | `APP` | `target_path`, `finding_id`, `include_code_repairs=true`, `verify_script`, `dry_run=false` | blocked for remote & plugin callers |

---

## 9. Offline & Local Autonomy (`OfflineLocalCapabilities.kt` — 4 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 88 | `local.status` | Offline & Local | `SAFE_LOCAL` | `RO` | none | none |
| 89 | `local.search` | Offline & Local | `SAFE_LOCAL` | `RO` | `query*`, `scope="all"`, `case_sensitive=false`, `max_results=20` | `query_non_blank` |
| 90 | `local.memory` | Offline & Local | `SAFE_LOCAL` | — | `action*`, `key`, `value`, `tags`, `query`, `confirm=false` | `local_memory_params_valid` |
| 91 | `local.export_bundle` | Offline & Local | `SAFE_LOCAL` | — | `action="export"`, `workspace_path="luna_offline_bundle.lumen.json"`, `include_memory=true`, `mirror_external=false` | none |

---

## 10. Authorized Self-Scoped Security & Pen-Test (`SecurityPentestCapabilities.kt` — 3 Capabilities)

| # | ID | Category | Risk Level | Flags | Parameters | Preconditions |
|---|---|---|---|---|---|---|
| 92 | `sec.pentest_workspace` | Security | `SAFE_LOCAL` | `RO` | `path="/"`, `max_files=60` | `max_files_range` |
| 93 | `sec.pentest_remote_gateway` | Security | `SAFE_LOCAL` | `RO` | `start_ephemeral_if_stopped=true` | none |
| 94 | `sec.pentest_app_posture` | Security | `SAFE_LOCAL` | `RO` | none | none |

---

## 11. `AiScreenOperation` to Capability Bridge Mapping (`DirectorCapabilityHarness`)

Operations emitted by `LunaCoreIntelligence` / `OfflineHelpers` map into capabilities inside `LumenViewModel.executeCoreSteps` with canonical `ApprovalGrant` verification:
- `FileOpen` -> `workspace.open_file`
- `NavigateSpace` -> `workspace.navigate`
- `ToggleTheme` / `ToggleFocus` / `ToggleLite` -> `workspace.set_setting`
- `DocReplaceHtml` / `DocAppendHtml` / `DocInsertChecklist` / `DocInsertTable` -> `doc.edit`
- `SheetSetCells` *(without `CURRENT`/`SELECTED`/`bold`)* / `SheetClearCells` -> `sheet.edit`
- `SlidesAddSlide` / `SlidesSetTheme` -> `slides.edit`
- `CodeUpdate` -> `fs.write_file`
- `FileRename` -> `fs.move_rename`
- `FileToggleFavorite` -> `fs.toggle_favorite`
- `UiControl` -> `ui.control`
