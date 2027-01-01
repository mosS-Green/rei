package com.anonymousx97.rei.session

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.anonymousx97.rei.R
import com.anonymousx97.rei.manager.LogBuffer
import com.anonymousx97.rei.service.PromptStyle
import org.json.JSONObject

/**
 * Posts silent (`IMPORTANCE_LOW`, non-floating) per-session notifications when a module command
 * finishes outside `STRONG` context, in-place discarded notices when RAM quotas/TTL evict a
 * payload, and an optional `"Dump Screen"` helper notification.
 *
 * Never places chat text, reply snippets, or command output inside any notification.
 */
internal object SessionNotificationHelper {
    const val CHANNEL_ID = "rei_deferred_sessions"
    const val CHANNEL_CUSTOM_ALERT_ID = "rei_custom_alerts"

    const val ACTION_INSERT = "com.anonymousx97.rei.action.SESSION_INSERT"
    const val ACTION_SEND = "com.anonymousx97.rei.action.SESSION_SEND"
    const val ACTION_COPY = "com.anonymousx97.rei.action.SESSION_COPY"
    const val ACTION_DISCARD = "com.anonymousx97.rei.action.SESSION_DISCARD"
    const val ACTION_DUMP_SCREEN = "com.anonymousx97.rei.action.DUMP_SCREEN"
    const val ACTION_CUSTOM_BTN = "com.anonymousx97.rei.action.CUSTOM_NOTIF_BTN"
    const val ACTION_CUSTOM_TAP = "com.anonymousx97.rei.action.CUSTOM_NOTIF_TAP"
    const val ACTION_CUSTOM_DISMISS = "com.anonymousx97.rei.action.CUSTOM_NOTIF_DISMISS"
    const val EXTRA_SESSION_ID = "session_id"
    const val EXTRA_NOTIFICATION_ID = "notification_id"
    const val EXTRA_CUSTOM_NOTIF_ID = "custom_notif_id"
    const val EXTRA_CUSTOM_ACTION_ID = "custom_action_id"
    const val DUMP_HELPER_NOTIFICATION_ID = 9_999

