package com.anonymousx97.rei.py

import android.os.Looper
import com.anonymousx97.rei.manager.DumpBuffer
import com.anonymousx97.rei.manager.LogBuffer
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.mem.MemEntryMeta
import com.anonymousx97.rei.mem.MemStore
import com.anonymousx97.rei.module.ModuleEnvStore
import com.anonymousx97.rei.module.ModuleLimits
import com.anonymousx97.rei.service.ScreenBridge
import com.anonymousx97.rei.service.ScreenSnapshot
import com.anonymousx97.rei.service.ScreenshotCaptureResult
import com.anonymousx97.rei.service.SnapshotBounds
import com.anonymousx97.rei.service.SnapshotEntry
import com.anonymousx97.rei.service.SnapshotOptions
import com.anonymousx97.rei.service.parseActionArgsObject
import com.anonymousx97.rei.service.parseGestureStrokes
import com.anonymousx97.rei.storage.ConfinedStorage
import com.anonymousx97.rei.storage.StorageEntry
import org.json.JSONArray
import org.json.JSONObject

/**
 * Backend callbacks wired by AssistantService / ReiApp in Phase 5.
 * Defaults fail closed until attached.
 */
internal interface SessionBridgeActions {
    fun captureScreenshot(
        bounds: SnapshotBounds?,
        moduleId: String?,
        quality: Int
    ): ScreenshotCaptureResult = ScreenshotCaptureResult.Error(HostBridge.CODE_SERVICE_DISCONNECTED)

    fun memShareUri(moduleId: String?, memId: String, targetPackage: String?): Pair<String?, String?> =
        null to HostBridge.CODE_SERVICE_DISCONNECTED

