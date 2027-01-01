package com.anonymousx97.rei.py

import android.content.Context
import com.anonymousx97.rei.manager.LogBuffer
import com.chaquo.python.PyException
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File

/**
 * Owns the single shared CPython 3.13 interpreter (Chaquopy 17.2.0) for the app process.
 *
 * Threading & lifecycle invariants:
 * - Initialization is synchronized once; normal calls take NO global Kotlin lock so
 *   concurrent Dispatchers.IO commands overlap freely under Python's GIL.
 * - Never shut down or restart CPython on Global Pause; cancel active jobs and let it sit idle.
 * - Only `evalRepl()` serializes on `replLock` so stdout capture never mixes across callers.
 * - If an edited `filesDir/python/sdk/` fails to boot, falls back cleanly to APK-bundled `sdk/`.
 */
internal class PythonHost(context: Context) {

    companion object {
        const val ROOT_DIR_NAME = "python"
        val STRUCTURAL_DIRS = listOf("sdk", "builtins", "plugins", "adapters", "tasks", "packages")

        private val REPL_DRIVER = """
            import contextlib, io, traceback
            _buf = io.StringIO()
            _ok = True
            _res = None
            try:
                with contextlib.redirect_stdout(_buf):
                    try:
                        _compiled = compile(_code, "<repl>", "eval")
                        _res = eval(_compiled, _env, _env)
                    except SyntaxError:
                        _compiled = compile(_code, "<repl>", "exec")
                        exec(_compiled, _env, _env)
            except BaseException:
                _ok = False
                _res = traceback.format_exc()
            _out = _buf.getvalue()
            if _ok:
                _parts = []
                if _out:
                    _parts.append(_out.rstrip("\n"))
                if _res is not None:
                    _parts.append(repr(_res))
                _text = "\n".join(_parts) if _parts else "None"
            else:
                _text = (_out + _res).strip()
        """.trimIndent()
    }

    private val appContext = context.applicationContext ?: context
    val pythonRoot: File = File(appContext.filesDir, ROOT_DIR_NAME)
    val sdkDir: File = File(pythonRoot, "sdk")
    val builtinsDir: File = File(pythonRoot, "builtins")
    val pluginsDir: File = File(pythonRoot, "plugins")
    val adaptersDir: File = File(pythonRoot, "adapters")
    val tasksDir: File = File(pythonRoot, "tasks")
    val packagesDir: File = File(pythonRoot, "packages")

    private val initLock = Any()
    private val replLock = Any()

    @Volatile
    private var started = false

    @Volatile
    private var sdkReady = false

    @Volatile
    private var usingFallbackSdk = false

    private var replGlobals: PyObject? = null

    fun isStarted(): Boolean = started && Python.isStarted()

    fun isUsingFallbackSdk(): Boolean = usingFallbackSdk

    fun ensureDirs() {
        if (!pythonRoot.exists()) pythonRoot.mkdirs()
        for (name in STRUCTURAL_DIRS) {
            val dir = File(pythonRoot, name)
            if (!dir.exists()) dir.mkdirs()
        }
    }

