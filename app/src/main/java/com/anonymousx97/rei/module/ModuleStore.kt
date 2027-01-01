package com.anonymousx97.rei.module

import com.anonymousx97.rei.mem.readStreamBoundedBytes
import com.anonymousx97.rei.session.sha256Hex
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

sealed class ModuleInstallResult {
    data class Success(val config: ModuleConfig) : ModuleInstallResult()
    data class Error(val message: String) : ModuleInstallResult()
}

data class StoredModuleRecord(
    val config: ModuleConfig,
    val file: File,
    val isBuiltin: Boolean = false
)

data class StoredAdapterRecord(
    val packageName: String,
    val file: File,
    val isBundled: Boolean
)

data class BundledSyncResult(
    val updated: List<String>,
    val diverged: List<String>
)

/**
 * Manages flat `.py` files under `filesDir/python/` (`sdk/`, `builtins/`, `plugins/`, `adapters/`,
 * `packages/`) using shared bounded I/O and canonical path confinement helpers.
 */
class ModuleStore(val pythonRoot: File) {

    companion object {
        const val SDK_DIR = "sdk"
        const val BUILTINS_DIR = "builtins"
        const val PLUGINS_DIR = "plugins"
        const val ADAPTERS_DIR = "adapters"
        const val TASKS_DIR = "tasks"
        const val PACKAGES_DIR = "packages"
        const val BUILTIN_EXEC_ID = "exec-py"

        val SDK_FILES: List<String> = listOf(
            "__init__.py",
            "_state.py",
            "app.py",
            "context.py",
            "deps.py",
            "device.py",
            "dialog.py",
            "dispatcher.py",
            "env.py",
            "errors.py",
            "jobs.py",
            "loader.py",
            "media.py",
            "notifications.py",
            "overlay.py",
            "screen.py",
            "storage.py",
            "types.py"
        )

        val DEFAULT_BUILTINS: Map<String, String> = mapOf(
            BUILTIN_EXEC_ID to "exec_py.py",
            "undo" to "undo.py",
            "copy" to "copy.py",
            "cut" to "cut.py",
            "paste" to "paste.py",
            "replace" to "replace.py",
            "ping" to "ping.py",
            "dump" to "dump.py",
            "now" to "now.py"
        )

        val DEFAULT_PLUGINS: Map<String, String> = mapOf(
            "ytdlp" to "ytdlp.py",
            "reminder" to "reminder.py",
            "calc" to "calc.py",
            "gif" to "gif.py",
            "transcribe" to "transcribe.py"
        )

        val DEFAULT_TASKS: Map<String, String> = mapOf(
            "remind" to "remind.py"
        )

        val DEFAULT_BUNDLED_ADAPTERS: Map<String, String> = mapOf(
            "com.whatsapp" to "/adapters/com.whatsapp.py"
        )
    }

    private val lock = Any()
    val sdkRoot: File get() = File(pythonRoot, SDK_DIR)
    val builtinsRoot: File get() = File(pythonRoot, BUILTINS_DIR)
    val pluginsRoot: File get() = File(pythonRoot, PLUGINS_DIR)
    val tasksRoot: File get() = File(pythonRoot, TASKS_DIR)
    val adaptersRoot: File get() = File(pythonRoot, ADAPTERS_DIR)
    val packagesRoot: File get() = File(pythonRoot, PACKAGES_DIR)

    fun seedAllDefaults() = synchronized(lock) {
        ensureDirsLocked()
        seedResourceMapLocked(sdkRoot, SDK_FILES.associateWith { "/sdk/$it" })
        seedResourceMapLocked(builtinsRoot, DEFAULT_BUILTINS.values.associateWith { "/builtins/$it" })
        seedResourceMapLocked(pluginsRoot, DEFAULT_PLUGINS.values.associateWith { "/plugins/$it" })
        seedResourceMapLocked(tasksRoot, DEFAULT_TASKS.values.associateWith { "/tasks/$it" })
        seedResourceMapLocked(adaptersRoot, DEFAULT_BUNDLED_ADAPTERS.entries.associate { (pkg, res) -> "$pkg.py" to res })
    }