    fun memShareIntent(moduleId: String?, memId: String, targetPackage: String?, caption: String?): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun memRenderCard(moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun nowPlaying(moduleId: String?, includeArt: Boolean): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun imeCommitMedia(
        moduleId: String?,
        memId: String,
        mimeType: String,
        targetPackage: String?,
        description: String?
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun clipboardSet(moduleId: String?, sessionId: String?, text: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun clipboardLast(): String? = null

    fun jobsSummary(): String = "No active jobs"

    fun toast(message: String) {}

    fun ctxIsSameChat(moduleId: String?, sessionId: String): String =
        HostBridge.okJson("MISMATCH")

    fun ctxIsContextChanged(sessionId: String): Boolean = true

    fun ctxInsert(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun ctxSend(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        replyOverrideJson: String?,
        confirm: Boolean = true
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun ctxNotify(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        editId: String?
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun ctxClearInput(moduleId: String?, sessionId: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun ctxSetText(moduleId: String?, sessionId: String, text: String, undoText: String?): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun ctxPaste(moduleId: String?, sessionId: String, keepPrefix: String, undoText: String?): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun ctxUndo(moduleId: String?, sessionId: String, currentText: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun ctxFg(moduleId: String?, sessionId: String, precedingText: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun ctxWorking(sessionId: String, label: String) {}

    fun ctxStopWorking(sessionId: String) {}

    fun ctxCommitSend(
        ownerId: String,
        moduleId: String?,
        sessionId: String,
        sendRef: Int,
        expectedText: String
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun showNotification(moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun cancelNotification(notifId: Int): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun showDialog(moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun showOverlay(moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun dismissOverlay(overlayId: String): String =
        HostBridge.okJson(false)

    fun canDrawOverlay(): Boolean = false

    fun jobSchedule(moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun jobRunNow(moduleId: String?, taskId: String, argsJson: String, kwargsJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun jobList(): String = HostBridge.okJson(JSONArray())

    fun jobCancel(jobId: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun jobSetPaused(jobId: String, paused: Boolean): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun deviceControl(moduleId: String?, action: String, argJson: String?): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun maxGlobalRamBytes(): Long? = null

    fun maxModuleRamBytes(moduleId: String): Long? = null

    fun externalGlobalRamBytes(): Long = 0L

    fun externalModuleRamBytes(moduleId: String): Long = 0L
}

/**
 * Single Kotlin guardrail gateway exposed to Python `sdk/` via Chaquopy.
 *
 * All public methods take/return JVM primitives or JSON strings so R8/ProGuard and
 * Chaquopy conversion stay predictable, and Python maps error codes to typed SdkError
 * subclasses in one place (`sdk/errors.py`).
 *
 * Security invariants enforced here on every call:
 * - Global Pause, App Allowlist, isPassword redaction/blocking, and opt-in SEND (off by default).
 * - Adapter mode restricts nodeAction strictly to SCROLL_FORWARD / SCROLL_BACKWARD.
 * - Never logs user text, clipboard contents, screenshots, or secrets.
 */
class HostBridge internal constructor(
    private val securityGuard: SecurityGuard,
    private val screenBridge: ScreenBridge,
    private val memStore: MemStore,
    private val confinedStorage: ConfinedStorage,
    private val modulePackageAllowed: (moduleId: String, packageName: String?) -> Boolean = { _, pkg ->
        securityGuard.isAllowed(pkg)
    },
    private val envStore: ModuleEnvStore? = null,
    private val sessionActionsProvider: () -> SessionBridgeActions = { DefaultSessionActions }
) {
    companion object {
        internal const val ACTION_SCROLL_FORWARD = 4096
        internal const val ACTION_SCROLL_BACKWARD = 8192
        private const val MAX_TOAST_CHARS = 200

        // Shared error-code contract mapped 1-to-1 by Python `sdk/errors.py`.
        internal const val CODE_PAUSED = "paused"
        internal const val CODE_PERMISSION_DENIED = "permission_denied"
        internal const val CODE_SERVICE_DISCONNECTED = "service_disconnected"
        internal const val CODE_APP_NOT_ALLOWED = "app_not_allowed"
        internal const val CODE_SEND_NOT_ENABLED = "send_not_enabled"
        internal const val CODE_SEND_REJECTED = "send_rejected"
        internal const val CODE_PASSWORD_BLOCKED = "password_field"
        internal const val CODE_STORAGE_PERMISSION = "storage_permission"
        internal const val CODE_PATH_DENIED = "path_denied"
        internal const val CODE_CONTEXT_MISMATCH = "context_mismatch"
        internal const val CODE_SESSION_EXPIRED = "session_expired"
        internal const val CODE_INPUT_CHANGED = "input_changed"
        internal const val CODE_REPLY_FAILED = "reply_attach_failed"
        internal const val CODE_WINDOW_UNAVAILABLE = "window_unavailable"
        internal const val CODE_ACTION_FAILED = "action_failed"
        internal const val CODE_SCREENSHOT_ERROR = "screenshot_error"
        internal const val CODE_MEM_NOT_FOUND = "mem_not_found"
        internal const val CODE_QUOTA_EXCEEDED = "quota_exceeded"
        internal const val CODE_MAIN_THREAD = "main_thread"
        internal const val CODE_INVALID_ARGS = "invalid_args"

        private object DefaultSessionActions : SessionBridgeActions

        internal fun okJson(data: Any? = null): String =
            JSONObject()
                .put("ok", true)
                .put("data", data ?: JSONObject.NULL)
                .toString()

        internal fun errJson(code: String, reason: String = code): String =
            JSONObject()
                .put("ok", false)
                .put("code", code)
                .put("reason", reason)
                .toString()

        internal fun encodeSnapshot(snap: ScreenSnapshot, includeRef: Boolean): JSONObject =
            SnapshotEncoder.encode(snap, includeRef)
    }

    // ---- Fast status checks (hot-path friendly booleans) ----

    fun isPaused(): Boolean = securityGuard.isPaused()

    fun isContextChanged(sessionId: String): Boolean {
        if (sessionId.isBlank()) return true
        return sessionActionsProvider().ctxIsContextChanged(sessionId)
    }

    fun isPackageAllowed(moduleId: String?, packageName: String?): Boolean {
        if (securityGuard.isPaused()) return false
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: return false
        return if (moduleId.isNullOrBlank()) {
            securityGuard.isAllowed(pkg)
        } else {
            modulePackageAllowed(moduleId, pkg)
        }
    }

    // ---- Screen / nodes / gestures / screenshots ----

    fun snapshot(
        ownerId: String,
        moduleId: String?,
        expectedPackage: String?,
        raw: Boolean,
        tree: Boolean,
        maxNodes: Int,
        maxDepth: Int,
        includeRef: Boolean
    ): String {
        guardRuntime(moduleId = moduleId, pkg = expectedPackage)?.let { return it }
        val safeOwner = ownerId.ifBlank { ScreenBridge.DEFAULT_OWNER_ID }
        val opts = SnapshotOptions(
            raw = raw,
            tree = tree,
            maxNodes = maxNodes.coerceIn(1, ScreenBridge.MAX_ALLOWED_NODES),
            maxDepth = maxDepth.coerceIn(1, ScreenBridge.MAX_ALLOWED_DEPTH)
        )
        val snap = screenBridge.snapshot(
            options = opts,
            packageAllowedOverride = { pkg ->
                if (!expectedPackage.isNullOrBlank() && pkg != expectedPackage) return@snapshot false
                isPackageAllowed(moduleId, pkg)
            },
            ownerId = safeOwner
        ) ?: return errJson(CODE_WINDOW_UNAVAILABLE, "no active window")
        return okJson(encodeSnapshot(snap, includeRef = includeRef))
    }

    fun nodeAction(
        ownerId: String,
        moduleId: String?,
        ref: Int,
        actionId: Int,
        argsJson: String?,
        adapterMode: Boolean
    ): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        if (ref <= 0) return errJson(CODE_INVALID_ARGS, "invalid ref")
        if (adapterMode && actionId != ACTION_SCROLL_FORWARD && actionId != ACTION_SCROLL_BACKWARD) {
            LogBuffer.log("Adapter", "denied nodeAction=$actionId")
            return errJson(CODE_APP_NOT_ALLOWED, "adapter may only scroll")
        }
        val safeOwner = ownerId.ifBlank { ScreenBridge.DEFAULT_OWNER_ID }
        val args = parseActionArgsJson(argsJson)
        val ok = screenBridge.nodeAction(ref = ref, actionId = actionId, args = args, ownerId = safeOwner)
        return if (ok) okJson(true) else errJson(CODE_ACTION_FAILED, "node_action_failed")
    }

    fun clearRefs(ownerId: String) {
        if (ownerId.isBlank()) {
            screenBridge.clear()
        } else {
            screenBridge.clear(ownerId)
        }
    }

    fun globalAction(moduleId: String?, actionId: Int): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        val ok = screenBridge.globalAction(actionId)
        return if (ok) okJson(true) else errJson(CODE_ACTION_FAILED, "global_action_failed")
    }

    fun gesture(moduleId: String?, strokesJson: String, durationMs: Long): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        val spec = parseGestureJson(strokesJson, durationMs)
            ?: return errJson(CODE_INVALID_ARGS, "invalid_gesture")
        val ok = screenBridge.gesture(spec) { securityGuard.isPaused() }
        return if (ok) okJson(true) else errJson(CODE_ACTION_FAILED, "gesture_failed")
    }

    fun screenshot(moduleId: String?, boundsJson: String?, quality: Int): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        val bounds = if (boundsJson.isNullOrBlank()) null else parseBoundsJson(boundsJson)
            ?: return errJson(CODE_INVALID_ARGS, "invalid_bounds")
        return when (val res = sessionActionsProvider().captureScreenshot(bounds, moduleId, quality.coerceIn(30, 95))) {
            is ScreenshotCaptureResult.Success -> okJson(
                JSONObject()
                    .put("mem_id", res.memId)
                    .put("width", res.width)
                    .put("height", res.height)
                    .put("size", res.sizeBytes)
            )
            is ScreenshotCaptureResult.Error -> errJson(mapScreenshotCode(res.reason), res.reason)
        }
    }

    fun dumpScreen(moduleId: String?, ownerId: String?): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        val safeOwner = ownerId?.takeIf { it.isNotBlank() } ?: ScreenBridge.DEFAULT_OWNER_ID
        val snap = screenBridge.snapshot(
            options = SnapshotOptions(),
            packageAllowedOverride = { pkg -> isPackageAllowed(moduleId, pkg) },
            ownerId = safeOwner
        ) ?: return errJson(CODE_WINDOW_UNAVAILABLE, "no active window")
        DumpBuffer.appendSnapshot(snap)
        LogBuffer.log(
            "Dump",
            "captured pkg=${snap.packageName.orEmpty()} count=${snap.count} truncated=${snap.truncated}"
        )
        return okJson(snap.count)
    }

    // ---- RAM media store & utilities ----

    fun memInfo(memId: String): String {
        val meta = memStore.getMeta(memId) ?: return errJson(CODE_MEM_NOT_FOUND, "mem entry missing or expired")
        return okJson(encodeMemMeta(meta))
    }

    fun memList(): String {
        val arr = JSONArray()
        for (meta in memStore.listMeta()) {
            arr.put(encodeMemMeta(meta))
        }
        return okJson(arr)
    }

    fun memDelete(memId: String): String = okJson(memStore.remove(memId))

    fun memPut(moduleId: String?, base64Data: String, mimeType: String, displayName: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        val bytes = try {
            android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
        } catch (_: Exception) {
            return errJson(CODE_INVALID_ARGS, "invalid_base64")
        }
        if (bytes.isEmpty()) return errJson(CODE_INVALID_ARGS, "empty_data")
        val actions = sessionActionsProvider()
        val id = memStore.put(
            bytes = bytes,
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            displayName = displayName.ifBlank { "media.bin" },
            moduleId = moduleId,
            maxModuleBytes = moduleId?.let { actions.maxModuleRamBytes(it) },
            maxGlobalBytes = actions.maxGlobalRamBytes()
        ) ?: return errJson(CODE_QUOTA_EXCEEDED, "quota_exceeded")
        return okJson(id)
    }

    fun memShareUri(moduleId: String?, memId: String, targetPackage: String?): String {
        guardRuntime(moduleId = moduleId, pkg = targetPackage)?.let { return it }
        val (uri, err) = sessionActionsProvider().memShareUri(moduleId, memId, targetPackage)
        if (uri != null) return okJson(uri)
        return errJson(mapGenericCode(err), err ?: "share_failed")
    }

    fun memShareIntent(moduleId: String?, memId: String, targetPackage: String?, caption: String?): String {
        guardRuntime(moduleId = moduleId, pkg = targetPackage)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().memShareIntent(moduleId, memId, targetPackage, caption)
    }

    fun memRenderCard(moduleId: String?, specJson: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().memRenderCard(moduleId, specJson)
    }

    fun nowPlaying(moduleId: String?, includeArt: Boolean): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().nowPlaying(moduleId, includeArt)
    }

    fun imeCommitMedia(
        moduleId: String?,
        memId: String,
        mimeType: String,
        targetPackage: String?,
        description: String?
    ): String {
        guardRuntime(moduleId = moduleId, pkg = targetPackage)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().imeCommitMedia(moduleId, memId, mimeType, targetPackage, description)
    }

    fun clipboardSet(moduleId: String?, sessionId: String?, text: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().clipboardSet(moduleId, sessionId, text)
    }

    fun clipboardLast(): String {
        if (securityGuard.isPaused()) return okJson(null)
        return okJson(sessionActionsProvider().clipboardLast())
    }

    fun jobsSummary(): String = okJson(sessionActionsProvider().jobsSummary())

    fun toast(message: String) {
        if (message.isBlank()) return
        sessionActionsProvider().toast(message.take(MAX_TOAST_CHARS))
    }

    // ---- Confined external storage ----

    fun storageList(path: String): String {
        guardRuntime(moduleId = null)?.let { return it }
        val (entries, err) = confinedStorage.list(path)
        if (entries == null) return errJson(mapStorageCode(err), err ?: "list_failed")
        val arr = JSONArray()
        for (entry in entries) {
            arr.put(encodeStorageEntry(entry))
        }
        return okJson(arr)
    }

    /** Returns a validated canonical path so Python can stream >16 MB files straight from disk. */
    fun storageResolve(path: String): String {
        guardRuntime(moduleId = null)?.let { return it }
        val (resolved, err) = confinedStorage.resolve(path)
        if (resolved == null) return errJson(mapStorageCode(err), err ?: "path_denied")
        return okJson(resolved)
    }

    fun storageReadMem(moduleId: String?, path: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        val actions = sessionActionsProvider()
        val (memId, err) = confinedStorage.readMem(
            rawPath = path,
            memStore = memStore,
            moduleId = moduleId,
            maxModuleBytes = moduleId?.let { actions.maxModuleRamBytes(it) },
            maxGlobalBytes = actions.maxGlobalRamBytes(),
            currentExternalGlobalBytes = actions.externalGlobalRamBytes(),
            currentExternalModuleBytes = moduleId?.let { actions.externalModuleRamBytes(it) } ?: 0L
        )
        if (memId == null) return errJson(mapStorageCode(err), err ?: "read_failed")
        return okJson(memId)
    }

    fun storageWriteMedia(path: String, memId: String): String {
        guardRuntime(moduleId = null)?.let { return it }
        val (ok, err) = confinedStorage.writeMedia(path, memId, memStore)
        if (!ok) return errJson(mapStorageCode(err), err ?: "write_failed")
        return okJson(true)
    }

    // ---- Bound session context (ctx.*) ----

    fun ctxIsSameChat(moduleId: String?, sessionId: String): String {
        if (securityGuard.isPaused() || sessionId.isBlank()) return okJson("MISMATCH")
        return sessionActionsProvider().ctxIsSameChat(moduleId, sessionId)
    }

    fun ctxInsert(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean
    ): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().ctxInsert(moduleId, sessionId, text, clearInput, markDone)
    }

    fun ctxSend(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        replyOverrideJson: String?,
        confirm: Boolean = true
    ): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().ctxSend(moduleId, sessionId, text, clearInput, markDone, replyOverrideJson, confirm)
    }

    fun ctxNotify(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        editId: String?
    ): String {
        requireOffMainThread()?.let { return it }
        if (clearInput) {
            guardRuntime(moduleId = moduleId)?.let { return it }
        }
        return sessionActionsProvider().ctxNotify(moduleId, sessionId, text, clearInput, markDone, editId)
    }

    fun ctxClearInput(moduleId: String?, sessionId: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().ctxClearInput(moduleId, sessionId)
    }

    fun ctxSetText(moduleId: String?, sessionId: String, text: String, undoText: String?): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().ctxSetText(moduleId, sessionId, text, undoText)
    }

    fun ctxPaste(moduleId: String?, sessionId: String, keepPrefix: String, undoText: String?): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().ctxPaste(moduleId, sessionId, keepPrefix, undoText)
    }

    fun ctxUndo(moduleId: String?, sessionId: String, currentText: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().ctxUndo(moduleId, sessionId, currentText)
    }

    fun ctxFg(moduleId: String?, sessionId: String, precedingText: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().ctxFg(moduleId, sessionId, precedingText)
    }

    fun ctxWorking(sessionId: String, label: String) {
        if (sessionId.isBlank()) return
        sessionActionsProvider().ctxWorking(sessionId, label)
    }

    fun ctxStopWorking(sessionId: String) {
        if (sessionId.isBlank()) return
        sessionActionsProvider().ctxStopWorking(sessionId)
    }

    fun ctxCommitSend(
        ownerId: String,
        moduleId: String?,
        sessionId: String,
        sendRef: Int,
        expectedText: String
    ): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        if (sendRef <= 0 || sessionId.isBlank()) return errJson(CODE_INVALID_ARGS, "invalid_args")
        val safeOwner = ownerId.ifBlank { ScreenBridge.DEFAULT_OWNER_ID }
        return sessionActionsProvider().ctxCommitSend(safeOwner, moduleId, sessionId, sendRef, expectedText)
    }

    fun showDialog(moduleId: String?, specJson: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().showDialog(moduleId, specJson)
    }

    fun showOverlay(moduleId: String?, specJson: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().showOverlay(moduleId, specJson)
    }

    fun dismissOverlay(overlayId: String): String {
        if (overlayId.isBlank()) return HostBridge.okJson(false)
        return sessionActionsProvider().dismissOverlay(overlayId)
    }

    fun canDrawOverlay(): String = HostBridge.okJson(sessionActionsProvider().canDrawOverlay())

    fun jobSchedule(moduleId: String?, specJson: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        return sessionActionsProvider().jobSchedule(moduleId, specJson)
    }

    fun jobRunNow(moduleId: String?, taskId: String, argsJson: String, kwargsJson: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        return sessionActionsProvider().jobRunNow(moduleId, taskId, argsJson, kwargsJson)
    }

    fun jobList(): String = sessionActionsProvider().jobList()

    fun jobCancel(jobId: String): String {
        if (jobId.isBlank()) return errJson(CODE_INVALID_ARGS, "invalid job_id")
        return sessionActionsProvider().jobCancel(jobId)
    }

    fun jobSetPaused(jobId: String, paused: Boolean): String {
        if (jobId.isBlank()) return errJson(CODE_INVALID_ARGS, "invalid job_id")
        return sessionActionsProvider().jobSetPaused(jobId, paused)
    }

    fun deviceControl(moduleId: String?, action: String, argJson: String?): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        if (action.isBlank()) return errJson(CODE_INVALID_ARGS, "invalid action")
        return sessionActionsProvider().deviceControl(moduleId, action, argJson)
    }

    // ---- Read-only per-module / per-task env ----

    fun envGet(moduleId: String?, key: String): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        val modId = moduleId?.trim().orEmpty()
        if (!ModuleLimits.isValidModuleId(modId) || !ModuleLimits.isValidEnvKey(key)) {
            return errJson(CODE_INVALID_ARGS, "invalid_env_key")
        }
        return okJson(envStore?.get(modId, key))
    }

    fun envKeys(moduleId: String?): String {
        guardRuntime(moduleId = moduleId)?.let { return it }
        val modId = moduleId?.trim().orEmpty()
        if (!ModuleLimits.isValidModuleId(modId)) {
            return errJson(CODE_INVALID_ARGS, "invalid_module_id")
        }
        val arr = JSONArray()
        envStore?.listKeys(modId)?.forEach { arr.put(it) }
        return okJson(arr)
    }

    fun showNotification(moduleId: String?, specJson: String): String {
        requireOffMainThread()?.let { return it }
        return sessionActionsProvider().showNotification(moduleId, specJson)
    }

    fun cancelNotification(notifId: Int): String {
        if (notifId <= 0) return errJson(CODE_INVALID_ARGS, "invalid notif_id")
        return sessionActionsProvider().cancelNotification(notifId)
    }

    // ---- Shared guards & JSON helpers ----

    private fun guardRuntime(
        moduleId: String?,
        pkg: String? = null
    ): String? {
        if (securityGuard.isPaused()) return errJson(CODE_PAUSED, "paused")
        if (!pkg.isNullOrBlank() && !isPackageAllowed(moduleId, pkg)) {
            return errJson(CODE_APP_NOT_ALLOWED, "app not allowed")
        }
        return null
    }

    private fun requireOffMainThread(): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return errJson(CODE_MAIN_THREAD, "main_thread")
        }
        return null
    }

    private fun mapStorageCode(raw: String?): String = when (raw) {
        "storage permission not granted" -> CODE_STORAGE_PERMISSION
        "path denied", "write restricted to media folders" -> CODE_PATH_DENIED
        "mem entry missing or expired" -> CODE_MEM_NOT_FOUND
        "file exceeds RAM limit", "quota exceeded" -> CODE_QUOTA_EXCEEDED
        else -> CODE_ACTION_FAILED
    }

    private fun mapScreenshotCode(raw: String): String = when (raw) {
        CODE_PAUSED -> CODE_PAUSED
        CODE_SERVICE_DISCONNECTED -> CODE_SERVICE_DISCONNECTED
        "disallowed" -> CODE_APP_NOT_ALLOWED
        "quota_exceeded" -> CODE_QUOTA_EXCEEDED
        CODE_MAIN_THREAD -> CODE_MAIN_THREAD
        else -> CODE_SCREENSHOT_ERROR
    }

    private fun mapGenericCode(raw: String?): String = when (raw) {
        CODE_PAUSED -> CODE_PAUSED
        CODE_SERVICE_DISCONNECTED -> CODE_SERVICE_DISCONNECTED
        "target app not allowed", "disallowed" -> CODE_APP_NOT_ALLOWED
        "mem entry missing or expired" -> CODE_MEM_NOT_FOUND
        else -> CODE_ACTION_FAILED
    }

    private fun encodeMemMeta(meta: MemEntryMeta): JSONObject = JSONObject()
        .put("id", meta.id)
        .put("mime", meta.mimeType)
        .put("name", meta.displayName)
        .put("size", meta.sizeBytes)
        .put("created_at", meta.createdAtMs)
        .put("expires_at", meta.expiresAtMs)

    private fun encodeStorageEntry(entry: StorageEntry): JSONObject = JSONObject()
        .put("name", entry.name)
        .put("path", entry.relativePath)
        .put("dir", entry.isDirectory)
        .put("size", entry.sizeBytes)
        .put("mtime", entry.lastModifiedMs)

    private fun parseActionArgsJson(argsJson: String?): Map<String, Any?>? {
        if (argsJson.isNullOrBlank()) return null
        return try {
            parseActionArgsObject(JSONObject(argsJson))
        } catch (e: Exception) {
            LogBuffer.log("Bridge", "invalid action args json (${e.javaClass.simpleName})")
            null
        }
    }

    private fun parseBoundsJson(boundsJson: String): SnapshotBounds? = try {
        val b = JSONObject(boundsJson)
        val left = b.getInt("left")
        val top = b.getInt("top")
        val right = b.getInt("right")
        val bottom = b.getInt("bottom")
        if (right > left && bottom > top) SnapshotBounds(left, top, right, bottom) else null
    } catch (e: Exception) {
        LogBuffer.log("Bridge", "invalid bounds json (${e.javaClass.simpleName})")
        null
    }

    private fun parseGestureJson(strokesJson: String, durationMs: Long) = try {
        parseGestureStrokes(JSONArray(strokesJson), durationMs)
    } catch (_: Exception) {
        null
    }
}
