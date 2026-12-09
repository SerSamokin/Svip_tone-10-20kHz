package ru.samokhin.alphasignal.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Цифровое ядро: превращает параметры в поток PCM 16-bit.
 * Намеренно не зависит от Android, чтобы юнит-тесты гонялись на JVM.
 */
class SignalEngine {

    var sampleRate: Int = 48000
    var params: Params = Params()

    private var n: Long = 0
    private var phase: Double = 0.0
    private val tonePhase = DoubleArray(6)
    private var rng: java.util.Random = java.util.Random(0)

    /** Пиковое |x| с момента reset, в долях полной шкалы. */
    var peakAbs: Double = 0.0
        private set

    /** Сколько сэмплов упёрлось в границу 16-bit. */
    var clippedSamples: Long = 0
        private set

    fun reset() {
        n = 0
        phase = 0.0
        for (i in tonePhase.indices) tonePhase[i] = 0.0
        rng = java.util.Random(params.seed)
        peakAbs = 0.0
        clippedSamples = 0
    }

    /**
     * Заполняет out[offset, offset+count) и возвращает число записанных сэмплов.
     * gain — «громкость» 0..1 (плавный старт), она же ограничитель.
     */
    fun render(out: ShortArray, offset: Int, count: Int, gain: Double): Int {
        val p = params
        val fs = sampleRate.toDouble()
        val amp = (p.ampPct / 100.0) * gain
        var i = 0
        while (i < count) {
            val t = n / fs
            val x = sampleAt(t, p, fs)
            val v = x * amp
            val a = abs(v)
            if (a > peakAbs) peakAbs = a
            var s = (v * 32767.0).roundToInt()
            if (s > 32767) {
                s = 32767
                clippedSamples++
            } else if (s < -32768) {
                s = -32768
                clippedSamples++
            }
            out[offset + i] = s.toShort()
            n++
            i++
        }
        return count
    }

    /** Мгновенное значение сигнала в момент t (секунды от старта). */
    fun sampleAt(t: Double, p: Params = params, fs: Double = sampleRate.toDouble()): Double {
        return when (p.mode) {
            Mode.SINUSOID -> when (p.wave) {
                Wave.SINE -> sineSample(p, fs)
                Wave.SQUARE -> bandLimited(t, p.freq, fs, 0) / bandSum(p.freq, fs, 0) * 0.9
                Wave.SAW -> bandLimited(t, p.freq, fs, 2) / bandSum(p.freq, fs, 2) * 0.9
                Wave.TRIANGLE -> bandLimited(t, p.freq, fs, 1) / bandSum(p.freq, fs, 1) * 0.9
                Wave.NOISE -> rng.nextDouble() * 2.0 - 1.0
            }
            Mode.SWEEP -> sweepSample(t, p, fs)
            Mode.MULTITONE -> multitoneSample(p, fs)
            Mode.BEARING -> bearingSample(t, p)
        }
    }

    // ---------------------------------------------------------------- синус

    /** Фазовый аккумулятор: без разрывов при смене частоты на лету. */
    private fun sineSample(p: Params, fs: Double): Double {
        if (p.freq <= 0.0 || p.freq >= fs / 2.0) return 0.0
        phase += 2.0 * PI * p.freq / fs
        if (phase > 2.0 * PI) phase -= 2.0 * PI
        return sin(phase + p.phaseDeg * PI / 180.0) * 0.98
    }

    /**
     * Ограниченный по полосе ряд Фурье для меандра/пилы/треугольника.
     * kind: 0 — нечётные 1/k (меандр), 1 — нечётные 1/k² со знаком,
     * 2 — все 1/k со знаком (пила).
     */
    private fun bandLimited(t: Double, f: Double, fs: Double, kind: Int): Double {
        if (f <= 0.0 || f >= fs / 2.0) return 0.0
        val kMax = max(1, minOf(64, floor(0.45 * fs / f).toInt()))
        val theta = 2.0 * PI * f * t
        var sum = 0.0
        var k = 1
        while (k <= kMax) {
            when (kind) {
                0 -> if (k % 2 == 1) sum += sin(k * theta) / k
                1 -> if (k % 2 == 1) {
                    val sign = if (((k - 1) / 2) % 2 == 0) 1.0 else -1.0
                    sum += sign * sin(k * theta) / (k.toDouble() * k)
                }
                2 -> {
                    val sign = if (k % 2 == 1) 1.0 else -1.0
                    sum += sign * sin(k * theta) / k
                }
            }
            k++
        }
        return sum
    }

