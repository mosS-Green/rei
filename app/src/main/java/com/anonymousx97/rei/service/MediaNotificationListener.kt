package com.anonymousx97.rei.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.mem.MemStore
import com.anonymousx97.rei.mem.readStreamBoundedBytes
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Minimal on-demand `NotificationListenerService` skeleton.
 *
 * Keeps `onNotificationPosted` / `onNotificationRemoved` completely empty (zero background work)
 * and only queries active media sessions (or `MediaStyle`/`CATEGORY_TRANSPORT` notifications as a
 * fallback) when Python requests `sdk.now_playing()`. Never reads chat/OTP notifications and never
 * logs track metadata.
 */
class MediaNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val pkg = posted.packageName ?: return
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return
        val notif = posted.notification ?: return
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val app = application as? ReiApp ?: return
        if (!app.isRuntimeReady || app.securityGuard.isPaused()) return
        if (!app.moduleRuntime.hasEventListeners("com.whatsapp", "whatsapp_voice_note")) return

        val extras = notif.extras ?: return
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val lower = text.lowercase()
        val looksLikeVoiceNote = lower.contains("voice message") ||
            lower.contains("voice note") ||
            lower.contains("🎤") ||
            lower.contains("audio (")
        if (!looksLikeVoiceNote) return

        val key = "${posted.key}:${posted.postTime}"
        if (!recentVoiceKeys.add(key)) return
        if (recentVoiceKeys.size > 32) recentVoiceKeys.clear()

        // Wait briefly off-thread so WhatsApp finishes flushing the .opus file to disk.
        voiceNoteHandler.postDelayed({
            if (!app.isRuntimeReady || app.securityGuard.isPaused()) return@postDelayed
            app.backendExecutor.execute {
                if (!app.isRuntimeReady || app.securityGuard.isPaused()) return@execute
                val payload = JSONObject().put("pkg", pkg).put("post_time", posted.postTime).toString()
                app.moduleRuntime.dispatchEvent("com.whatsapp", "whatsapp_voice_note", payload)
            }
        }, 1_500L)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = Unit

    companion object {
        private const val ENABLED_NOTIFICATION_LISTENERS = "enabled_notification_listeners"
        private const val MAX_ART_BYTES = 2 * 1024 * 1024
        private const val MAX_ICON_PX = 128

        @Volatile
        private var instance: MediaNotificationListener? = null
        private val voiceNoteHandler = Handler(Looper.getMainLooper())
        private val recentVoiceKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

        fun hasNotificationAccess(context: Context): Boolean = try {
            val flat = Settings.Secure.getString(
                context.applicationContext.contentResolver,
                ENABLED_NOTIFICATION_LISTENERS
            ).orEmpty()
            val component = ComponentName(context.applicationContext, MediaNotificationListener::class.java)
            flat.split(':').any { entry ->
                entry.equals(component.flattenToString(), ignoreCase = false) ||
                    entry.equals(component.flattenToShortString(), ignoreCase = false)
            }
        } catch (_: Exception) {
            false
        }

        /**
         * Reads raw Now Playing metadata (and optional album art / app icon `mem_id`s) off the
         * main thread. Returns `(json, null)` (with `null` JSON if nothing is playing), or
         * `(null, errorCode)` when Notification Access is missing.
         */
        fun readNowPlaying(
            app: ReiApp,
            moduleId: String?,
            includeArt: Boolean
        ): Pair<JSONObject?, String?> {
            if (!hasNotificationAccess(app)) return null to "notification_access_required"
            val component = ComponentName(app, MediaNotificationListener::class.java)
            val fromSession = readFromMediaSessions(app, component, moduleId, includeArt)
            if (fromSession != null) return fromSession to null
            return readFromMediaNotifications(app, moduleId, includeArt) to null
        }

        private fun readFromMediaSessions(
            app: ReiApp,
            component: ComponentName,
            moduleId: String?,
            includeArt: Boolean
        ): JSONObject? {
            val controllers = try {
                val msm = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                    ?: return null
                msm.getActiveSessions(component)
            } catch (_: SecurityException) {
                return null
            } catch (_: Exception) {
                return null
            }
            if (controllers.isEmpty()) return null
            val chosen = controllers.maxByOrNull { scoreController(it) } ?: return null
            val meta = chosen.metadata ?: return null
            val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                    ?.takeIf { it.isNotBlank() }
                ?: return null
            val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
                ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                    ?.takeIf { it.isNotBlank() }
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                    .orEmpty()
            val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM)
                ?.takeIf { it.isNotBlank() }
                .orEmpty()
            val durationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
            val pb = chosen.playbackState
            val stateName = playbackStateName(pb?.state ?: PlaybackState.STATE_NONE)
            val positionMs = computePositionMs(pb, durationMs)
            val pkg = chosen.packageName.orEmpty()
            val artBmp = if (includeArt) extractMetadataArt(app, meta, pkg) else null
            return buildJson(app, pkg, title, artist, album, stateName, positionMs, durationMs, artBmp, moduleId, includeArt)
        }

        @Suppress("DEPRECATION")
        private fun readFromMediaNotifications(
            app: ReiApp,
            moduleId: String?,
            includeArt: Boolean
        ): JSONObject? {
            val live = instance ?: return null
            val sbns = try {
                live.activeNotifications
            } catch (_: Exception) {
                return null
            } ?: return null
            val candidate = sbns.firstOrNull { sbn ->
                val n = sbn.notification ?: return@firstOrNull false
                val ex = n.extras ?: return@firstOrNull false
                n.category == Notification.CATEGORY_TRANSPORT || ex.containsKey(Notification.EXTRA_MEDIA_SESSION)
            } ?: return null
            val n = candidate.notification ?: return null
            val ex = n.extras ?: return null
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }
                ?: return null
            val artist = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val album = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
            val artBmp = if (includeArt) {
                try {
                    drawableToBitmap(n.getLargeIcon()?.loadDrawable(app))
                } catch (_: Exception) {
                    ex.getParcelable(Notification.EXTRA_LARGE_ICON) as? Bitmap
                }
            } else null
            return buildJson(app, candidate.packageName.orEmpty(), title, artist, album, "unknown", 0L, 0L, artBmp, moduleId, includeArt)
        }

        private fun scoreController(controller: MediaController): Int {
            val hasTitle = !controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() ||
                !controller.metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).isNullOrBlank()
            if (!hasTitle) return -1
            return when (controller.playbackState?.state) {
                PlaybackState.STATE_PLAYING -> 4
                PlaybackState.STATE_BUFFERING -> 3
                PlaybackState.STATE_PAUSED -> 2
                else -> 1
            }
        }

        private fun playbackStateName(state: Int): String = when (state) {
            PlaybackState.STATE_PLAYING -> "playing"
            PlaybackState.STATE_PAUSED -> "paused"
            PlaybackState.STATE_BUFFERING -> "buffering"
            PlaybackState.STATE_STOPPED -> "stopped"
            else -> "unknown"
        }

        private fun computePositionMs(state: PlaybackState?, durationMs: Long): Long {
            if (state == null || state.position < 0L) return 0L
            val base = state.position
            val computed = if (state.state == PlaybackState.STATE_PLAYING && state.lastPositionUpdateTime > 0L) {
                val elapsed = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime).coerceAtLeast(0L)
                base + (elapsed * state.playbackSpeed).toLong()
            } else {
                base
            }
            return if (durationMs > 0L) computed.coerceIn(0L, durationMs) else computed.coerceAtLeast(0L)
        }

        private fun extractMetadataArt(app: ReiApp, meta: MediaMetadata, pkg: String): Bitmap? {
            meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)?.let { return it }
            meta.getBitmap(MediaMetadata.METADATA_KEY_ART)?.let { return it }
            meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)?.let { return it }
            val uriStr = meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?: meta.getString(MediaMetadata.METADATA_KEY_ART_URI)
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            if (!uriStr.isNullOrBlank() && uriStr.startsWith("content://")) {
                try {
                    val bytes = app.contentResolver.openInputStream(Uri.parse(uriStr))?.use {
                        readStreamBoundedBytes(it, MAX_ART_BYTES)
                    }
                    if (bytes != null) return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } catch (_: Exception) {
                }
            }
            // Fallback to active MediaStyle notification largeIcon from same package.
            val sbns = try { instance?.activeNotifications } catch (_: Exception) { null } ?: return null
            val match = sbns.firstOrNull { it.packageName == pkg && it.notification?.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true }
            return try {
                drawableToBitmap(match?.notification?.getLargeIcon()?.loadDrawable(app))
            } catch (_: Exception) {
                null
            }
        }

        private fun buildJson(
            app: ReiApp,
            pkg: String,
            title: String,
            artist: String,
            album: String,
            state: String,
            positionMs: Long,
            durationMs: Long,
            artBmp: Bitmap?,
            moduleId: String?,
            includeArt: Boolean
        ): JSONObject {
            val appName = try {
                val info = app.packageManager.getApplicationInfo(pkg, 0)
                app.packageManager.getApplicationLabel(info).toString()
            } catch (_: Exception) {
                pkg
            }
            val obj = JSONObject()
                .put("title", title)
                .put("artist", artist)
                .put("album", album)
                .put("package", pkg)
                .put("app_name", appName)
                .put("state", state)
                .put("position_ms", positionMs)
                .put("duration_ms", durationMs)
            if (includeArt) {
                val artId = artBmp?.let { storeBitmap(app, it, Bitmap.CompressFormat.JPEG, 88, "image/jpeg", "art.jpg", moduleId) }
                val iconBmp = if (pkg.isNotBlank()) try {
                    drawableToBitmap(app.packageManager.getApplicationIcon(pkg), MAX_ICON_PX)
                } catch (_: Exception) { null } else null
                val iconId = iconBmp?.let { bmp ->
                    try {
                        storeBitmap(app, bmp, Bitmap.CompressFormat.PNG, 100, "image/png", "icon.png", moduleId)
                    } finally {
                        bmp.recycle()
                    }
                }
                obj.put("art_mem_id", artId ?: JSONObject.NULL)
                obj.put("icon_mem_id", iconId ?: JSONObject.NULL)
            }
            return obj
        }

        private fun storeBitmap(
            app: ReiApp,
            bitmap: Bitmap,
            format: Bitmap.CompressFormat,
            quality: Int,
            mime: String,
            name: String,
            moduleId: String?
        ): String? = try {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(format, quality, out)) return null
            val bytes = out.toByteArray()
            val extModule = moduleId?.let { app.sessionManager.modulePayloadBytes(it) } ?: 0L
            app.memStore.put(
                bytes = bytes,
                mimeType = mime,
                displayName = name,
                moduleId = moduleId,
                ttlMs = MemStore.DEFAULT_TTL_MS,
                maxGlobalBytes = app.ramPolicy.getMaxRamBytes(),
                currentExternalGlobalBytes = app.currentNonMemRamBytes(),
                currentExternalModuleBytes = extModule
            )
        } catch (_: Exception) {
            null
        }

        private fun drawableToBitmap(drawable: Drawable?, maxPx: Int = 512): Bitmap? {
            if (drawable == null) return null
            if (drawable is BitmapDrawable && drawable.bitmap != null &&
                drawable.bitmap.width <= maxPx && drawable.bitmap.height <= maxPx
            ) {
                return drawable.bitmap.copy(Bitmap.Config.ARGB_8888, false)
            }
            val w = drawable.intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(maxPx) ?: maxPx.coerceAtMost(128)
            val h = drawable.intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(maxPx) ?: maxPx.coerceAtMost(128)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, w, h)
            drawable.draw(canvas)
            return bmp
        }
    }
}
