package com.efroni.multispeaker

import android.content.Intent
import android.media.AudioDeviceInfo
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val listPad = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

// ============================== ניגון ==============================

@Composable
fun PlayerScreen(
    channels: List<Channel>,
    errs: List<String>,
    master: Float,
    onMaster: (Float) -> Unit,
    onAdd: () -> Unit,
    onGoSpeakers: () -> Unit
) {
    val ctx = LocalContext.current
    val spinning = Player.active && !Player.paused
    val rot = remember { Animatable(0f) }
    LaunchedEffect(spinning) {
        if (spinning) while (true) rot.animateTo(rot.value + 360f, tween(14000, easing = LinearEasing))
    }
    val canPlay = Player.queue.isNotEmpty() && channels.any { it.enabled }

    // התקדמות בשיר
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Player.active) {
        while (true) {
            durMs = if (Player.active) Player.engine.durationMs else 0L
            if (!dragging) posMs = if (Player.active) Player.engine.positionMs() else 0L
            kotlinx.coroutines.delay(250)
        }
    }

    LazyColumn(contentPadding = listPad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            GlassCard(highlight = Player.active) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(
                        painterResource(R.drawable.logo_gear), "Efroni Projects",
                        Modifier.size(170.dp).clip(CircleShape).rotate(rot.value),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        Player.queue.getOrNull(Player.current)?.takeIf { Player.active }?.name ?: "בחר שירים והתחל",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center, maxLines = 2
                    )
                    Text(Player.status, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    val shown = if (dragging) dragValue else posMs.toFloat()
                    Slider(
                        value = shown.coerceIn(0f, maxOf(durMs, 1L).toFloat()),
                        onValueChange = { dragging = true; dragValue = it },
                        onValueChangeFinished = { Player.seek(dragValue.toLong()); posMs = dragValue.toLong(); dragging = false },
                        valueRange = 0f..maxOf(durMs, 1L).toFloat(),
                        enabled = Player.active && durMs > 0
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(fmtTime(shown.toLong()), style = MaterialTheme.typography.bodySmall, color = Brand.Cyan)
                        Text(fmtTime(durMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RoundBtn("⏮", 44, enabled = Player.active) { Player.prev() }
                        RoundBtn("−10", 42, enabled = Player.active) { Player.skipBy(-10_000) }
                        RoundBtn(
                            if (Player.active && !Player.paused) "⏸" else "▶", 64,
                            enabled = Player.active || canPlay
                        ) {
                            when {
                                Player.active && !Player.paused -> Player.pause()
                                Player.active -> Player.resume()
                                else -> Player.play(ctx, channels)
                            }
                        }
                        RoundBtn("+10", 42, enabled = Player.active) { Player.skipBy(10_000) }
                        RoundBtn("⏭", 44, enabled = Player.active) { Player.next() }
                        RoundBtn("⏹", 44, enabled = Player.active) { Player.stop() }
                    }
                    if (Player.queue.isNotEmpty() && channels.none { it.enabled }) {
                        TextButton(onClick = onGoSpeakers) {
                            Text("סמן לפחות רמקול אחד כדי להתחיל  ›", color = Brand.Mint)
                        }
                    }
                }
            }
        }
        item {
            GlassCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(Player.shuffle, { Player.shuffle = !Player.shuffle }, { Text("ערבוב") })
                    FilterChip(
                        Player.repeat != 0, { Player.repeat = (Player.repeat + 1) % 3 },
                        { Text(when (Player.repeat) { 1 -> "חזרה: הכול"; 2 -> "חזרה: שיר"; else -> "חזרה: כבוי" }) }
                    )
                }
                Text("עוצמה כללית ${(master * 100).toInt()}%", Modifier.padding(top = 6.dp))
                Slider(master, onMaster)
                if (errs.isNotEmpty()) Text(errs.joinToString("\n"), color = MaterialTheme.colorScheme.error)
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("תור (${Player.queue.size})", style = MaterialTheme.typography.titleMedium)
                Row {
                    if (Player.queue.isNotEmpty()) TextButton(onClick = { Player.clear() }) { Text("נקה") }
                    Button(onClick = onAdd) { Text("＋ הוסף שירים") }
                }
            }
        }
        if (Player.queue.isEmpty()) item {
            Text(
                "התור ריק. הוסף שירים מהמכשיר, וסמן את הרמקולים שינגנו בלשונית \"רמקולים\".",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        itemsIndexed(Player.queue.toList(), key = { _, t -> System.identityHashCode(t) }) { i, t ->
            val cur = i == Player.current && Player.active
            GlassCard(highlight = cur) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", Modifier.width(28.dp), color = Brand.Cyan, fontWeight = FontWeight.Bold)
                    Text(t.name, Modifier.weight(1f), fontWeight = if (cur) FontWeight.Bold else null, maxLines = 2)
                    TextButton(enabled = channels.any { it.enabled }, onClick = { Player.play(ctx, channels, i) }) { Text("▶") }
                    TextButton(onClick = { Player.move(i, -1) }) { Text("▲") }
                    TextButton(onClick = { Player.move(i, +1) }) { Text("▼") }
                    TextButton(onClick = { Player.remove(i) }) { Text("✕") }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

private fun fmtTime(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun RoundBtn(label: String, size: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, shape = CircleShape,
        modifier = Modifier.size(size.dp), contentPadding = PaddingValues(0.dp)
    ) { Text(label, fontSize = (size / if (label.length > 1) 3.4 else 2.6).sp, maxLines = 1) }
}

/** נגן מיני שמופיע בלשוניות האחרות בזמן ניגון. */
@Composable
fun MiniPlayer() {
    if (!Player.active) return
    GlassCard(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), highlight = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.logo_gear), null, Modifier.size(36.dp).clip(CircleShape))
            Text(
                Player.queue.getOrNull(Player.current)?.name ?: "", Modifier.weight(1f).padding(horizontal = 10.dp),
                maxLines = 1, fontWeight = FontWeight.Bold
            )
            TextButton(onClick = { if (Player.paused) Player.resume() else Player.pause() }) {
                Text(if (Player.paused) "▶" else "⏸")
            }
            TextButton(onClick = { Player.next() }) { Text("⏭") }
        }
    }
}

