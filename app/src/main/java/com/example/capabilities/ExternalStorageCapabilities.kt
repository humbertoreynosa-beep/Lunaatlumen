package com.example.capabilities

/**
 * Single-source-of-truth capability definitions for External Devices & Local-Storage-as-External-Device (`ext.*`):
 * - USB-C to USB-C Android-to-Android (MTP)
 * - USB-C Flash Drives (SCSI/FAT32 + SAF removable volumes)
 * - Phone Local Storage mounted as External Device (StorageVolume + StatFs + SAF tree)
 */
object ExternalStorageCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        extDevices(),
        extLs(),
        extRead(),
        extWrite(),
        extMkdir(),
        extDelete(),
        extMount(),
        extImport(),
        extExport()
    )

    private fun extDevices(): CapabilityDefinition = CapabilityDefinition(
        id = "ext.devices",
        summary = "List connected USB-C Android devices, USB-C flash drives, and Phone Local Storage mounts",
        description = "Scans Android UsbManager (MTP Android-to-Android and Mass Storage flash drives), StorageManager volumes, and persisted SAF mounts including Phone Local Storage (/mnt/local_primary).",
        category = "External Storage",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "List External Devices",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "External Bridge"
        ),
        returns = ReturnSchema(
            description = "Connected and mounted external storage devices",
            fields = listOf(
                ReturnFieldSpec("total", ParamType.INTEGER, "Connected external device count"),
                ReturnFieldSpec("readable_count", ParamType.INTEGER, "Devices currently readable"),
                ReturnFieldSpec("devices", ParamType.ARRAY, "MountedExternalDevice objects", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val st = ctx.bridge.externalDevicesSnapshot()
            val total = (st["total"] as? Number)?.toInt() ?: 0
            val readable = (st["readable_count"] as? Number)?.toInt() ?: 0
            CapabilityExecutionOutcome.Success(
                summary = "External devices: $total detected ($readable readable)",
                data = st,
                mutated = false
            )
        }
    )

    private fun extLs(): CapabilityDefinition = CapabilityDefinition(
        id = "ext.ls",
        summary = "List files and folders on a connected USB-C device, flash drive, or phone local storage mount",
        description = "Lists directory entries on any mounted external device (/mnt/<device_id>/path) across Phone Local Storage, USB-C Mass Storage FAT32, USB-C Android MTP, and SAF trees.",
        category = "External Storage",
        params = listOf(
            ParamSpec("device_id", ParamType.STRING, "Device ID (e.g. local_primary, usb_1002, mtp_1003)", required = false, defaultValue = "local_primary"),
            ParamSpec("path", ParamType.STRING, "Directory path on the external device", required = false, defaultValue = "/")
        ),
        annotations = CapabilityAnnotations(
            title = "List External Files",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "External Bridge"
        ),
        returns = ReturnSchema(
            description = "External directory listing",
            fields = listOf(
                ReturnFieldSpec("device_id", ParamType.STRING, "External device ID"),
                ReturnFieldSpec("path", ParamType.STRING, "Normalized directory path"),
                ReturnFieldSpec("count", ParamType.INTEGER, "Entry count"),
                ReturnFieldSpec("entries", ParamType.ARRAY, "External file and directory entries", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val dev = (args["device_id"] as? String)?.trim()?.ifBlank { "local_primary" } ?: "local_primary"
            val path = (args["path"] as? String)?.trim()?.ifBlank { "/" } ?: "/"
            val res = ctx.bridge.externalListFiles(dev, path)
            if (res["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "EXT_LS_FAILED",
                    message = (res["error_message"] as? String) ?: "Could not list $dev:$path"
                )
            } else {
                val count = (res["count"] as? Number)?.toInt() ?: 0
                CapabilityExecutionOutcome.Success(
                    summary = "Listed $count item(s) at /mnt/$dev$path",
                    data = res,
                    mutated = false
                )
            }
        }
    )

    private fun extRead(): CapabilityDefinition = CapabilityDefinition(
        id = "ext.read",
        summary = "Read a file (UTF-8 text or hex dump) from USB-C Android, flash drive, or phone local storage",
        description = "Reads bounded bytes from an external device file and computes SHA-256 + UTF-8 text or binary hex dump.",
        category = "External Storage",
        params = listOf(
            ParamSpec("device_id", ParamType.STRING, "External device ID", required = false, defaultValue = "local_primary"),
            ParamSpec("path", ParamType.STRING, "File path on external device", required = true),
            ParamSpec("max_bytes", ParamType.INTEGER, "Maximum bytes to read (up to 1048576)", required = false, defaultValue = 262144)
        ),
        annotations = CapabilityAnnotations(
            title = "Read External File",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "External Bridge"
        ),
        returns = ReturnSchema(
            description = "External file contents, SHA-256 hash, and hex preview",
            fields = listOf(
                ReturnFieldSpec("device_id", ParamType.STRING, "External device ID"),
                ReturnFieldSpec("path", ParamType.STRING, "Normalized file path"),
                ReturnFieldSpec("size_bytes", ParamType.INTEGER, "Bytes read"),
                ReturnFieldSpec("sha256", ParamType.STRING, "SHA-256 hex digest"),
                ReturnFieldSpec("is_binary", ParamType.BOOLEAN, "True if binary payload"),
                ReturnFieldSpec("content", ParamType.STRING, "UTF-8 content or hex dump")
            )
        ),
        preconditions = listOf(
            PreconditionRule("ext_path_required", "Parameter 'path' cannot be blank.") { _, args ->
                if ((args["path"] as? String).isNullOrBlank()) "Parameter 'path' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val dev = (args["device_id"] as? String)?.trim()?.ifBlank { "local_primary" } ?: "local_primary"
            val path = (args["path"] as String).trim()
            val maxBytes = ((args["max_bytes"] as? Int) ?: 262144).coerceIn(1, 1024 * 1024)
            val res = ctx.bridge.externalReadFile(dev, path, maxBytes)
            if (res["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "EXT_READ_FAILED",
                    message = (res["error_message"] as? String) ?: "Could not read $dev:$path"
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = "Read ${res["size_bytes"] ?: 0}B from /mnt/$dev$path",
                    data = res,
                    mutated = false
                )
            }
        }
    )

    private fun extMount(): CapabilityDefinition = CapabilityDefinition(
        id = "ext.mount",
        summary = "Request access or refresh/unmount Phone Local Storage, SAF folders, or USB-C devices",
        description = "Triggers Play-compliant Android SAF DocumentTree grant (for local storage / exFAT USB) or UsbManager runtime permission for USB-C devices, or unmounts a SAF tree.",
        category = "External Storage",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Mount action",
                required = true,
                defaultValue = "refresh",
                enumValues = listOf("refresh", "grant", "unmount")
            ),
            ParamSpec("target", ParamType.STRING, "Target device ID or 'local' | 'saf' | 'usb' | 'mtp'", required = false, defaultValue = "local_primary")
        ),
        annotations = CapabilityAnnotations(
            title = "Mount / Grant External Storage",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = false,
            permissionReasonTemplate = "Perform external storage '{action}' on '{target}'.",
            toolLabel = "External Bridge"
        ),
        returns = ReturnSchema(
            description = "External device mount action result",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "True when mount/grant request succeeded"),
                ReturnFieldSpec("message", ParamType.STRING, "Human-readable outcome"),
                ReturnFieldSpec("total", ParamType.INTEGER, "Updated external device count")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val act = (args["action"] as? String)?.trim()?.lowercase() ?: "refresh"
            val target = (args["target"] as? String)?.trim()?.ifBlank { "local_primary" } ?: "local_primary"
            val res = ctx.bridge.externalMountAction(act, target)
            if (res["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "EXT_MOUNT_FAILED",
                    message = (res["error_message"] as? String) ?: "External mount action '$act' failed."
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = (res["message"] as? String) ?: "External storage '$act' completed",
                    data = res,
                    mutated = act != "refresh"
                )
            }
        }
    )

    private fun extImport(): CapabilityDefinition = CapabilityDefinition(
        id = "ext.import",
        summary = "Import a file from USB-C Android, flash drive, or phone local storage into Luna Workspace",
        description = "Copies a file from any mounted external device (/mnt/<device_id>/path) directly into the live Luna Workspace VFS.",
        category = "External Storage",
        params = listOf(
            ParamSpec("device_id", ParamType.STRING, "Source external device ID", required = false, defaultValue = "local_primary"),
            ParamSpec("source_path", ParamType.STRING, "File path on external device", required = true),
            ParamSpec("dest_path", ParamType.STRING, "Optional destination path inside Luna Workspace", required = false, defaultValue = "")
        ),
        annotations = CapabilityAnnotations(
            title = "Import External File",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Import external file '{device_id}:{source_path}' into workspace.",
            toolLabel = "External Bridge"
        ),
        returns = ReturnSchema(
            description = "Workspace import result",
            fields = listOf(
                ReturnFieldSpec("workspace_path", ParamType.STRING, "Created/updated workspace path"),
                ReturnFieldSpec("bytes_written", ParamType.INTEGER, "Bytes imported"),
                ReturnFieldSpec("sha256", ParamType.STRING, "Source SHA-256 digest")
            )
        ),
        preconditions = listOf(
            PreconditionRule("ext_source_required", "Parameter 'source_path' cannot be blank.") { _, args ->
                if ((args["source_path"] as? String).isNullOrBlank()) "Parameter 'source_path' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val dev = (args["device_id"] as? String)?.trim()?.ifBlank { "local_primary" } ?: "local_primary"
            val src = (args["source_path"] as String).trim()
            val dst = (args["dest_path"] as? String)?.trim()?.ifBlank { null }
            val res = ctx.bridge.externalImportToWorkspace(dev, src, dst)
            if (res["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "EXT_IMPORT_FAILED",
                    message = (res["error_message"] as? String) ?: "Failed to import '$src' from '$dev'"
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = "Imported /mnt/$dev$src -> ${res["workspace_path"]} (${res["bytes_written"]}B)",
                    data = res,
                    mutated = true
                )
            }
        }
    )

    private fun extWrite(): CapabilityDefinition = CapabilityDefinition(
        id = "ext.write",
        summary = "Write or append text/payload directly to Phone Local Storage, SAF folder, USB-C flash drive, or Android MTP",
        description = "Writes UTF-8 content to any writable mounted external device (/mnt/<device_id>/path) within a strict 2MB safety bound.",
        category = "External Storage",
        params = listOf(
            ParamSpec("device_id", ParamType.STRING, "Target external device ID", required = false, defaultValue = "local_primary"),
            ParamSpec("path", ParamType.STRING, "Destination path on external device", required = true),
            ParamSpec("content", ParamType.STRING, "UTF-8 payload to write", required = true),
            ParamSpec("append", ParamType.BOOLEAN, "Append instead of overwriting", required = false, defaultValue = false),
            ParamSpec("create_dirs", ParamType.BOOLEAN, "Create missing parent folders automatically", required = false, defaultValue = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Write External File",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Write content to external device '{device_id}:{path}'.",
            toolLabel = "External Bridge"
        ),
        returns = ReturnSchema(
            description = "External write outcome",
            fields = listOf(
                ReturnFieldSpec("device_id", ParamType.STRING, "External device ID"),
                ReturnFieldSpec("path", ParamType.STRING, "Written path"),
                ReturnFieldSpec("bytes_written", ParamType.INTEGER, "Bytes written"),
                ReturnFieldSpec("sha256", ParamType.STRING, "SHA-256 digest"),
                ReturnFieldSpec("appended", ParamType.BOOLEAN, "True if appended"),
                ReturnFieldSpec("created", ParamType.BOOLEAN, "True if newly created")
            )
        ),
        preconditions = listOf(
            PreconditionRule("ext_write_path_required", "Parameter 'path' cannot be blank.") { _, args ->
                if ((args["path"] as? String).isNullOrBlank()) "Parameter 'path' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val dev = (args["device_id"] as? String)?.trim()?.ifBlank { "local_primary" } ?: "local_primary"
            val path = (args["path"] as String).trim()
            val content = (args["content"] as? String) ?: ""
            val append = (args["append"] as? Boolean) ?: false
            val createDirs = (args["create_dirs"] as? Boolean) ?: true
            val res = ctx.bridge.externalWriteFile(dev, path, content, append = append, createDirs = createDirs)
            if (res["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "EXT_WRITE_FAILED",
                    message = (res["error_message"] as? String) ?: "Failed to write /mnt/$dev$path"
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = "${if (append) "Appended" else "Wrote"} ${res["bytes_written"] ?: content.length}B to /mnt/$dev${res["path"] ?: path}",
                    data = res,
                    mutated = true
                )
            }
        }
    )

    private fun extMkdir(): CapabilityDefinition = CapabilityDefinition(
        id = "ext.mkdir",
        summary = "Create a directory on a connected USB-C flash drive, Android MTP device, SAF tree, or Phone Local Storage",
        description = "Creates one or more nested directories on a writable external mount.",
        category = "External Storage",
        params = listOf(
            ParamSpec("device_id", ParamType.STRING, "Target external device ID", required = false, defaultValue = "local_primary"),
            ParamSpec("path", ParamType.STRING, "Directory path to create", required = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Create External Directory",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Create folder '{path}' on external device '{device_id}'.",
            toolLabel = "External Bridge"
        ),
        returns = ReturnSchema(
            description = "Created directory entry",
            fields = listOf(
                ReturnFieldSpec("device_id", ParamType.STRING, "External device ID"),
                ReturnFieldSpec("path", ParamType.STRING, "Directory path")
            )
        ),
        preconditions = listOf(
            PreconditionRule("ext_mkdir_path_required", "Parameter 'path' cannot be blank.") { _, args ->
                if ((args["path"] as? String).isNullOrBlank()) "Parameter 'path' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val dev = (args["device_id"] as? String)?.trim()?.ifBlank { "local_primary" } ?: "local_primary"
            val path = (args["path"] as String).trim()
            val res = ctx.bridge.externalMakeDirectory(dev, path)
            if (res["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "EXT_MKDIR_FAILED",
                    message = (res["error_message"] as? String) ?: "Failed to create directory /mnt/$dev$path"
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = "Created external folder /mnt/$dev${res["path"] ?: path}",
                    data = res,
                    mutated = true
                )
            }
        }
    )

    private fun extDelete(): CapabilityDefinition = CapabilityDefinition(
        id = "ext.delete",
        summary = "Delete a file or empty folder from an external storage device",
        description = "Removes a file or empty directory from Phone Local Storage, SAF tree, USB-C FAT32 flash drive, or Android MTP device.",
        category = "External Storage",
        params = listOf(
            ParamSpec("device_id", ParamType.STRING, "Target external device ID", required = false, defaultValue = "local_primary"),
            ParamSpec("path", ParamType.STRING, "File or empty folder path to delete", required = true),
            ParamSpec("confirm", ParamType.BOOLEAN, "Explicit confirmation required", required = false, defaultValue = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Delete External Entry",
            readOnlyHint = false,
            destructiveHint = true,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.DESTRUCTIVE,
            requiresApproval = true,
            permissionReasonTemplate = "Permanently delete '{device_id}:{path}' on external storage.",
            toolLabel = "External Bridge"
        ),
        returns = ReturnSchema(
            description = "External deletion confirmation",
            fields = listOf(
                ReturnFieldSpec("device_id", ParamType.STRING, "External device ID"),
                ReturnFieldSpec("path", ParamType.STRING, "Deleted path"),
                ReturnFieldSpec("deleted", ParamType.BOOLEAN, "True when removed")
            )
        ),
        preconditions = listOf(
            PreconditionRule("ext_del_path_required", "Parameter 'path' cannot be blank or root '/'.") { _, args ->
                val p = (args["path"] as? String)?.trim().orEmpty()
                if (p.isBlank() || p == "/") "Cannot delete blank or root path '/'." else null
            }
        ),
        executor = { ctx, args ->
            val dev = (args["device_id"] as? String)?.trim()?.ifBlank { "local_primary" } ?: "local_primary"
            val path = (args["path"] as String).trim()
            val confirm = (args["confirm"] as? Boolean) ?: true
            if (!confirm) {
                CapabilityExecutionOutcome.Failure("CONFIRM_REQUIRED", "External deletion requires confirm=true.")
            } else {
                val res = ctx.bridge.externalDeleteEntry(dev, path)
                if (res["ok"] == false) {
                    CapabilityExecutionOutcome.Failure(
                        errorCode = (res["error_code"] as? String) ?: "EXT_DELETE_FAILED",
                        message = (res["error_message"] as? String) ?: "Failed to delete /mnt/$dev$path"
                    )
                } else {
                    CapabilityExecutionOutcome.Success(
                        summary = "Deleted /mnt/$dev$path",
                        data = res,
                        mutated = true
                    )
                }
            }
        }
    )

    private fun extExport(): CapabilityDefinition = CapabilityDefinition(
        id = "ext.export",
        summary = "Export a Luna Workspace file onto USB-C flash drive, Android MTP, SAF folder, or Phone Local Storage",
        description = "Copies a workspace VFS file out to a mounted writable external device.",
        category = "External Storage",
        params = listOf(
            ParamSpec("workspace_path", ParamType.STRING, "Source file path inside Luna Workspace", required = true),
            ParamSpec("device_id", ParamType.STRING, "Destination external device ID", required = false, defaultValue = "local_primary"),
            ParamSpec("dest_path", ParamType.STRING, "Optional destination path on external device", required = false, defaultValue = "")
        ),
        annotations = CapabilityAnnotations(
            title = "Export Workspace File",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Export workspace file '{workspace_path}' to external device '{device_id}'.",
            toolLabel = "External Bridge"
        ),
        returns = ReturnSchema(
            description = "External export outcome",
            fields = listOf(
                ReturnFieldSpec("workspace_path", ParamType.STRING, "Source workspace path"),
                ReturnFieldSpec("device_id", ParamType.STRING, "Destination device ID"),
                ReturnFieldSpec("dest_path", ParamType.STRING, "Destination external path"),
                ReturnFieldSpec("bytes_written", ParamType.INTEGER, "Bytes exported"),
                ReturnFieldSpec("sha256", ParamType.STRING, "Written SHA-256 digest")
            )
        ),
        preconditions = listOf(
            PreconditionRule("ext_export_ws_required", "Parameter 'workspace_path' cannot be blank.") { _, args ->
                if ((args["workspace_path"] as? String).isNullOrBlank()) "Parameter 'workspace_path' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val wsPath = (args["workspace_path"] as String).trim()
            val dev = (args["device_id"] as? String)?.trim()?.ifBlank { "local_primary" } ?: "local_primary"
            val dst = (args["dest_path"] as? String)?.trim()?.ifBlank { null }
            val res = ctx.bridge.externalExportFromWorkspace(wsPath, dev, dst)
            if (res["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "EXT_EXPORT_FAILED",
                    message = (res["error_message"] as? String) ?: "Failed to export '$wsPath' to '$dev'"
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = "Exported ${res["workspace_path"]} -> /mnt/${res["device_id"]}${res["dest_path"]} (${res["bytes_written"]}B)",
                    data = res,
                    mutated = true
                )
            }
        }
    )
}
