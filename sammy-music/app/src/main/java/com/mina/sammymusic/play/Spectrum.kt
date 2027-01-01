package com.mina.sammymusic.play

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * Listens in on the decoded sound and turns it into bars. The sound comes by a moment before it is heard
 * (it waits in the output buffer), so the bars are taken [LAG_MS] behind the newest sample.
 */
@UnstableApi
class Spectrum : TeeAudioProcessor.AudioBufferSink {
    private val ring = FloatArray(1 shl 16)
    private var written = 0L
    private var rate = 44100; private var channels = 2; private var enc = C.ENCODING_PCM_16BIT
    private val re = FloatArray(N); private val im = FloatArray(N)
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
    /** 0..1 per band, low notes first, falling slowly like the lights of a hi-fi */
    val bands = FloatArray(BANDS)
    /** 0..1, how hard the bass hits */
    var beat = 0f; private set

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) = synchronized(ring) {
        rate = sampleRateHz; channels = channelCount; enc = encoding; written = 0
    }

    override fun handleBuffer(buffer: ByteBuffer) = synchronized(ring) {
        val b = buffer.order(ByteOrder.LITTLE_ENDIAN)
        val bytes = when (enc) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4; else -> return }
        val frame = bytes * channels
        var p = b.position()
        while (p + frame <= b.limit()) {
            var s = 0f
            for (c in 0 until channels) {
                val q = p + c * bytes
                s += when (enc) {
                    C.ENCODING_PCM_16BIT -> b.getShort(q) / 32768f
                    C.ENCODING_PCM_24BIT -> b.getShort(q + 1) / 32768f
                    C.ENCODING_PCM_32BIT -> b.getInt(q) / 2147483648f
                    else -> b.getFloat(q)
                }
            }
            ring[(written++ and (ring.size - 1).toLong()).toInt()] = s / channels
            p += frame
        }
    }

    /** Call once per drawn frame, from one thread. */
    fun update(playing: Boolean) {
        val ok = playing && synchronized(ring) {
            val end = written - rate * LAG_MS / 1000
            if (end < N) false else {
                for (i in 0 until N) { re[i] = ring[((end - N + i) and (ring.size - 1).toLong()).toInt()] * window[i]; im[i] = 0f }
                true
            }
        }
        if (ok) fft(re, im)
        val lo = 45.0; val hi = minOf(16000.0, rate / 2.0)
        for (b in 0 until BANDS) {
            var v = 0f
            if (ok) {
                val a = (lo * (hi / lo).pow(b.toDouble() / BANDS) * N / rate).toInt().coerceAtLeast(1)
                val z = (lo * (hi / lo).pow((b + 1.0) / BANDS) * N / rate).toInt().coerceIn(a + 1, N / 2)
                var m = 0f
                for (k in a until z) m = maxOf(m, hypot(re[k], im[k]))
                // decibels, with high notes lifted because music has less energy there
                val db = 20 * ln(m / (N / 4f) + 1e-6f) / ln(10f) + b * 0.45f
                v = ((db + 52) / 50).coerceIn(0f, 1f)
            }
            bands[b] = if (v > bands[b]) bands[b] + (v - bands[b]) * 0.7f else maxOf(v, bands[b] - 0.045f)
        }
        val bass = (bands[1] + bands[2] + bands[3]) / 3
        beat += (bass * bass - beat) * 0.5f
    }

    companion object {
        const val N = 2048
        const val BANDS = 48
        private const val LAG_MS = 280

        fun fft(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
            }
            var len = 2
            while (len <= n) {
                val wr = cos(-2 * PI / len).toFloat(); val wi = sin(-2 * PI / len).toFloat()
                var i = 0
                while (i < n) {
                    var cr = 1f; var ci = 0f
                    for (k in 0 until len / 2) {
                        val a = i + k; val b = a + len / 2
                        val xr = re[b] * cr - im[b] * ci; val xi = re[b] * ci + im[b] * cr
                        re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi
                        val t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}
