package com.pigbibi.photocull.network

import com.pigbibi.photocull.model.CullAction
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class AiCullClientTest {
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
    fun parsesWorkerGeminiResponseAndDefaultsMissingIndexToKeep() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "suggested_album": "京都夜拍",
                      "picks": [
                        {"index": 1, "action": "keep", "score": 92, "reason": "对焦锐利"},
                        {"index": 2, "action": "trash", "score": 45, "reason": "轻微手抖"}
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val client = AiCullClient(server.url("/").toString(), "secret-tok")
        val res = client.scoreBurst("AAAA", 3, "默认相册")
        val recorded = server.takeRequest()

        assertEquals("/api/processor/ai-cull", recorded.path)
        assertEquals("Bearer secret-tok", recorded.getHeader("Authorization"))
        assertEquals("京都夜拍", res.suggestedAlbum)
        assertEquals(listOf(CullAction.KEEP, CullAction.TRASH, CullAction.KEEP), res.picks.map { it.action })
    }

    @Test
    fun failsSafeToAllKeepOnServerError() {
        server.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))
        val client = AiCullClient(server.url("/").toString(), "secret-tok")
        val res = client.scoreBurst("AAAA", 2, "2026-12 旅拍精选")

        assertEquals("2026-12 旅拍精选", res.suggestedAlbum)
        assertEquals(listOf(CullAction.KEEP, CullAction.KEEP), res.picks.map { it.action })
    }
}
