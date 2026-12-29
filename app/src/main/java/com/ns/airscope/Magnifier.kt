package com.ns.airscope

import kotlin.math.exp

/** Amplifies small brightness changes inside a frequency band (linear Eulerian method). */
class Magnifier(private val width: Int, private val height: Int) {
    private val w = width / 4
    private val h = height / 4
    private val fast = FloatArray(w * h)
    private val slow = FloatArray(w * h)
    private val band = FloatArray(w * h)
    private var last = 0L

    fun process(luma: ByteArray, out: IntArray, low: Float, high: Float, gain: Float) {
        val now = System.nanoTime()
        val first = last == 0L
        val dt = if (first) 0f else ((now - last) / 1e9f).coerceAtMost(0.2f)
        last = now
        val quick = 1f - exp(-6.2832f * high * dt)
        val lazy = 1f - exp(-6.2832f * low * dt)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0
            for (j in 0 until 4) for (i in 0 until 4) sum += luma[(y * 4 + j) * width + x * 4 + i].toInt() and 255
            val v = sum / 16f
            val k = y * w + x
            if (first) { fast[k] = v; slow[k] = v }
            fast[k] += (v - fast[k]) * quick
            slow[k] += (v - slow[k]) * lazy
            band[k] = ((fast[k] - slow[k]) * gain).coerceIn(-90f, 90f)
        }
        for (y in 0 until height) {
            val fy = ((y - 1.5f) / 4f).coerceIn(0f, h - 1.001f)
            val y0 = fy.toInt()
            val ty = fy - y0
            for (x in 0 until width) {
                val fx = ((x - 1.5f) / 4f).coerceIn(0f, w - 1.001f)
                val x0 = fx.toInt()
                val tx = fx - x0
                val k = y0 * w + x0
                val top = band[k] + (band[k + 1] - band[k]) * tx
                val bottom = band[k + w] + (band[k + w + 1] - band[k + w]) * tx
                val d = top + (bottom - top) * ty
                val i = y * width + x
                val g = (luma[i].toInt() and 255) + d.toInt()
                val c = g.coerceIn(0, 255)
                out[i] = (0xFF shl 24) or (c shl 16) or (c shl 8) or c
            }
        }
    }
}
