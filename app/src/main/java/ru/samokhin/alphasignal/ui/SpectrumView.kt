package ru.samokhin.alphasignal.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Спектр сформированного PCM на логарифмической оси частот 20 Гц … 20 кГц.
 * Подписи рисуются коротко, чтобы не спорить с графиком на узком экране.
 */
class SpectrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    private var mags: DoubleArray = DoubleArray(0)
    private var sampleRate: Int = 48000
    private var fftSize: Int = 8192
    private var peakFreq: Double = 0.0

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF3DD6A8.toInt()
        strokeWidth = 1.7f
        style = Paint.Style.STROKE
    }
    private val axis = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8B98A5.toInt()
        textSize = 10f * context.resources.displayMetrics.scaledDensity
    }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF22303A.toInt()
        strokeWidth = 1f
    }
    private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFC857.toInt()
        strokeWidth = 1.4f
        style = Paint.Style.STROKE
    }
    private val path = Path()

    fun setSpectrum(magnitudes: DoubleArray, sampleRate: Int, fftSize: Int) {
        this.mags = magnitudes
        this.sampleRate = sampleRate
        this.fftSize = fftSize
        peakFreq = 0.0
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f || mags.isEmpty()) return

        val fMin = 20.0
        val fMax = min(20000.0, sampleRate / 2.0 - 1.0)
        if (fMax <= fMin) return
        val top = 18f
        val bottom = h - 4f
        val plotH = bottom - top

        // Сетка и подписи по декадам.
        var f = fMin
        while (f <= fMax) {
            val x = xOf(f, w, fMin, fMax)
            canvas.drawLine(x, top, x, bottom, grid)
            val label = when {
                f >= 1000 -> "${(f / 1000).roundToInt()}k"
                else -> f.roundToInt().toString()
            }
            canvas.drawText(label, x + 2f, 12f, axis)
            f *= 10.0
        }
        canvas.drawLine(0f, bottom, w, bottom, grid)

        var maxMag = 1e-12
        for (m in mags) if (m > maxMag) maxMag = m
        if (maxMag <= 1e-11) return

        path.reset()
        var bestBin = 0
        var best = 0.0
        var xPrev = -1f
        var first = true
        var px = 0
        while (px < w.toInt()) {
            val freq = fMin * (fMax / fMin).pow(px / (w - 1.0))
            val bin = (freq * fftSize / sampleRate).roundToInt().coerceIn(1, mags.size - 1)
            var localMax = 0.0
            for (k in (bin - 1)..(bin + 1)) {
                if (k in 1 until mags.size && mags[k] > localMax) {
                    localMax = mags[k]
                    if (localMax > best) {
                        best = localMax
                        bestBin = k
                    }
                }
            }
            val y = bottom - (localMax / maxMag * plotH).toFloat().coerceIn(0f, plotH)
            val x = px.toFloat()
            if (first) {
                path.moveTo(x, y)
                first = false
            } else if (x > xPrev) {
                path.lineTo(x, y)
            }
            xPrev = x
            px += 2
        }
        canvas.drawPath(path, line)

        if (best > 0.0) {
            peakFreq = bestBin.toDouble() * sampleRate / fftSize
            val x = xOf(peakFreq, w, fMin, fMax)
            canvas.drawLine(x, top, x, bottom, peakPaint)
            canvas.drawText(formatHz(peakFreq), (x + 4f).coerceAtMost(w - 62f), bottom - 4f, peakPaint)
        }
    }

    private fun xOf(freq: Double, w: Float, fMin: Double, fMax: Double): Float {
        val ratio = log10(freq / fMin) / log10(fMax / fMin)
        return (ratio * w).toFloat().coerceIn(0f, w - 1f)
    }

    private fun formatHz(f: Double): String =
        if (f >= 1000.0) String.format("%.2f кГц", f / 1000.0) else String.format("%.4g Гц", f)
}
