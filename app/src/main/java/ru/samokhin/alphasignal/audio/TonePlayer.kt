package ru.samokhin.alphasignal.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import ru.samokhin.alphasignal.dsp.SignalEngine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * Потоковый вывод PCM 16-bit через AudioTrack (MODE_STREAM).
 * Никаких файлов и кодеков с потерями: в AudioTrack уходит исходный PCM.
 */
class TonePlayer(private val engine: SignalEngine) {

    @Volatile
    var sampleRate: Int = 48000
        private set

    /** true, если 96000 запросили, но устройство его не приняло. */
    @Volatile
    var fellBackTo48k: Boolean = false
        private set

    @Volatile
    private var track: AudioTrack? = null

    private var worker: Thread? = null
    private val running = AtomicBoolean(false)

    @Volatile
    private var muted = false

    var onError: ((String) -> Unit)? = null
    var onFinished: (() -> Unit)? = null

    fun start(requestedRate: Int, durationSec: Double, loop: Boolean, startMuted: Boolean): Boolean {
        stop()
        muted = startMuted
        val candidates = if (requestedRate == 96000) intArrayOf(96000, 48000) else intArrayOf(requestedRate, 48000)
        var lastError = "AudioTrack не создан"

        for (rate in candidates.distinct()) {
            val t = createTrack(rate)
            if (t == null) {
                lastError = "Частота $rate Гц не поддерживается устройством"
                continue
            }
            track = t
            sampleRate = rate
            fellBackTo48k = rate != requestedRate
            engine.sampleRate = rate
            engine.reset()
            running.set(true)

            val th = Thread({ loop(t, durationSec, loop) }, "signal-audio")
            th.priority = Thread.MAX_PRIORITY
            worker = th
            th.start()
            return true
        }
        onError?.invoke(lastError)
        return false
    }

    fun stop() {
        running.set(false)
        val t = track
        try {
            t?.pause()
        } catch (_: Exception) {
        }
        try {
            t?.flush()
        } catch (_: Exception) {
        }
        val w = worker
        if (w != null && w != Thread.currentThread()) {
            try {
                w.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        worker = null
    }

    fun setMuted(m: Boolean) {
        muted = m
    }

    val isRunning: Boolean
        get() = running.get()

    val isMuted: Boolean
        get() = muted

    private fun createTrack(rate: Int): AudioTrack? {
        val minBuf = AudioTrack.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val bufSize = maxOf(minBuf * 4, rate / 5 * 2)
        return try {
            val t = AudioTrack(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
                bufSize,
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            if (t.state != AudioTrack.STATE_INITIALIZED) {
                t.release()
                null
            } else {
                t
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun loop(t: AudioTrack, durationSec: Double, loop: Boolean) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val block = 1024
        val buf = ShortArray(block)
        // Плавный старт: 0 → 100 % примерно за 1.5 секунды.
        val step = block.toDouble() / (engine.sampleRate * 1.5)
        var gain = 0.0
        var written = 0L
        var failure: String? = null

        try {
            t.play()
            while (running.get()) {
                gain = if (muted) 0.0 else min(1.0, gain + step)
                engine.render(buf, 0, block, gain)

                var off = 0
                while (off < block && running.get()) {
                    val w = t.write(buf, off, block - off, AudioTrack.WRITE_BLOCKING)
                    if (w < 0) {
                        failure = "Ошибка записи AudioTrack: $w"
                        running.set(false)
                        break
                    }
                    off += w
                }
                if (failure != null) break

                written += block
                if (!loop && durationSec > 0.0 && written >= (durationSec * engine.sampleRate).toLong()) break
            }
        } catch (e: Exception) {
            failure = e.message ?: e.toString()
        } finally {
            try {
                t.stop()
            } catch (_: Exception) {
            }
            try {
                t.release()
            } catch (_: Exception) {
            }
            track = null
            running.set(false)
            if (failure != null) onError?.invoke(failure)
            onFinished?.invoke()
        }
    }
}
