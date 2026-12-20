package com.efroni.multispeaker

import kotlin.math.*

object EqSpec {
    val FREQS = floatArrayOf(60f, 230f, 910f, 3600f, 14000f)
    val LABELS = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")
    const val RANGE = 12f
    val PRESETS = linkedMapOf(
        "שטוח" to floatArrayOf(0f, 0f, 0f, 0f, 0f),
        "בס חזק" to floatArrayOf(8f, 5f, 0f, 0f, 0f),
        "גבהים" to floatArrayOf(0f, 0f, 0f, 4f, 7f),
        "קול / דיבור" to floatArrayOf(-3f, -1f, 3f, 4f, 1f),
        "לאודנס" to floatArrayOf(6f, 2f, -1f, 2f, 5f)
    )
}

/**
 * אקולייזר תוכנתי של 5 פסים (מסנני peaking) + בחירת ערוץ סטריאו, לכל רמקול בנפרד.
 * מבוצע על ה-PCM לפני הכתיבה ל-AudioTrack, ולכן לא תלוי ביכולות הרמקול או במערכת.
 */
class Dsp(private val sr: Int, private val ch: Int) {
    private val n = EqSpec.FREQS.size
    private var ver = -1
    private val b0 = DoubleArray(n); private val b1 = DoubleArray(n); private val b2 = DoubleArray(n)
    private val a1 = DoubleArray(n); private val a2 = DoubleArray(n)
    private val on = BooleanArray(n)
    private val z1 = Array(ch) { DoubleArray(n) }
    private val z2 = Array(ch) { DoubleArray(n) }
    private var pre = 1.0
    private var anyOn = false

    fun update(c: Channel) {
        if (c.eqVer == ver) return
        ver = c.eqVer
        val g = c.eq
        var maxPos = 0f
        anyOn = false
        for (i in 0 until n) {
            val gain = g[i]
            on[i] = abs(gain) >= 0.05f && EqSpec.FREQS[i] < sr * 0.45f
            if (!on[i]) continue
            anyOn = true
            maxPos = max(maxPos, gain)
            val a = 10.0.pow(gain / 40.0)
            val w0 = 2 * PI * EqSpec.FREQS[i] / sr
            val alpha = sin(w0) / (2 * 1.0)   // Q = 1
            val cw = cos(w0)
            val a0 = 1 + alpha / a
            b0[i] = (1 + alpha * a) / a0
            b1[i] = (-2 * cw) / a0
            b2[i] = (1 - alpha * a) / a0
            a1[i] = (-2 * cw) / a0
            a2[i] = (1 - alpha / a) / a0
        }
        pre = 10.0.pow(-maxPos / 20.0)   // מרווח ביטחון נגד חיתוך
    }

    /** מעבד len דגימות (משולבות) במקום. mode: 0 סטריאו, 1 שמאל, 2 ימין, 3 מונו. */
    fun process(buf: ShortArray, len: Int, mode: Int) {
        if (ch == 2 && mode != 0) {
            var i = 0
            while (i + 1 < len) {
                val l = buf[i].toInt(); val r = buf[i + 1].toInt()
                val v = when (mode) { 1 -> l; 2 -> r; else -> (l + r) / 2 }.toShort()
                buf[i] = v; buf[i + 1] = v
                i += 2
            }
        }
        if (!anyOn) return
        for (i in 0 until len) {
            val c = i % ch
            var x = buf[i] * pre
            for (b in 0 until n) {
                if (!on[b]) continue
                val y = b0[b] * x + z1[c][b]
                z1[c][b] = b1[b] * x - a1[b] * y + z2[c][b]
                z2[c][b] = b2[b] * x - a2[b] * y
                x = y
            }
            buf[i] = x.roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
