package com.efroni.multispeaker

import android.Manifest
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val engine = Player.engine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val am = getSystemService(AudioManager::class.java)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme { Screen(am) }
            }
        }
    }

    @Composable
    fun Screen(am: AudioManager) {
        val channels = remember { mutableStateListOf<Channel>() }
        var master by remember { mutableFloatStateOf(engine.master) }
        var errs by remember { mutableStateOf(listOf<String>()) }
        var tab by remember { mutableIntStateOf(0) }
        var rev by remember { mutableIntStateOf(0) }   // מרענן את כרטיסי הרמקולים אחרי פעולה מרוכזת

        fun refresh() {
            val devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter { it.type in Engine.SUPPORTED }
            val old = channels.associateBy { it.device.id }
            val prefs = getSharedPreferences("channels", MODE_PRIVATE)
            channels.clear()
            devs.forEach {
                channels.add(old[it.id] ?: Channel(it).also { c ->
                    c.volume = prefs.getFloat("${c.key}.vol", 1f)
                    c.delayMs = prefs.getInt("${c.key}.delay", 0)
                    c.enabled = prefs.getBoolean("${c.key}.on", false)
                    c.muted = prefs.getBoolean("${c.key}.mute", false)
                    c.mode = prefs.getInt("${c.key}.mode", 0)
                    c.setEqAll(FloatArray(EqSpec.FREQS.size) { i -> prefs.getFloat("${c.key}.eq$i", 0f) })
                })
            }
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

        fun play(index: Int = -1) = Player.play(this@MainActivity, channels, index)

        LazyColumn(
            Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(painterResource(R.drawable.ic_logo), contentDescription = "Efroni Projects", modifier = Modifier.size(48.dp))
                    Column {
                        Text("רמקולים מרובים", style = MaterialTheme.typography.headlineSmall)
                        Text("Efroni Projects", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { picker.launch(arrayOf("audio/*")) }) { Text("הוסף שירים") }
                    OutlinedButton(onClick = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("הגדרות Bluetooth") }
                    OutlinedButton(onClick = { refresh() }) { Text("רענן") }
                }
            }

            item {
                TabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, { tab = 0 }, text = { Text("ניגון ותור") })
                    Tab(tab == 1, { tab = 1 }, text = { Text("ניהול רמקולים") })
                }
            }

            // ----- בקרת ניגון -----
            if (tab == 0) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(Player.status.ifEmpty { "בחר שירים והתחל" })
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(enabled = Player.active, onClick = { Player.prev() }) { Text("⏮") }
                            if (Player.active && !Player.paused) {
                                Button(onClick = { Player.pause() }) { Text("השהה") }
                            } else if (Player.active) {
                                Button(onClick = { Player.resume() }) { Text("המשך") }
                            } else {
                                Button(
                                    enabled = Player.queue.isNotEmpty() && channels.any { it.enabled },
                                    onClick = { play() }
                                ) { Text("נגן") }
                            }
                            OutlinedButton(enabled = Player.active, onClick = { Player.next() }) { Text("⏭") }
                            OutlinedButton(enabled = Player.active, onClick = { Player.stop() }) { Text("עצור") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(Player.shuffle, { Player.shuffle = !Player.shuffle }, { Text("ערבוב") })
                            FilterChip(
                                Player.repeat != 0,
                                { Player.repeat = (Player.repeat + 1) % 3 },
                                { Text(when (Player.repeat) { 1 -> "חזרה: הכול"; 2 -> "חזרה: שיר"; else -> "חזרה: כבוי" }) }
                            )
                        }
                        Text("עוצמה כללית ${(master * 100).toInt()}%")
                        Slider(master, { master = it; engine.master = it })
                        if (errs.isNotEmpty())
                            Text(errs.joinToString("\n"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            // ----- תור -----
            if (tab == 0) item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("תור (${Player.queue.size})", style = MaterialTheme.typography.titleMedium)
                    if (Player.queue.isNotEmpty()) TextButton(onClick = { Player.clear() }) { Text("נקה תור") }
                }
            }
            if (tab == 0) itemsIndexed(Player.queue.toList(), key = { _, t -> System.identityHashCode(t) }) { i, t ->
                val isCur = i == Player.current && Player.active
                Card(
                    Modifier.fillMaxWidth(),
                    colors = if (isCur) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    else CardDefaults.cardColors()
                ) {
                    Row(Modifier.padding(start = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            "${i + 1}. ${t.name}", Modifier.weight(1f),
                            fontWeight = if (isCur) FontWeight.Bold else null, maxLines = 2
                        )
                        TextButton(enabled = channels.any { it.enabled }, onClick = { play(i) }) { Text("▶") }
                        TextButton(onClick = { Player.move(i, -1) }) { Text("▲") }
                        TextButton(onClick = { Player.move(i, +1) }) { Text("▼") }
                        TextButton(onClick = { Player.remove(i) }) { Text("✕") }
                    }
                }
            }

            // ----- ניהול רמקולים -----
            if (tab == 1) item {
                val bt = channels.count { it.device.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                Text("התקני פלט שזוהו: ${channels.size} (חיצוניים: $bt)", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { channels.forEach { it.enabled = true }; save(); rev++ }) { Text("הפעל את כולם") }
                    OutlinedButton(onClick = { channels.forEach { it.muted = false }; save(); rev++ }) { Text("בטל השתקה") }
                    OutlinedButton(onClick = {
                        channels.forEach { it.volume = 1f; it.delayMs = 0; it.mode = 0; it.muted = false; it.setEqAll(FloatArray(5)) }
                        save(); rev++
                    }) { Text("אפס הכול") }
                }
            }
            if (tab == 1) items(channels.toList(), key = { it.device.id }) { ch ->
                var on by remember(ch, rev) { mutableStateOf(ch.enabled) }
                var mute by remember(ch, rev) { mutableStateOf(ch.muted) }
                var vol by remember(ch, rev) { mutableFloatStateOf(ch.volume) }
                var delay by remember(ch, rev) { mutableFloatStateOf(ch.delayMs.toFloat()) }
                var mode by remember(ch, rev) { mutableIntStateOf(ch.mode) }
                var eq by remember(ch, rev) { mutableStateOf(ch.eq.copyOf()) }
                var showEq by remember(ch, rev) { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(on, { on = it; ch.enabled = it; save() })
                            Text(Engine.name(ch.device), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            TextButton(onClick = { engine.testTone(ch.device) }) { Text("בדיקה 🔊") }
                        }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("עוצמה ${(vol * 100).toInt()}%", Modifier.weight(1f))
                            FilterChip(mute, { mute = !mute; ch.muted = mute; save() }, { Text("השתק") })
                        }
                        Slider(vol, { vol = it; ch.volume = it }, onValueChangeFinished = { save() })
                        Text("השהיה ${delay.toInt()} ms (לסנכרון בין רמקולים)")
                        Slider(delay, { delay = it; ch.delayMs = it.toInt() }, valueRange = 0f..500f, onValueChangeFinished = { save() })
                        Text("ערוץ שמע")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("סטריאו", "שמאל", "ימין", "מונו").forEachIndexed { i, label ->
                                FilterChip(mode == i, { mode = i; ch.mode = i; save() }, { Text(label) })
                            }
                        }
                        TextButton(onClick = { showEq = !showEq }) { Text(if (showEq) "הסתר אקולייזר ▲" else "אקולייזר ▼") }
                        if (showEq) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                EqSpec.PRESETS.forEach { (name, g) ->
                                    AssistChip(onClick = { eq = g.copyOf(); ch.setEqAll(g); save() }, label = { Text(name) })
                                }
                            }
                            EqSpec.LABELS.forEachIndexed { i, label ->
                                Text("$label: ${"%+.1f".format(eq[i])} dB")
                                Slider(
                                    eq[i],
                                    { v -> eq = eq.copyOf().also { it[i] = v }; ch.setEq(i, v) },
                                    valueRange = -EqSpec.RANGE..EqSpec.RANGE,
                                    onValueChangeFinished = { save() }
                                )
                            }
                            OutlinedButton(onClick = {
                                channels.forEach { it.setEqAll(ch.eq) }; save(); rev++
                            }) { Text("החל את האקולייזר הזה על כל הרמקולים") }
                        }
                    }
                }
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(36.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Efroni Projects", fontWeight = FontWeight.Bold)
                        Text("efroniprojects@gmail.com", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = {
                        try {
                            startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:efroniprojects@gmail.com"))
                                .putExtra(Intent.EXTRA_SUBJECT, "רמקולים מרובים - פנייה"))
                        } catch (_: Exception) {}
                    }) { Text("צור קשר") }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
