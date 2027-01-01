package com.anonymousx97.rei.storage

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.anonymousx97.rei.mem.MemStore
import com.anonymousx97.rei.mem.readStreamBoundedBytes
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

internal data class StorageEntry(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

/**
 * Confined external storage helper gated by module `STORAGE` capability.
 *
 * Security invariants:
 * - Canonicalizes every path against [allowedRoot] and rejects `..`, backslashes, null bytes,
 *   and control characters both pre- and post-canonicalization.
 * - Hard-blocks app-private directories (`Android/data`, `Android/obb`, and any directory inside
 *   [blockedDirs]), while allowing shared media folders such as
 *   `Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/`.
 * - `readMem` streams bounded bytes directly into [MemStore] (never `cacheDir`).
 * - `writeMedia` is restricted strictly to standard shared media folders.
 */
internal class ConfinedStorage(
    private val allowedRoot: File,
    private val blockedDirs: List<File> = emptyList(),
    private val permissionGranted: () -> Boolean = { true },
    private val onFileWritten: (File, String) -> Unit = { _, _ -> }
) {
    companion object {
        const val DEFAULT_MAX_LIST_ENTRIES = 200
        private val WRITABLE_MEDIA_PREFIXES = listOf(
            "Android/media",
            "DCIM",
            "Pictures",
            "Movies",
            "Music",
            "Download",
            "Documents"
        )

        fun forAndroid(context: Context): ConfinedStorage {
            val appCtx = context.applicationContext
            @Suppress("DEPRECATION")
            val root = Environment.getExternalStorageDirectory()
            val blocked = buildList {
                add(appCtx.filesDir)
                add(appCtx.cacheDir)
                add(appCtx.codeCacheDir)
                add(appCtx.noBackupFilesDir)
                appCtx.applicationInfo?.dataDir?.let { add(File(it)) }
                appCtx.externalCacheDir?.let { add(it) }
                appCtx.getExternalFilesDir(null)?.let { add(it) }
            }
            return ConfinedStorage(
                allowedRoot = root,
                blockedDirs = blocked,
                permissionGranted = { hasStoragePermission(appCtx) },
                onFileWritten = { file, mime ->
                    try {
                        MediaScannerConnection.scanFile(appCtx, arrayOf(file.path), arrayOf(mime), null)
                    } catch (_: Exception) {
                    }
                }
            )
        }

        fun hasStoragePermission(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    Environment.isExternalStorageManager()
                } catch (_: Exception) {
                    false
                }
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }

        private fun guessMimeType(name: String): String =
            when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
                "opus" -> "audio/ogg"
                "ogg" -> "audio/ogg"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "wav" -> "audio/wav"
                "aac" -> "audio/aac"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "mp4" -> "video/mp4"
                "pdf" -> "application/pdf"
                "txt", "log", "json", "lua" -> "text/plain"
                else -> "application/octet-stream"
            }
    }

    private val canonicalRoot: File by lazy { allowedRoot.canonicalFile }
    private val canonicalBlocked: List<File> by lazy {
        blockedDirs.mapNotNull { dir ->
            try {
                dir.canonicalFile
            } catch (_: Exception) {
                null
            }
        }
    }

    fun resolveConfined(rawPath: String, allowRoot: Boolean = false): File? {
        if (rawPath.contains('\u0000') || rawPath.contains('\\')) return null
        if (rawPath.any { it.code < 0x20 }) return null
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) {
            return if (allowRoot) canonicalRoot else null
        }
        val segments = trimmed.split('/')
        if (segments.any { it == ".." }) return null

        val candidate = if (trimmed.startsWith("/")) {
            File(trimmed)
        } else {
            File(canonicalRoot, trimmed)
        }
        val canonical = try {
            candidate.canonicalFile
        } catch (_: Exception) {
            return null
        }
        val rootPath = canonicalRoot.path
        val targetPath = canonical.path
        val isRoot = targetPath == rootPath
        if (isRoot && !allowRoot) return null
        if (!isRoot && !targetPath.startsWith(rootPath + File.separator)) return null
        if (isBlockedPath(canonical)) return null
        return canonical
    }

    fun resolve(rawPath: String): Pair<String?, String?> {
        if (!permissionGranted()) return null to "storage permission not granted"
        val file = resolveConfined(rawPath, allowRoot = false) ?: return null to "path denied"
        if (!file.exists()) return null to "file not found"
        return file.path to null
    }

    fun list(rawPath: String, maxEntries: Int = DEFAULT_MAX_LIST_ENTRIES): Pair<List<StorageEntry>?, String?> {
        if (!permissionGranted()) return null to "storage permission not granted"
        val dir = resolveConfined(rawPath, allowRoot = true) ?: return null to "path denied"
        if (!dir.exists() || !dir.isDirectory) return null to "not a directory"
        val limit = maxEntries.coerceIn(1, 500)
        val rootPrefix = canonicalRoot.path + File.separator
        return try {
            val files = dir.listFiles().orEmpty()
                .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
            val out = ArrayList<StorageEntry>(minOf(files.size, limit))
            for (file in files) {
                if (out.size >= limit) break
                val canonical = try {
                    file.canonicalFile
                } catch (_: Exception) {
                    continue
                }
                if (!canonical.path.startsWith(rootPrefix) || isBlockedPath(canonical)) continue
                out.add(
                    StorageEntry(
                        name = file.name,
                        relativePath = canonical.path.removePrefix(rootPrefix).replace(File.separatorChar, '/'),
                        isDirectory = file.isDirectory,
                        sizeBytes = if (file.isFile) file.length() else 0L,
                        lastModifiedMs = file.lastModified()
                    )
                )
            }
            out to null
        } catch (_: Exception) {
            null to "list failed"
        }
    }

    fun readMem(
        rawPath: String,
        memStore: MemStore,
        moduleId: String? = null,
        maxModuleBytes: Long? = null,
        maxGlobalBytes: Long? = null,
        currentExternalGlobalBytes: Long = 0L,
        currentExternalModuleBytes: Long = 0L
    ): Pair<String?, String?> {
        if (!permissionGranted()) return null to "storage permission not granted"
        val file = resolveConfined(rawPath, allowRoot = false) ?: return null to "path denied"
        if (!file.exists() || !file.isFile) return null to "file not found"
        val maxCap = buildList {
            add(MemStore.MAX_ITEM_BYTES.toLong())
            maxGlobalBytes?.let { add(it) }
            maxModuleBytes?.let { add(it) }
        }.minOrNull()?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: MemStore.MAX_ITEM_BYTES
        if (maxCap <= 0) return null to "quota exceeded"
        if (file.length() > maxCap.toLong()) return null to "file exceeds RAM limit"

        val bytes = try {
            file.inputStream().use { input ->
                readStreamBoundedBytes(input, maxCap)
            }
        } catch (_: Exception) {
            return null to "read failed"
        } ?: return null to "file exceeds RAM limit"

        val memId = memStore.put(
            bytes = bytes,
            mimeType = guessMimeType(file.name),
            displayName = file.name,
            moduleId = moduleId,
            ttlMs = MemStore.DEFAULT_TTL_MS,
            maxModuleBytes = maxModuleBytes,
            maxGlobalBytes = maxGlobalBytes,
            currentExternalGlobalBytes = currentExternalGlobalBytes,
            currentExternalModuleBytes = currentExternalModuleBytes
        ) ?: return null to "quota exceeded"
        return memId to null
    }

    fun writeMedia(rawPath: String, memId: String, memStore: MemStore): Pair<Boolean, String?> {
        if (!permissionGranted()) return false to "storage permission not granted"
        val target = resolveConfined(rawPath, allowRoot = false) ?: return false to "path denied"
        if (!isWritableMediaPath(target)) return false to "write restricted to media folders"
        val entry = memStore.get(memId) ?: return false to "mem entry missing or expired"
        return try {
            val parent = target.parentFile ?: return false to "invalid parent"
            if (!parent.exists() && !parent.mkdirs()) return false to "mkdir failed"
            val rechecked = resolveConfined(rawPath, allowRoot = false) ?: return false to "path denied"
            if (!isWritableMediaPath(rechecked)) return false to "write restricted to media folders"
            FileOutputStream(rechecked).use { fos ->
                fos.write(entry.bytes)
                fos.flush()
            }
            onFileWritten(rechecked, entry.mimeType.ifBlank { guessMimeType(rechecked.name) })
            true to null
        } catch (_: Exception) {
            false to "write failed"
        }
    }

    private fun isBlockedPath(canonical: File): Boolean {
        val path = canonical.path
        for (blocked in canonicalBlocked) {
            val bp = blocked.path
            if (path == bp || path.startsWith(bp + File.separator)) return true
        }
        val rootPrefix = canonicalRoot.path + File.separator
        if (!path.startsWith(rootPrefix)) return false
        val relLower = path.removePrefix(rootPrefix)
            .replace(File.separatorChar, '/')
            .lowercase(Locale.US)
        return relLower == "android/data" ||
            relLower.startsWith("android/data/") ||
            relLower == "android/obb" ||
            relLower.startsWith("android/obb/")
    }

    private fun isWritableMediaPath(canonical: File): Boolean {
        val rootPrefix = canonicalRoot.path + File.separator
        if (!canonical.path.startsWith(rootPrefix)) return false
        val relLower = canonical.path.removePrefix(rootPrefix)
            .replace(File.separatorChar, '/')
            .lowercase(Locale.US)
        return WRITABLE_MEDIA_PREFIXES.any { prefix ->
            val p = prefix.lowercase(Locale.US)
            relLower.startsWith("$p/")
        }
    }
}
