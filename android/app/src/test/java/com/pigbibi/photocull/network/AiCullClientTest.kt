package com.pigbibi.photocull.network

import com.pigbibi.photocull.model.CullAction
import com.pigbibi.photocull.model.MomentsLanguage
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
    fun generateMomentsParsesBestIndexReasonsAndMultilingualCaptions() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "selected_indices": [10, 2, 10, 99, 5, 1, 7, 3, 8, 4, 6],
                      "best_index": 5,
                      "photo_reasons": {
                        "5": "Sharpest focus and warm dusk light",
                        "10": "Clean leading lines"
                      },
                      "captions": [
                        "Quiet autumn dusk in Kyoto.",
                        "Twenty thousand steps, one favorite sunset."
                      ],
                      "layout_tip": "Hero sunset centered at #5.",
                      "language": "en",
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
            language = MomentsLanguage.EN,
            themeHint = "Kyoto autumn",
        )
        val recorded = server.takeRequest()
        val reqBody = recorded.body.readUtf8()

        assertEquals("/api/processor/ai-moments", recorded.path)
        assertEquals("Bearer secret-tok", recorded.getHeader("Authorization"))
        assertTrue(reqBody.contains("\"style\":\"poetic\""))
        assertTrue(reqBody.contains("\"language\":\"en\""))
        assertTrue(reqBody.contains("\"theme_hint\":\"Kyoto autumn\""))
        assertFalse(res.isFallback)
        assertEquals(MomentsLanguage.EN, res.language)
        assertEquals(5, res.bestIndex)
        assertEquals("Sharpest focus and warm dusk light", res.photoReasons[5])
        assertEquals(listOf(10, 2, 5, 1, 7, 3, 8, 4, 6), res.selectedIndices)
        assertEquals(2, res.captions.size)
        assertEquals("Hero sunset centered at #5.", res.layoutTip)
    }

    @Test
    fun generateMomentsFallsBackWithRequestedLanguageOnUpstreamError() {
        server.enqueue(MockResponse().setResponseCode(502).setBody("bad gateway"))
        val client = AiCullClient(server.url("/").toString(), "secret-tok")
        val res = client.generateMoments(
            contactSheetBase64 = "AAAA",
            count = 12,
            targetCount = 4,
            language = MomentsLanguage.JA,
            themeHint = "京都",
        )

        assertTrue(res.isFallback)
        assertEquals(MomentsLanguage.JA, res.language)
        assertEquals(4, res.selectedIndices.size)
        assertEquals(4, res.selectedIndices.toSet().size)
        assertTrue(res.bestIndex in res.selectedIndices)
        assertTrue(res.captions.first().contains("京都"))
    }
}
