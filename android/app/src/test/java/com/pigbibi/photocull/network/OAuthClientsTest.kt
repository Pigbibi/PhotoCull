package com.pigbibi.photocull.network

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OAuthClientsTest {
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
    fun googleAuthorizeUrlUsesAppendOnlyScopeOnly() {
        val url = GoogleOAuthClient().buildAuthorizeUrl("client-123")
        assertTrue(url.contains("photoslibrary.appendonly"))
        assertFalse(url.contains("photoslibrary.readonly"))
    }

    @Test
    fun microsoftDeviceCodePollHandlesPendingAndSuccess() {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":"authorization_pending"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"acc-1","refresh_token":"ref-1"}"""),
        )

        val ms = MicrosoftOAuthClient(authorityBase = server.url("/oauth2").toString())
        assertNull(ms.pollDeviceTokenOnce("cid", "dcode"))
        val tok = ms.pollDeviceTokenOnce("cid", "dcode")!!
        assertEquals("acc-1", tok.accessToken)
        assertEquals("ref-1", tok.refreshToken)
    }
}
