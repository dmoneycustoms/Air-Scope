package com.ns.airscope

import com.ns.airscope.senses.HarnessStats

/** Randomised stimulus and do-nothing windows, scored against each other. */
class DetectionTest {
    private val labels = arrayOf("weak (far)", "medium", "strong (near)")
    private val windows = HarnessStats.schedule(3, 3, 6, System.nanoTime())
    private val scores = DoubleArray(windows.size)
    private val start = System.currentTimeMillis()
    var report: String? = null
        private set

    /** Feed the current reading; returns what the person should do now. */
    fun tick(value: Double): String {
        val elapsed = System.currentTimeMillis() - start
        val index = (elapsed / 9000).toInt()
        if (index >= windows.size) {
            val r = HarnessStats.analyze(labels, windows, scores, Double.MAX_VALUE)
            val lines = r.levels.joinToString("\n") { "${it.label}: detected ${it.hitsEmpirical} of ${it.n}" }
            report = "$lines\nAUC ${"%.2f".format(r.auc)}, p ${"%.3f".format(r.pValue)}"
            return report!!
        }
        val level = windows[index]
        val action = if (level < 0) "DO NOTHING" else "STIMULUS: ${labels[level]}"
        val inside = elapsed % 9000
        if (inside < 3000) return "Window ${index + 1}/${windows.size}. Next: $action in ${3 - inside / 1000}"
        scores[index] = maxOf(scores[index], value)
        return "$action NOW (${9 - inside / 1000} s)"
    }
}