    /**
     * Compares APK-shipped `sdk/`, `builtins/`, and `adapters/` against `filesDir/python/`.
     * - Missing or unmodified files (matching the previous shipped hash, or no baseline yet)
     *   are overwritten with the new APK version.
     * - Locally edited files (`diskHash != previousShippedHash && diskHash != apkHash`) are
     *   preserved and reported in [BundledSyncResult.diverged].
     */
    fun syncDefaultsOnAppUpdate(): BundledSyncResult = synchronized(lock) {
        ensureDirsLocked()
        val hashesFile = File(pythonRoot, ".bundled_hashes.json")
        val prevHashes = readHashesMap(hashesFile)
        val nextHashes = HashMap(prevHashes)
        val updated = ArrayList<String>()
        val diverged = ArrayList<String>()

        val groups = listOf(
            Triple(SDK_DIR, sdkRoot, SDK_FILES.associateWith { "/sdk/$it" }),
            Triple(BUILTINS_DIR, builtinsRoot, DEFAULT_BUILTINS.values.associateWith { "/builtins/$it" }),
            Triple(PLUGINS_DIR, pluginsRoot, DEFAULT_PLUGINS.values.associateWith { "/plugins/$it" }),
            Triple(TASKS_DIR, tasksRoot, DEFAULT_TASKS.values.associateWith { "/tasks/$it" }),
            Triple(ADAPTERS_DIR, adaptersRoot, DEFAULT_BUNDLED_ADAPTERS.entries.associate { (pkg, res) -> "$pkg.py" to res })
        )

        for ((dirName, dir, mapping) in groups) {
            for ((fileName, resourcePath) in mapping) {
                val apkBytes = ModuleStore::class.java.getResourceAsStream(resourcePath)?.use { it.readBytes() }
                    ?: continue
                val apkHash = sha256Hex(apkBytes)
                val relKey = "$dirName/$fileName"
                val target = File(dir, fileName)
                if (!target.isFile) {
                    if (writeTextConfined(dir, target, apkBytes) == null) {
                        nextHashes[relKey] = apkHash
                        updated.add(relKey)
                    }
                    continue
                }
                val diskBytes = readBytesBounded(dir, target) ?: continue
                val diskHash = sha256Hex(diskBytes)
                if (diskHash == apkHash) {
                    nextHashes[relKey] = apkHash
                    continue
                }
                val prevHash = prevHashes[relKey]
                if (prevHash == null || diskHash == prevHash) {
                    if (writeTextConfined(dir, target, apkBytes) == null) {
                        nextHashes[relKey] = apkHash
                        updated.add(relKey)
                    }
                } else {
                    diverged.add(relKey)
                }
            }
        }

        writeHashesMap(hashesFile, nextHashes)
        BundledSyncResult(updated = updated, diverged = diverged)
    }

    internal fun bundledResourceMap(): Map<String, String> = LinkedHashMap<String, String>().apply {
        for (name in SDK_FILES) put("$SDK_DIR/$name", "/sdk/$name")
        for (name in DEFAULT_BUILTINS.values) put("$BUILTINS_DIR/$name", "/builtins/$name")
        for (name in DEFAULT_PLUGINS.values) put("$PLUGINS_DIR/$name", "/plugins/$name")
        for (name in DEFAULT_TASKS.values) put("$TASKS_DIR/$name", "/tasks/$name")
        for ((pkg, res) in DEFAULT_BUNDLED_ADAPTERS) put("$ADAPTERS_DIR/$pkg.py", res)
    }

    internal fun readBundledHashesSnapshot(): Map<String, String> = synchronized(lock) {
        readHashesMap(File(pythonRoot, ".bundled_hashes.json"))
    }

    internal fun computeApkBundledHash(relPath: String): String? {
        val resourcePath = bundledResourceMap()[relPath] ?: return null
        val bytes = ModuleStore::class.java.getResourceAsStream(resourcePath)?.use { it.readBytes() }
            ?: return null
        return sha256Hex(bytes)
    }

    fun isBundledRelPath(relPath: String): Boolean = relPath in bundledResourceMap()

    fun resetSdk(): Boolean = synchronized(lock) {
        ensureDirsLocked()
        var allOk = true
        for (name in SDK_FILES) {
            if (!resetFileFromResourceLocked(sdkRoot, name, "/sdk/$name")) {
                allOk = false
            }
        }
        allOk
    }

