package com.efroni.multispeaker

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import kotlin.random.Random

/** מנהל תור השירים. חי ברמת התהליך, כך שהניגון והמעבר בין שירים ממשיכים ברקע. */
object Player {
    class Track(val uri: Uri, val name: String)

    val engine = Engine()
    val queue = mutableStateListOf<Track>()
    var current by mutableIntStateOf(-1); private set
    var status by mutableStateOf(""); private set
    var active by mutableStateOf(false); private set
    var paused by mutableStateOf(false); private set
    var shuffle by mutableStateOf(false)
    /** 0 = ללא, 1 = את כל התור, 2 = שיר נוכחי */
    var repeat by mutableIntStateOf(0)

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var channels = listOf<Channel>()
    private var gen = 0
    private var failures = 0
    private var upcoming: Track? = null
    @Volatile private var prefetch: Pair<Track, PcmClip>? = null

    /** נקרא ב-onCreate: טוען את התור השמור (מקומית בלבד). */
    fun init(ctx: Context) {
        app = ctx.applicationContext
        if (queue.isNotEmpty()) return
        try {
            val arr = org.json.JSONArray(app!!.getSharedPreferences("queue", Context.MODE_PRIVATE).getString("items", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                queue.add(Track(Uri.parse(o.getString("u")), o.getString("n")))
            }
        } catch (_: Exception) {}
    }

    private fun persist() {
        val a = app ?: return
        val arr = org.json.JSONArray()
        queue.forEach { arr.put(org.json.JSONObject().put("u", it.uri.toString()).put("n", it.name)) }
        a.getSharedPreferences("queue", Context.MODE_PRIVATE).edit().putString("items", arr.toString()).apply()
    }

    // ---- פוקוס אודיו: מכבד אפליקציות אחרות (שיחות, התראות) ולא מנגן מעליהן ----
    private var focusReq: AudioFocusRequest? = null
    private var resumeOnGain = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> { if (active && !paused) pause(); resumeOnGain = false }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { if (active && !paused) { pause(); resumeOnGain = true } }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> engine.duck = 0.3f
            AudioManager.AUDIOFOCUS_GAIN -> {
                engine.duck = 1f
                if (resumeOnGain && active && paused) resume()
                resumeOnGain = false
            }
        }
    }

    private fun requestFocus() {
        val am = app?.getSystemService(AudioManager::class.java) ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(focusListener, main).build()
        focusReq = req
        am.requestAudioFocus(req)
    }

    private fun abandonFocus() {
        focusReq?.let { app?.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        focusReq = null; engine.duck = 1f; resumeOnGain = false
    }

    fun add(ctx: Context, uris: List<Uri>) {
        uris.forEach { queue.add(Track(it, displayName(ctx, it))) }
        persist()
    }

    fun remove(i: Int) {
        if (i !in queue.indices) return
        queue.removeAt(i)
        if (i <= current) current--   // אם הוסר השיר המנגן, הבא בתור ימשיך אחריו
        persist()
    }

    fun move(i: Int, delta: Int) {
        val j = i + delta
        if (i !in queue.indices || j !in queue.indices) return
        val t = queue.removeAt(i); queue.add(j, t)
        current = when (current) { i -> j; j -> i; else -> current }
        persist()
    }

    fun clear() { halt(); queue.clear(); current = -1; status = ""; persist() }

    fun play(ctx: Context, chans: List<Channel>, index: Int = -1) {
        if (queue.isEmpty()) return
        app = ctx.applicationContext
        channels = chans.toList()
        failures = 0
        PlaybackService.start(app!!)
        engine.onFinished = { natural -> if (natural) main.post { advance() } }
        if (!active) requestFocus()
        active = true
        load(if (index in queue.indices) index else if (current in queue.indices) current else 0)
    }

    fun next() { if (active) pickNext(current).let { if (it >= 0) load(it) else finish("התור הסתיים") } }
    fun prev() { if (active) load((current - 1).coerceAtLeast(0)) }
    /** דילוג בתוך השיר הנוכחי. */
    fun seek(ms: Long) { if (active) { engine.seekToMs(ms); paused = false; status = "מנגן: ${queue.getOrNull(current)?.name ?: ""}" } }
    fun skipBy(deltaMs: Long) = seek((engine.positionMs() + deltaMs).coerceAtLeast(0))

    fun pause() { engine.pause(); paused = true; status = "מושהה" }
    fun resume() { engine.resume(); paused = false; status = "מנגן: ${queue.getOrNull(current)?.name ?: ""}" }

    /** עצירה ידנית מהמסך. */
    fun stop() {
        halt(); status = "נעצר"
        app?.let { PlaybackService.stop(it) }
    }

    /** עצירה שמגיעה מכפתור ההתראה (השירות סוגר את עצמו). */
    fun haltFromService() { if (active) { halt(); status = "נעצר" } }

    private fun halt() {
        gen++; prefetch = null; upcoming = null
        engine.stopAll()
        abandonFocus()
        active = false; paused = false
    }

    private fun finish(msg: String) {
        halt(); status = msg
        app?.let { PlaybackService.stop(it) }
    }

    private fun advance() {
        if (!active) return
        val n = pickNext(current)
        if (n < 0) finish("התור הסתיים") else load(n)
    }

    private fun pickNext(i: Int): Int {
        val n = queue.size
        if (n == 0) return -1
        if (repeat == 2) return i.coerceIn(0, n - 1)
        if (shuffle && n > 1) {
            val u = queue.indexOf(upcoming)
            if (u >= 0 && u != i) return u
            var r: Int
            do { r = Random.nextInt(n) } while (r == i)
            return r
        }
        return if (i + 1 < n) i + 1 else if (repeat == 1) 0 else -1
    }

    private fun load(index: Int) {
        val track = queue.getOrNull(index) ?: return finish("התור הסתיים")
        val ctx = app ?: return
        current = index
        paused = false
        val my = ++gen
        status = "טוען: ${track.name}"
        Thread {
            val clip = takePrefetch(track) ?: try { decodeToPcm(ctx, track.uri) } catch (e: Exception) { null }
            main.post {
                if (my != gen) return@post
                if (clip == null) {
                    failures++
                    status = "שגיאת פענוח: ${track.name}"
                    if (failures >= queue.size) finish("כל השירים נכשלו בפענוח") else advance()
                    return@post
                }
                failures = 0
                engine.start(clip, channels)
                if (!engine.playing) return@post finish("אף ערוץ לא התחיל לנגן (ראה שגיאות)")
                status = "מנגן: ${track.name}"
                val nx = pickNext(index)
                upcoming = queue.getOrNull(nx)
                prefetchAsync(upcoming)
            }
        }.start()
    }

    private fun prefetchAsync(t: Track?) {
        val ctx = app ?: return
        if (t == null || prefetch?.first === t) return
        Thread {
            try {
                val c = decodeToPcm(ctx, t.uri)
                main.post { if (active) prefetch = t to c }
            } catch (_: Exception) {}
        }.start()
    }

    private fun takePrefetch(t: Track): PcmClip? {
        val p = prefetch
        return if (p != null && p.first === t) { prefetch = null; p.second } else null
    }

    private fun displayName(ctx: Context, uri: Uri): String = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: Exception) { null } ?: (uri.lastPathSegment ?: "שיר")
}