// ============================== רמקולים ==============================

@Composable
fun SpeakersScreen(
    channels: List<Channel>, rev: Int, save: () -> Unit, bump: () -> Unit,
    showPhone: Boolean, onShowPhone: (Boolean) -> Unit
) {
    val engine = Player.engine
    val external = channels.count { it.device != null && it.device.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    val ctx = LocalContext.current
    LazyColumn(contentPadding = listPad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("רמקולים שזוהו: ${channels.size}  ·  חיצוניים: $external", style = MaterialTheme.typography.titleMedium)
            Text(
                "פעיל = ינגן בתור. כדי לחבר רמקול חדש, חבר אותו בהגדרות Bluetooth והוא יופיע כאן.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(showPhone, onShowPhone)
                Text("  הצג גם את רמקול הטלפון עצמו", style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { ctx.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("הגדרות Bluetooth") }
                OutlinedButton(onClick = { channels.forEach { it.enabled = true }; save(); bump() }) { Text("הפעל את כולם") }
                OutlinedButton(onClick = { channels.forEach { it.muted = false }; save(); bump() }) { Text("בטל השתקה") }
                OutlinedButton(onClick = {
                    channels.forEach { it.volume = 1f; it.delayMs = 0; it.mode = 0; it.muted = false; it.setEqAll(FloatArray(EqSpec.FREQS.size)) }
                    save(); bump()
                }) { Text("אפס הכול") }
            }
        }
        item { DiagCard() }
        item { CalibrationCard(channels, save, bump) }
        items(channels.toList(), key = { it.id }) { ch ->
            var on by remember(ch, rev) { mutableStateOf(ch.enabled) }
            var mute by remember(ch, rev) { mutableStateOf(ch.muted) }
            var vol by remember(ch, rev) { mutableFloatStateOf(ch.volume) }
            var delay by remember(ch, rev) { mutableFloatStateOf(ch.delayMs.toFloat()) }
            var mode by remember(ch, rev) { mutableIntStateOf(ch.mode) }
            var eq by remember(ch, rev) { mutableStateOf(ch.eq.copyOf()) }
            var showEq by remember(ch, rev) { mutableStateOf(false) }
            GlassCard(highlight = on) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(on, { on = it; ch.enabled = it; save() })
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(ch.device?.productName?.toString() ?: ch.label, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(ch.device?.let { Engine.typeName(it.type) } ?: "ללא ניתוב ייעודי - לפי הגדרות המערכת", style = MaterialTheme.typography.bodySmall, color = Brand.Cyan)
                    }
                    TextButton(enabled = ch.device != null, onClick = { ch.device?.let { engine.testTone(it) } }) { Text("🔊 בדיקה") }
                }
                if (ch.device == null) Text(
                    "הניגון עובר דרך הגדרות המערכת. עם Dual Audio של סמסונג שני הרמקולים מקבלים את אותו צליל, ואי אפשר לשלוט בהם או לסנכרן ביניהם בנפרד. אל תפעיל אותו יחד עם רמקול ספציפי.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("עוצמה ${(vol * 100).toInt()}%", Modifier.weight(1f))
                    FilterChip(mute, { mute = !mute; ch.muted = mute; save() }, { Text("השתק") })
                }
                Slider(vol, { vol = it; ch.volume = it }, onValueChangeFinished = { save() })
                Text("השהיה ${delay.toInt()} ms (סנכרון בין רמקולים)")
                Slider(delay, { delay = it; ch.delayMs = it.toInt() }, valueRange = 0f..1000f, onValueChangeFinished = { save() })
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
                            eq[i], { v -> eq = eq.copyOf().also { it[i] = v }; ch.setEq(i, v) },
                            valueRange = -EqSpec.RANGE..EqSpec.RANGE, onValueChangeFinished = { save() }
                        )
                    }
                    OutlinedButton(onClick = { channels.forEach { it.setEqAll(ch.eq) }; save(); bump() }) {
                        Text("החל את האקולייזר על כל הרמקולים")
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

// ============================== תרחישים ==============================

@Composable
fun ScenesScreen(channels: List<Channel>, save: () -> Unit, bump: () -> Unit) {
    val ctx = LocalContext.current
    val scenes = remember { mutableStateListOf<Scene>().also { it.addAll(SceneStore.load(ctx)) } }
    var name by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    LazyColumn(contentPadding = listPad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("תרחישים", style = MaterialTheme.typography.titleMedium)
            Text(
                "שמור את ההגדרות הנוכחיות של כל הרמקולים (מי פעיל, עוצמה, אקולייזר, ערוץ והשהיה) וחזור אליהן בלחיצה.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
            )
        }
        item {
            GlassCard {
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("שם התרחיש, למשל: סלון") }
                )
                Button(
                    enabled = name.isNotBlank() && channels.isNotEmpty(),
                    onClick = {
                        val s = SceneStore.capture(name.trim(), channels)
                        scenes.removeAll { it.name == s.name }
                        scenes.add(s); SceneStore.saveAll(ctx, scenes)
                        msg = "נשמר: ${s.name}"; name = ""
                    },
                    modifier = Modifier.padding(top = 8.dp)
                ) { Text("שמור את המצב הנוכחי") }
                if (msg.isNotEmpty()) Text(msg, color = Brand.Mint)
            }
        }
        if (scenes.isEmpty()) item { Text("עדיין אין תרחישים שמורים.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(scenes.toList(), key = { it.name }) { s ->
            val present = channels.count { c -> s.items[c.key]?.on == true }
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name, fontWeight = FontWeight.Bold)
                        Text("${s.items.count { it.value.on }} רמקולים בתרחיש · $present מחוברים כרגע",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(onClick = { SceneStore.apply(s, channels); save(); bump(); msg = "הופעל: ${s.name}" }) { Text("הפעל") }
                    TextButton(onClick = { scenes.remove(s); SceneStore.saveAll(ctx, scenes) }) { Text("✕") }
                }
            }
        }
    }
}