    fun listAdapters(): List<StoredAdapterRecord> = synchronized(lock) {
        ensureDirsLocked()
        seedResourceMapLocked(adaptersRoot, DEFAULT_BUNDLED_ADAPTERS.entries.associate { (pkg, res) -> "$pkg.py" to res })
        if (!adaptersRoot.exists()) return emptyList()
        adaptersRoot.listFiles().orEmpty()
            .filter { isUserPyFile(adaptersRoot, it) }
            .mapNotNull { file ->
                val pkg = file.name.removeSuffix(".py")
                if (!ModuleLimits.isValidPackageName(pkg)) return@mapNotNull null
                StoredAdapterRecord(packageName = pkg, file = file, isBundled = pkg in DEFAULT_BUNDLED_ADAPTERS)
            }
            .sortedBy { it.packageName }
    }

    fun readAdapterSource(packageName: String): String? = synchronized(lock) {
        if (!ModuleLimits.isValidPackageName(packageName)) return null
        val file = File(adaptersRoot, "$packageName.py")
        readTextBounded(adaptersRoot, file)
    }

    fun saveAdapterSource(packageName: String, bytes: ByteArray): String? = synchronized(lock) {
        if (!ModuleLimits.isValidPackageName(packageName)) return "Invalid package name: $packageName"
        writeTextConfined(adaptersRoot, File(adaptersRoot, "$packageName.py"), bytes)
    }

    fun resetAdapter(packageName: String): Boolean = synchronized(lock) {
        val resourcePath = DEFAULT_BUNDLED_ADAPTERS[packageName] ?: return false
        resetFileFromResourceLocked(adaptersRoot, "$packageName.py", resourcePath)
    }

    fun deleteAdapter(packageName: String): Boolean = synchronized(lock) {
        if (!ModuleLimits.isValidPackageName(packageName)) return false
        if (packageName in DEFAULT_BUNDLED_ADAPTERS) return false
        val target = File(adaptersRoot, "$packageName.py")
        target.isFile && ModuleLimits.isPathConfined(adaptersRoot, target) && target.delete()
    }

    fun listModules(): List<StoredModuleRecord> = synchronized(lock) {
        seedAllDefaults()
        scanAndImportDroppedFilesLocked()

        val result = ArrayList<StoredModuleRecord>()
        val seenIds = HashSet<String>()

        for ((id, fileName) in DEFAULT_BUILTINS) {
            val file = File(builtinsRoot, fileName)
            readStoredModule(builtinsRoot, file, isBuiltin = true)?.let {
                if (seenIds.add(it.config.id)) result.add(it)
            } ?: run {
                // Keep entry visible even if user broke its syntax/header so they can edit or reset it.
                if (file.isFile && seenIds.add(id)) {
                    result.add(StoredModuleRecord(ModuleConfig(id = id), file, isBuiltin = true))
                }
            }
        }

        if (pluginsRoot.isDirectory) {
            val files = pluginsRoot.listFiles().orEmpty()
                .filter { isUserPyFile(pluginsRoot, it) }
                .sortedBy { it.name.lowercase() }
            for (file in files) {
                val rec = readStoredModule(pluginsRoot, file, isBuiltin = false) ?: continue
                if (seenIds.add(rec.config.id)) {
                    result.add(rec)
                }
            }
        }
        result
    }

    fun getModule(id: String): StoredModuleRecord? = synchronized(lock) {
        if (!ModuleLimits.isValidModuleId(id)) return null
        val builtinFileName = DEFAULT_BUILTINS[id]
        if (builtinFileName != null) {
            seedAllDefaults()
            val file = File(builtinsRoot, builtinFileName)
            return readStoredModule(builtinsRoot, file, isBuiltin = true)
        }
        val direct = File(pluginsRoot, "$id.py")
        readStoredModule(pluginsRoot, direct, isBuiltin = false)?.let { return it }
        pluginsRoot.listFiles().orEmpty()
            .filter { isUserPyFile(pluginsRoot, it) }
            .firstNotNullOfOrNull { f ->
                readStoredModule(pluginsRoot, f, isBuiltin = false)?.takeIf { it.config.id == id }
            }
    }

    fun isBuiltinId(id: String): Boolean = id in DEFAULT_BUILTINS

