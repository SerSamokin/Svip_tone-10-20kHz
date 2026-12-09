package ru.samokhin.alphasignal.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * Осциллограмма сформированного PCM. Рисует 2–3 периода основного тона,
 * для свипа и шума — общее окно.
 */
class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    private var samples: FloatArray = FloatArray(0)
    private var sampleRate: Int = 48000
    private var freq: Double = 1000.0

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF3DD6A8.toInt()
        strokeWidth = 2.2f
        style = Paint.Style.STROKE
    }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF22303A.toInt()
        strokeWidth = 1f
    }
    private val path = Path()

    fun setSignal(data: FloatArray, sampleRate: Int, frequency: Double) {
        this.samples = data
        this.sampleRate = sampleRate
        this.freq = frequency
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return
        val mid = h / 2f

        canvas.drawLine(0f, mid, w, mid, grid)
        for (i in 1..3) {
            val dy = (h / 2f) * i / 4f
            canvas.drawLine(0f, mid + dy, w, mid + dy, grid)
            canvas.drawLine(0f, mid - dy, w, mid - dy, grid)
        }
        canvas.drawLine(0f, 0f, 0f, h, grid)
        canvas.drawLine(w - 1f, 0f, w - 1f, h, grid)

        if (samples.isEmpty()) return

        val periodSamples = if (freq > 5.0) (sampleRate / freq).toInt() else 0
        var count = if (periodSamples in 2..samples.size / 2) min(periodSamples * 3, samples.size) else min(samples.size, 4096)
        if (count < 4) count = min(samples.size, 4096)
        if (count < 2) return

        path.reset()
        for (i in 0 until count) {
            val x = i * w / (count - 1)
            val y = mid - samples[i] * (h / 2f) * 0.92f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, line)
    }
}
