package com.efroni.multispeaker

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.service.notification.NotificationListenerService
import androidx.compose.runtime.mutableStateListOf

/** שירות ריק: הרשאת "גישה להתראות" נדרשת כדי לראות ולשלוט בנגנים אחרים (Spotify, Metrolist...). הכול מקומי, לא נשמר ולא נשלח. */
class MediaWatcherService : NotificationListenerService()

object MediaWatcher {
    val sessions = mutableStateListOf<MediaController>()
    private var started = false

    fun hasAccess(ctx: Context): Boolean =
        android.provider.Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")
            ?.contains(ctx.packageName) == true

    fun refresh(ctx: Context) {
        if (!hasAccess(ctx)) { sessions.clear(); return }
        val msm = ctx.getSystemService(MediaSessionManager::class.java)
        val cn = ComponentName(ctx, MediaWatcherService::class.java)
        try {
            sessions.clear()
            sessions.addAll(msm.getActiveSessions(cn).filter { it.packageName != ctx.packageName })
            if (!started) {
                started = true
                msm.addOnActiveSessionsChangedListener({ list ->
                    sessions.clear()
                    list?.filter { it.packageName != ctx.packageName }?.let { sessions.addAll(it) }
                }, cn)
            }
        } catch (_: SecurityException) { sessions.clear() }
    }
}