// ============================== אודות ופרטיות ==============================

@Composable
fun AboutScreen(onWipe: () -> Unit) {
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = listPad, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Image(
                painterResource(R.drawable.logo_full), "Efroni Projects",
                Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)),
                contentScale = ContentScale.FillWidth
            )
        }
        item {
            GlassCard {
                Text("פרטיות: הכול נשאר אצלך", style = MaterialTheme.typography.titleMedium, color = Brand.Mint)
                Text(
                    "כל הנתונים - הגדרות הרמקולים, האקולייזר, התרחישים ורשימת השירים - נשמרים מקומית בלבד, בתוך המכשיר. " +
                    "האפליקציה לא מבקשת הרשאת אינטרנט ולכן אינה יכולה לשלוח מידע החוצה, וגיבוי הענן שלה כבוי. " +
                    "קבצי השמע נקראים ישירות מהמכשיר ולא מועתקים או מועלים. המיקרופון משמש רק בכיול הסנכרון, בזמן אמת, ההקלטה נשארת בזיכרון ונמחקת מיד בסיומו.",
                    Modifier.padding(top = 6.dp)
                )
                OutlinedButton(onClick = { confirm = true }, Modifier.padding(top = 8.dp)) { Text("מחק את כל הנתונים המקומיים") }
            }
        }
        item {
            GlassCard {
                Text("Efroni Projects", style = MaterialTheme.typography.titleMedium)
                Text("efroniprojects@gmail.com", color = Brand.Cyan)
                Button(
                    onClick = {
                        try {
                            ctx.startActivity(
                                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:efroniprojects@gmail.com"))
                                    .putExtra(Intent.EXTRA_SUBJECT, "רמקולים מרובים - פנייה")
                            )
                        } catch (_: Exception) {}
                    },
                    modifier = Modifier.padding(top = 8.dp)
                ) { Text("צור קשר במייל") }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("למחוק את כל הנתונים?") },
        text = { Text("יימחקו הגדרות הרמקולים, התרחישים ורשימת השירים. הקבצים עצמם לא יימחקו.") },
        confirmButton = { TextButton(onClick = { confirm = false; onWipe() }) { Text("מחק") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("ביטול") } }
    )
}