    fun saveBuiltinSource(id: String, bytes: ByteArray): ModuleInstallResult = synchronized(lock) {
        val fileName = DEFAULT_BUILTINS[id]
            ?: return ModuleInstallResult.Error("Unknown built-in: $id")
        val parsed = when (val res = parseBytes(bytes, fallbackId = id)) {
            is ModuleParseResult.Success -> res.config
            is ModuleParseResult.Error -> return ModuleInstallResult.Error(res.message)
        }
        if (parsed.id != id) {
            return ModuleInstallResult.Error("Built-in ID must stay '$id'")
        }
        val err = writeTextConfined(builtinsRoot, File(builtinsRoot, fileName), bytes)
        if (err != null) ModuleInstallResult.Error(err) else ModuleInstallResult.Success(parsed)
    }

    fun resetBuiltin(id: String): Boolean = synchronized(lock) {
        val fileName = DEFAULT_BUILTINS[id] ?: return false
        resetFileFromResourceLocked(builtinsRoot, fileName, "/builtins/$fileName")
    }

    fun readEntrySource(record: StoredModuleRecord): String? = synchronized(lock) {
        val baseDir = if (record.isBuiltin) builtinsRoot else pluginsRoot
        readTextBounded(baseDir, record.file)
    }

    fun installFromStream(input: InputStream, fileName: String? = null): ModuleInstallResult =
        synchronized(lock) {
            val bytes = readStreamBoundedBytes(input, ModuleLimits.MAX_FILE_BYTES)
                ?: return ModuleInstallResult.Error("Python file exceeds 2 MB limit")
            val fallbackId = fileName?.trim()
                ?.substringAfterLast('/')
                ?.removeSuffix(".py")
                ?.takeIf { ModuleLimits.isValidModuleId(it) }
            installPythonBytes(bytes, fallbackId)
        }

    fun installPythonBytes(bytes: ByteArray, fallbackId: String? = null): ModuleInstallResult =
        synchronized(lock) {
            val parsed = when (val res = parseBytes(bytes, fallbackId = fallbackId)) {
                is ModuleParseResult.Success -> res.config
                is ModuleParseResult.Error -> return ModuleInstallResult.Error(res.message)
            }
            if (parsed.id in DEFAULT_BUILTINS) {
                return ModuleInstallResult.Error("ID '${parsed.id}' is reserved for a built-in")
            }
            if (!canInstallIdLocked(parsed.id)) {
                return ModuleInstallResult.Error("Maximum of ${ModuleLimits.MAX_MODULES} plugins reached")
            }
            val err = writeTextConfined(pluginsRoot, File(pluginsRoot, "${parsed.id}.py"), bytes)
            if (err != null) ModuleInstallResult.Error(err) else ModuleInstallResult.Success(parsed)
        }

    fun deleteModule(id: String): Boolean = synchronized(lock) {
        if (!ModuleLimits.isValidModuleId(id) || id in DEFAULT_BUILTINS) return false
        val direct = File(pluginsRoot, "$id.py")
        if (direct.isFile && ModuleLimits.isPathConfined(pluginsRoot, direct)) {
            return direct.delete()
        }
        val matching = pluginsRoot.listFiles().orEmpty()
            .filter { isUserPyFile(pluginsRoot, it) }
            .firstOrNull { readStoredModule(pluginsRoot, it, isBuiltin = false)?.config?.id == id }
            ?: return false
        matching.delete()
    }

    private fun parseBytes(bytes: ByteArray, fallbackId: String?): ModuleParseResult {
        if (bytes.size > ModuleLimits.MAX_FILE_BYTES) {
            return ModuleParseResult.Error("Python file exceeds 2 MB limit")
        }
        if (ModuleLimits.containsNullByte(bytes)) {
            return ModuleParseResult.Error("Binary file is not allowed")
        }
        return ModuleHeaderParser.parsePythonSource(String(bytes, Charsets.UTF_8), fallbackId = fallbackId)
    }

    private fun readStoredModule(baseDir: File, file: File, isBuiltin: Boolean): StoredModuleRecord? {
        val text = readTextBounded(baseDir, file) ?: return null
        val fallbackId = if (isBuiltin) {
            DEFAULT_BUILTINS.entries.firstOrNull { it.value == file.name }?.key ?: file.nameWithoutExtension
        } else {
            file.nameWithoutExtension
        }
        val parsed = ModuleHeaderParser.parsePythonSource(text, fallbackId = fallbackId)
            as? ModuleParseResult.Success ?: return null
        return StoredModuleRecord(parsed.config, file, isBuiltin = isBuiltin)
    }

