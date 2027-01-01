package com.anonymousx97.rei.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.anonymousx97.rei.BuildConfig
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.CommandManager
import com.anonymousx97.rei.manager.RamPolicy
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.module.ModuleLimits
import com.anonymousx97.rei.service.MediaImeService
import com.anonymousx97.rei.service.MediaNotificationListener
import com.anonymousx97.rei.service.PluginOverlay
import com.anonymousx97.rei.service.assistant.setClipboardText
import com.anonymousx97.rei.storage.ConfinedStorage
import com.anonymousx97.rei.ui.components.AppEntry
import com.anonymousx97.rei.ui.components.AppPickerDialog
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.ScreenTitle
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.components.SlateTextField
import com.anonymousx97.rei.ui.components.loadAppEntries
import com.anonymousx97.rei.ui.settings.BackupCard
import com.anonymousx97.rei.ui.settings.PythonDepsCard
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(app: ReiApp, commandManager: CommandManager, securityGuard: SecurityGuard) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()

    var appliedPrefixes by remember { mutableStateOf(commandManager.getTriggerPrefixes()) }
    var triggerPrefix by remember { mutableStateOf(appliedPrefixes.joinToString(" ")) }
    var prefixError by remember { mutableStateOf<String?>(null) }
    var prefixAppliedStatus by remember { mutableStateOf<String?>(null) }

    val prefixErrorLength = stringResource(R.string.settings_prefix_error_length)
    val prefixErrorWhitespace = stringResource(R.string.settings_prefix_error_whitespace)
    val prefixErrorAlphanumeric = stringResource(R.string.settings_prefix_error_alphanumeric)

    var appliedClosing by remember { mutableStateOf(commandManager.getClosingTrigger()) }
    var closingTrigger by remember { mutableStateOf(appliedClosing) }
    var closingError by remember { mutableStateOf<String?>(null) }
    var closingAppliedStatus by remember { mutableStateOf<String?>(null) }
    val closingErrorEmpty = stringResource(R.string.settings_closing_trigger_error_empty)
    val closingErrorWhitespace = stringResource(R.string.settings_closing_trigger_error_whitespace)

    var maxRamText by remember { mutableStateOf(app.ramPolicy.getMaxRamMb().toString()) }
    var thresholdText by remember { mutableStateOf(app.ramPolicy.getLargeThresholdMb().toString()) }
    var clearOnLock by remember { mutableStateOf(app.ramPolicy.isClearOnLockEnabled()) }
    var managedRamBytes by remember { mutableLongStateOf(app.currentManagedRamBytes()) }
    var ramStatus by remember { mutableStateOf<String?>(null) }
    var ramIsError by remember { mutableStateOf(false) }
    val ramSavedMsg = stringResource(R.string.ram_saved)
    val ramInvalidMsg = stringResource(R.string.ram_error_invalid)

    var dumpHelperEnabled by remember { mutableStateOf(app.isDumpHelperNotifEnabled()) }
    var deferredNotifsEnabled by remember { mutableStateOf(securityGuard.isDeferredNotificationsEnabled()) }

    var devModeEnabled by remember { mutableStateOf(app.devModeConfig.isEnabled()) }
    var devModePort by remember { mutableIntStateOf(app.activeDevModePort() ?: app.devModeConfig.getPort()) }
    var devModeStatus by remember { mutableStateOf<String?>(null) }
    val devTokenCopiedMsg = stringResource(R.string.devmode_token_copied)
    val devTokenRegenMsg = stringResource(R.string.devmode_token_regenerated)

    var storageGranted by remember { mutableStateOf(ConfinedStorage.hasStoragePermission(context)) }
    var writeSettingsGranted by remember { mutableStateOf(app.deviceController.canWriteSettings()) }
    var dndAccessGranted by remember { mutableStateOf(app.deviceController.hasDndAccess()) }
    var notifAccessGranted by remember { mutableStateOf(MediaNotificationListener.hasNotificationAccess(context)) }
    var mediaImeEnabled by remember { mutableStateOf(MediaImeService.isImeEnabled(context)) }
    var overlayGranted by remember { mutableStateOf(PluginOverlay.canDrawOverlays(context)) }
    val storagePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        storageGranted = granted || ConfinedStorage.hasStoragePermission(context)
    }



    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            managedRamBytes = app.currentManagedRamBytes()
            clearOnLock = app.ramPolicy.isClearOnLockEnabled()
            dumpHelperEnabled = app.isDumpHelperNotifEnabled()
            deferredNotifsEnabled = securityGuard.isDeferredNotificationsEnabled()
            devModeEnabled = app.devModeConfig.isEnabled()
            devModePort = app.activeDevModePort() ?: app.devModeConfig.getPort()
            storageGranted = ConfinedStorage.hasStoragePermission(context)
            writeSettingsGranted = app.deviceController.canWriteSettings()
            dndAccessGranted = app.deviceController.hasDndAccess()
            notifAccessGranted = MediaNotificationListener.hasNotificationAccess(context)
            mediaImeEnabled = MediaImeService.isImeEnabled(context)
            overlayGranted = PluginOverlay.canDrawOverlays(context)
        }
    }

    val rhythm = LocalSlateRhythm.current
    val sectionBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 680.dp)
            .padding(horizontal = rhythm.screenPaddingH, vertical = rhythm.screenPaddingV)
    ) {
        ScreenTitle(stringResource(R.string.settings_title))

        // Triggers
        SlateCard(border = sectionBorder) {
            Text(
                text = stringResource(R.string.settings_triggers_title),
                fontSize = rhythm.emphasisSize,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            val parsedPrefixes = remember(triggerPrefix) { CommandManager.parseTriggerPrefixes(triggerPrefix) }
            val hasUnsavedPrefixChanges = parsedPrefixes != appliedPrefixes
            val primaryDisplay = parsedPrefixes.firstOrNull() ?: appliedPrefixes.firstOrNull() ?: CommandManager.DEFAULT_PREFIX
            Text(
                text = stringResource(R.string.settings_trigger_prefix_desc, primaryDisplay),
                fontSize = rhythm.bodySize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Text(
                text = "Combine symbols (e.g. ./ or !!) or separate multiple with spaces (e.g. . ./). Applies live.",
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SlateTextField(
                    value = triggerPrefix,
                    onValueChange = { input ->
                        triggerPrefix = input
                        prefixError = null
                        prefixAppliedStatus = null
                    },
                    isError = prefixError != null,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val tokens = CommandManager.parseTriggerPrefixes(triggerPrefix)
                        prefixError = when {
                            tokens.isEmpty() -> prefixErrorLength
                            tokens.any { tok -> tok.any { it.isWhitespace() } } -> prefixErrorWhitespace
                            tokens.any { tok -> tok.any { it.isLetterOrDigit() } } -> prefixErrorAlphanumeric
                            tokens.any { !ModuleLimits.isValidTriggerPrefix(it) } ->
                                "Each trigger must be 1-${ModuleLimits.MAX_TRIGGER_PREFIX_LENGTH} symbols"
                            else -> null
                        }
                        if (prefixError == null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (commandManager.setTriggerPrefixes(tokens)) {
                                appliedPrefixes = tokens
                                triggerPrefix = tokens.joinToString(" ")
                                prefixAppliedStatus = "Applied: ${tokens.joinToString(" ")}"
                                scope.launch(Dispatchers.IO) {
                                    app.moduleRuntime.updateGlobalPrefixes(tokens)
                                }
                            } else {
                                prefixError = prefixErrorAlphanumeric
                            }
                        }
                    },
                    enabled = hasUnsavedPrefixChanges || prefixError != null,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Apply")
                }
            }
            prefixError?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = rhythm.bodySize,
                    modifier = Modifier.padding(top = rhythm.formGap)
                )
            }
            prefixAppliedStatus?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = rhythm.captionSize,
                    modifier = Modifier.padding(top = rhythm.formGap)
                )
            }
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            val hasUnsavedClosingChanges = closingTrigger != appliedClosing
            Text(
                text = stringResource(R.string.settings_closing_trigger_toggle),
                fontSize = rhythm.bodySize,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            Text(
                text = stringResource(R.string.settings_closing_trigger_desc),
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SlateTextField(
                    value = closingTrigger,
                    onValueChange = { input ->
                        closingTrigger = input
                        closingError = if (input.any { it.isWhitespace() }) closingErrorWhitespace else null
                        closingAppliedStatus = null
                    },
                    isError = closingError != null,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val candidate = closingTrigger
                        closingError = when {
                            candidate.isEmpty() -> closingErrorEmpty
                            candidate.any { it.isWhitespace() } -> closingErrorWhitespace
                            candidate.any { it.isLetterOrDigit() } -> prefixErrorAlphanumeric
                            !ModuleLimits.isValidTriggerPrefix(candidate) ->
                                "Must be 1-${ModuleLimits.MAX_TRIGGER_PREFIX_LENGTH} symbols"
                            else -> null
                        }
                        if (closingError == null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (commandManager.setClosingTrigger(candidate)) {
                                appliedClosing = candidate
                                closingTrigger = candidate
                                closingAppliedStatus = "Applied: $candidate"
                                scope.launch(Dispatchers.IO) {
                                    app.moduleRuntime.updateGlobalClosingTrigger(candidate)
                                }
                            } else {
                                closingError = closingErrorWhitespace
                            }
                        }
                    },
                    enabled = hasUnsavedClosingChanges || closingError != null,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Apply")
                }
            }
            closingError?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = rhythm.bodySize,
                    modifier = Modifier.padding(top = rhythm.formGap)
                )
            }
            closingAppliedStatus?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = rhythm.captionSize,
                    modifier = Modifier.padding(top = rhythm.formGap)
                )
            }
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        BackupCard(
            app = app,
            commandManager = commandManager,
            securityGuard = securityGuard,
            border = sectionBorder
        )

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // Notification helpers (copy/clear logs & dumps moved to Console tab)
        SlateCard(border = sectionBorder) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.dump_notif_toggle_title),
                        fontSize = rhythm.bodySize,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.dump_notif_toggle_desc),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = dumpHelperEnabled,
                    onCheckedChange = { next ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        dumpHelperEnabled = next
                        app.setDumpHelperNotifEnabled(next)
                    }
                )
            }
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.settings_deferred_notif_title),
                        fontSize = rhythm.bodySize,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.settings_deferred_notif_desc),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = deferredNotifsEnabled,
                    onCheckedChange = { next ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        deferredNotifsEnabled = next
                        securityGuard.setDeferredNotificationsEnabled(next)
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // RAM Quotas & TTL (RAM only)
        SlateCard(border = sectionBorder) {
            Text(
                text = stringResource(R.string.ram_title),
                fontSize = rhythm.emphasisSize,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            val usedMb = String.format(Locale.US, "%.2f MB", managedRamBytes / RamPolicy.BYTES_PER_MB.toDouble())
            Text(
                text = stringResource(
                    R.string.ram_usage_desc,
                    usedMb,
                    app.ramPolicy.getMaxRamMb(),
                    app.ramPolicy.safeCeilingMb
                ),
                fontSize = rhythm.bodySize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SlateTextField(
                    value = maxRamText,
                    onValueChange = { maxRamText = it; ramStatus = null },
                    label = { Text(stringResource(R.string.ram_max_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                SlateTextField(
                    value = thresholdText,
                    onValueChange = { thresholdText = it; ramStatus = null },
                    label = { Text(stringResource(R.string.ram_threshold_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.ram_clear_on_lock_title),
                        fontSize = rhythm.bodySize,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.ram_clear_on_lock_desc),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = clearOnLock,
                    onCheckedChange = { next ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        clearOnLock = next
                        app.ramPolicy.setClearOnLockEnabled(next)
                    }
                )
            }
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val parsedMax = maxRamText.trim().toIntOrNull()
                    val parsedThresh = thresholdText.trim().toIntOrNull()
                    if (parsedMax == null || parsedThresh == null || parsedMax <= 0 || parsedThresh <= 0) {
                        ramStatus = ramInvalidMsg
                        ramIsError = true
                    } else {
                        app.ramPolicy.setMaxRamMb(parsedMax)
                        app.ramPolicy.setLargeThresholdMb(parsedThresh)
                        maxRamText = app.ramPolicy.getMaxRamMb().toString()
                        thresholdText = app.ramPolicy.getLargeThresholdMb().toString()
                        managedRamBytes = app.currentManagedRamBytes()
                        ramStatus = ramSavedMsg
                        ramIsError = false
                    }
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
            ) {
                Text(stringResource(R.string.ram_save))
            }
            ramStatus?.let { msg ->
                Text(
                    text = msg,
                    color = if (ramIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                    fontSize = rhythm.bodySize,
                    modifier = Modifier.padding(top = rhythm.formGap)
                )
            }
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // Permissions (Storage + Device Control + Listener + IME)
        SlateCard(border = sectionBorder) {
            Text(
                text = "Permissions",
                fontSize = rhythm.emphasisSize,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            PermissionRow(
                title = stringResource(R.string.storage_title),
                desc = stringResource(
                    if (storageGranted) R.string.storage_desc_granted else R.string.storage_desc_denied
                ),
                granted = storageGranted,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        try {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        } catch (_: Exception) {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    } else {
                        storagePermLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                    }
                }
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.formGap))
            PermissionRow(
                title = stringResource(R.string.settings_write_settings_title),
                desc = stringResource(R.string.settings_write_settings_desc),
                granted = writeSettingsGranted,
                onClick = {
                    try {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.formGap))
            PermissionRow(
                title = stringResource(R.string.settings_dnd_access_title),
                desc = stringResource(R.string.settings_dnd_access_desc),
                granted = dndAccessGranted,
                onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.formGap))
            PermissionRow(
                title = stringResource(R.string.settings_notif_access_title),
                desc = stringResource(R.string.settings_notif_access_desc),
                granted = notifAccessGranted,
                onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.formGap))
            PermissionRow(
                title = stringResource(R.string.settings_media_ime_title),
                desc = stringResource(R.string.settings_media_ime_desc),
                granted = mediaImeEnabled,
                onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.formGap))
            PermissionRow(
                title = stringResource(R.string.settings_overlay_perm_title),
                desc = stringResource(R.string.settings_overlay_perm_desc),
                granted = overlayGranted,
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        try {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        } catch (_: Exception) {
                        }
                    }
                }
            )
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        PythonDepsCard(app = app, border = sectionBorder)

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // Dev Mode loopback bridge (default OFF, 127.0.0.1 only)
        SlateCard(border = sectionBorder) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.devmode_title),
                        fontSize = rhythm.emphasisSize,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Text(
                        text = if (devModeEnabled) {
                            stringResource(R.string.devmode_desc_on, devModePort)
                        } else {
                            stringResource(R.string.devmode_desc_off)
                        },
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = devModeEnabled,
                    onCheckedChange = { next ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        devModeEnabled = next
                        devModeStatus = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                app.devModeConfig.setEnabled(next)
                                app.syncDevModeServer()
                            }
                            devModePort = app.activeDevModePort() ?: app.devModeConfig.getPort()
                        }
                    }
                )
            }
            if (devModeEnabled) {
                Spacer(modifier = Modifier.height(rhythm.groupGap))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val token = app.devModeConfig.getOrCreateToken()
                            setClipboardText(context, "Rei Dev Token", token, sensitive = true)
                            devModeStatus = devTokenCopiedMsg
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
                    ) {
                        Text(stringResource(R.string.devmode_copy_token), maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            app.devModeConfig.regenerateToken()
                            devModeStatus = devTokenRegenMsg
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
                    ) {
                        Text(stringResource(R.string.devmode_regen_token), maxLines = 1)
                    }
                }
            }
            devModeStatus?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = rhythm.bodySize,
                    modifier = Modifier.padding(top = rhythm.formGap)
                )
            }
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // About
        SlateCard(border = sectionBorder) {
            Column(
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = stringResource(R.string.app_name) + " v" + BuildConfig.VERSION_NAME,
                    fontSize = rhythm.emphasisSize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            Column(
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = stringResource(R.string.settings_made_by),
                    fontSize = rhythm.bodySize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                Text(
                    text = stringResource(R.string.settings_github),
                    fontSize = rhythm.bodySize,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(interactionSource = null, indication = null) {
                        uriHandler.openUri("https://github.com/anonymousx97/rei")
                    }
                )
            }
        }
    }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    desc: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = rhythm.bodySize,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = desc,
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        OutlinedButton(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.heightIn(min = 40.dp)
        ) {
            Text(
                stringResource(if (granted) R.string.settings_perm_granted else R.string.settings_perm_grant),
                maxLines = 1
            )
        }
    }
}
