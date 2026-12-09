package ru.samokhin.alphasignal.dsp

import kotlin.math.floor

/** Режимы работы генератора. */
enum class Mode(val label: String) {
    SINUSOID("SINUSOID"),
    SWEEP("SWEEP"),
    MULTITONE("MULTITONE"),
    BEARING("BEARING DEFECT")
}

/** Формы сигнала для режима SINUSOID. */
enum class Wave(val label: String) {
    SINE("Синус"),
    SQUARE("Меандр"),
    TRIANGLE("Треугольник"),
    SAW("Пила"),
    NOISE("Белый шум")
}

enum class SweepScale(val label: String) {
    LINEAR("Линейный"),
    LOG("Логарифмический")
}

/** Одна составляющая мультитона. */
data class Tone(
    var freq: Double = 1000.0,
    var ampPct: Double = 0.0,
    var phaseDeg: Double = 0.0
)

/**
 * Полный набор параметров генерации. Один объект на всё приложение,
 * чтобы пресеты, UI и движок говорили на одном языке.
 */
data class Params(
    var mode: Mode = Mode.SINUSOID,
    var wave: Wave = Wave.SINE,
    var freq: Double = 1000.0,
    var ampPct: Double = 50.0,
    var phaseDeg: Double = 0.0,
    var durationSec: Double = 10.0,
    var loop: Boolean = true,

    var sweepStart: Double = 20.0,
    var sweepEnd: Double = 1000.0,
    var sweepSec: Double = 10.0,
    var sweepScale: SweepScale = SweepScale.LINEAR,
    var sweepLoop: Boolean = false,

    var rpm: Double = 3000.0,
    var defectHz: Double = 100.0,
    var resonanceHz: Double = 3000.0,
    var decayMs: Double = 8.0,
    var hitAmpPct: Double = 60.0,
    var jitter: Boolean = true,
    var noisePct: Double = 5.0,
    var seed: Long = 12345L,

    var tones: MutableList<Tone> = defaultTones()
) {
    companion object {
        fun defaultTones(): MutableList<Tone> = mutableListOf(
            Tone(1000.0, 100.0, 0.0),
            Tone(2000.0, 50.0, 0.0),
            Tone(3000.0, 33.0, 0.0),
            Tone(4000.0, 25.0, 0.0),
            Tone(5000.0, 20.0, 0.0),
            Tone(6000.0, 16.7, 0.0)
        )

        /** f = 1/T: частота (Гц) → период (мкс). */
        fun periodMicros(freq: Double): Double = if (freq <= 0.0) 0.0 else 1_000_000.0 / freq

        /** T = 1/f: период (мкс) → частота (Гц). */
        fun freqFromPeriodMicros(us: Double): Double = if (us <= 0.0) 0.0 else 1_000_000.0 / us

        /** Верхняя граница настройки: с запасом ниже Найквиста. */
        fun maxFreq(sampleRate: Int): Double = floor(sampleRate * 0.45)

        fun isHighFrequency(freq: Double): Boolean = freq >= 15000.0
    }
}