    private const val REQUEST_CODE_INSERT = 1
    private const val REQUEST_CODE_COPY = 2
    private const val REQUEST_CODE_DISCARD = 3
    private const val REQUEST_CODE_DUMP_HELPER = 4
    private const val REQUEST_CODE_SEND = 5
    private const val REQUEST_CODE_STRIDE = 8
    private const val CUSTOM_REQUEST_CODE_BASE = 200_000
    private const val CUSTOM_REQUEST_CODE_STRIDE = 8
    private const val MAX_CUSTOM_BUTTONS = 3

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.session_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.session_channel_desc)
                    setShowBadge(false)
                    enableVibration(false)
                    enableLights(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
            if (nm.getNotificationChannel(CHANNEL_CUSTOM_ALERT_ID) == null) {
                val alertChannel = NotificationChannel(
                    CHANNEL_CUSTOM_ALERT_ID,
                    context.getString(R.string.custom_notif_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.custom_notif_channel_desc)
                }
                nm.createNotificationChannel(alertChannel)
            }
        }
    }

    fun showDeferred(
        context: Context,
        session: BotSession,
        bodyRes: Int = R.string.session_notif_body,
        bodyText: String? = null,
        allowSendAction: Boolean = session.allowSendAction
    ): Boolean {
        val appContext = context.applicationContext
        return try {
            ensureChannel(appContext)
            val nmCompat = NotificationManagerCompat.from(appContext)
            if (!nmCompat.areNotificationsEnabled()) {
                LogBuffer.log("Session", "notification disabled (id=${session.id.take(8)})")
                return false
            }

            val insertIntent = actionPendingIntent(
                appContext, session.notificationId, ACTION_INSERT, session.id, REQUEST_CODE_INSERT
            )
            val copyIntent = actionPendingIntent(
                appContext, session.notificationId, ACTION_COPY, session.id, REQUEST_CODE_COPY
            )
            val discardIntent = actionPendingIntent(
                appContext, session.notificationId, ACTION_DISCARD, session.id, REQUEST_CODE_DISCARD
            )

            val pal = PromptStyle.palette(appContext)
            val accentColor = pal.primary
            val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(accentColor)
                .setContentTitle(appContext.getString(R.string.session_notif_title, session.trigger))
                .setContentText(bodyText ?: appContext.getString(bodyRes))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .setSound(null)
                .setDeleteIntent(discardIntent)
            if (allowSendAction) {
                val sendIntent = actionPendingIntent(
                    appContext, session.notificationId, ACTION_SEND, session.id, REQUEST_CODE_SEND
                )
                builder.addAction(
                    0,
                    styledActionLabel(appContext.getString(R.string.session_action_send), pal.onSurface),
                    sendIntent
                )
            }
            val notification = builder
                .addAction(
                    0,
                    styledActionLabel(appContext.getString(R.string.session_action_insert), pal.onSurface),
                    insertIntent
                )
                .addAction(
                    0,
                    styledActionLabel(appContext.getString(R.string.session_action_copy), pal.secondary),
                    copyIntent
                )
                .build()

            nmCompat.notify(session.notificationId, notification)
            true
        } catch (e: SecurityException) {
            LogBuffer.log("Session", "notification denied (id=${session.id.take(8)})")
            false
        } catch (e: Exception) {
            LogBuffer.log("Session", "notification failed (${e.javaClass.simpleName})")
            false
        }
    }

    /**
     * Updates an existing deferred notification in-place with no action buttons when a payload
     * is discarded due to RAM quota, `onTrimMemory`, screen lock, or TTL expiry.
     */
    fun showDiscarded(context: Context, session: BotSession, reason: String): Boolean {
        val appContext = context.applicationContext
        return try {
            ensureChannel(appContext)
            val nmCompat = NotificationManagerCompat.from(appContext)
            if (!nmCompat.areNotificationsEnabled()) return false

            val pal = PromptStyle.palette(appContext)
            val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(pal.primary)
                .setContentTitle(appContext.getString(R.string.session_notif_title_discarded, session.trigger))
                .setContentText(reason)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setSound(null)
                .build()

            nmCompat.notify(session.notificationId, notification)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun showDumpHelper(context: Context): Boolean {
        val appContext = context.applicationContext
        return try {
            ensureChannel(appContext)
            val nmCompat = NotificationManagerCompat.from(appContext)
            if (!nmCompat.areNotificationsEnabled()) return false

            val dumpIntent = PendingIntent.getBroadcast(
                appContext,
                DUMP_HELPER_NOTIFICATION_ID * REQUEST_CODE_STRIDE + REQUEST_CODE_DUMP_HELPER,
                Intent(appContext, SessionActionReceiver::class.java).apply {
                    action = ACTION_DUMP_SCREEN
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val pal = PromptStyle.palette(appContext)
            val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(pal.primary)
                .setContentTitle(appContext.getString(R.string.dump_notif_title))
                .setContentText(appContext.getString(R.string.dump_notif_body))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setSound(null)
                .addAction(
                    0,
                    styledActionLabel(appContext.getString(R.string.dump_notif_action), pal.onSurface),
                    dumpIntent
                )
                .build()

            nmCompat.notify(DUMP_HELPER_NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun cancelDumpHelper(context: Context) {
        cancel(context, DUMP_HELPER_NOTIFICATION_ID)
    }

    fun showCustom(context: Context, specJson: String): Boolean {
        val appContext = context.applicationContext
        return try {
            val spec = JSONObject(specJson)
            val notifId = spec.optInt("id", -1)
            if (notifId <= 0) return false
            val title = spec.optString("title", "")
            val body = spec.optString("body", "")
            val subText = if (spec.isNull("sub_text")) null else spec.optString("sub_text", "").takeIf { it.isNotEmpty() }
            val bigText = if (spec.isNull("big_text")) null else spec.optString("big_text", "").takeIf { it.isNotEmpty() }
            val ongoing = spec.optBoolean("ongoing", false)
            val autoCancel = spec.optBoolean("auto_cancel", true)
            val silent = spec.optBoolean("silent", true)
            val hasTap = spec.optBoolean("has_tap", false)
            val hasDismiss = spec.optBoolean("has_dismiss", false)

            ensureChannel(appContext)
            val nmCompat = NotificationManagerCompat.from(appContext)
            if (!nmCompat.areNotificationsEnabled()) {
                LogBuffer.log("Notif", "notifications disabled (id=$notifId)")
                return false
            }

            val channelId = if (silent) CHANNEL_ID else CHANNEL_CUSTOM_ALERT_ID
            val priority = if (silent) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT
            val pal = PromptStyle.palette(appContext)
            val builder = NotificationCompat.Builder(appContext, channelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(pal.primary)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(priority)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setOngoing(ongoing)
                .setAutoCancel(autoCancel)
                .setOnlyAlertOnce(true)
            if (silent) {
                builder.setSilent(true).setSound(null)
            }
            if (subText != null) {
                builder.setSubText(subText)
            }
            if (bigText != null) {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            }
            spec.optJSONObject("progress")?.let { p ->
                val max = p.optInt("max", 100).coerceAtLeast(0)
                val current = p.optInt("current", 0).coerceIn(0, max)
                val indeterminate = p.optBoolean("indeterminate", false)
                builder.setProgress(max, current, indeterminate)
            }
            if (hasTap) {
                builder.setContentIntent(
                    customPendingIntent(appContext, notifId, ACTION_CUSTOM_TAP, "", 1)
                )
            }
            if (hasDismiss) {
                builder.setDeleteIntent(
                    customPendingIntent(appContext, notifId, ACTION_CUSTOM_DISMISS, "", 2)
                )
            }
            val buttons = spec.optJSONArray("buttons")
            if (buttons != null && buttons.length() > 0) {
                val count = buttons.length().coerceAtMost(MAX_CUSTOM_BUTTONS)
                for (i in 0 until count) {
                    val btn = buttons.optJSONObject(i) ?: continue
                    val actionId = btn.optString("id", "btn_$i").ifBlank { "btn_$i" }
                    val label = btn.optString("label", "")
                    if (label.isBlank()) continue
                    builder.addAction(
                        0,
                        styledActionLabel(label, pal.onSurface),
                        customPendingIntent(appContext, notifId, ACTION_CUSTOM_BTN, actionId, 3 + i)
                    )
                }
            }
            nmCompat.notify(notifId, builder.build())
            true
        } catch (_: SecurityException) {
            false
        } catch (e: Exception) {
            LogBuffer.log("Notif", "custom notification failed (${e.javaClass.simpleName})")
            false
        }
    }

    fun cancel(context: Context, notificationId: Int) {
        try {
            NotificationManagerCompat.from(context.applicationContext).cancel(notificationId)
        } catch (_: Exception) {
        }
    }

    private fun styledActionLabel(label: String, color: Int): CharSequence =
        SpannableString(label).apply {
            setSpan(ForegroundColorSpan(color), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

    private fun customPendingIntent(
        context: Context,
        notificationId: Int,
        action: String,
        actionId: String,
        codeOffset: Int
    ): PendingIntent {
        val intent = Intent(context, SessionActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_CUSTOM_NOTIF_ID, notificationId)
            if (actionId.isNotEmpty()) {
                putExtra(EXTRA_CUSTOM_ACTION_ID, actionId)
            }
        }
        val requestCode = CUSTOM_REQUEST_CODE_BASE + ((notificationId and 0x0FFF) * CUSTOM_REQUEST_CODE_STRIDE) + codeOffset
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun actionPendingIntent(
        context: Context,
        notificationId: Int,
        action: String,
        sessionId: String,
        codeOffset: Int
    ): PendingIntent {
        val intent = Intent(context, SessionActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_SESSION_ID, sessionId)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        }
        val requestCode = notificationId * REQUEST_CODE_STRIDE + codeOffset
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
