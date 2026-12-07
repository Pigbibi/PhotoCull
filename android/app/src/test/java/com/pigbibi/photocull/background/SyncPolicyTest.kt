package com.pigbibi.photocull.background

import com.pigbibi.photocull.model.LocalPhoto
import com.pigbibi.photocull.network.OAuthException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SyncPolicyTest {
    private fun photo(id: Long, takenAtMs: Long) = LocalPhoto(
        mediaId = id,
        contentUri = "content://media/external/images/media/$id",
        displayName = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        sizeBytes = 1024,
        takenAtMs = takenAtMs,
    )

    @Test
    fun settleWindowAppliesToBothSingletonsAndBursts() {
        val now = 1_000_000L
        val settledSolo = listOf(photo(1, now - SyncPolicy.SETTLE_WINDOW_MS - 1))
        val freshSolo = listOf(photo(2, now - 30_000L))
        val midBurst = listOf(
            photo(3, now - 250_000L),
            photo(4, now - 20_000L), // latest frame is still inside 3-minute window
        )
        val settledBurst = listOf(
            photo(5, now - 260_000L),
            photo(6, now - 200_000L),
        )

        assertTrue(SyncPolicy.isGroupSettled(settledSolo, now))
        assertFalse(SyncPolicy.isGroupSettled(freshSolo, now))
        assertFalse(SyncPolicy.isGroupSettled(midBurst, now))
        assertTrue(SyncPolicy.isGroupSettled(settledBurst, now))
    }

    @Test
    fun failureClassificationSeparatesCancellationPermanentAndBoundedRetries() {
        assertEquals(
            SyncPolicy.FailureDisposition.RETHROW_CANCELLATION,
            SyncPolicy.classifyFailure(CancellationException("cancelled"), 0),
        )
        assertEquals(
            SyncPolicy.FailureDisposition.PERMANENT_FAILURE,
            SyncPolicy.classifyFailure(OAuthException("invalid_grant"), 0),
        )
        assertEquals(
            SyncPolicy.FailureDisposition.PERMANENT_FAILURE,
            SyncPolicy.classifyFailure(IllegalArgumentException("bad config"), 0),
        )
        assertEquals(
            SyncPolicy.FailureDisposition.RETRY,
            SyncPolicy.classifyFailure(IOException("timeout"), 1),
        )
        assertEquals(
            SyncPolicy.FailureDisposition.PERMANENT_FAILURE,
            SyncPolicy.classifyFailure(IOException("timeout"), SyncPolicy.MAX_RETRY_ATTEMPTS),
        )
    }
}
