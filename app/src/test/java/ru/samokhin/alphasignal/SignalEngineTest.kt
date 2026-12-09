package ru.samokhin.alphasignal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.samokhin.alphasignal.audio.Transport
import ru.samokhin.alphasignal.dsp.Fft
import ru.samokhin.alphasignal.dsp.Mode
import ru.samokhin.alphasignal.dsp.Params
import ru.samokhin.alphasignal.dsp.SignalEngine
import ru.samokhin.alphasignal.dsp.SweepScale
import ru.samokhin.alphasignal.dsp.Wave
import kotlin.math.abs

/**
 * Автоматические тесты качества: спектр сформированного PCM, нормировка,
 * связь периода и частоты, остановка и потеря Bluetooth.
 */
class SignalEngineTest {

    private val fs = 48000

    private fun makeEngine(p: Params): SignalEngine {
        val e = SignalEngine()
        e.sampleRate = fs
        e.params = p
        e.reset()
        return e
    }

    private fun render(e: SignalEngine, n: Int, gain: Double = 1.0): DoubleArray {
        val buf = ShortArray(n)
        e.render(buf, 0, n, gain)
        return DoubleArray(n) { buf[it].toDouble() / 32768.0 }
    }

    private fun peakHz(samples: DoubleArray): Double {
        val size = 8192
        val mag = Fft.magnitudes(samples, size)
        return Fft.peakFrequency(mag, fs, size)
    }

    @Test
    fun test01_sine1000Hz() {
        val e = makeEngine(Params(mode = Mode.SINUSOID, wave = Wave.SINE, freq = 1000.0, ampPct = 50.0))
        val s = render(e, 8192)
        val peak = peakHz(s)
        assertEquals("пик 1000 Гц", 1000.0, peak, 2 * fs.toDouble() / 8192)
        assertEquals("клиппинга нет", 0L, e.clippedSamples)
    }

    @Test
    fun test02_sine5000Hz() {
        val e = makeEngine(Params(mode = Mode.SINUSOID, wave = Wave.SINE, freq = 5000.0, ampPct = 50.0))
        val s = render(e, 8192)
        assertEquals(5000.0, peakHz(s), 2 * fs.toDouble() / 8192)
        assertEquals(0L, e.clippedSamples)
    }

    @Test
    fun test03_sine10000Hz() {
        val e = makeEngine(Params(mode = Mode.SINUSOID, wave = Wave.SINE, freq = 10000.0, ampPct = 50.0))
        val s = render(e, 8192)
        assertEquals(10000.0, peakHz(s), 2 * fs.toDouble() / 8192)
        assertEquals(0L, e.clippedSamples)
    }

    @Test
    fun test04_sweep100To10000() {
        val p = Params(
            mode = Mode.SWEEP,
            sweepStart = 100.0,
            sweepEnd = 10000.0,
            sweepSec = 5.0,
            sweepScale = SweepScale.LOG,
            sweepLoop = false,
            ampPct = 100.0
        )
        val e = makeEngine(p)
        val total = fs * 5
        val s = render(e, total)

        val fStart = zeroCrossFreq(s, 0, fs / 2)
        val fEnd = zeroCrossFreq(s, total - fs / 2, total)

        assertTrue("в начале свипа частота низкая: $fStart", fStart in 80.0..250.0)
        assertTrue("в конце свипа частота высокая: $fEnd", fEnd > 3000.0)
        assertEquals("свип без клиппинга", 0L, e.clippedSamples)
    }

    @Test
    fun test05_multitoneSixHarmonics() {
        val p = Params(mode = Mode.MULTITONE, ampPct = 100.0)
        val e = makeEngine(p)
        val s = render(e, 8192)
        val size = 8192
        val mag = Fft.magnitudes(s, size)

        for (f in intArrayOf(1000, 2000, 3000, 4000, 5000, 6000)) {
            val bin = Fft.binOf(f.toDouble(), fs, size)
            var local = 0.0
            for (k in (bin - 2)..(bin + 2)) if (k in 0 until mag.size) local = maxOf(local, mag[k])
            assertTrue("компонента $f Гц присутствует", local > 0.004)
        }

        val m1 = magAround(mag, 1000.0, size)
        val m2 = magAround(mag, 2000.0, size)
        val ratio = m1 / m2
        assertTrue("1000 Гц вдвое сильнее 2000 Гц, получено $ratio", abs(ratio - 2.0) < 0.25)
        assertEquals(0L, e.clippedSamples)
    }

    @Test
    fun test06_bearingDefectModel() {
        val p = Params(
            mode = Mode.BEARING,
            rpm = 600.0,
            defectHz = 100.0,
            resonanceHz = 3000.0,
            decayMs = 8.0,
            hitAmpPct = 60.0,
            noisePct = 0.0,
            jitter = false,
            ampPct = 100.0
        )
        val e = makeEngine(p)
        val s = render(e, 8192)

        val peak = peakHz(s)
        assertEquals("резонанс 3 кГц в спектре: $peak", 3000.0, peak, 120.0)

        val periodMs = modulationPeriodMs(s)
        assertEquals("период ударов 100 Гц: $periodMs мс", 10.0, periodMs, 2.0)
        assertEquals(0L, e.clippedSamples)
    }

