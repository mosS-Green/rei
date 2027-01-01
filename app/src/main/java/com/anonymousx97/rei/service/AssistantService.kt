package com.anonymousx97.rei.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.CommandManager
import com.anonymousx97.rei.manager.DumpBuffer
import com.anonymousx97.rei.manager.LogBuffer
import com.anonymousx97.rei.manager.RamPolicy
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.manager.StatsManager
import com.anonymousx97.rei.module.ModuleOverridesStore
import com.anonymousx97.rei.module.ModuleRuntime
import com.anonymousx97.rei.service.assistant.GestureDispatcher
import com.anonymousx97.rei.service.assistant.ImeMediaCommiter
import com.anonymousx97.rei.service.assistant.NodeInputHelper
import com.anonymousx97.rei.service.assistant.PromptAnchorResolver
import com.anonymousx97.rei.service.assistant.ScreenshotCapture
import com.anonymousx97.rei.service.assistant.TaskEventBridge
import com.anonymousx97.rei.service.assistant.TextEditor
import com.anonymousx97.rei.service.assistant.buildPythonSessionActions
import com.anonymousx97.rei.service.assistant.safeRecycle
import com.anonymousx97.rei.service.assistant.session.ModuleCommandRunner
import com.anonymousx97.rei.service.assistant.session.SessionComposerOps
import com.anonymousx97.rei.service.assistant.session.SessionContextOps
import com.anonymousx97.rei.service.assistant.session.SessionInsertOps
import com.anonymousx97.rei.service.assistant.session.SessionSendOps
import com.anonymousx97.rei.session.AppAdapterHost
import com.anonymousx97.rei.session.SessionManager
import com.anonymousx97.rei.session.SessionNotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class AssistantService : AccessibilityService() {

    private companion object {
        const val TAG = "ReiService"
        const val TRIGGER_REFRESH_INTERVAL_MS = 5_000L
        const val PROCESSING_WATCHDOG_MS = 120_000L
        const val FOCUS_FALLBACK_MIN_INTERVAL_MS = 300L
        const val CONTENT_CHANGED_THROTTLE_MS = 250L
        const val MODULE_DEBOUNCE_MS = 300L
    }

    private lateinit var appRef: ReiApp
    private lateinit var commandManager: CommandManager
    private lateinit var statsManager: StatsManager
    private lateinit var securityGuard: SecurityGuard
    private lateinit var moduleRuntime: ModuleRuntime
    private lateinit var sessionManager: SessionManager
    private lateinit var appAdapterHost: AppAdapterHost
    private lateinit var sessionCtx: SessionContextOps
    private lateinit var insertOps: SessionInsertOps
    private lateinit var sendOps: SessionSendOps
    private lateinit var composerOps: SessionComposerOps
    private lateinit var commandRunner: ModuleCommandRunner

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(
        serviceJob + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            Log.w(TAG, "uncaught exception in service scope", e)
        }
    )
    private val handler = Handler(Looper.getMainLooper())
    private val isProcessing = AtomicBoolean(false)
    private val uiWriteMutex = Mutex()
    private val activeSessionJobs = ConcurrentHashMap<String, Job>()

    @Volatile
    private var triggerLastChars = setOf<Char>()
    @Volatile
    private var cachedPrefix = CommandManager.DEFAULT_PREFIX
    @Volatile
    private var currentJob: Job? = null
    @Volatile
    private var lastModuleTriggerKey: String? = null
    @Volatile
    private var lastModuleTriggerAt = 0L
    @Volatile
    private var lastFocusFallbackAt = 0L
    @Volatile
    private var lastContentChangedAt = 0L
    @Volatile
    private var lastWasPaused = false
    @Volatile
    private var serviceEventsReady = false
    @Volatile
    private var isDestroyed = false

    @Volatile
    private var lastTriggerRefresh = 0L
    private var watchdogRunnable: Runnable? = null
    private var processingResetRunnable: Runnable? = null
    private var overlayBoundsCheckRunnable: Runnable? = null
    private var lastConfigOrientation: Int = Configuration.ORIENTATION_UNDEFINED
    private var lastConfigWidthDp: Int = 0
    private var lastConfigHeightDp: Int = 0

    private val overlayToast by lazy { OverlayToast(this@AssistantService, handler) }
    private val contextOverlay by lazy { ContextOverlay(this@AssistantService, handler) }
    private val promptOverlay by lazy { PromptOverlay(this@AssistantService, handler) }
    private val floatingPillOverlay by lazy { FloatingPillOverlay(this@AssistantService, handler) }
    private val pluginOverlay by lazy {
        PluginOverlay(
            context = this@AssistantService,
            handler = handler,
            memStore = appRef.memStore,
            onAction = { overlayId, eventKind, actionId ->
                if (!isDestroyed && ::appRef.isInitialized) {
                    appRef.backendExecutor.execute {
                        if (!isDestroyed) {
                            appRef.pythonHost.dispatchOverlayCallback(overlayId, eventKind, actionId)
                        }
                    }
                }
            }
        )
    }

    private val nodeHelper by lazy {
        NodeInputHelper(
            service = this,
            isModulePackageAllowed = { modId, pkg ->
                ::moduleRuntime.isInitialized && moduleRuntime.isModulePackageAllowed(modId, pkg)
            }
        )
    }

    private val textEditor by lazy {
        TextEditor(
            service = this,
            handler = handler,
            nodes = nodeHelper,
            isAllowedForNode = ::isAllowedForNode
        )
    }

    private val screenshotCapture by lazy {
        ScreenshotCapture(
            service = this,
            isDestroyed = { isDestroyed },
            appProvider = { if (::appRef.isInitialized) appRef else null },
            securityGuardProvider = { if (::securityGuard.isInitialized) securityGuard else null },
            moduleRuntimeProvider = { if (::moduleRuntime.isInitialized) moduleRuntime else null },
            sessionManagerProvider = { if (::sessionManager.isInitialized) sessionManager else null }
        )
    }

    private val imeCommiter by lazy {
        ImeMediaCommiter(
            service = this,
            handler = handler,
            appProvider = { if (::appRef.isInitialized) appRef else null },
            isDestroyed = { isDestroyed }
        )
    }

    private val taskEventBridge by lazy {
        TaskEventBridge(
            service = this,
            handler = handler,
            appProvider = { if (::appRef.isInitialized) appRef else null },
            isDestroyed = { isDestroyed },
            isReady = { serviceEventsReady },
            onScreenOff = {
                handler.post {
                    contextOverlay.dismiss()
                    promptOverlay.dismiss()
                    floatingPillOverlay.dismissAll()
                    pluginOverlay.dismissAll()
                }
                if (::sessionCtx.isInitialized) sessionCtx.cancelActiveInsertJobs()
                if (::appRef.isInitialized) {
                    appRef.backendExecutor.execute {
                        if (!isDestroyed) appRef.handleScreenLockCleanup()
                    }
                }
            }
        )
    }

    private val screenBridge = ScreenBridge(
        rootProvider = {
            if (isDestroyed || !::securityGuard.isInitialized || securityGuard.isPaused()) null
            else try { rootInActiveWindow?.let(::AccessibilitySnapshotNode) } catch (_: Exception) { null }
        },
        globalActionRunner = { actionId ->
            if (isDestroyed) false else try { performGlobalAction(actionId) } catch (_: Exception) { false }
        },
        isPaused = { isDestroyed || !::securityGuard.isInitialized || securityGuard.isPaused() },
        packageAllowed = { pkg -> !isDestroyed && ::securityGuard.isInitialized && securityGuard.isAllowed(pkg) },
        activeWindowAllowed = ::isActiveWindowAllowed,
        gestureAllowed = { isGestureAllowed() },
        gestureRunner = ::dispatchGestureCompat
    )

    private val serviceBridgeBackend = object : ServiceBridgeBackend {
        override fun provideRoot(): SnapshotNode? =
            if (isDestroyed || !::securityGuard.isInitialized || securityGuard.isPaused()) null
            else try { rootInActiveWindow?.let(::AccessibilitySnapshotNode) } catch (_: Exception) { null }

        override fun runGlobalAction(actionId: Int): Boolean =
            if (isDestroyed) false else try { performGlobalAction(actionId) } catch (_: Exception) { false }

        override fun isActiveWindowAllowed(expectedPackage: String?): Boolean =
            this@AssistantService.isActiveWindowAllowed(expectedPackage)

        override fun isGestureAllowed(): Boolean = this@AssistantService.isGestureAllowed()

        override fun runGesture(spec: GestureSpec, shouldAbort: () -> Boolean): Boolean =
            dispatchGestureCompat(spec, shouldAbort)

        override fun dumpCurrentScreen(): Pair<Boolean, Int> {
            if (isDestroyed || !::securityGuard.isInitialized || securityGuard.isPaused()) return false to 0
            val snap = screenBridge.snapshot(SnapshotOptions()) ?: return false to 0
            DumpBuffer.appendSnapshot(snap)
            LogBuffer.log("Dump", "captured pkg=${snap.packageName.orEmpty()} count=${snap.count} truncated=${snap.truncated}")
            return true to snap.count
        }

        override fun requestNotificationDump(): Boolean {
            if (isDestroyed || !::securityGuard.isInitialized || securityGuard.isPaused()) return false
            serviceScope.launch {
                if (::sessionCtx.isInitialized) sessionCtx.dismissNotificationShadeAndWait()
                delay(SessionContextOps.SHADE_DISMISS_INITIAL_DELAY_MS)
                val (ok, count) = dumpCurrentScreen()
                showToast(
                    if (ok) getString(R.string.toast_dump_saved, count)
                    else getString(R.string.toast_dump_failed)
                )
            }
            return true
        }

        override fun captureScreenshotToMem(
            bounds: SnapshotBounds?,
            moduleId: String?,
            maxModuleBytes: Long?,
            quality: Int
        ): ScreenshotCaptureResult =
            screenshotCapture.captureToMem(bounds, moduleId, maxModuleBytes, quality)
    }

    private val sessionInsertHandler: (String) -> Boolean = { sessionId ->
        ::insertOps.isInitialized && insertOps.handleSessionInsert(sessionId)
    }

    private val sessionSendHandler: (String) -> Boolean = { sessionId ->
        ::sendOps.isInitialized && sendOps.handleSessionSend(sessionId)
    }

    // Strong field reference: SharedPreferences holds listeners in a WeakHashMap.
    private val securityPrefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == SecurityGuard.PREF_GLOBAL_PAUSED ||
                key == SecurityGuard.PREF_TASKS_PAUSED ||
                key == SecurityGuard.PREF_ALLOWED_APPS ||
                key == RamPolicy.PREF_CLEAR_ON_LOCK ||
                key == CommandManager.PREF_TRIGGER_PREFIX ||
                key == CommandManager.PREF_TRIGGER_PREFIXES ||
                securityGuard.isBuiltInPolicyKey(key)
            ) {
                handler.post {
                    if (isDestroyed || !::securityGuard.isInitialized) return@post
                    when {
                        key == SecurityGuard.PREF_GLOBAL_PAUSED -> {
                            val nowPaused = securityGuard.isPaused()
                            if (nowPaused) {
                                pauseActiveWork()
                            } else if (lastWasPaused && ::appRef.isInitialized) {
                                appRef.taskScheduler.dispatchEvent("global_resume")
                            }
                            lastWasPaused = nowPaused
                            syncTaskListenersAsync()
                        }
                        key == SecurityGuard.PREF_TASKS_PAUSED || key == RamPolicy.PREF_CLEAR_ON_LOCK ->
                            syncTaskListenersAsync()
                        key == CommandManager.PREF_TRIGGER_PREFIX || key == CommandManager.PREF_TRIGGER_PREFIXES -> {
                            if (::commandManager.isInitialized) {
                                serviceScope.launch(Dispatchers.IO) {
                                    val prefixes = commandManager.getTriggerPrefixes()
                                    commandManager.warmCache()
                                    cachedPrefix = prefixes.first()
                                    if (::moduleRuntime.isInitialized) {
                                        moduleRuntime.updateGlobalPrefixes(prefixes, refreshCacheNow = false)
                                        moduleRuntime.refreshCache(prefixes.first())
                                    }
                                    handler.post { if (!isDestroyed && ::commandManager.isInitialized) updateTriggers() }
                                }
                            }
                        }
                        key == CommandManager.PREF_CLOSING_TRIGGER -> {
                            if (::commandManager.isInitialized) {
                                serviceScope.launch(Dispatchers.IO) {
                                    val closing = commandManager.getClosingTrigger()
                                    commandManager.warmCache()
                                    if (::moduleRuntime.isInitialized) {
                                        moduleRuntime.updateGlobalClosingTrigger(closing, refreshCacheNow = false)
                                    }
                                    handler.post { if (!isDestroyed && ::commandManager.isInitialized) updateTriggers() }
                                }
                            }
                        }
                        securityGuard.isBuiltInPolicyKey(key) -> {
                            if (::moduleRuntime.isInitialized) {
                                serviceScope.launch {
                                    val prefixes = commandManager.getTriggerPrefixes()
                                    val closing = commandManager.getClosingTrigger()
                                    commandManager.warmCache()
                                    moduleRuntime.reloadAll(prefixes, closing)
                                    handler.post { if (!isDestroyed && ::commandManager.isInitialized) updateTriggers() }
                                }
                            }
                        }
                        key == SecurityGuard.PREF_ALLOWED_APPS -> clearScreenBridgeAsync()
                    }
                }
            }
        }

    private val modulePrefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ModuleOverridesStore.PREF_REVISION) {
                handler.post {
                    if (!isDestroyed && ::commandManager.isInitialized) updateTriggers()
                }
            }
        }

    override fun onServiceConnected() {
        super.onServiceConnected()
        try {
            val app = applicationContext as ReiApp
            appRef = app
            securityGuard = app.securityGuard
            moduleRuntime = app.moduleRuntime
            sessionManager = app.sessionManager
            appAdapterHost = AppAdapterHost(
                pythonHost = app.pythonHost,
                isHostBlocked = { isDestroyed || !::securityGuard.isInitialized || securityGuard.isPaused() }
            )
            commandManager = CommandManager(applicationContext)
            statsManager = StatsManager(applicationContext)

            sessionCtx = SessionContextOps(
                service = this,
                app = app,
                securityGuard = securityGuard,
                moduleRuntime = moduleRuntime,
                sessionManager = sessionManager,
                appAdapterHost = appAdapterHost,
                statsManager = statsManager,
                screenBridge = app.serviceBridge.screenBridge,
                handler = handler,
                serviceScope = serviceScope,
                uiWriteMutex = uiWriteMutex,
                activeSessionJobs = activeSessionJobs,
                nodes = nodeHelper,
                editor = textEditor,
                contextOverlay = contextOverlay,
                promptOverlay = promptOverlay,
                floatingPillOverlay = floatingPillOverlay,
                isDestroyed = { isDestroyed },
                showToast = ::showToast,
                performHapticFeedback = ::performHapticFeedback,
                onUpdateTriggers = ::updateTriggers
            )
            insertOps = SessionInsertOps(sessionCtx)
            sendOps = SessionSendOps(sessionCtx, insertOps)
            composerOps = SessionComposerOps(sessionCtx, insertOps)
            commandRunner = ModuleCommandRunner(sessionCtx, insertOps, ::isAllowedForNode)

            securityGuard.registerListener(securityPrefsListener)
            moduleRuntime.overrides.registerRuntimeListener(modulePrefsListener)
            app.setSessionBridgeActions(
                buildPythonSessionActions(sessionCtx, insertOps, sendOps, composerOps, screenshotCapture, overlayToast, imeCommiter, pluginOverlay)
            )
            imeCommiter.attachRecoveryHook()
            imeCommiter.recoverPendingImeIfAny()
            promptOverlay.setReanchorCallback { pkg, deliver ->
                if (isDestroyed || !::appRef.isInitialized) return@setReanchorCallback
                try {
                    appRef.backendExecutor.execute {
                        if (isDestroyed) return@execute
                        taskEventBridge.warmImePackageCache()
                        val fresh = PromptAnchorResolver.resolve(this, screenBridge, null, pkg)
                        deliver(fresh)
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                }
            }
            app.backendExecutor.execute { if (!isDestroyed) taskEventBridge.warmImePackageCache() }
            sessionManager.attachInsertHandler(sessionInsertHandler)
            sessionManager.attachSendHandler(sessionSendHandler)
            app.serviceBridge.attach(serviceBridgeBackend)
            app.taskScheduler.onIndexChanged = { syncTaskListenersAsync() }
            lastWasPaused = securityGuard.isPaused()
            serviceScope.launch(app.backendDispatcher) {
                SessionNotificationHelper.ensureChannel(applicationContext)
                if (app.isDumpHelperNotifEnabled()) {
                    SessionNotificationHelper.showDumpHelper(applicationContext)
                }
                val sync = moduleRuntime.store.syncDefaultsOnAppUpdate()
                if (sync.updated.isNotEmpty()) {
                    LogBuffer.log("Modules", "synced ${sync.updated.size} bundled file(s): ${sync.updated.joinToString(",")}")
                }
                if (sync.diverged.isNotEmpty()) {
                    // Log only; never spawn TYPE_ACCESSIBILITY_OVERLAY during activity launch/reconnect.
                    LogBuffer.log("Modules", "diverged local edits kept (${sync.diverged.size}): ${sync.diverged.joinToString(",")}")
                }
                app.pythonHost.bootstrapSdk(app.hostBridge)
                val prefixes = commandManager.getTriggerPrefixes()
                val closing = commandManager.getClosingTrigger()
                commandManager.warmCache()
                cachedPrefix = prefixes.first()
                moduleRuntime.reloadAll(prefixes, closing)
                app.taskScheduler.warmIndex()
                if (!isDestroyed) {
                    serviceEventsReady = true
                    app.isRuntimeReady = true
                    taskEventBridge.syncRegistrations()
                    handler.post { if (!isDestroyed && ::commandManager.isInitialized) updateTriggers() }
                }
            }
            LogBuffer.log(
                "Service",
                "connected (api=${Build.VERSION.SDK_INT}, abis=${Build.SUPPORTED_ABIS.joinToString(",")}, paused=${securityGuard.isPaused()}, allowedApps=${securityGuard.getAllowedApps().size})"
            )
        } catch (e: Exception) {
            LogBuffer.logError("Service", "onServiceConnected failed", e)
            Log.w(TAG, "onServiceConnected failed; service will stay inert until re-enabled", e)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            handleAccessibilityEvent(event)
        } catch (e: Exception) {
            Log.w(TAG, "dropping accessibility event", e)
            try { event?.source?.safeRecycle() } catch (_: Exception) {}
        }
    }

    private fun handleAccessibilityEvent(event: AccessibilityEvent?) {
        // Early return while booting/updating so nothing stalls Accessibility during reconnect.
        if (isDestroyed || !serviceEventsReady || event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val evPkg = event.packageName?.toString()
                if (promptOverlay.isActive()) {
                    promptOverlay.handleWindowPackageChange(
                        eventPkg = evPkg,
                        ownPkg = packageName,
                        cachedImePkg = taskEventBridge.peekCachedImePackage()
                    )
                    if (promptOverlay.isActive() && evPkg != null && evPkg == promptOverlay.activeTargetPackage()) {
                        scheduleOverlayBoundsCheck(evPkg)
                    }
                }
                val hasTrans = ::appRef.isInitialized && appRef.taskScheduler.hasAppTransitionJobs()
                val hasLive = ::sessionManager.isInitialized && sessionManager.hasAnyLiveState()
                val hasWin = ::moduleRuntime.isInitialized && moduleRuntime.hasAnyWindowChangedListeners()
                if (!hasTrans && !hasLive && !hasWin) return
                if (hasTrans) taskEventBridge.handleForegroundTransition(evPkg)
                if (hasLive) sessionManager.onActivePackageChanged(evPkg)
                if (evPkg != null && hasWin && ::securityGuard.isInitialized &&
                    securityGuard.isAllowed(evPkg) && !securityGuard.isCommandsBlocked() &&
                    moduleRuntime.hasEventListeners(evPkg, "window_changed")
                ) {
                    val payload = JSONObject().put("package", evPkg).toString()
                    serviceScope.launch { moduleRuntime.dispatchEvent(evPkg, "window_changed", payload) }
                }
                return
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (!::securityGuard.isInitialized || !securityGuard.isAllowed(event.packageName)) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastContentChangedAt < CONTENT_CHANGED_THROTTLE_MS) return
                lastContentChangedAt = now
                val evPkg = event.packageName?.toString() ?: return
                if (promptOverlay.isActive() && evPkg == promptOverlay.activeTargetPackage()) {
                    promptOverlay.requestReanchor()
                }
                if (::sessionCtx.isInitialized && sessionManager.liveStatesForPackage(evPkg).isNotEmpty()) {
                    sessionCtx.scheduleLiveContextRefresh(evPkg)
                }
                if (::moduleRuntime.isInitialized && moduleRuntime.hasEventListeners(evPkg, "screen_changed")) {
                    val payload = JSONObject().put("package", evPkg).toString()
                    serviceScope.launch { moduleRuntime.dispatchEvent(evPkg, "screen_changed", payload) }
                }
                return
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> Unit
            else -> return
        }
        if (!::securityGuard.isInitialized || !::commandManager.isInitialized) return
        if (!securityGuard.canHandleTextEvent(event.packageName)) return

        val source = event.source
        if (source == null) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastFocusFallbackAt < FOCUS_FALLBACK_MIN_INTERVAL_MS) return
            lastFocusFallbackAt = now
            // Never run rootInActiveWindow + recursive tree walk on the main thread.
            serviceScope.launch(Dispatchers.IO) {
                val found = nodeHelper.findFocusedEditableSource() ?: return@launch
                if (isDestroyed || !serviceEventsReady) {
                    found.safeRecycle()
                    return@launch
                }
                processTextSource(null, found)
            }
            return
        }
        processTextSource(event, source)
    }

    private fun processTextSource(event: AccessibilityEvent?, source: AccessibilityNodeInfo) {
        if (source.isPassword || !securityGuard.canHandleTextEvent(source.packageName)) {
            source.safeRecycle()
            return
        }
        val text = source.text?.toString() ?: run {
            source.safeRecycle()
            return
        }
        if (isProcessing.get()) {
            source.safeRecycle()
            return
        }
        if (text.isEmpty()) {
            textEditor.clearEchoOnEmpty(source)
            source.safeRecycle()
            return
        }
        if (textEditor.shouldSkipEcho(text)) {
            source.safeRecycle()
            return
        }
        if (System.currentTimeMillis() - lastTriggerRefresh > TRIGGER_REFRESH_INTERVAL_MS) updateTriggers()

        val lastChar = text[text.length - 1]
        val hasNonSuffixDynamic = ::moduleRuntime.isInitialized && moduleRuntime.hasNonSuffixDynamicTriggers()
        if (!triggerLastChars.contains(lastChar) && !hasNonSuffixDynamic) {
            source.safeRecycle()
            return
        }

        val sourcePkg = source.packageName?.toString()
        val moduleMatch = if (::moduleRuntime.isInitialized) {
            moduleRuntime.findCommand(text, sourcePkg, cachedPrefix)
        } else null
        if (moduleMatch == null || sourcePkg == null || !::commandRunner.isInitialized) {
            source.safeRecycle()
            return
        }
        val originSourceId = nodeHelper.sourceId(source)
        val originWindowId = try { source.windowId } catch (_: Exception) { -1 }
        val triggerKey = "$originSourceId:${moduleMatch.trigger}"
        val nowElapsed = SystemClock.elapsedRealtime()
        if (triggerKey == lastModuleTriggerKey && nowElapsed - lastModuleTriggerAt < MODULE_DEBOUNCE_MS) {
            source.safeRecycle()
            return
        }
        lastModuleTriggerKey = triggerKey
        lastModuleTriggerAt = nowElapsed
        if (moduleMatch.span != null) {
            commandRunner.handleDynamicModuleCommand(text, moduleMatch, sourcePkg, originWindowId, originSourceId, source)
        } else {
            source.safeRecycle()
            val precedingText = text.substring(0, text.length - moduleMatch.trigger.length)
            commandRunner.handleModuleCommand(precedingText, moduleMatch, sourcePkg, originWindowId, originSourceId)
        }
    }

    private fun updateTriggers() {
        cachedPrefix = commandManager.peekTriggerPrefix()
        val chars = mutableSetOf<Char>()
        if (::moduleRuntime.isInitialized) chars.addAll(moduleRuntime.getActiveTriggerLastChars(cachedPrefix))
        triggerLastChars = chars
        lastTriggerRefresh = System.currentTimeMillis()
    }

    private fun syncTaskListenersAsync() {
        if (!::appRef.isInitialized) return
        appRef.backendExecutor.execute {
            if (!isDestroyed) taskEventBridge.syncRegistrations()
        }
    }

    private fun startWatchdog() {
        watchdogRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            if (isProcessing.get()) {
                currentJob?.cancel()
                isProcessing.set(false)
            }
        }
        watchdogRunnable = r
        handler.postDelayed(r, PROCESSING_WATCHDOG_MS)
    }

    private fun cancelWatchdog() {
        watchdogRunnable?.let { handler.removeCallbacks(it) }
        watchdogRunnable = null
    }

    private fun cancelPendingProcessingReset() {
        processingResetRunnable?.let { handler.removeCallbacks(it) }
        processingResetRunnable = null
    }

    private fun scheduleProcessingReset() {
        cancelPendingProcessingReset()
        val r = Runnable { isProcessing.set(false) }
        processingResetRunnable = r
        if (!handler.postDelayed(r, 500)) isProcessing.set(false)
    }

    private suspend fun showToast(msg: String) = withContext(Dispatchers.Main) { overlayToast.show(msg) }

    @Suppress("DEPRECATION")
    private fun performHapticFeedback(feedbackType: Int) {
        handler.post {
            try {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                } else {
                    getSystemService(VIBRATOR_SERVICE) as Vibrator
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    when (feedbackType) {
                        HapticFeedbackConstants.CONFIRM -> vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
                        HapticFeedbackConstants.REJECT -> vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
                    }
                } else {
                    vibrator.vibrate(50)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun clearScreenBridgeAsync() {
        if (::appRef.isInitialized) appRef.backendExecutor.execute { screenBridge.clear() }
        else screenBridge.clear()
    }

    private fun pauseActiveWork() {
        imeCommiter.forceRevertIfActive()
        textEditor.flushPendingClipRestore(if (::appRef.isInitialized) appRef.backendExecutor else null)
        taskEventBridge.cancelPendingWork()
        if (::sessionCtx.isInitialized) sessionCtx.cancelTimers()
        cancelWatchdog()
        cancelPendingProcessingReset()
        isProcessing.set(false)
        currentJob?.cancel()
        currentJob = null
        activeSessionJobs.values.forEach { it.cancel() }
        activeSessionJobs.clear()
        serviceJob.cancelChildren()
        textEditor.resetVerificationState()
        nodeHelper.clearHints()
        clearScreenBridgeAsync()
        if (::appAdapterHost.isInitialized) appAdapterHost.close()
        contextOverlay.dismiss()
        promptOverlay.dismiss()
        floatingPillOverlay.dismissAll()
        pluginOverlay.dismissAll()
    }

    override fun onInterrupt() {
        pauseActiveWork()
        handler.removeCallbacksAndMessages(null)
        contextOverlay.dismiss()
        promptOverlay.dismiss()
        floatingPillOverlay.dismissAll()
        pluginOverlay.dismissAll()
        overlayToast.dismiss()
    }

    private fun isCommandAllowed(builtInId: String?, targetPackage: CharSequence?): Boolean =
        if (builtInId != null) securityGuard.isBuiltInAllowed(builtInId, targetPackage)
        else securityGuard.isAllowed(targetPackage)

    private fun isAllowedForNode(
        node: AccessibilityNodeInfo,
        builtInId: String? = null,
        moduleId: String? = null
    ): Boolean = !isDestroyed && ::securityGuard.isInitialized && !node.isPassword &&
        if (moduleId != null) ::moduleRuntime.isInitialized && moduleRuntime.isModulePackageAllowed(moduleId, node.packageName?.toString())
        else isCommandAllowed(builtInId, node.packageName)

    private fun isActiveWindowAllowed(expectedPackage: String? = null, moduleId: String? = null): Boolean {
        if (isDestroyed || !::securityGuard.isInitialized || securityGuard.isPaused()) return false
        val root = try { rootInActiveWindow } catch (_: Exception) { return false } ?: return false
        return try {
            val activePkg = root.packageName?.toString()
            val allowed = if (moduleId != null) ::moduleRuntime.isInitialized && moduleRuntime.isModulePackageAllowed(moduleId, activePkg)
            else securityGuard.isAllowed(activePkg)
            allowed && (expectedPackage == null || activePkg == expectedPackage)
        } catch (_: Exception) {
            false
        } finally {
            root.safeRecycle()
        }
    }

    private fun isGestureAllowed(moduleId: String? = null): Boolean {
        if (isDestroyed || !::securityGuard.isInitialized || Build.VERSION.SDK_INT < Build.VERSION_CODES.N || securityGuard.isPaused()) return false
        val root = try { rootInActiveWindow } catch (_: Exception) { return false } ?: return false
        var focused: AccessibilityNodeInfo? = null
        return try {
            val allowed = if (moduleId != null) ::moduleRuntime.isInitialized && moduleRuntime.isModulePackageAllowed(moduleId, root.packageName?.toString())
            else securityGuard.isAllowed(root.packageName)
            if (!allowed || root.isPassword) return false
            focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            focused?.isPassword != true
        } catch (_: Exception) {
            false
        } finally {
            if (focused != null && focused !== root) focused.safeRecycle()
            root.safeRecycle()
        }
    }

    private fun dispatchGestureCompat(spec: GestureSpec, shouldAbort: () -> Boolean): Boolean =
        GestureDispatcher.dispatch(this, handler, spec, isDestroyed = { isDestroyed }, shouldAbort = shouldAbort)

    override fun onUnbind(intent: Intent?): Boolean {
        serviceEventsReady = false
        if (::appRef.isInitialized) appRef.isRuntimeReady = false
        imeCommiter.forceRevertIfActive()
        taskEventBridge.unregister()
        pauseActiveWork()
        overlayToast.dismiss()
        return super.onUnbind(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val rotated = lastConfigOrientation != Configuration.ORIENTATION_UNDEFINED &&
            newConfig.orientation != lastConfigOrientation
        val sizeChanged = lastConfigOrientation != Configuration.ORIENTATION_UNDEFINED && (
            newConfig.screenWidthDp != lastConfigWidthDp ||
                newConfig.screenHeightDp != lastConfigHeightDp
            )
        lastConfigOrientation = newConfig.orientation
        lastConfigWidthDp = newConfig.screenWidthDp
        lastConfigHeightDp = newConfig.screenHeightDp
        if (promptOverlay.isActive()) {
            // Only dismiss on real orientation rotation; keyboard/height resizes re-anchor instead.
            if (rotated) promptOverlay.dismiss() else if (sizeChanged) promptOverlay.requestReanchor()
        }
    }

    private fun scheduleOverlayBoundsCheck(pkg: String) {
        val oldWin = promptOverlay.activeWindow() ?: return
        if (!::appRef.isInitialized) return
        overlayBoundsCheckRunnable?.let { handler.removeCallbacks(it) }
        val thresholdPx = dp(PromptStyle.WINDOW_CHANGE_THRESHOLD_DP)
        val r = Runnable {
            if (isDestroyed || !promptOverlay.isActive()) return@Runnable
            try {
                appRef.backendExecutor.execute {
                    if (isDestroyed || !promptOverlay.isActive()) return@execute
                    val curWin = PromptAnchorResolver.readWindowBoundsForPackage(this, pkg)
                    if (PromptStyle.didWindowBoundsChangeSignificantly(oldWin, curWin, thresholdPx)) {
                        promptOverlay.dismiss()
                    } else if (curWin != null && curWin.bottom != oldWin.bottom) {
                        // Keyboard opened or closed: re-anchor cleanly above the composer instead of closing.
                        promptOverlay.requestReanchor()
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
            }
        }
        overlayBoundsCheckRunnable = r
        handler.postDelayed(r, 200L)
    }

    override fun onDestroy() {
        isDestroyed = true
        serviceEventsReady = false
        if (::appRef.isInitialized) {
            appRef.isRuntimeReady = false
            appRef.taskScheduler.onIndexChanged = null
        }
        super.onDestroy()
        if (::securityGuard.isInitialized) securityGuard.unregisterListener(securityPrefsListener)
        if (::moduleRuntime.isInitialized) moduleRuntime.overrides.unregisterRuntimeListener(modulePrefsListener)
        if (::sessionManager.isInitialized) {
            sessionManager.detachInsertHandler(sessionInsertHandler)
            sessionManager.detachSendHandler(sessionSendHandler)
        }
        val bg = if (::appRef.isInitialized) appRef.backendExecutor else null
        if (::appRef.isInitialized) appRef.serviceBridge.detach(serviceBridgeBackend, bg)
        if (::sessionCtx.isInitialized) sessionCtx.cancelTimers()
        imeCommiter.forceRevertIfActive()
        imeCommiter.detachRecoveryHook()
        promptOverlay.setReanchorCallback(null)
        overlayBoundsCheckRunnable?.let { handler.removeCallbacks(it) }
        overlayBoundsCheckRunnable = null
        taskEventBridge.unregister()
        textEditor.flushPendingClipRestore(bg)
        isProcessing.set(false)
        activeSessionJobs.values.forEach { it.cancel() }
        activeSessionJobs.clear()
        textEditor.resetVerificationState()
        nodeHelper.clearHints()
        handler.removeCallbacksAndMessages(null)
        contextOverlay.dismiss()
        promptOverlay.dismiss()
        floatingPillOverlay.dismissAll()
        pluginOverlay.dismissAll()
        overlayToast.dismiss()
        serviceScope.cancel()
        if (::appRef.isInitialized) appRef.setSessionBridgeActions(null)
        clearScreenBridgeAsync()
        if (::appAdapterHost.isInitialized) appAdapterHost.close()
    }
}

internal fun formatUndoSourceId(packageName: CharSequence?, nodeHash: Int): String =
    "${packageName?.toString().orEmpty()}:$nodeHash"
