package com.efroni.multispeaker

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.session.PlaybackState
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private data class MusicApp(val pkg: String, val label: String)

@Composable
fun SourcesScreen() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { MediaWatcher.refresh(ctx); tick++; delay(1000) } }
    val access = MediaWatcher.hasAccess(ctx)

    val apps = remember {
        val pm = ctx.packageManager
        val q = Intent("android.media.browse.MediaBrowserService")
        pm.queryIntentServices(q, 0).map { it.serviceInfo.packageName }.distinct()
            .filter { it != ctx.packageName }
            .map { MusicApp(it, pm.getApplicationLabel(pm.getApplicationInfo(it, 0)).toString()) }
    }

    // אפליקציות היצרנים של הרמקולים (קבוצות מובנות: PartyBoost, Party Connect וכו')
    val brandApps = remember {
        val pm = ctx.packageManager
        val keys = listOf("jbl", "sony", "music center", "soundcore", "anker", "bose", "marshall", "ultimate ears", "ue boom", "jvc", "harman", "samsung smartthings", "smartthings")
        pm.getInstalledApplications(0).mapNotNull {
            val l = pm.getApplicationLabel(it).toString()
            if (pm.getLaunchIntentForPackage(it.packageName) != null && keys.any { k -> l.lowercase().contains(k) }) MusicApp(it.packageName, l) else null
        }.filter { it.pkg != ctx.packageName }
    }

    LazyColumn(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            var lab by remember { mutableStateOf<Pair<List<RouteLab.R>, String>?>(null) }
            var msg by remember { mutableStateOf("") }
            GlassCard {
                Text("מעבדה: עוצמה לכל רמקול", style = MaterialTheme.typography.titleMedium)
                Text("בודק אם אנדרואיד נותן לאפליקציה לשלוט בעוצמה של כל רמקול בנפרד (Dual Audio). כל תוצאה, כולל סירוב, מוצגת כאן.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { lab = RouteLab.routes(ctx) }) { Text("סרוק נתיבי שמע") }
                lab?.let { (list, info) ->
                    Text(info, style = MaterialTheme.typography.bodySmall)
                    list.forEach { r ->
                        var v by remember(r.info.id) { mutableFloatStateOf(r.vol.toFloat()) }
                        Text("${r.name}  (${v.toInt()}/${r.max})", style = MaterialTheme.typography.bodyMedium)
                        Slider(v, { v = it }, valueRange = 0f..maxOf(1, r.max).toFloat(),
                            onValueChangeFinished = { msg = RouteLab.setVolume(ctx, r.info, v.toInt()) })
                    }
                }
                if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            GlassCard {
                Text("קבוצות רמקולים מובנות", style = MaterialTheme.typography.titleMedium)
                Text("Dual Audio וקבוצות של היצרן (PartyBoost, Party Connect ועוד) מנוהלות על ידי המערכת או אפליקציית היצרן. אפליקציה אחרת לא יכולה לשלוט בהן, אבל מכאן אפשר להגיע אליהן ישר. בקבוצת יצרן הטלפון רואה רק רמקול אחד.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("Bluetooth") }
                    OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.Panel.ACTION_VOLUME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("עוצמה לפי התקן") }
                }
                brandApps.forEach { a ->
                    OutlinedButton(onClick = {
                        ctx.packageManager.getLaunchIntentForPackage(a.pkg)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, modifier = Modifier.fillMaxWidth()) { Text("פתח: ${a.label}") }
                }
            }
        }
        item {
            GlassCard {
                Text("מקורות מוזיקה", style = MaterialTheme.typography.titleMedium)
                Text("פתח אפליקציית סטרימינג (Spotify, Metrolist ועוד) ושלוט בה מכאן. הכול מקומי: שום מידע לא נשמר ולא נשלח.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (!access) item {
            GlassCard {
                Text("כדי לראות ולשלוט בנגנים צריך לאשר \"גישה להתראות\" לאפליקציה (פעם אחת).", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("פתח הגדרות גישה") }
            }
        }
        items(MediaWatcher.sessions.toList(), key = { it.sessionToken.hashCode() }) { mc ->
            @Suppress("UNUSED_EXPRESSION") tick
            val md = mc.metadata
            val st = mc.playbackState
            val playing = st?.state == PlaybackState.STATE_PLAYING
            val label = try { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(mc.packageName, 0)).toString() } catch (_: Exception) { mc.packageName }
            GlassCard {
                Text(label, style = MaterialTheme.typography.labelMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    (md?.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART) as Bitmap?)?.let {
                        Image(it.asImageBitmap(), null, Modifier.size(56.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: "—", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST) ?: "", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { mc.transportControls.skipToPrevious() }) { Text("⏮") }
                    Button(onClick = { if (playing) mc.transportControls.pause() else mc.transportControls.play() }) { Text(if (playing) "⏸" else "▶") }
                    OutlinedButton(onClick = { mc.transportControls.skipToNext() }) { Text("⏭") }
                }
            }
        }
        if (access && MediaWatcher.sessions.isEmpty()) item {
            Text("אין כרגע נגן פעיל. פתח אפליקציה מהרשימה ולחץ ניגון.", style = MaterialTheme.typography.bodySmall)
        }
        item { Text("אפליקציות מוזיקה מותקנות", style = MaterialTheme.typography.titleSmall) }
        items(apps, key = { it.pkg }) { a ->
            OutlinedButton(onClick = {
                ctx.packageManager.getLaunchIntentForPackage(a.pkg)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, modifier = Modifier.fillMaxWidth()) { Text("פתח: ${a.label}") }
        }
    }
}