// ============================== כיול סנכרון ==============================

@Composable
fun CalibrationCard(channels: List<Channel>, save: () -> Unit, bump: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableIntStateOf(0) }   // 0 הסבר, 1 רץ, 2 תוצאות
    var progress by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(listOf<Calibrator.Result>()) }
    val active = channels.filter { it.enabled && it.device != null }

    fun start() {
        Player.stop()
        phase = 1; progress = "מתחיל..."
        scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val r = Calibrator.run(active) { p -> progress = p }
            results = r; phase = 2
        }
    }
    val perm = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start() else progress = "נדרשת הרשאת מיקרופון לכיול (ההקלטה לא נשמרת)"
    }

    GlassCard {
        Text("כיול סנכרון אוטומטי", style = MaterialTheme.typography.titleMedium, color = Brand.Mint)
        when (phase) {
            0 -> {
                Text(
                    "לכל רמקול Bluetooth יש השהיה אחרת. הכיול משמיע צליל קצר בכל רמקול פעיל, מקליט במיקרופון ומחשב את ההשהיה המתקנת. " +
                    "הנח את הטלפון באמצע בין הרמקולים, בחדר שקט, ושים את הרמקולים בעוצמה בינונית.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (progress.isNotEmpty()) Text(progress, color = MaterialTheme.colorScheme.error)
                Button(
                    enabled = active.size >= 2,
                    onClick = {
                        if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) start()
                        else perm.launch(android.Manifest.permission.RECORD_AUDIO)
                    },
                    modifier = Modifier.padding(top = 6.dp)
                ) { Text(if (active.size >= 2) "התחל כיול (${active.size} רמקולים)" else "הפעל לפחות שני רמקולים") }
            }
            1 -> {
                Text(progress)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
                OutlinedButton(onClick = { Calibrator.cancel.set(true) }) { Text("בטל") }
            }
            else -> {
                val ok = results.filter { it.latencyMs != null }
                val maxLat = ok.maxOfOrNull { it.latencyMs!! } ?: 0.0
                results.forEach { r ->
                    val name = r.channel.device?.productName?.toString() ?: r.channel.label
                    if (r.latencyMs != null) {
                        val d = (maxLat - r.latencyMs).roundToInt().coerceIn(0, 1000)
                        Text("$name: ${r.latencyMs.roundToInt()} ms  ←  השהיה מתקנת $d ms", fontWeight = FontWeight.Bold)
                    } else {
                        Text("$name: ${r.note}", color = MaterialTheme.colorScheme.error)
                    }
                }
                Text(
                    "הרמקול האיטי ביותר נשאר ב-0 ms, והאחרים מושהים כדי להתיישר איתו.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Button(enabled = ok.size >= 2, onClick = {
                        ok.forEach { it.channel.delayMs = (maxLat - it.latencyMs!!).roundToInt().coerceIn(0, 1000) }
                        save(); bump(); phase = 0; progress = ""
                    }) { Text("החל") }
                    OutlinedButton(onClick = { phase = 0; progress = "" }) { Text("סגור") }
                    OutlinedButton(onClick = { start() }) { Text("שוב") }
                }
            }
        }
    }
}

