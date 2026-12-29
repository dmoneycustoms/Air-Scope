package com.ns.airscope

import android.graphics.Color
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Finds the dominant brightness-change frequency in each 8x8 pixel cell. */
class FrequencyMap(private val width: Int, height: Int) {
    val columns = width / 8
    val rows = height / 8
    private val cells = columns * rows
    private val history = Array(SIZE) { FloatArray(cells) }
    private val times = DoubleArray(SIZE)
    private var count = 0
    val colours = IntArray(cells)
    var strongestHz = 0f
        private set
    var topHz = 0f
        private set
    val filled get() = minOf(100, count * 100 / SIZE)

    fun add(luma: ByteArray) {
        val slot = count % SIZE
        times[slot] = System.nanoTime() / 1e9
        for (y in 0 until rows) for (x in 0 until columns) {
            var sum = 0
            for (j in 0 until 8 step 2) for (i in 0 until 8 step 2) {
                sum += luma[(y * 8 + j) * width + x * 8 + i].toInt() and 255
            }
            history[slot][y * columns + x] = sum / 16f
        }
        count++
        if (count >= SIZE && count % 10 == 0) analyse()
    }

    private fun analyse() {
        val oldest = count % SIZE
        val start = times[oldest]
        val span = times[(count - 1) % SIZE] - start
        // Highest measurable frequency is half the real frame rate.
        topHz = ((SIZE - 1) / span / 2).toFloat()
        val step = (SIZE / (SIZE - 1.0) / span).toFloat()
        val bins = ((topHz - 1f) / step).toInt()
        if (bins < 1) return
        val window = FloatArray(SIZE) { 0.5f - 0.5f * cos(6.2832f * it / (SIZE - 1)) }
        val cosines = Array(bins) { b -> FloatArray(SIZE) { n -> window[n] * cos(6.2832 * (1 + b * step) * (times[(oldest + n) % SIZE] - start)).toFloat() } }
        val sines = Array(bins) { b -> FloatArray(SIZE) { n -> window[n] * sin(6.2832 * (1 + b * step) * (times[(oldest + n) % SIZE] - start)).toFloat() } }
        val signal = FloatArray(SIZE)
        var strongest = 0f
        for (c in 0 until cells) {
            var mean = 0f
            for (n in 0 until SIZE) {
                signal[n] = history[(oldest + n) % SIZE][c]
                mean += signal[n]
            }
            mean /= SIZE
            var spread = 0f
            for (n in 0 until SIZE) {
                signal[n] -= mean
                spread += signal[n] * signal[n]
            }
            colours[c] = 0
            // Skip cells that barely change.
            if (spread / SIZE < 4f) continue
            var best = 0f
            var bestBin = 0
            for (b in 0 until bins) {
                var re = 0f
                var im = 0f
                for (n in 0 until SIZE) {
                    re += signal[n] * cosines[b][n]
                    im += signal[n] * sines[b][n]
                }
                val power = re * re + im * im
                if (power > best) {
                    best = power
                    bestBin = b
                }
            }
            // Amplitude of the peak; a Hann window halves the sum of weights.
            val amplitude = 4f * sqrt(best) / SIZE
            val share = amplitude * amplitude / 2f / (spread / SIZE)
            if (amplitude < 2f || share < 0.4f) continue
            val hz = 1 + bestBin * step
            val hue = 240f * (1f - ((hz - 1f) / (topHz - 1f)).coerceIn(0f, 1f))
            colours[c] = Color.HSVToColor((80 + amplitude * 12).toInt().coerceAtMost(220), floatArrayOf(hue, 1f, 1f))
            if (amplitude > strongest) {
                strongest = amplitude
                strongestHz = hz
            }
        }
        if (strongest == 0f) strongestHz = 0f
    }

    private companion object {
        const val SIZE = 64
    }
}
