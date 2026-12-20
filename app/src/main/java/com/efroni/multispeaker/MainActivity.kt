package com.efroni.multispeaker

import android.Manifest
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val engine = Player.engine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Player.init(this)
        val am = getSystemService(AudioManager::class.java)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AppTheme { Root(am) }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun Root(am: AudioManager) {
        val channels = remember { mutableStateListOf<Channel>() }
        var master by remember { mutableFloatStateOf(engine.master) }
        var errs by remember { mutableStateOf(listOf<String>()) }
        var tab by remember { mutableIntStateOf(0) }
        var showPhone by remember { mutableStateOf(getSharedPreferences("ui", MODE_PRIVATE).getBoolean("phone", false)) }
        var rev by remember { mutableIntStateOf(0) }   // מרענן כרטיסים אחרי פעולה מרוכזת

        fun refresh() {
            val devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in Engine.SUPPORTED && (showPhone || it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) }
            val old = channels.associateBy { it.id }
            val prefs = getSharedPreferences("channels", MODE_PRIVATE)
            fun make(dev: AudioDeviceInfo?) = old[dev?.id ?: -1] ?: Channel(dev).also { c ->
                c.volume = prefs.getFloat("${c.key}.vol", 1f)
                c.delayMs = prefs.getInt("${c.key}.delay", 0)
                c.enabled = prefs.getBoolean("${c.key}.on", false)
                c.muted = prefs.getBoolean("${c.key}.mute", false)
                c.mode = prefs.getInt("${c.key}.mode", 0)
                c.setEqAll(FloatArray(EqSpec.FREQS.size) { i -> prefs.getFloat("${c.key}.eq$i", 0f) })
            }
            channels.clear()
            channels.add(make(null))            // מסלול המערכת (Dual Audio)
            devs.forEach { channels.add(make(it)) }
        }

        fun save() {
            val e = getSharedPreferences("channels", MODE_PRIVATE).edit()
            channels.forEach {
                e.putFloat("${it.key}.vol", it.volume).putInt("${it.key}.delay", it.delayMs).putBoolean("${it.key}.on", it.enabled)
                    .putBoolean("${it.key}.mute", it.muted).putInt("${it.key}.mode", it.mode)
                it.eq.forEachIndexed { i, g -> e.putFloat("${it.key}.eq$i", g) }
            }
            e.apply()
        }

        LaunchedEffect(Unit) { while (true) { errs = engine.errors; delay(500) } }

        DisposableEffect(Unit) {
            refresh()
            val cb = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(a: Array<out AudioDeviceInfo>) = refresh()
                override fun onAudioDevicesRemoved(r: Array<out AudioDeviceInfo>) = refresh()
            }
            am.registerAudioDeviceCallback(cb, null)
            onDispose { am.unregisterAudioDeviceCallback(cb) }
        }

        val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
        LaunchedEffect(Unit) {
            permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
            uris.forEach {
                try { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            }
            Player.add(this@MainActivity, uris)
        }

        Box(Modifier.fillMaxSize().background(Brand.Background).systemBarsPadding()) {
            Scaffold(
                containerColor = Color.Transparent,
                bottomBar = {
                    Column {
                        if (tab != 0) MiniPlayer()
                        NavigationBar(containerColor = Color.White.copy(alpha = 0.06f)) {
                            listOf("🎵" to "ניגון", "🔊" to "רמקולים", "🎛️" to "תרחישים", "🎧" to "מקורות", "ℹ️" to "אודות").forEachIndexed { i, (ic, label) ->
                                NavigationBarItem(
                                    selected = tab == i, onClick = { tab = i },
                                    icon = { Text(ic) }, label = { Text(label) }
                                )
                            }
                        }
                    }
                }
            ) { pad ->
                Box(Modifier.padding(pad)) {
                    when (tab) {
                        0 -> PlayerScreen(
                            channels, errs, master, { master = it; engine.master = it },
                            onAdd = { picker.launch(arrayOf("audio/*")) }, onGoSpeakers = { tab = 1 }
                        )
                        1 -> SpeakersScreen(channels, rev, ::save, { rev++ }, showPhone) {
                            showPhone = it
                            getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("phone", it).apply()
                            refresh()
                        }
                        2 -> ScenesScreen(channels, ::save) { rev++ }
                        3 -> SourcesScreen()
                        else -> AboutScreen(onWipe = {
                            Player.clear()
                            listOf("channels", "scenes", "queue").forEach { getSharedPreferences(it, MODE_PRIVATE).edit().clear().apply() }
                            channels.forEach { c ->
                                c.volume = 1f; c.delayMs = 0; c.enabled = false; c.muted = false; c.mode = 0
                                c.setEqAll(FloatArray(EqSpec.FREQS.size))
                            }
                            rev++
                        })
                    }
                }
            }
        }
    }
}
