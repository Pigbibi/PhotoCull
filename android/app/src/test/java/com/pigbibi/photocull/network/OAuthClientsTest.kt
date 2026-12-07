package com.pigbibi.photocull.network

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
    fun googleAuthorizeUrlUsesAppendOnlyScopePkceAndState() {
        val req = GoogleOAuthClient().createAuthRequest("client-123")
        assertTrue(req.authorizeUrl.contains("photoslibrary.appendonly"))
        assertFalse(req.authorizeUrl.contains("photoslibrary.readonly"))
        assertTrue(req.authorizeUrl.contains("access_type=offline"))
        assertTrue(req.authorizeUrl.contains("prompt=consent"))
        assertTrue(req.authorizeUrl.contains("state=${req.state}"))
        assertTrue(req.authorizeUrl.contains("code_challenge_method=S256"))
        assertTrue(req.codeVerifier.length >= 32)
    }

    @Test
    fun googleCallbackVerifiesStateAndExtractsCode() {
        val client = GoogleOAuthClient()
        val code = client.parseAndVerifyCallbackUrl(
            callbackUrl = "http://127.0.0.1:8765/callback?state=good-state&code=auth-code-99",
            expectedState = "good-state",
        )
        assertEquals("auth-code-99", code)

        assertThrows(OAuthException::class.java) {
            client.parseAndVerifyCallbackUrl(
                callbackUrl = "http://127.0.0.1:8765/callback?state=wrong-state&code=auth-code-99",
                expectedState = "good-state",
            )
        }
        assertThrows(OAuthException::class.java) {
            client.parseAndVerifyCallbackUrl(
                callbackUrl = "http://127.0.0.1:8765/callback?state=good-state&error=access_denied",
                expectedState = "good-state",
            )
        }
    }

    @Test
    fun googleExchangeAuthorizationCodeSendsFormWithPkceAndParsesTokens() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"g-acc-1","refresh_token":"g-ref-1"}"""),
        )
        val client = GoogleOAuthClient(tokenUrl = server.url("/token").toString())
        val tok = client.exchangeAuthorizationCode(
            clientId = "cid-google",
            clientSecret = "sec-google",
            code = "code-xyz",
            codeVerifier = "verifier-abc",
            redirectUri = GoogleOAuthClient.DEFAULT_REDIRECT_URI,
        )

        assertEquals("g-acc-1", tok.accessToken)
        assertEquals("g-ref-1", tok.refreshToken)

        val recorded = server.takeRequest()
        val body = recorded.body.readUtf8()
        assertTrue(body.contains("grant_type=authorization_code"))
        assertTrue(body.contains("code=code-xyz"))
        assertTrue(body.contains("client_id=cid-google"))
        assertTrue(body.contains("client_secret=sec-google"))
        assertTrue(body.contains("code_verifier=verifier-abc"))
        assertTrue(body.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A8765%2Fcallback"))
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
