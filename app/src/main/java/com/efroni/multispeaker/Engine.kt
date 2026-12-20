package com.efroni.multispeaker

import android.content.Context
import android.media.*
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.sin
import java.util.concurrent.atomic.AtomicBoolean

class PcmClip(val data: ShortArray, val sampleRate: Int, val channels: Int)

/** מפענח קובץ שמע לכל פורמט נתמך (mp3/aac/flac/ogg/wav) ל-PCM 16 ביט בזיכרון. */
fun decodeToPcm(ctx: Context, uri: Uri): PcmClip {
    val ex = MediaExtractor()
    ex.setDataSource(ctx, uri, null)
    val idx = (0 until ex.trackCount).first {
        ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
    }
    ex.selectTrack(idx)
    var fmt = ex.getTrackFormat(idx)
    val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
    codec.configure(fmt, null, null, 0)
    codec.start()
    var out = ShortArray(1 shl 20)
    var n = 0
    val info = MediaCodec.BufferInfo()
    var inDone = false
    var outDone = false
    while (!outDone) {
        if (!inDone) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                val buf = codec.getInputBuffer(i)!!
                val size = ex.readSampleData(buf, 0)
                if (size < 0) {
                    codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inDone = true
                } else {
                    codec.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                    ex.advance()
                }
            }
        }
        val o = codec.dequeueOutputBuffer(info, 10_000)
        when {
            o >= 0 -> {
                val buf = codec.getOutputBuffer(o)!!
                buf.order(ByteOrder.nativeOrder())
                val sb = buf.asShortBuffer()
                val cnt = info.size / 2
                if (n + cnt > out.size) out = out.copyOf(maxOf(out.size * 2, n + cnt))
                sb.get(out, n, cnt)
                n += cnt
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
            }
            o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> fmt = codec.outputFormat
        }
    }
    codec.stop(); codec.release(); ex.release()
    return PcmClip(
        out.copyOf(n),
        fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE),
        fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    )
}

/** ערוץ פלט אחד = רמקול אחד, עם עוצמה והשהיה משלו. */
class Channel(val device: AudioDeviceInfo) {
    val key: String get() = "${device.type}:${device.address.ifEmpty { device.productName.toString() }}"
    @Volatile var volume = 1f
    @Volatile var delayMs = 0
    @Volatile var enabled = false
    @Volatile var muted = false
    /** 0 סטריאו, 1 שמאל, 2 ימין, 3 מונו */
    @Volatile var mode = 0
    @Volatile var eq = FloatArray(EqSpec.FREQS.size)
    @Volatile var eqVer = 0
    fun setEq(band: Int, gain: Float) { val n = eq.copyOf(); n[band] = gain; eq = n; eqVer++ }
    fun setEqAll(g: FloatArray) { eq = g.copyOf(); eqVer++ }
    internal var track: AudioTrack? = null
    internal var thread: Thread? = null
}

/**
 * מנגן את אותו קטע לכמה AudioTrack במקביל, כל אחד מנותב ל-AudioDeviceInfo אחר
 * דרך setPreferredDevice. האם המערכת תאפשר ניתוב בו-זמני תלוי במכשיר ובגרסת אנדרואיד.
 */
class Engine {
    private val stop = AtomicBoolean(false)
    @Volatile var playing = false
        private set
    private val errList = java.util.Collections.synchronizedList(mutableListOf<String>())
    val errors: List<String> get() = synchronized(errList) { errList.toList() }
    @Volatile var master = 1f
    /** נקרא כשכל הערוצים סיימו. הפרמטר: true אם הקטע נגמר מעצמו (לא נעצר ידנית). */
    @Volatile var onFinished: ((Boolean) -> Unit)? = null
    private val running = java.util.concurrent.atomic.AtomicInteger()
    private fun threadDone() {
        if (running.decrementAndGet() <= 0) { playing = false; onFinished?.invoke(!stop.get()) }
    }
    private var active = listOf<Channel>()

    fun start(clip: PcmClip, channels: List<Channel>) {
        val cb = onFinished
        onFinished = null   // עצירת הניגון הקודם לא אמורה לסגור את השירות
        stopAll()
        onFinished = cb
        stop.set(false)
        errList.clear()
        active = channels.filter { it.enabled }
        val mask = if (clip.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val af = AudioFormat.Builder().setSampleRate(clip.sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(mask).build()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val minBuf = AudioTrack.getMinBufferSize(clip.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        // יוצרים את כל הערוצים קודם, כדי שההתחלה תהיה קרובה ככל האפשר
        for (c in active) {
            try {
                val t = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(af)
                    .setBufferSizeInBytes(minBuf * 4)
                    .setTransferMode(AudioTrack.MODE_STREAM).build()
                if (!t.setPreferredDevice(c.device)) errList.add("${name(c.device)}: הניתוב נדחה")
                c.track = t
            } catch (e: Exception) {
                errList.add("${name(c.device)}: ${e.message}")
            }
        }
        running.set(active.count { it.track != null })
        playing = running.get() > 0
        if (!playing) { onFinished?.invoke(false); return }
        for (c in active) {
            val t = c.track ?: continue
            c.thread = Thread {
                try {
                    t.play()
                    val silence = (clip.sampleRate * clip.channels * c.delayMs / 1000)
                    if (silence > 0) t.write(ShortArray(silence), 0, silence)
                    var pos = 0
                    val dsp = Dsp(clip.sampleRate, clip.channels)
                    val chunk = 4096 * clip.channels
                    while (pos < clip.data.size && !stop.get()) {
                        t.setVolume(if (c.muted) 0f else (c.volume * master).coerceIn(0f, 1f))
                        val len = minOf(chunk, clip.data.size - pos)
                        val buf = clip.data.copyOfRange(pos, pos + len)
                        dsp.update(c)
                        dsp.process(buf, len, c.mode)
                        val w = t.write(buf, 0, len)
                        if (w < 0) break
                        pos += w
                    }
                } catch (e: Exception) {
                    errList.add("${name(c.device)}: ${e.message}")
                } finally {
                    try { t.stop() } catch (_: Exception) {}
                    t.release()
                    c.track = null
                    threadDone()
                }
            }.also { it.start() }
        }
    }

    /** צליל בדיקה של שנייה לרמקול אחד, כדי לדעת איזה רמקול הוא איזה. */
    fun testTone(d: AudioDeviceInfo) {
        Thread {
            try {
                val sr = 44100
                val pcm = ShortArray(sr) { i ->
                    val env = minOf(1.0, minOf(i, sr - i) / 2000.0)
                    (sin(2 * Math.PI * 440 * i / sr) * 9000 * env).toInt().toShort()
                }
                val af = AudioFormat.Builder().setSampleRate(sr)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                val t = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                    .setAudioFormat(af).setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC).build()
                t.setPreferredDevice(d)
                t.write(pcm, 0, pcm.size)
                t.play()
                Thread.sleep(1300)
                t.release()
            } catch (e: Exception) {
                errList.add("בדיקה ${name(d)}: ${e.message}")
            }
        }.start()
    }

    fun pause() = active.forEach { it.track?.pause() }
    fun resume() = active.forEach { it.track?.play() }

    fun stopAll() {
        stop.set(true)
        active.forEach { it.thread?.join(500) }
        playing = false
    }

    companion object {
        fun name(d: AudioDeviceInfo) = "${d.productName} (${typeName(d.type)})"
        fun typeName(t: Int) = when (t) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "A2DP"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "LE Audio"
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> "LE Speaker"
            AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Auracast"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "רמקול הטלפון"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "חוטי"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
            else -> "סוג $t"
        }
        val SUPPORTED = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET
        )
    }
}
