package com.anonymousx97.rei.ui

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.CommandManager
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.module.ConflictSource
import com.anonymousx97.rei.module.InstalledModule
import com.anonymousx97.rei.module.ModuleConflict
import com.anonymousx97.rei.module.ModuleInstallResult
import com.anonymousx97.rei.module.ModuleLimits
import com.anonymousx97.rei.module.ModuleOverride
import com.anonymousx97.rei.module.ModuleOverridesStore
import com.anonymousx97.rei.module.ModuleRuntime
import com.anonymousx97.rei.module.StoredAdapterRecord
import com.anonymousx97.rei.module.StoredModuleRecord
import com.anonymousx97.rei.module.buildAdapterTemplate
import com.anonymousx97.rei.module.buildModuleTemplate
import com.anonymousx97.rei.module.detectModuleConflicts
import com.anonymousx97.rei.ui.components.AppEntry
import com.anonymousx97.rei.ui.components.AppPickerDialog
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.ScreenTitle
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.components.SlateItemCard
import com.anonymousx97.rei.ui.components.SlateSearchField
import com.anonymousx97.rei.ui.components.SlateTextField
import com.anonymousx97.rei.ui.components.StatusPillChip
import com.anonymousx97.rei.ui.components.loadAppEntries
import com.anonymousx97.rei.ui.modules.LuaScriptEditorDialog
import com.anonymousx97.rei.ui.modules.ModuleEnvDialog
import com.anonymousx97.rei.ui.modules.ModuleOverrideDialog
import com.anonymousx97.rei.ui.modules.ScriptEditorState
import com.anonymousx97.rei.ui.modules.queryDisplayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModulesScreen(
    commandManager: CommandManager,
    securityGuard: SecurityGuard,
    moduleRuntime: ModuleRuntime
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val rhythm = LocalSlateRhythm.current

    var prefix by remember { mutableStateOf(commandManager.getTriggerPrefix()) }
    var modules by remember { mutableStateOf<List<InstalledModule>>(emptyList()) }
    var conflictsByModule by remember { mutableStateOf<Map<String, List<ModuleConflict>>>(emptyMap()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(securityGuard.isPaused()) }
    var commandsPaused by remember { mutableStateOf(securityGuard.isCommandsPaused()) }
    var allowedApps by remember { mutableStateOf(securityGuard.getAllowedApps()) }
    var showAllowlistDialog by remember { mutableStateOf(false) }
    var pickerApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var pickerLoading by remember { mutableStateOf(false) }

    LaunchedEffect(showAllowlistDialog) {
        if (showAllowlistDialog) {
            pickerLoading = true
            val current = securityGuard.getAllowedApps()
            allowedApps = current
            pickerApps = withContext(Dispatchers.IO) {
                loadAppEntries(context, current, allowedPool = null)
            }
            pickerLoading = false
        }
    }

    var editingModule by remember { mutableStateOf<InstalledModule?>(null) }
    var envModule by remember { mutableStateOf<InstalledModule?>(null) }
    var scriptEditorState by remember { mutableStateOf<ScriptEditorState?>(null) }
    var traceModule by remember { mutableStateOf<InstalledModule?>(null) }
    var deleteModule by remember { mutableStateOf<InstalledModule?>(null) }
    var resetModule by remember { mutableStateOf<InstalledModule?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showAdapters by rememberSaveable { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var adapters by remember { mutableStateOf<List<StoredAdapterRecord>>(emptyList()) }
    var showNewAdapterDialog by remember { mutableStateOf(false) }
    var resetAdapter by remember { mutableStateOf<StoredAdapterRecord?>(null) }
    var deleteAdapter by remember { mutableStateOf<StoredAdapterRecord?>(null) }

    LaunchedEffect(showAdapters) {
        if (!showAdapters && selectedTab == 2) selectedTab = 0
    }
    val safeSelectedTab = if (showAdapters) selectedTab.coerceIn(0, 2) else selectedTab.coerceIn(0, 1)

    val userModules = remember(modules) { modules.filter { !it.isBuiltin } }
    val builtinModules = remember(modules) { modules.filter { it.isBuiltin } }
    val activeTabModules = if (safeSelectedTab == 0) userModules else builtinModules

    val filteredAdapters = remember(adapters, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) adapters else adapters.filter { it.packageName.contains(q, ignoreCase = true) }
    }

    val filteredModules = remember(activeTabModules, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) activeTabModules
        else activeTabModules.filter { mod ->
            val eff = mod.effective
            eff.name.contains(q, ignoreCase = true) ||
                eff.id.contains(q, ignoreCase = true) ||
                eff.description.contains(q, ignoreCase = true) ||
                eff.commands.any { it.contains(q, ignoreCase = true) }
        }
    }

    val importOkTemplate = stringResource(R.string.modules_import_success)
    val importPausedHint = stringResource(R.string.modules_import_paused_hint)
    val importErrTemplate = stringResource(R.string.modules_import_error)
    val readScriptErrMsg = stringResource(R.string.modules_editor_read_error)
    val sdkResetDoneMsg = stringResource(R.string.modules_sdk_reset_done)
    val reloadedMsg = stringResource(R.string.modules_reloaded)
    val deletedMsg = stringResource(R.string.modules_deleted)
    val resetMsg = stringResource(R.string.modules_builtin_reset_done)
    val adapterSavedTemplate = stringResource(R.string.modules_adapters_saved)
    val adapterResetMsg = stringResource(R.string.modules_adapters_reset_done)
    val adapterDeletedMsg = stringResource(R.string.modules_adapters_deleted)
    val adapterReadErrMsg = stringResource(R.string.modules_adapters_read_error)

    suspend fun refreshList() {
        val currentPrefix = commandManager.getTriggerPrefix()
        val paused = securityGuard.isPaused()
        val (list, conflictMap, adapterList) = withContext(Dispatchers.IO) {
            val installed = moduleRuntime.refreshCache(currentPrefix)
            val conflicts = detectModuleConflicts(
                modules = installed.map { it.effective },
                builtInTriggers = emptySet(),
                customTriggers = emptySet(),
                globalPrefix = currentPrefix
            )
            Triple(installed, conflicts.groupBy { it.moduleId }, moduleRuntime.store.listAdapters())
        }
        prefix = currentPrefix
        isPaused = paused
        modules = list
        conflictsByModule = conflictMap
        adapters = adapterList
    }

    LaunchedEffect(Unit) {
        refreshList()
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            refreshList()
        }
    }

        DisposableEffect(moduleRuntime, securityGuard) {
        val runtimeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ModuleOverridesStore.PREF_REVISION) {
                scope.launch { refreshList() }
            }
        }
        val securityListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == SecurityGuard.PREF_GLOBAL_PAUSED ||
                key == SecurityGuard.PREF_COMMANDS_PAUSED ||
                securityGuard.isBuiltInPolicyKey(key)
            ) {
                commandsPaused = securityGuard.isCommandsPaused()
                isPaused = securityGuard.isPaused()
                if (key != SecurityGuard.PREF_COMMANDS_PAUSED) {
                    scope.launch { refreshList() }
                }
            }
        }
        moduleRuntime.overrides.registerRuntimeListener(runtimeListener)
        securityGuard.registerListener(securityListener)
        onDispose {
            moduleRuntime.overrides.unregisterRuntimeListener(runtimeListener)
            securityGuard.unregisterListener(securityListener)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            statusMessage = null
            try {
                val fileName = withContext(Dispatchers.IO) { queryDisplayName(context, uri) }
                val result = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext ModuleInstallResult.Error("Could not open selected file")
                    stream.use { moduleRuntime.store.installFromStream(it, fileName) }
                }
                when (result) {
                    is ModuleInstallResult.Error -> {
                        statusMessage = importErrTemplate.format(result.message)
                        statusIsError = true
                    }
                    is ModuleInstallResult.Success -> {
                        withContext(Dispatchers.IO) {
                            moduleRuntime.onModuleInstalled(result.config.id, prefix)
                        }
                        refreshList()
                        val overlaps = conflictsByModule[result.config.id].orEmpty()
                        if (overlaps.isNotEmpty()) {
                            val summary = overlaps.joinToString(", ") { "${it.trigger} ↔ ${it.conflictsWith}" }
                            statusMessage = "${importOkTemplate.format(result.config.name)} · Overlap detected: $summary"
                            statusIsError = true
                        } else {
                            statusMessage = if (securityGuard.isPaused()) {
                                "${importOkTemplate.format(result.config.name)} · $importPausedHint"
                            } else {
                                importOkTemplate.format(result.config.name)
                            }
                            statusIsError = false
                        }
                    }
                }
                if (result !is ModuleInstallResult.Success) refreshList()
            } catch (e: Exception) {
                statusMessage = importErrTemplate.format(e.message ?: "I/O error")
                statusIsError = true
            } finally {
                busy = false
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { }
            .padding(horizontal = rhythm.screenPaddingH, vertical = rhythm.screenPaddingV)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ScreenTitle(
                stringResource(R.string.modules_title),
                modifier = Modifier.weight(1f),
                bottomPadding = 0.dp
            )
            IconButton(
                enabled = !busy,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val targetScope = when (selectedTab) {
                        1 -> "builtins"
                        2 -> "adapters"
                        else -> "plugins"
                    }
                    scope.launch {
                        busy = true
                        statusMessage = null
                        withContext(Dispatchers.IO) {
                            moduleRuntime.reloadScope(targetScope, prefix)
                        }
                        refreshList()
                        statusMessage = "Reloaded $targetScope"
                        statusIsError = false
                        busy = false
                    }
                }
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Reload active tab")
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.modules_menu_more)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.modules_import)) },
                        onClick = {
                            menuExpanded = false
                            importLauncher.launch(arrayOf("*/*"))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.modules_menu_show_adapters)) },
                        trailingIcon = {
                            Checkbox(
                                checked = showAdapters,
                                onCheckedChange = null
                            )
                        },
                        onClick = {
                            val next = !showAdapters
                            if (!next && selectedTab == 2) {
                                selectedTab = 0
                            }
                            showAdapters = next
                            menuExpanded = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.modules_menu_reset_sdk)) },
                        onClick = {
                            menuExpanded = false
                            scope.launch {
                                busy = true
                                statusMessage = null
                                val ok = withContext(Dispatchers.IO) {
                                    moduleRuntime.resetSdk(prefix)
                                }
                                refreshList()
                                statusMessage = if (ok) sdkResetDoneMsg else null
                                statusIsError = !ok
                                busy = false
                            }
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(rhythm.tightGap))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            StatusPillChip(
                label = stringResource(
                    if (commandsPaused) R.string.tasks_paused_label else R.string.tasks_active_label
                ),
                active = !commandsPaused,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val next = !commandsPaused
                    commandsPaused = next
                    securityGuard.setCommandsPaused(next)
                }
            )
            FilterChip(
                selected = false,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    showAllowlistDialog = true
                },
                label = { Text("Apps (${allowedApps.size})", fontSize = rhythm.captionSize, maxLines = 1) }
            )
        }

        Spacer(modifier = Modifier.height(rhythm.titleGap))

        if (isPaused) {
            Text(
                text = stringResource(R.string.modules_global_paused_note),
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.height(rhythm.tightGap))
        }
        statusMessage?.let { msg ->
            Text(
                text = msg,
                fontSize = rhythm.captionSize,
                color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
            )
            Spacer(modifier = Modifier.height(rhythm.tightGap))
        }

        Spacer(modifier = Modifier.height(rhythm.tightGap))

        PrimaryTabRow(
            selectedTabIndex = safeSelectedTab,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp)),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            divider = { SlateDivider() }
        ) {
            Tab(
                selected = safeSelectedTab == 0,
                onClick = { selectedTab = 0 },
                selectedContentColor = MaterialTheme.colorScheme.onSurface,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                text = { Text(stringResource(R.string.modules_tab_user, userModules.size), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            Tab(
                selected = safeSelectedTab == 1,
                onClick = { selectedTab = 1 },
                selectedContentColor = MaterialTheme.colorScheme.onSurface,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                text = { Text(stringResource(R.string.modules_tab_builtins, builtinModules.size), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            if (showAdapters) {
                Tab(
                    selected = safeSelectedTab == 2,
                    onClick = { selectedTab = 2 },
                    selectedContentColor = MaterialTheme.colorScheme.onSurface,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    text = { Text(stringResource(R.string.modules_tab_adapters, adapters.size), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        if ((safeSelectedTab == 2 && adapters.isNotEmpty()) || (safeSelectedTab != 2 && activeTabModules.isNotEmpty())) {
            SlateSearchField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholderText = stringResource(R.string.modules_search_hint),
                clearContentDescription = stringResource(R.string.commands_search_close),
                modifier = Modifier.padding(bottom = rhythm.cardGap)
            )
        }

        SlateCard(modifier = Modifier.weight(1f)) {
            if (safeSelectedTab == 2) {
                if (adapters.isEmpty()) {
                    Text(
                        text = stringResource(R.string.modules_adapters_empty),
                        fontSize = rhythm.bodySize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                        verticalArrangement = Arrangement.spacedBy(rhythm.listGap),
                        contentPadding = PaddingValues(bottom = 4.dp)
                    ) {
                        if (filteredAdapters.isEmpty() && searchQuery.isNotBlank()) {
                            item {
                                Text(
                                    text = stringResource(R.string.modules_search_empty),
                                    fontSize = rhythm.bodySize,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        items(filteredAdapters, key = { it.packageName }) { adapter ->
                            SlateItemCard {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = adapter.packageName,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = rhythm.emphasisSize,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "adapters/${adapter.packageName}.py · " +
                                            if (adapter.isBundled) "bundled" else "custom",
                                        fontSize = rhythm.captionSize,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                                    SlateDivider()
                                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = stringResource(R.string.modules_action_script),
                                            fontSize = rhythm.bodySize,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable(
                                                interactionSource = null,
                                                indication = null
                                            ) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                scope.launch {
                                                    val src = withContext(Dispatchers.IO) {
                                                        moduleRuntime.store.readAdapterSource(adapter.packageName)
                                                    }
                                                    if (src != null) {
                                                        scriptEditorState = ScriptEditorState(
                                                            titleName = adapter.packageName,
                                                            initialSource = src,
                                                            adapterPackage = adapter.packageName
                                                        )
                                                    } else {
                                                        statusMessage = adapterReadErrMsg
                                                        statusIsError = true
                                                    }
                                                }
                                            }
                                        )
                                        Text(
                                            text = " | ",
                                            fontSize = rhythm.bodySize,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = stringResource(
                                                if (adapter.isBundled) R.string.modules_action_reset else R.string.modules_action_delete
                                            ),
                                            fontSize = rhythm.bodySize,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.clickable(
                                                interactionSource = null,
                                                indication = null
                                            ) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (adapter.isBundled) {
                                                    resetAdapter = adapter
                                                } else {
                                                    deleteAdapter = adapter
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (activeTabModules.isEmpty()) {
                Text(
                    text = stringResource(
                        if (selectedTab == 0) R.string.modules_empty else R.string.modules_builtins_empty
                    ),
                    fontSize = rhythm.bodySize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                    verticalArrangement = Arrangement.spacedBy(rhythm.listGap),
                    contentPadding = PaddingValues(bottom = 4.dp)
                ) {
                    if (filteredModules.isEmpty() && searchQuery.isNotBlank()) {
                        item {
                            Text(
                                text = stringResource(R.string.modules_search_empty),
                                fontSize = rhythm.bodySize,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    items(filteredModules, key = { it.effective.id }) { mod ->
                        val eff = mod.effective
                        val err = mod.errorState
                        val modConflicts = conflictsByModule[eff.id].orEmpty()
                        val isActive = eff.enabled && !err.autoPaused
                        val builtinGlobal = mod.isBuiltin && securityGuard.isBuiltInGlobal(eff.id)
                        val builtinFollow = !mod.isBuiltin || securityGuard.isBuiltInFollowAllowlist(eff.id)
                        val builtinApps = if (mod.isBuiltin) securityGuard.getBuiltInApps(eff.id) else emptySet()
                        SlateItemCard {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                        Text(
                                            text = eff.name,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = rhythm.emphasisSize,
                                            color = MaterialTheme.colorScheme.primary.copy(
                                                alpha = if (isActive) 1f else 0.55f
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val meta = buildString {
                                            append("v${eff.version} · ${eff.id}")
                                            append(if (mod.isBuiltin) " · built-in" else " · plugin")
                                            if (eff.author.isNotBlank()) append(" · ${eff.author}")
                                        }
                                        Text(
                                            text = meta,
                                            fontSize = rhythm.captionSize,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Switch(
                                        checked = eff.enabled,
                                        onCheckedChange = { next ->
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    moduleRuntime.setModuleEnabled(eff.id, next, prefix)
                                                }
                                                refreshList()
                                            }
                                        }
                                    )
                                }

                                if (eff.description.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                                    Text(
                                        text = eff.description,
                                        fontSize = rhythm.bodySize,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Spacer(modifier = Modifier.height(rhythm.tightGap))
                                val appsLabel = when {
                                    builtinGlobal -> stringResource(R.string.builtin_global_active)
                                    mod.isBuiltin && !builtinFollow && builtinApps.isNotEmpty() ->
                                        stringResource(R.string.modules_apps_builtin_custom, builtinApps.size)
                                    mod.isBuiltin && !builtinFollow ->
                                        stringResource(R.string.builtins_scope_custom_empty)
                                    eff.apps.isEmpty() ->
                                        stringResource(R.string.modules_apps_all_allowlisted)
                                    else ->
                                        stringResource(R.string.modules_apps_count, eff.apps.size)
                                }
                                Text(
                                    text = stringResource(R.string.modules_info_apps, appsLabel),
                                    fontSize = rhythm.captionSize,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = when {
                                        eff.triggers.isEmpty() ->
                                            stringResource(R.string.modules_info_prefix_global, prefix)
                                        eff.triggers.size == 1 ->
                                            stringResource(R.string.modules_info_prefix_single, eff.triggers.first())
                                        else ->
                                            stringResource(
                                                R.string.modules_info_prefix_multi,
                                                eff.triggers.joinToString("  ")
                                            )
                                    },
                                    fontSize = rhythm.captionSize,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (eff.commands.isNotEmpty()) {
                                    Text(
                                        text = stringResource(
                                            R.string.modules_info_triggers,
                                            eff.fullTriggers(prefix).joinToString(", ")
                                        ),
                                        fontSize = rhythm.captionSize,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (err.autoPaused || err.consecutiveErrors > 0) {
                                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        modifier = Modifier.clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            traceModule = mod
                                        }
                                    ) {
                                        Text(
                                            text = if (err.autoPaused) {
                                                stringResource(
                                                    R.string.modules_badge_auto_paused,
                                                    err.reason ?: ModuleRuntime.REASON_LOAD_ERROR
                                                )
                                            } else {
                                                stringResource(
                                                    R.string.modules_badge_errors,
                                                    err.consecutiveErrors,
                                                    ModuleLimits.MAX_AUTO_PAUSE_ERRORS
                                                )
                                            },
                                            fontSize = rhythm.captionSize,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                if (modConflicts.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                                    modConflicts.take(3).forEach { conflict ->
                                        val otherLabel = when (conflict.source) {
                                            ConflictSource.BUILT_IN -> stringResource(R.string.modules_conflict_builtin)
                                            ConflictSource.CUSTOM_COMMAND -> stringResource(R.string.modules_conflict_custom)
                                            ConflictSource.MODULE -> conflict.otherId ?: stringResource(R.string.modules_conflict_module)
                                        }
                                        Text(
                                            text = stringResource(
                                                R.string.modules_conflict_line,
                                                conflict.trigger,
                                                conflict.conflictsWith,
                                                otherLabel
                                            ),
                                            fontSize = rhythm.captionSize,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    if (modConflicts.size > 3) {
                                        Text(
                                            text = stringResource(
                                                R.string.modules_conflict_more,
                                                modConflicts.size - 3
                                            ),
                                            fontSize = rhythm.captionSize,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(rhythm.tightGap))
                                SlateDivider()
                                Spacer(modifier = Modifier.height(rhythm.tightGap))
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    itemVerticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stringResource(R.string.modules_action_edit),
                                        fontSize = rhythm.bodySize,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clickable(
                                            interactionSource = null,
                                            indication = null
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            editingModule = mod
                                        }
                                    )
                                    Text(
                                        text = stringResource(R.string.modules_action_script),
                                        fontSize = rhythm.bodySize,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clickable(
                                            interactionSource = null,
                                            indication = null
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            scope.launch {
                                                val src = withContext(Dispatchers.IO) {
                                                    moduleRuntime.store.readEntrySource(
                                                        StoredModuleRecord(mod.header, mod.file, isBuiltin = mod.isBuiltin)
                                                    )
                                                }
                                                if (src != null) {
                                                    scriptEditorState = ScriptEditorState(
                                                        titleName = eff.name,
                                                        initialSource = src,
                                                        builtinId = if (mod.isBuiltin) eff.id else null
                                                    )
                                                } else {
                                                    statusMessage = readScriptErrMsg
                                                    statusIsError = true
                                                }
                                            }
                                        }
                                    )
                                    if (!mod.isBuiltin) {
                                        Text(
                                            text = if (eff.env.isNotEmpty()) "Env (${eff.env.size})" else "Env",
                                            fontSize = rhythm.bodySize,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable(
                                                interactionSource = null,
                                                indication = null
                                            ) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                envModule = mod
                                            }
                                        )
                                    }
                                    Text(
                                        text = stringResource(R.string.modules_action_reload),
                                        fontSize = rhythm.bodySize,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.clickable(
                                            interactionSource = null,
                                            indication = null
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    moduleRuntime.reloadModule(eff.id, prefix)
                                                }
                                                refreshList()
                                            }
                                        }
                                    )
                                    if (eff.reqs.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.modules_action_install_reqs),
                                            fontSize = rhythm.bodySize,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable(
                                                interactionSource = null,
                                                indication = null
                                            ) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                scope.launch {
                                                    val (ok, msg) = withContext(Dispatchers.IO) {
                                                        moduleRuntime.installReqs(eff.reqs)
                                                    }
                                                    statusMessage = msg
                                                    statusIsError = !ok
                                                    refreshList()
                                                }
                                            }
                                        )
                                    }
                                    Text(
                                        text = stringResource(
                                            if (mod.isBuiltin) R.string.modules_action_reset else R.string.modules_action_delete
                                        ),
                                        fontSize = rhythm.bodySize,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.clickable(
                                            interactionSource = null,
                                            indication = null
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            if (mod.isBuiltin) {
                                                resetModule = mod
                                            } else {
                                                deleteModule = mod
                                            }
                                        }
                                    )
                                    if (mod.override != null && !mod.override.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.modules_overridden_badge),
                                            fontSize = rhythm.captionSize,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (safeSelectedTab == 0 || safeSelectedTab == 2) {
        FloatingActionButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                statusMessage = null
                if (safeSelectedTab == 2) {
                    showNewAdapterDialog = true
                } else {
                    scriptEditorState = ScriptEditorState(
                        titleName = null,
                        initialSource = buildModuleTemplate(prefix)
                    )
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = stringResource(
                    if (safeSelectedTab == 2) R.string.modules_adapters_new else R.string.modules_new_script
                )
            )
        }
    }
    }

    scriptEditorState?.let { editor ->
        LuaScriptEditorDialog(
            state = editor,
            moduleRuntime = moduleRuntime,
            globalPrefix = prefix,
            onSaved = { installedName ->
                scriptEditorState = null
                statusMessage = when {
                    editor.adapterPackage != null -> adapterSavedTemplate.format(installedName)
                    securityGuard.isPaused() -> "${importOkTemplate.format(installedName)} · $importPausedHint"
                    else -> importOkTemplate.format(installedName)
                }
                statusIsError = false
                scope.launch { refreshList() }
            },
            onDismiss = { scriptEditorState = null }
        )
    }

    if (showNewAdapterDialog) {
        var pkgInput by remember { mutableStateOf("") }
        var pkgError by remember { mutableStateOf<String?>(null) }
        val invalidPkgMsg = stringResource(R.string.modules_adapters_pkg_invalid)
        AlertDialog(
            onDismissRequest = { showNewAdapterDialog = false },
            title = { Text(stringResource(R.string.modules_adapters_new_title)) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SlateTextField(
                        value = pkgInput,
                        onValueChange = {
                            pkgInput = it.trim().take(120)
                            pkgError = null
                        },
                        label = { Text(stringResource(R.string.modules_adapters_pkg_label)) },
                        placeholder = { Text(stringResource(R.string.modules_adapters_pkg_hint)) },
                        singleLine = true
                    )
                    pkgError?.let { msg ->
                        Spacer(modifier = Modifier.height(rhythm.tightGap))
                        Text(text = msg, fontSize = rhythm.bodySize, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!ModuleLimits.isValidPackageName(pkgInput)) {
                        pkgError = invalidPkgMsg
                        return@TextButton
                    }
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    showNewAdapterDialog = false
                    scope.launch {
                        val existing = withContext(Dispatchers.IO) {
                            moduleRuntime.store.readAdapterSource(pkgInput)
                        }
                        scriptEditorState = ScriptEditorState(
                            titleName = pkgInput,
                            initialSource = existing ?: buildAdapterTemplate(pkgInput),
                            adapterPackage = pkgInput
                        )
                    }
                }) {
                    Text(stringResource(R.string.modules_adapters_create))
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewAdapterDialog = false }) {
                    Text(stringResource(R.string.commands_cancel))
                }
            }
        )
    }

    resetAdapter?.let { adapter ->
        AlertDialog(
            onDismissRequest = { resetAdapter = null },
            title = { Text(stringResource(R.string.modules_adapters_reset_title, adapter.packageName)) },
            text = { Text(stringResource(R.string.modules_adapters_reset_msg)) },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    resetAdapter = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            moduleRuntime.store.resetAdapter(adapter.packageName)
                        }
                        statusMessage = adapterResetMsg
                        statusIsError = false
                        refreshList()
                    }
                }) {
                    Text(stringResource(R.string.modules_action_reset), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { resetAdapter = null }) {
                    Text(stringResource(R.string.commands_cancel))
                }
            }
        )
    }

    deleteAdapter?.let { adapter ->
        AlertDialog(
            onDismissRequest = { deleteAdapter = null },
            title = { Text(stringResource(R.string.modules_adapters_delete_title, adapter.packageName)) },
            text = { Text(stringResource(R.string.delete_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    deleteAdapter = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            moduleRuntime.store.deleteAdapter(adapter.packageName)
                        }
                        statusMessage = adapterDeletedMsg
                        statusIsError = false
                        refreshList()
                    }
                }) {
                    Text(stringResource(R.string.delete_confirm_button), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteAdapter = null }) {
                    Text(stringResource(R.string.commands_cancel))
                }
            }
        )
    }

    editingModule?.let { mod ->
        ModuleOverrideDialog(
            module = mod,
            globalPrefix = prefix,
            securityGuard = securityGuard,
            onSave = { override, builtinPolicy ->
                editingModule = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        if (mod.isBuiltin && builtinPolicy != null) {
                            securityGuard.setBuiltInGlobal(mod.effective.id, builtinPolicy.global)
                            securityGuard.setBuiltInFollowAllowlist(mod.effective.id, builtinPolicy.followAllowlist)
                            securityGuard.setBuiltInApps(mod.effective.id, builtinPolicy.apps)
                        }
                        moduleRuntime.saveOverride(mod.effective.id, override, prefix)
                    }
                    refreshList()
                }
            },
            onReset = {
                editingModule = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        if (mod.isBuiltin) {
                            securityGuard.clearBuiltInPolicy(mod.effective.id)
                        }
                        moduleRuntime.saveOverride(mod.effective.id, null, prefix)
                    }
                    refreshList()
                }
            },
            onDismiss = { editingModule = null }
        )
    }

    traceModule?.let { mod ->
        val err = mod.errorState
        AlertDialog(
            onDismissRequest = { traceModule = null },
            title = { Text(stringResource(R.string.modules_trace_title, mod.effective.name)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = stringResource(
                            R.string.modules_trace_meta,
                            err.reason ?: ModuleRuntime.REASON_RUNTIME_ERROR,
                            err.consecutiveErrors
                        ),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(rhythm.formGap))
                    Text(
                        text = err.lastTrace?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.modules_trace_unavailable),
                        fontSize = rhythm.captionSize,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    traceModule = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            moduleRuntime.clearErrorAndRetry(mod.effective.id, prefix)
                        }
                        refreshList()
                    }
                }) {
                    Text(stringResource(R.string.modules_trace_retry))
                }
            },
            dismissButton = {
                TextButton(onClick = { traceModule = null }) {
                    Text(stringResource(R.string.modules_close))
                }
            }
        )
    }

    envModule?.let { mod ->
        val app = context.applicationContext as ReiApp
        ModuleEnvDialog(
            title = mod.effective.name,
            moduleId = mod.effective.id,
            declaredKeys = mod.effective.env,
            envStore = app.moduleEnvStore,
            onDismiss = { envModule = null }
        )
    }

    resetModule?.let { mod ->
        AlertDialog(
            onDismissRequest = { resetModule = null },
            title = { Text(stringResource(R.string.modules_builtin_reset_title, mod.effective.name)) },
            text = { Text(stringResource(R.string.modules_builtin_reset_msg)) },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    resetModule = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            moduleRuntime.resetBuiltin(mod.effective.id, prefix)
                        }
                        statusMessage = resetMsg
                        statusIsError = false
                        refreshList()
                    }
                }) {
                    Text(stringResource(R.string.modules_action_reset), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { resetModule = null }) {
                    Text(stringResource(R.string.commands_cancel))
                }
            }
        )
    }

    deleteModule?.let { mod ->
        AlertDialog(
            onDismissRequest = { deleteModule = null },
            title = { Text(stringResource(R.string.modules_delete_title, mod.effective.name)) },
            text = { Text(stringResource(R.string.delete_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    deleteModule = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            moduleRuntime.deleteModule(mod.effective.id, prefix)
                        }
                        statusMessage = deletedMsg
                        statusIsError = false
                        refreshList()
                    }
                }) {
                    Text(stringResource(R.string.delete_confirm_button), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteModule = null }) {
                    Text(stringResource(R.string.commands_cancel))
                }
            }
        )
    }

    if (showAllowlistDialog) {
        AppPickerDialog(
            title = stringResource(R.string.allowlist_title),
            apps = pickerApps,
            loading = pickerLoading,
            selectedPackages = allowedApps,
            unavailableLabel = "Unavailable",
            onToggle = { pkg, selected ->
                securityGuard.setAppAllowed(pkg, selected)
                allowedApps = if (selected) allowedApps + pkg else allowedApps - pkg
            },
            onSetSelected = { updated ->
                securityGuard.setAllowedApps(updated)
                allowedApps = updated
            },
            onDismiss = { showAllowlistDialog = false }
        )
    }
}
