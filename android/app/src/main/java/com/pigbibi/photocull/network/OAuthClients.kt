package com.pigbibi.photocull.network

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

class OAuthException(message: String) : RuntimeException(message)

data class DeviceCodeSession(
    val userCode: String,
    val verificationUri: String,
    val deviceCode: String,
    val intervalSeconds: Int,
    val expiresInSeconds: Int,
)

data class OAuthTokenResponse(
    val accessToken: String,
    val refreshToken: String?,
)

data class GoogleAuthRequest(
    val authorizeUrl: String,
    val state: String,
    val codeVerifier: String,
    val redirectUri: String,
)

object SharedHttp {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}

private fun executeTokenRequest(
    httpClient: OkHttpClient,
    url: String,
    form: FormBody,
    errorPrefix: String,
): OAuthTokenResponse {
    val req = Request.Builder().url(url).post(form).build()
    httpClient.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
            throw OAuthException("$errorPrefix (${resp.code}): $raw")
        }
        val json = JSONObject(raw)
        return OAuthTokenResponse(
            accessToken = json.getString("access_token"),
            refreshToken = json.optString("refresh_token", "").ifBlank { null },
        )
    }
}

class MicrosoftOAuthClient(
    private val httpClient: OkHttpClient = SharedHttp.client,
    private val authorityBase: String = "https://login.microsoftonline.com/consumers/oauth2/v2.0",
) {
    fun startDeviceCode(clientId: String): DeviceCodeSession {
        val form = FormBody.Builder()
            .add("client_id", clientId.trim())
            .add("scope", "Files.ReadWrite offline_access")
            .build()
        val req = Request.Builder()
            .url("$authorityBase/devicecode")
            .post(form)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw OAuthException("Microsoft device code failed (${resp.code}): $raw")
            }
            val json = JSONObject(raw)
            return DeviceCodeSession(
                userCode = json.getString("user_code"),
                verificationUri = json.optString("verification_uri", "https://www.microsoft.com/link"),
                deviceCode = json.getString("device_code"),
                intervalSeconds = json.optInt("interval", 5).coerceAtLeast(3),
                expiresInSeconds = json.optInt("expires_in", 900),
            )
        }
    }

    fun pollDeviceTokenOnce(clientId: String, deviceCode: String): OAuthTokenResponse? {
        val form = FormBody.Builder()
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .add("client_id", clientId.trim())
            .add("device_code", deviceCode)
            .build()
        val req = Request.Builder()
            .url("$authorityBase/token")
            .post(form)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            if (resp.isSuccessful && json != null) {
                return OAuthTokenResponse(
                    accessToken = json.getString("access_token"),
                    refreshToken = json.optString("refresh_token", "").ifBlank { null },
                )
            }
            val err = json?.optString("error", "").orEmpty()
            if (err == "authorization_pending" || err == "slow_down") {
                return null
            }
            throw OAuthException("Microsoft device auth error ($err): ${json?.optString("error_description") ?: raw}")
        }
    }

    fun refreshAccessToken(clientId: String, refreshToken: String): OAuthTokenResponse {
        val form = FormBody.Builder()
            .add("client_id", clientId.trim())
            .add("refresh_token", refreshToken.trim())
            .add("grant_type", "refresh_token")
            .add("scope", "Files.ReadWrite offline_access")
            .build()
        return executeTokenRequest(
            httpClient = httpClient,
            url = "$authorityBase/token",
            form = form,
            errorPrefix = "Microsoft token refresh failed",
        )
    }
}

/**
 * Google Photos OAuth helper strictly scoped to photoslibrary.appendonly (never readonly/delete).
 * Uses cryptographic state + PKCE (S256) and loopback redirect http://127.0.0.1:8765/callback.
 */
