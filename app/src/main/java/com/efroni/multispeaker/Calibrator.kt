package com.efroni.multispeaker

import android.annotation.SuppressLint
import android.media.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.*

/**
 * כיול סנכרון אוטומטי: כל רמקול משמיע צליל קצר (chirp) דרך אותו נתיב ניגון שבו משתמש המנוע,
 * והמיקרופון מקליט. מציאת הצליל בהקלטה (מתאם צולב) נותנת את ההשהיה של כל רמקול,
 * וההפרשים ביניהם הופכים להשהיה מתקנת. ההקלטה נשארת בזיכרון ונמחקת בסיום.
 */
object Calibrator {
    private const val SR = 44100
    private const val DEC = 4
    private const val REPS = 3

    class Result(val channel: Channel, val latencyMs: Double?, val note: String)

    val cancel = AtomicBoolean(false)

    private fun chirp(): ShortArray {
        val n = (SR * 0.08).toInt()
        val f0 = 1500.0; val f1 = 4500.0
        val dur = n.toDouble() / SR
        return ShortArray(n) { i ->
            val t = i.toDouble() / SR
            val phase = 2 * PI * (f0 * t + (f1 - f0) * t * t / (2 * dur))
            val w = 0.5 * (1 - cos(2 * PI * i / (n - 1)))
            (sin(phase) * w * 30000).toInt().toShort()
        }
    }

    private fun decimate(x: ShortArray, from: Int, len: Int): FloatArray {
        val n = len / DEC
        return FloatArray(n) { i ->
            var s = 0f
            for (k in 0 until DEC) s += x[from + i * DEC + k]
            s / DEC
        }
    }

    /** מחזיר את הסטייה (במדגמים מדוללים) שבה התבנית נמצאת בהקלטה, או null אם לא נשמעה בבירור. */
    private fun locate(x: FloatArray, tpl: FloatArray): Int? {
        val m = tpl.size
        val l = x.size - m
        if (l <= 0) return null
        val corr = FloatArray(l) { lag ->
            var s = 0f
            for (i in 0 until m) s += x[lag + i] * tpl[i]
            abs(s)
        }
        var best = 0
        for (i in corr.indices) if (corr[i] > corr[best]) best = i
        val med = corr.copyOf().also { it.sort() }[l / 2]
        return if (corr[best] / (med + 1e-3f) > 10f) best else null
    }

    @SuppressLint("MissingPermission")
    fun run(chs: List<Channel>, progress: (String) -> Unit): List<Result> {
        cancel.set(false)
        val chirpS = chirp()
        val tpl = decimate(chirpS, 0, chirpS.size)
        val out = mutableListOf<Result>()

        val recBuf = ShortArray(SR * 80)
        val count = AtomicInteger(0)
        val minRec = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minRec, SR)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return chs.map { Result(it, null, "המיקרופון לא זמין") }
        }
        val recording = AtomicBoolean(true)
        rec.startRecording()
        val reader = Thread {
            val tmp = ShortArray(2048)
            while (recording.get()) {
                val n = rec.read(tmp, 0, tmp.size)
                if (n <= 0) continue
                val c = count.get()
                val k = minOf(n, recBuf.size - c)
                if (k > 0) { System.arraycopy(tmp, 0, recBuf, c, k); count.set(c + k) }
            }
        }.also { it.start() }

        val af = AudioFormat.Builder().setSampleRate(SR)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val chunk = SR / 50   // 20ms
        val silence = ShortArray(chunk)

        try {
            for ((idx, c) in chs.withIndex()) {
                if (cancel.get()) { out.add(Result(c, null, "בוטל")); continue }
                val label = c.label
                progress("מכייל ${idx + 1}/${chs.size}: $label")
                var t: AudioTrack? = null
                try {
                    t = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(af)
                        .setBufferSizeInBytes(minBuf * 4).setTransferMode(AudioTrack.MODE_STREAM).build()
                    c.device?.let { d -> t.setPreferredDevice(d) }
                    t.setVolume(1f)
                    t.play()
                    fun streamSilence(ms: Int) { repeat(ms / 20) { if (!cancel.get()) t.write(silence, 0, chunk) } }
                    streamSilence(2000)   // מעירים את נתיב ה-Bluetooth וממלאים מאגר, כמו בניגון אמיתי
                    val lats = mutableListOf<Double>()
                    repeat(REPS) {
                        if (cancel.get()) return@repeat
                        var off = 0
                        t.write(chirpS, 0, chunk); off = chunk
                        val marker = count.get()   // הרגע שבו הצליל נכנס למאגר
                        while (off < chirpS.size) {
                            val len = minOf(chunk, chirpS.size - off)
                            t.write(chirpS, off, len); off += len
                        }
                        streamSilence(1300)
                        val need = marker + SR
                        var waited = 0
                        while (count.get() < need && waited < 40) { Thread.sleep(50); waited++ }
                        if (need <= count.get()) {
                            val lag = locate(decimate(recBuf, marker, SR), tpl)
                            if (lag != null) lats.add(lag * DEC * 1000.0 / SR)
                        }
                    }
                    if (lats.size >= 2) {
                        lats.sort()
                        out.add(Result(c, lats[lats.size / 2], "${lats.size}/$REPS מדידות"))
                    } else {
                        out.add(Result(c, null, "לא נשמע בבירור. הגבר את הרמקול וקרב את הטלפון"))
                    }
                } catch (e: Exception) {
                    out.add(Result(c, null, e.message ?: "שגיאה"))
                } finally {
                    try { t?.pause(); t?.flush(); t?.stop() } catch (_: Exception) {}
                    t?.release()
                }
            }
        } finally {
            recording.set(false)
            try { reader.join(500) } catch (_: Exception) {}
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            java.util.Arrays.fill(recBuf, 0)   // מוחקים את ההקלטה מהזיכרון
        }
        return out
    }
}
