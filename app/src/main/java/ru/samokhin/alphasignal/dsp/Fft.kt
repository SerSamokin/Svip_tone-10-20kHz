package ru.samokhin.alphasignal.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.roundToInt

/**
 * Небольшой радикс-2 FFT для анализа сформированного PCM.
 * Только для отображения и тестов, в аудиопотоке не участвует.
 */
object Fft {

    /** Возвращает массив амплитуд длиной size/2 (постоянная составляющая отброшена). */
    fun magnitudes(samples: DoubleArray, size: Int): DoubleArray {
        require(size > 1 && size and (size - 1) == 0) { "size must be a power of two" }

        val re = DoubleArray(size)
        val im = DoubleArray(size)
        val n = minOf(size, samples.size)
        // Окно Ханна подавляет растекание спектра.
        for (i in 0 until n) {
            val w = 0.5 - 0.5 * cos(2.0 * PI * i / (n - 1).coerceAtLeast(2))
            re[i] = samples[i] * w
        }

        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        var len = 2
        while (len <= size) {
            val ang = -2.0 * PI / len
            val wr = cos(ang)
            val wi = kotlin.math.sin(ang)
            var i = 0
            while (i < size) {
                var curR = 1.0
                var curI = 0.0
                var k = 0
                while (k < len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val xr = re[b] * curR - im[b] * curI
                    val xi = re[b] * curI + im[b] * curR
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                    val nextR = curR * wr - curI * wi
                    curI = curR * wi + curI * wr
                    curR = nextR
                    k++
                }
                i += len
            }
            len = len shl 1
        }

        return DoubleArray(size / 2) { i -> hypot(re[i], im[i]) / size }
    }

    /** Частота максимальной амплитуды в бинах (без интерполяции). */
    fun peakFrequency(mag: DoubleArray, sampleRate: Int, fftSize: Int): Double {
        if (mag.isEmpty()) return 0.0
        var best = 0
        for (i in 1 until mag.size) if (mag[i] > mag[best]) best = i
        return best.toDouble() * sampleRate / fftSize
    }

    /** Ближайший к freq индекс бина. */
    fun binOf(freq: Double, sampleRate: Int, fftSize: Int): Int =
        (freq * fftSize / sampleRate).roundToInt().coerceIn(0, fftSize / 2 - 1)

    /** Подбор размера FFT: степень двойки, ближайшая к нужной длине. */
    fun sizeFor(length: Int): Int {
        if (length <= 2) return 2
        val p = log2(length.toDouble()).roundToInt()
        return 1 shl p.coerceIn(1, 20)
    }
}