// ============================== אבחון ==============================

/** מראה מה המערכת חושפת: רמקולים שמחוברים ב-Bluetooth לעומת התקני פלט שאפליקציה יכולה לנגן אליהם. */
@Composable
fun DiagCard() {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var audio by remember { mutableStateOf(listOf<String>()) }
    var bt by remember { mutableStateOf(mapOf<String, List<String>>()) }
    var info by remember { mutableStateOf("") }

    fun scan() {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        audio = am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
            .map { "${it.productName} · ${Engine.typeName(it.type)} (סוג ${it.type})" }
        bt = emptyMap()
        val ad = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        if (ad == null || !ad.isEnabled) { info = "Bluetooth כבוי או לא זמין"; return }
        info = ""
        for ((p, label) in listOf(android.bluetooth.BluetoothProfile.A2DP to "A2DP (אודיו רגיל)", 22 to "LE Audio")) {
            try {
                ad.getProfileProxy(ctx, object : android.bluetooth.BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: android.bluetooth.BluetoothProfile) {
                        val names = try { proxy.connectedDevices.map { it.name ?: it.address } } catch (e: SecurityException) { listOf("אין הרשאה") }
                        bt = bt + (label to names)
                        try { ad.closeProfileProxy(profile, proxy) } catch (_: Exception) {}
                    }
                    override fun onServiceDisconnected(profile: Int) {}
                }, p)
            } catch (_: Exception) {}
        }
    }

    GlassCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("אבחון חיבורים", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { open = !open; if (open) scan() }) { Text(if (open) "הסתר" else "בדוק") }
        }
        if (open) {
            Text("מחוברים ב-Bluetooth:", fontWeight = FontWeight.Bold)
            if (info.isNotEmpty()) Text(info, color = MaterialTheme.colorScheme.error)
            bt.forEach { (k, v) -> Text("• $k: ${if (v.isEmpty()) "אין" else v.joinToString(", ")}") }
            Text("התקני פלט שנגישים לאפליקציה:", Modifier.padding(top = 6.dp), fontWeight = FontWeight.Bold)
            audio.forEach { Text("• $it") }
            Text(
                "אם רמקול מופיע ברשימה הראשונה ולא בשנייה, אנדרואיד מחבר אותו אבל לא מאפשר לאפליקציה לנגן אליו במקביל.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = { scan() }) { Text("רענן") }
        }
    }
}
