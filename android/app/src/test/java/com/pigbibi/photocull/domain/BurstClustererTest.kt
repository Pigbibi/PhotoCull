package com.pigbibi.photocull.domain

import com.pigbibi.photocull.model.LocalPhoto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BurstClustererTest {
    private fun solidArgb(r: Int, g: Int, b: Int): IntArray {
        val color = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        return IntArray(64 * 64) { color }
    }

    @Test
    fun groupsHandheldBurstViaColorHistogramWhenDhashShifts() {
        val warmHist = BurstClusterer.computeColorHistogramFromArgb(solidArgb(220, 120, 40))
        val coolHist = BurstClusterer.computeColorHistogramFromArgb(solidArgb(20, 50, 230))
        assertTrue(BurstClusterer.cosineSimilarity(warmHist, warmHist) > 0.99f)
        assertTrue(BurstClusterer.cosineSimilarity(warmHist, coolHist) < 0.2f)

        val base = 1_700_000_000_000L
        val items = listOf(
            LocalPhoto(1L, "content://1", "a.jpg", base, 1000L, "image/jpeg", 0x0L, warmHist),
            // 28 bits flipped (> 16, <= 32) with matching palette -> joins cluster 1
            LocalPhoto(2L, "content://2", "b.jpg", base + 10_000L, 1000L, "image/jpeg", 0x0FFFFFFFL, warmHist),
            // Different palette -> separate
            LocalPhoto(3L, "content://3", "c.jpg", base + 15_000L, 1000L, "image/jpeg", 0x0FFFFFFF00000000L, coolHist),
            // Distance > 32 to all -> separate even with warm palette
            LocalPhoto(4L, "content://4", "d.jpg", base + 20_000L, 1000L, "image/jpeg", -1L, warmHist),
            // Outside 90s time window -> separate even with identical hash
            LocalPhoto(5L, "content://5", "e.jpg", base + 200_000L, 1000L, "image/jpeg", 0x0L, warmHist),
        )

        val grouped = BurstClusterer.clusterPhotos(items).map { g -> g.map { it.mediaId } }
        assertEquals(listOf(listOf(1L, 2L), listOf(3L), listOf(4L), listOf(5L)), grouped)
    }

    @Test
    fun dhashComputesExpectedHorizontalGradient() {
        val leftBright = IntArray(72) { idx -> 255 - (idx % 9) * 20 }
        val rightBright = IntArray(72) { idx -> (idx % 9) * 20 }
        val h1 = BurstClusterer.computeDhashFromGrayscale9x8(leftBright)
        val h2 = BurstClusterer.computeDhashFromGrayscale9x8(rightBright)
        assertEquals(0, BurstClusterer.hammingDistance(h1, h1))
        assertEquals(64, BurstClusterer.hammingDistance(h1, h2))
    }
}
