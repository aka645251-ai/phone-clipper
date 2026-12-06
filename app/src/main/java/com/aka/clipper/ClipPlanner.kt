package com.aka.clipper

data class ClipPlan(val startSec: Int, val endSec: Int, val score: Float, val hook: String = "")

/**
 * Picks the most energetic, non-overlapping windows of the video.
 * Phase 2 uses only loudness; later phases add transcript scoring.
 */
object ClipPlanner {

    fun plan(
        rms: FloatArray,
        durationSec: Int,
        maxClips: Int,
        clipLen: Int = 35
    ): List<ClipPlan> {
        if (rms.isEmpty() || durationSec < 5) return emptyList()
        val len = minOf(clipLen, durationSec)

        val peak = rms.maxOrNull() ?: return emptyList()
        if (peak <= 0f) return emptyList()
        val norm = FloatArray(rms.size) { rms[it] / peak }

        // smooth over 3 seconds
        val sm = FloatArray(norm.size) { i ->
            var s = 0f
            var n = 0
            for (k in -1..1) {
                val j = i + k
                if (j >= 0 && j < norm.size) {
                    s += norm[j]
                    n++
                }
            }
            s / n
        }

        val prefix = DoubleArray(sm.size + 1)
        for (i in sm.indices) prefix[i + 1] = prefix[i] + sm[i]

        val lastStart = maxOf(0, minOf(sm.size, durationSec) - len)
        val candidates = ArrayList<ClipPlan>()
        for (s in 0..lastStart) {
            val e = minOf(sm.size, s + len)
            if (e <= s) continue
            val mean = ((prefix[e] - prefix[s]) / (e - s)).toFloat()
            candidates.add(ClipPlan(s, s + len, mean))
        }
        candidates.sortByDescending { it.score }

        val chosen = ArrayList<ClipPlan>()
        for (c in candidates) {
            if (chosen.size >= maxClips) break
            val overlaps = chosen.any { c.startSec < it.endSec + 3 && c.endSec + 3 > it.startSec }
            if (!overlaps) chosen.add(c)
        }

        val best = chosen.firstOrNull()?.score ?: return emptyList()
        return chosen.filter { it.score >= best * 0.6f }.sortedBy { it.startSec }
    }
}
