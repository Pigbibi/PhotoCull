package com.pigbibi.photocull.network

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class CloudUploadersTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun oneDriveSimpleUploadSanitizesPathAndReturnsId() {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"od-123"}"""))
        val uploader = OneDriveUploader(
            accessToken = "ms-tok",
            graphBaseUrl = server.url("/v1.0").toString(),
        )
        val id = uploader.uploadPhoto("2026/Tokyo:Trip", "../IMG_1.JPG", byteArrayOf(1, 2, 3))
        val req = server.takeRequest()

        assertEquals("od-123", id)
        assertEquals("PUT", req.method)
        assertEquals("Bearer ms-tok", req.getHeader("Authorization"))
        assertFalse(req.path!!.contains(".."))
    }

    @Test
    fun oneDriveChunkedUploadStreamsMultipleRanges() {
        val uploadUrl = server.url("/upload-session-1").toString()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"uploadUrl":"$uploadUrl"}"""))
        server.enqueue(MockResponse().setResponseCode(202).setBody("""{"nextExpectedRanges":["4-"]}"""))
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"id":"od-chunked-7"}"""))

        val uploader = OneDriveUploader(
            accessToken = "ms-tok",
            graphBaseUrl = server.url("/v1.0").toString(),
            simpleLimitBytes = 4,
            chunkSizeBytes = 4,
        )
        val id = uploader.uploadPhoto("Trip", "BIG.HEIC", byteArrayOf(1, 2, 3, 4, 5, 6, 7))
        assertEquals("od-chunked-7", id)

        val sessionReq = server.takeRequest()
        val chunk1 = server.takeRequest()
        val chunk2 = server.takeRequest()
        assertEquals("POST", sessionReq.method)
        assertEquals("bytes 0-3/7", chunk1.getHeader("Content-Range"))
        assertEquals("bytes 4-6/7", chunk2.getHeader("Content-Range"))
    }

    @Test
    fun googlePhotosTwoStepAppendOnlyUploadReturnsMediaId() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("upload-tok-abc"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"newMediaItemResults":[{"mediaItem":{"id":"gp-item-99"}}]}"""),
        )

        val uploader = GooglePhotosUploader(
            accessToken = "gp-tok",
            apiBaseUrl = server.url("/").toString(),
        )
        val id = uploader.uploadPhoto("Trip", "IMG_9.JPG", byteArrayOf(9, 8, 7))
        assertEquals("gp-item-99", id)

        val step1 = server.takeRequest()
        val step2 = server.takeRequest()
        assertEquals("/v1/uploads", step1.path)
        assertEquals("raw", step1.getHeader("X-Goog-Upload-Protocol"))
        assertEquals("/v1/mediaItems:batchCreate", step2.path)
    }
}