    @Test
    fun test07_noClippingAllModes() {
        val cases = listOf(
            Params(mode = Mode.SINUSOID, wave = Wave.SINE, freq = 1000.0),
            Params(mode = Mode.SINUSOID, wave = Wave.SQUARE, freq = 1000.0),
            Params(mode = Mode.SINUSOID, wave = Wave.TRIANGLE, freq = 1000.0),
            Params(mode = Mode.SINUSOID, wave = Wave.SAW, freq = 1000.0),
            Params(mode = Mode.SINUSOID, wave = Wave.NOISE, freq = 1000.0),
            Params(mode = Mode.SWEEP, sweepStart = 20.0, sweepEnd = 20000.0, sweepSec = 2.0),
            Params(mode = Mode.MULTITONE),
            Params(mode = Mode.BEARING, hitAmpPct = 100.0, noisePct = 30.0, defectHz = 500.0)
        )
        for (p in cases) {
            p.ampPct = 100.0
            val e = makeEngine(p)
            render(e, fs * 2)
            assertEquals("клиппинг в режиме ${p.mode}/${p.wave}", 0L, e.clippedSamples)
            assertTrue("пик ${e.peakAbs} <= 1", e.peakAbs <= 1.0)
        }
    }

    @Test
    fun test08_periodFrequencyRelation() {
        assertEquals(1000.0, Params.periodMicros(1000.0), 1e-9)
        assertEquals(1000.0, Params.freqFromPeriodMicros(1000.0), 1e-9)
        assertEquals(2000.0, Params.periodMicros(500.0), 1e-9)
        assertEquals(500.0, Params.freqFromPeriodMicros(2000.0), 1e-9)

        for (f in doubleArrayOf(10.0, 100.0, 1000.0, 5000.0, 20000.0)) {
            val us = Params.periodMicros(f)
            assertEquals("обратимость для $f Гц", f, Params.freqFromPeriodMicros(us), 1e-6)
        }
    }

    @Test
    fun test09_transportStop() {
        val t = Transport()
        assertEquals(Transport.State.IDLE, t.state)
        assertTrue(t.start())
        assertEquals(Transport.State.RUNNING, t.state)
        assertFalse("повторный старт не нужен", t.start())

        assertTrue(t.stop())
        assertEquals(Transport.State.STOPPED_BY_USER, t.state)
        assertFalse("стоп на уже остановленном", t.stop())
        assertFalse(t.isPlaying)
    }

    @Test
    fun test10_bluetoothLossStops() {
        val t = Transport()
        t.start()
        assertEquals(Transport.State.RUNNING, t.state)

        assertEquals(Transport.State.STOPPED_BT_LOST, t.onBluetoothLost())
        assertFalse("после потери BT не играет", t.isPlaying)

        // Восстановление связи не запускает генерацию само.
        assertEquals(Transport.State.STOPPED_BT_LOST, t.onBluetoothRestored())
        assertFalse(t.isPlaying)
        assertFalse(t.autoResumeAfterLink)

        // Mute после потери связи ничего не запускает.
        assertEquals(Transport.State.STOPPED_BT_LOST, t.toggleMute())
        assertFalse(t.isPlaying)
    }

    // ------------------------------------------------------------ помощники

    private fun magAround(mag: DoubleArray, freq: Double, size: Int): Double {
        val bin = Fft.binOf(freq, fs, size)
        var local = 0.0
        for (k in (bin - 2)..(bin + 2)) if (k in 0 until mag.size) local = maxOf(local, mag[k])
        return local
    }

    private fun zeroCrossFreq(s: DoubleArray, from: Int, to: Int): Double {
        var crossings = 0
        for (i in (from + 1) until minOf(to, s.size)) {
            if (s[i - 1] <= 0.0 && s[i] > 0.0) crossings++
        }
        val seconds = (to - from).toDouble() / fs
        return crossings / seconds
    }

    /** Период модуляции огибающей по автокорреляции, мс. */
    private fun modulationPeriodMs(s: DoubleArray): Double {
        val win = 48 // 1 мс при 48 кГц
        val env = DoubleArray(s.size / win)
        for (j in env.indices) {
            var peak = 0.0
            for (k in j * win until (j + 1) * win) if (abs(s[k]) > peak) peak = abs(s[k])
            env[j] = peak
        }
        if (env.size < 8) return 0.0
        // Разность огибающей убирает медленный тренд вращения и подчёркивает фронты ударов.
        val x = DoubleArray(env.size - 1) { env[it + 1] - env[it] }

        var bestLag = 0
        var bestVal = -1e18
        val maxLag = minOf(60, x.size / 2)
        for (lag in 2..maxLag) {
            var v = 0.0
            for (i in 0 until x.size - lag) v += x[i] * x[i + lag]
            if (v > bestVal) {
                bestVal = v
                bestLag = lag
            }
        }
        return bestLag * win * 1000.0 / fs
    }
}