    fun ensureStarted(): Boolean {
        if (started && Python.isStarted()) return true
        return synchronized(initLock) {
            if (started && Python.isStarted()) return@synchronized true
            try {
                ensureDirs()
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(appContext))
                }
                val py = Python.getInstance()
                val sysPath = py.getModule("sys")["path"]
                if (sysPath != null) {
                    prependIfMissing(sysPath, packagesDir.path)
                    prependIfMissing(sysPath, tasksDir.path)
                    prependIfMissing(sysPath, pythonRoot.path)
                }
                started = true
                LogBuffer.log("Python", "started (root=$ROOT_DIR_NAME)")
                true
            } catch (e: Throwable) {
                LogBuffer.logError("Python", "startup failed", e)
                false
            }
        }
    }

    /**
     * Imports `sdk` (preferring editable `filesDir/python/sdk/` if present) and calls
     * `sdk.init(hostBridge, rootDir)`. Falls back to APK-bundled `sdk/` if custom edits fail.
     */
    fun bootstrapSdk(hostBridge: HostBridge): Boolean {
        if (!ensureStarted()) return false
        return synchronized(initLock) {
            if (sdkReady) return@synchronized true
            val py = Python.getInstance()
            val hasCustomSdk = File(sdkDir, "__init__.py").isFile
            try {
                initSdkModule(py, hostBridge)
                usingFallbackSdk = false
                sdkReady = true
                LogBuffer.log("Python", "sdk ready (custom=$hasCustomSdk)")
                true
            } catch (e: Throwable) {
                if (!hasCustomSdk) {
                    LogBuffer.logError("Python", "bundled sdk init failed", e)
                    return@synchronized false
                }
                LogBuffer.logError("Python", "custom sdk failed; falling back to bundled sdk", e)
                try {
                    removeSysPath(py, pythonRoot.path)
                    clearSdkFromSysModules(py)
                    initSdkModule(py, hostBridge)
                    usingFallbackSdk = true
                    sdkReady = true
                    LogBuffer.log("Python", "sdk ready (fallback=bundled)")
                    true
                } catch (fallbackErr: Throwable) {
                    LogBuffer.logError("Python", "bundled sdk fallback failed", fallbackErr)
                    false
                }
            }
        }
    }

    fun reloadAll(globalPrefix: String): String? = callSdk("sdk.loader", "reload_all", globalPrefix)

    fun reloadScope(scope: String, globalPrefix: String): String? =
        callSdk("sdk.loader", "reload_scope", scope, globalPrefix)

    fun readMeta(filePath: String): String? = callSdk("sdk.loader", "read_meta_json", filePath)

    fun dispatchCommand(cmdId: String, ctxJson: String): String? =
        callSdk("sdk.dispatcher", "dispatch_command", cmdId, ctxJson)

    fun dispatchEvent(packageName: String, eventName: String, payloadJson: String): String? =
        callSdk("sdk.dispatcher", "dispatch_event", packageName, eventName, payloadJson)

    fun dispatchNotificationCallback(notifId: Int, eventKind: String, actionId: String = ""): String? =
        callSdk("sdk.notifications", "dispatch_callback", notifId, eventKind, actionId)

    fun dispatchOverlayCallback(overlayId: String, eventKind: String, actionId: String = ""): String? =
        callSdk("sdk.overlay", "dispatch_callback", overlayId, eventKind, actionId)

    fun runTask(jobId: String, taskId: String, argsJson: String = "[]", kwargsJson: String = "{}"): String? =
        callSdk("sdk.loader", "run_task", jobId, taskId, argsJson, kwargsJson)

    fun callAdapter(packageName: String, func: String, vararg args: Any?): String? =
        callSdk("sdk.loader", "call_adapter", packageName, func, *args)

    fun previewReqs(reqs: List<String>): String? =
        callSdk("sdk.deps", "preview_reqs_json", org.json.JSONArray(reqs).toString())

    fun installReqs(reqs: List<String>): String? =
        callSdk("sdk.deps", "install_reqs_json", org.json.JSONArray(reqs).toString(), packagesDir.path)

    fun listInstalledPackages(): List<InstalledPackage> = PythonPackages.listInstalled(packagesDir)

    fun deletePackages(targets: List<InstalledPackage>): Int = PythonPackages.delete(packagesDir, targets)

    fun callSdk(moduleName: String, funcName: String, vararg args: Any?): String? {
        if (!ensureStarted()) return null
        return try {
            val module = Python.getInstance().getModule(moduleName)
            module.callAttr(funcName, *args)?.toString()
        } catch (e: PyException) {
            val pyType = e.message?.substringBefore(':')?.trim()?.take(48).orEmpty()
            val detail = if (pyType.isNotEmpty()) "${e.javaClass.simpleName}:$pyType" else e.javaClass.simpleName
            LogBuffer.log("Python", "call $moduleName.$funcName failed ($detail)")
            null
        } catch (e: Throwable) {
            LogBuffer.logError("Python", "call $moduleName.$funcName error", e)
            null
        }
    }

    fun evalRepl(code: String): Pair<Boolean, String> {
        if (!ensureStarted()) return false to "Python runtime failed to start"
        return synchronized(replLock) {
            try {
                val py = Python.getInstance()
                val env = replGlobals ?: py.builtins.callAttr("dict").also { dict ->
                    if (sdkReady) {
                        try {
                            dict.callAttr("__setitem__", "sdk", py.getModule("sdk"))
                        } catch (_: Throwable) {
                        }
                    }
                    replGlobals = dict
                }
                val driverNs = py.builtins.callAttr("dict")
                driverNs.callAttr("__setitem__", "_code", code)
                driverNs.callAttr("__setitem__", "_env", env)
                py.builtins.callAttr("exec", REPL_DRIVER, driverNs)
                val ok = driverNs.callAttr("get", "_ok")?.toBoolean() ?: false
                val text = driverNs.callAttr("get", "_text")?.toString() ?: "None"
                ok to text
            } catch (e: Throwable) {
                false to (e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun collectGarbage() {
        if (!isStarted()) return
        try {
            Python.getInstance().getModule("gc").callAttr("collect")
        } catch (_: Throwable) {
        }
    }

    private fun initSdkModule(py: Python, hostBridge: HostBridge) {
        val sdk = py.getModule("sdk")
        sdk.callAttr("init", hostBridge, pythonRoot.path)
    }

    private fun prependIfMissing(sysPath: PyObject, dirPath: String) {
        val count = sysPath.callAttr("count", dirPath)?.toInt() ?: 0
        if (count == 0) {
            sysPath.callAttr("insert", 0, dirPath)
        }
    }

    private fun removeSysPath(py: Python, dirPath: String) {
        val sysPath = py.getModule("sys")["path"] ?: return
        while ((sysPath.callAttr("count", dirPath)?.toInt() ?: 0) > 0) {
            sysPath.callAttr("remove", dirPath)
        }
    }

    private fun clearSdkFromSysModules(py: Python) {
        val modules = py.getModule("sys")["modules"] ?: return
        val keys = py.builtins.callAttr("list", modules.callAttr("keys"))?.asList().orEmpty()
        for (item in keys) {
            val name = item.toString()
            if (name == "sdk" || name.startsWith("sdk.")) {
                modules.callAttr("pop", name, null)
            }
        }
    }
}
