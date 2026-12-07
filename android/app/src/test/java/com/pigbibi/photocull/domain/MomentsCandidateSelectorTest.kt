package com.pigbibi.photocull.domain

import com.pigbibi.photocull.model.LocalPhoto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MomentsCandidateSelectorTest {
    private fun photo(id: Long, takenAtMs: Long, sizeBytes: Long = 2_000_000L) = LocalPhoto(
        mediaId = id,
        contentUri = "content://media/external/images/media/$id",
        displayName = "IMG_$id.jpg",
        takenAtMs = takenAtMs,
        sizeBytes = sizeBytes,
        mimeType = "image/jpeg",
    )

    @Test
    fun collapsesRapidBurstsToHighestScoredShotAndSpreadsAcrossTimeline() {
        val photos = mutableListOf<LocalPhoto>()
        val scores = mutableMapOf<Long, Double>()
        var nextId = 1L
        val base = 1_700_000_000_000L

        // 30 distinct scenes spaced 10 minutes apart; each has 3 rapid burst shots 5s apart
        for (scene in 0 until 30) {
            val sceneTs = base + scene * 600_000L
            for (frame in 0 until 3) {
                val id = nextId++
                photos.add(photo(id, sceneTs + frame * 5_000L, sizeBytes = 1_000_000L + frame * 100_000L))
                scores[id] = when {
                    scene == 2 && frame == 1 -> 98.0 // early trip highlight!
                    frame == 1 -> 70.0
                    else -> 55.0
                }
            }
        }

        val selected = MomentsCandidateSelector.selectDiverseBest(
            photos = photos,
            aiScores = scores,
            maxCandidates = 24,
        )

        assertEquals(24, selected.size)
        // Early scene #2 high-score shot (mediaId = 2*3 + 2 = 8) MUST be preserved
        assertTrue(selected.any { it.mediaId == 8L })
        // Earliest and latest parts of the trip are both represented
        assertTrue(selected.minOf { it.takenAtMs } < base + 3 * 600_000L)
        assertTrue(selected.maxOf { it.takenAtMs } > base + 26 * 600_000L)
    }
}