class GoogleOAuthClient(
    private val httpClient: OkHttpClient = SharedHttp.client,
    private val tokenUrl: String = "https://oauth2.googleapis.com/token",
) {
    fun createAuthRequest(
        clientId: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): GoogleAuthRequest {
        val state = randomUrlSafeToken(24)
        val verifier = randomUrlSafeToken(48)
        val challenge = pkceChallengeS256(verifier)
        val url = buildAuthorizeUrl(
            clientId = clientId,
            state = state,
            codeChallenge = challenge,
            redirectUri = redirectUri,
        )
        return GoogleAuthRequest(
            authorizeUrl = url,
            state = state,
            codeVerifier = verifier,
            redirectUri = redirectUri,
        )
    }

    fun buildAuthorizeUrl(
        clientId: String,
        state: String = randomUrlSafeToken(24),
        codeChallenge: String = "",
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): String {
        fun enc(s: String) = URLEncoder.encode(s, StandardCharsets.UTF_8.name())
        val base = "https://accounts.google.com/o/oauth2/v2/auth" +
            "?client_id=${enc(clientId.trim())}" +
            "&redirect_uri=${enc(redirectUri)}" +
            "&response_type=code" +
            "&scope=${enc(APPENDONLY_SCOPE)}" +
            "&access_type=offline" +
            "&prompt=consent" +
            "&state=${enc(state)}"
        return if (codeChallenge.isNotBlank()) {
            "$base&code_challenge=${enc(codeChallenge)}&code_challenge_method=S256"
        } else {
            base
        }
    }

    fun parseAndVerifyCallbackUrl(callbackUrl: String, expectedState: String): String {
        val uri = try {
            URI(callbackUrl.trim())
        } catch (_: Exception) {
            throw OAuthException("回调地址格式无效")
        }
        val params = parseQueryParams(uri.rawQuery.orEmpty())
        val err = params["error"]
        if (!err.isNullOrBlank()) {
            throw OAuthException("Google 授权被拒绝：$err")
        }
        val state = params["state"]
        if (expectedState.isBlank() || state != expectedState) {
            throw OAuthException("OAuth state 校验失败，请重新点击第一步发起授权")
        }
        val code = params["code"]
        if (code.isNullOrBlank()) {
            throw OAuthException("回调地址中缺少 code 参数")
        }
        return code
    }

    /**
     * Listens for a single loopback OAuth redirect on 127.0.0.1:<port> so the user does not
     * have to copy-paste URLs manually on Android Chrome. Returns null if timed out or aborted.
     */
    fun awaitLoopbackCallback(
        expectedState: String,
        port: Int = DEFAULT_LOOPBACK_PORT,
        timeoutMs: Long = 180_000L,
    ): String? {
        return try {
            ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = timeoutMs.toInt()
                server.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                    val requestLine = reader.readLine().orEmpty()
                    val path = requestLine.split(" ").getOrNull(1).orEmpty()
                    val fullUrl = "http://127.0.0.1:$port$path"
                    val html = "<html><body style='font-family:sans-serif;padding:24px;'>" +
                        "<h2>PhotoCull 授权已收到</h2><p>请返回 PhotoCull App 查看状态。</p></body></html>"
                    val bodyBytes = html.toByteArray(StandardCharsets.UTF_8)
                    val httpResp = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: ${bodyBytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    socket.getOutputStream().apply {
                        write(httpResp.toByteArray(StandardCharsets.US_ASCII))
                        write(bodyBytes)
                        flush()
                    }
                    parseAndVerifyCallbackUrl(fullUrl, expectedState)
                }
            }
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    fun exchangeAuthorizationCode(
        clientId: String,
        clientSecret: String,
        code: String,
        codeVerifier: String = "",
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): OAuthTokenResponse {
        val formBuilder = FormBody.Builder()
            .add("code", code.trim())
            .add("client_id", clientId.trim())
            .add("redirect_uri", redirectUri)
            .add("grant_type", "authorization_code")
        if (clientSecret.isNotBlank()) {
            formBuilder.add("client_secret", clientSecret.trim())
        }
        if (codeVerifier.isNotBlank()) {
            formBuilder.add("code_verifier", codeVerifier.trim())
        }
        return executeTokenRequest(
            httpClient = httpClient,
            url = tokenUrl,
            form = formBuilder.build(),
            errorPrefix = "Google token exchange failed",
        )
    }

    fun refreshAccessToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
    ): OAuthTokenResponse {
        val formBuilder = FormBody.Builder()
            .add("client_id", clientId.trim())
            .add("refresh_token", refreshToken.trim())
            .add("grant_type", "refresh_token")
        if (clientSecret.isNotBlank()) {
            formBuilder.add("client_secret", clientSecret.trim())
        }
        return executeTokenRequest(
            httpClient = httpClient,
            url = tokenUrl,
            form = formBuilder.build(),
            errorPrefix = "Google token refresh failed",
        )
    }

    companion object {
        const val APPENDONLY_SCOPE = "https://www.googleapis.com/auth/photoslibrary.appendonly"
        const val DEFAULT_LOOPBACK_PORT = 8765
        const val DEFAULT_REDIRECT_URI = "http://127.0.0.1:$DEFAULT_LOOPBACK_PORT/callback"

        private val secureRandom = SecureRandom()

        fun randomUrlSafeToken(byteLen: Int): String {
            val buf = ByteArray(byteLen)
            secureRandom.nextBytes(buf)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(buf)
        }

        fun pkceChallengeS256(verifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(verifier.toByteArray(StandardCharsets.US_ASCII))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        private fun parseQueryParams(rawQuery: String): Map<String, String> {
            if (rawQuery.isBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (pair in rawQuery.split("&")) {
                if (pair.isBlank()) continue
                val idx = pair.indexOf('=')
                val k = URLDecoder.decode(if (idx >= 0) pair.substring(0, idx) else pair, StandardCharsets.UTF_8.name())
                val v = if (idx >= 0) URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name()) else ""
                out[k] = v
            }
            return out
        }
    }
}
