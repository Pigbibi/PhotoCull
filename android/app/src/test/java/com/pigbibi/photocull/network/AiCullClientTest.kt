package com.pigbibi.photocull.network

import com.pigbibi.photocull.model.CullAction
import com.pigbibi.photocull.model.MomentsStyle
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun generateMomentsParsesNineGridAndCaptionsAndDeduplicates() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "selected_indices": [10, 2, 10, 99, 5, 1, 7, 3, 8, 4, 6],
                      "captions": [
                        "今天风很轻，九张刚刚好。",
                        "走了两万步，换来一格晚霞。"
                      ],
                      "layout_tip": "第5张主图居中，四周景别错落",
                      "is_fallback": false
                    }
                    """.trimIndent(),
                ),
        )

        val client = AiCullClient(server.url("/").toString(), "secret-tok")
        val res = client.generateMoments(
            contactSheetBase64 = "AAAA",
            count = 12,
            targetCount = 9,
            style = MomentsStyle.POETIC,
            themeHint = "京都红叶",
        )
        val recorded = server.takeRequest()
        val reqBody = recorded.body.readUtf8()

        assertEquals("/api/processor/ai-moments", recorded.path)
        assertEquals("Bearer secret-tok", recorded.getHeader("Authorization"))
        assertTrue(reqBody.contains("\"style\":\"poetic\""))
        assertTrue(reqBody.contains("\"theme_hint\":\"京都红叶\""))
        assertFalse(res.isFallback)
        assertEquals(listOf(10, 2, 5, 1, 7, 3, 8, 4, 6), res.selectedIndices)
        assertEquals(2, res.captions.size)
        assertEquals("第5张主图居中，四周景别错落", res.layoutTip)
    }

    @Test
    fun generateMomentsFallsBackSafelyOnUpstreamError() {
        server.enqueue(MockResponse().setResponseCode(502).setBody("bad gateway"))
        val client = AiCullClient(server.url("/").toString(), "secret-tok")
        val res = client.generateMoments(
            contactSheetBase64 = "AAAA",
            count = 12,
            targetCount = 9,
            themeHint = "海边日落",
        )

        assertTrue(res.isFallback)
        assertEquals(9, res.selectedIndices.size)
        assertEquals(9, res.selectedIndices.toSet().size)
        assertTrue(res.captions.isNotEmpty())
    }
}