    private fun canInstallIdLocked(id: String): Boolean {
        if (File(pluginsRoot, "$id.py").isFile) return true
        val count = pluginsRoot.listFiles().orEmpty().count { isUserPyFile(pluginsRoot, it) }
        return count < ModuleLimits.MAX_MODULES
    }

    private fun scanAndImportDroppedFilesLocked() {
        if (!pythonRoot.isDirectory) return
        val candidates = pythonRoot.listFiles().orEmpty()
            .filter { isUserPyFile(pythonRoot, it) && it.length() > 0L }
            .sortedBy { it.name.lowercase() }
        for (file in candidates) {
            val bytes = readBytesBounded(pythonRoot, file) ?: continue
            val fallbackId = file.nameWithoutExtension.takeIf { ModuleLimits.isValidModuleId(it) }
            val result = installPythonBytes(bytes, fallbackId = fallbackId)
            if (result is ModuleInstallResult.Success) {
                try {
                    file.delete()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun ensureDirsLocked() {
        if (!pythonRoot.exists()) pythonRoot.mkdirs()
        for (sub in listOf(SDK_DIR, BUILTINS_DIR, PLUGINS_DIR, ADAPTERS_DIR, PACKAGES_DIR)) {
            val dir = File(pythonRoot, sub)
            if (!dir.exists()) dir.mkdirs()
        }
    }

    private fun seedResourceMapLocked(dir: File, fileToResource: Map<String, String>) {
        for ((fileName, resourcePath) in fileToResource) {
            val target = File(dir, fileName)
            if (target.isFile) continue
            resetFileFromResourceLocked(dir, fileName, resourcePath)
        }
    }

    private fun resetFileFromResourceLocked(dir: File, fileName: String, resourcePath: String): Boolean {
        val bytes = ModuleStore::class.java.getResourceAsStream(resourcePath)?.use { it.readBytes() }
            ?: return false
        return writeTextConfined(dir, File(dir, fileName), bytes) == null
    }

    private fun isUserPyFile(baseDir: File, file: File): Boolean =
        file.isFile &&
            file.name.endsWith(".py", ignoreCase = true) &&
            !file.name.startsWith("_") &&
            !file.name.startsWith(".") &&
            ModuleLimits.isPathConfined(baseDir, file)

    private fun readTextBounded(baseDir: File, file: File): String? {
        val bytes = readBytesBounded(baseDir, file) ?: return null
        if (ModuleLimits.containsNullByte(bytes)) return null
        return String(bytes, Charsets.UTF_8)
    }

    private fun readBytesBounded(baseDir: File, file: File): ByteArray? {
        if (!file.isFile || !ModuleLimits.isPathConfined(baseDir, file)) return null
        if (file.length() > ModuleLimits.MAX_FILE_BYTES.toLong()) return null
        return try {
            file.inputStream().use { readStreamBoundedBytes(it, ModuleLimits.MAX_FILE_BYTES) }
        } catch (_: Exception) {
            null
        }
    }

    private fun writeTextConfined(baseDir: File, target: File, bytes: ByteArray): String? {
        if (bytes.size > ModuleLimits.MAX_FILE_BYTES) return "File exceeds 2 MB limit"
        if (ModuleLimits.containsNullByte(bytes)) return "Binary file is not allowed"
        if (!baseDir.exists() && !baseDir.mkdirs()) return "Could not create directory"
        if (!ModuleLimits.isPathConfined(baseDir, target)) return "Unsafe file path"
        return try {
            FileOutputStream(target).use { it.write(bytes) }
            null
        } catch (e: Exception) {
            "Save failed: ${e.message ?: "I/O error"}"
        }
    }

    private fun readHashesMap(file: File): Map<String, String> {
        if (!file.isFile) return emptyMap()
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val out = HashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (v.isNotEmpty()) out[k] = v
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun writeHashesMap(file: File, map: Map<String, String>) {
        try {
            val obj = JSONObject()
            for ((k, v) in map) obj.put(k, v)
            FileOutputStream(file).use { it.write(obj.toString().toByteArray(Charsets.UTF_8)) }
        } catch (_: Exception) {
        }
    }
}
