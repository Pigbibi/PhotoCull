package com.pigbibi.photocull.domain

import com.pigbibi.photocull.model.LocalPhoto
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure-Kotlin burst photo clusterer combining capture time window,
 * 64-bit dHash Hamming distance, and 48-bin L2-normalized RGB histogram cosine similarity.
 */
object BurstClusterer {
    const val DEFAULT_WINDOW_SECONDS = 90L
    const val DEFAULT_MAX_HAMMING = 16
    const val DEFAULT_MIN_HIST_SIMILARITY = 0.84f
    const val DEFAULT_MAX_HIST_HAMMING = 32

    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    fun computeDhashFromGrayscale9x8(grayPixels: IntArray): Long {
        require(grayPixels.size == 72) { "Expected 9x8 (72) grayscale pixels" }
        var bits = 0L
        for (row in 0 until 8) {
            val offset = row * 9
            for (col in 0 until 8) {
                bits = (bits shl 1) or if (grayPixels[offset + col] > grayPixels[offset + col + 1]) 1L else 0L
            }
        }
        return bits
    }

    fun computeColorHistogramFromArgb(argbPixels: IntArray, binsPerChannel: Int = 16): FloatArray {
        val totalBins = binsPerChannel * 3
        val vec = FloatArray(totalBins)
        if (argbPixels.isEmpty()) return vec
        val stride = 256 / binsPerChannel

        for (px in argbPixels) {
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            vec[(r / stride).coerceIn(0, binsPerChannel - 1)] += 1f
            vec[binsPerChannel + (g / stride).coerceIn(0, binsPerChannel - 1)] += 1f
            vec[binsPerChannel * 2 + (b / stride).coerceIn(0, binsPerChannel - 1)] += 1f
        }

        var sumSq = 0.0
        for (v in vec) {
            sumSq += v * v
        }
        val norm = sqrt(sumSq).toFloat().takeIf { it > 0f } ?: 1f
        for (i in vec.indices) {
            vec[i] /= norm
        }
        return vec
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
        }
        return dot
    }

    fun isVisuallySimilar(
        a: LocalPhoto,
        b: LocalPhoto,
        maxHamming: Int = DEFAULT_MAX_HAMMING,
        minHistSimilarity: Float = DEFAULT_MIN_HIST_SIMILARITY,
        maxHistHamming: Int = DEFAULT_MAX_HIST_HAMMING,
    ): Boolean {
        val dist = hammingDistance(a.dhash, b.dhash)
        if (dist <= maxHamming) return true
        val histCap = maxOf(maxHamming, maxHistHamming)
        if (dist <= histCap && a.colorHist.isNotEmpty() && b.colorHist.isNotEmpty()) {
            return cosineSimilarity(a.colorHist, b.colorHist) >= minHistSimilarity
        }
        return false
    }

    fun clusterPhotos(
        items: List<LocalPhoto>,
        windowSeconds: Long = DEFAULT_WINDOW_SECONDS,
        maxHamming: Int = DEFAULT_MAX_HAMMING,
        minHistSimilarity: Float = DEFAULT_MIN_HIST_SIMILARITY,
        maxHistHamming: Int = DEFAULT_MAX_HIST_HAMMING,
    ): List<List<LocalPhoto>> {
        if (items.isEmpty()) return emptyList()
        val windowMs = windowSeconds * 1000L
        val sorted = items.sortedWith(compareBy<LocalPhoto> { it.takenAtMs }.thenBy { it.displayName })
        val clusters = mutableListOf<MutableList<LocalPhoto>>()

        for (item in sorted) {
            var placed = false
            for (i in clusters.indices.reversed()) {
                val cluster = clusters[i]
                val lastTs = cluster.last().takenAtMs
                if (abs(item.takenAtMs - lastTs) > windowMs) {
                    break
                }
                if (cluster.any {
                        isVisuallySimilar(
                            item,
                            it,
                            maxHamming = maxHamming,
                            minHistSimilarity = minHistSimilarity,
                            maxHistHamming = maxHistHamming,
                        )
                    }
                ) {
                    cluster.add(item)
                    placed = true
                    break
                }
            }
            if (!placed) {
                clusters.add(mutableListOf(item))
            }
        }
        return clusters
    }
}
