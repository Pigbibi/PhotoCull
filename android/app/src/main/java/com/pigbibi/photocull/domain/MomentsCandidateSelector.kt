package com.pigbibi.photocull.domain

import com.pigbibi.photocull.model.LocalPhoto
import kotlin.math.roundToInt

/**
 * Selects up to [maxCandidates] diverse, high-quality candidates from a larger photo pool (e.g. 120 shots)
 * before sending the numbered contact sheet to cloud AI:
 * 1. Collapses rapid near-duplicate bursts (within [burstGapMs]) to their top-scored/highest-detail shot.
 * 2. When more distinct scenes remain than [maxCandidates], preserves top-scored highlights and spreads
 *    the remaining slots evenly across the full timeline so earlier trip highlights are never crowded out.
 */
object MomentsCandidateSelector {
    fun selectDiverseBest(
        photos: List<LocalPhoto>,
        aiScores: Map<Long, Double> = emptyMap(),
        maxCandidates: Int = 24,
        burstGapMs: Long = 45_000L,
    ): List<LocalPhoto> {
        if (photos.size <= maxCandidates) {
            return photos.sortedByDescending { it.takenAtMs }
        }
        val cap = maxCandidates.coerceAtLeast(1)
        val sortedAsc = photos.sortedBy { it.takenAtMs }

        // Group rapid consecutive shots and pick the strongest single representative from each burst
        val buckets = mutableListOf<MutableList<LocalPhoto>>()
        for (p in sortedAsc) {
            val lastBucket = buckets.lastOrNull()
            if (lastBucket != null && (p.takenAtMs - lastBucket.last().takenAtMs) <= burstGapMs) {
                lastBucket.add(p)
            } else {
                buckets.add(mutableListOf(p))
            }
        }

        val representatives = buckets.map { group ->
            group.maxWith(
                compareBy<LocalPhoto> { aiScores[it.mediaId] ?: 50.0 }
                    .thenBy { it.sizeBytes },
            )
        }

        if (representatives.size <= cap) {
            return representatives.sortedByDescending { it.takenAtMs }
        }

        // Preserve top high-score anchors (up to 1/3 of cap) and evenly sample the timeline for the rest
        val picked = LinkedHashMap<Long, LocalPhoto>()
        val anchorBudget = (cap / 3).coerceAtLeast(1)
        representatives
            .filter { (aiScores[it.mediaId] ?: 0.0) >= 75.0 }
            .sortedByDescending { aiScores[it.mediaId] ?: 0.0 }
            .take(anchorBudget)
            .forEach { picked[it.mediaId] = it }

        val remaining = representatives.filter { it.mediaId !in picked }
        val slotsLeft = cap - picked.size
        if (slotsLeft > 0 && remaining.isNotEmpty()) {
            if (remaining.size <= slotsLeft) {
                remaining.forEach { picked[it.mediaId] = it }
            } else {
                val step = (remaining.size - 1).toDouble() / (slotsLeft - 1).coerceAtLeast(1)
                for (k in 0 until slotsLeft) {
                    val idx = (k * step).roundToInt().coerceIn(0, remaining.lastIndex)
                    val p = remaining[idx]
                    picked[p.mediaId] = p
                }
                for (p in remaining) {
                    if (picked.size >= cap) break
                    picked.putIfAbsent(p.mediaId, p)
                }
            }
        }

        return picked.values.sortedByDescending { it.takenAtMs }
    }
}