    /** Сумма абсолютных коэффициентов — для нормировки пика в 1.0. */
    private fun bandSum(f: Double, fs: Double, kind: Int): Double {
        if (f <= 0.0 || f >= fs / 2.0) return 1.0
        val kMax = max(1, minOf(64, floor(0.45 * fs / f).toInt()))
        var sum = 0.0
        var k = 1
        while (k <= kMax) {
            when (kind) {
                0 -> if (k % 2 == 1) sum += 1.0 / k
                1 -> if (k % 2 == 1) sum += 1.0 / (k.toDouble() * k)
                2 -> sum += 1.0 / k
            }
            k++
        }
        return max(sum, 1e-9)
    }

    // ---------------------------------------------------------------- свип

    private fun sweepSample(t: Double, p: Params, fs: Double): Double {
        val f0 = p.sweepStart
        val f1 = p.sweepEnd
        if (f0 <= 0.0 || f1 <= 0.0 || f0 >= fs / 2.0) return 0.0
        val dur = max(p.sweepSec, 0.001)
        var u = t / dur
        u = if (p.sweepLoop) u - floor(u) else u.coerceIn(0.0, 1.0)
        val f = if (p.sweepScale == SweepScale.LOG) f0 * (f1 / f0).pow(u)
        else f0 + (f1 - f0) * u
        if (f >= fs / 2.0) return sin(phase) * 0.98
        phase += 2.0 * PI * f / fs
        if (phase > 2.0 * PI) phase -= 2.0 * PI
        return sin(phase + p.phaseDeg * PI / 180.0) * 0.98
    }

    // ------------------------------------------------------------ мультитон

    private fun multitoneSample(p: Params, fs: Double): Double {
        var sum = 0.0
        var norm = 0.0
        for (i in 0 until 6) {
            val tone = p.tones.getOrNull(i) ?: continue
            if (tone.ampPct <= 0.0 || tone.freq <= 0.0) continue
            tonePhase[i] += 2.0 * PI * tone.freq / fs
            if (tonePhase[i] > 2.0 * PI) tonePhase[i] -= 2.0 * PI
            val a = tone.ampPct / 100.0
            sum += a * sin(tonePhase[i] + tone.phaseDeg * PI / 180.0)
            norm += a
        }
        return if (norm > 0.0) sum / norm * 0.95 else 0.0
    }

    // ------------------------------------------------------- дефект подшипника

    private fun bearingSample(t: Double, p: Params): Double {
        val fr = p.rpm / 60.0
        val rot = if (fr > 0.0) {
            (sin(2.0 * PI * fr * t) +
                0.5 * sin(4.0 * PI * fr * t) +
                0.25 * sin(6.0 * PI * fr * t)) / 1.75
        } else 0.0

        val fd = max(p.defectHz, 1.0)
        val tau = max(p.decayMs / 1000.0, 0.0005)
        val hit = (p.hitAmpPct / 100.0).coerceIn(0.0, 1.0)
        val res = p.resonanceHz.coerceIn(20.0, 12000.0)
        val noiseAmp = (p.noisePct / 100.0).coerceIn(0.0, 0.3)

        // Сколько ударов успевает наложиться внутри окна затухания 4*tau.
        val overlap = max(1, ceil(4.0 * tau * fd).toInt()).toDouble()

        var hits = 0.0
        val kStart = ceil((t - 4.0 * tau) * fd).toLong().coerceAtLeast(0L)
        val kEnd = floor(t * fd).toLong()
        var k = kStart
        var guard = 0
        while (k <= kEnd && guard < 512) {
            val periodJitter = if (p.jitter) (rnd01(k * 2, p.seed) - 0.5) * 0.02 else 0.0
            val tk = (k / fd) * (1.0 + periodJitter)
            val dt = t - tk
            if (dt >= 0.0) {
                val ampJitter = if (p.jitter) 1.0 + (rnd01(k * 2 + 1, p.seed) - 0.5) * 0.4 else 1.0
                hits += hit * ampJitter * exp(-dt / tau) * sin(2.0 * PI * res * dt)
            }
            k++
            guard++
        }

        val noise = (rng.nextDouble() * 2.0 - 1.0) * noiseAmp
        // Гарантия |x| <= 1: нормируем на сумму худшего случая.
        val norm = 0.55 + hit * overlap + noiseAmp
        return (0.55 * rot + hits + noise) / max(norm, 1e-9) * 0.95
    }

    /** Детерминированный псевдослучайный 0..1 от индекса и seed. */
    private fun rnd01(index: Long, seed: Long): Double {
        var x = index * -0x61c8864680b583ebL + seed * 0x2545F4914F6CDD1DL
        x = x xor (x ushr 33)
        x *= -0xae502812aa7333L
        x = x xor (x ushr 29)
        return ((x ushr 11).toDouble() / (1L shl 53).toDouble())
    }
}
