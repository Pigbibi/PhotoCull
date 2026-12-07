package com.pigbibi.photocull.network

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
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

class MicrosoftOAuthClient(
    private val httpClient: OkHttpClient = defaultClient(),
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
        val req = Request.Builder()
            .url("$authorityBase/token")
            .post(form)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw OAuthException("Microsoft token refresh failed (${resp.code}): $raw")
            }
            val json = JSONObject(raw)
            return OAuthTokenResponse(
                accessToken = json.getString("access_token"),
                refreshToken = json.optString("refresh_token", "").ifBlank { null },
            )
        }
    }

    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Google Photos OAuth helper strictly scoped to photoslibrary.appendonly (never readonly/delete).
 */
class GoogleOAuthClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val tokenUrl: String = "https://oauth2.googleapis.com/token",
) {
    fun buildAuthorizeUrl(clientId: String, redirectUri: String = DEFAULT_REDIRECT_URI): String {
        fun enc(s: String) = URLEncoder.encode(s, StandardCharsets.UTF_8.name())
        return "https://accounts.google.com/o/oauth2/v2/auth" +
            "?client_id=${enc(clientId.trim())}" +
            "&redirect_uri=${enc(redirectUri)}" +
            "&response_type=code" +
            "&scope=${enc(APPENDONLY_SCOPE)}" +
            "&access_type=offline" +
            "&prompt=consent"
    }

    fun exchangeAuthorizationCode(
        clientId: String,
        clientSecret: String,
        code: String,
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
        val req = Request.Builder().url(tokenUrl).post(formBuilder.build()).build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw OAuthException("Google token exchange failed (${resp.code}): $raw")
            }
            val json = JSONObject(raw)
            return OAuthTokenResponse(
                accessToken = json.getString("access_token"),
                refreshToken = json.optString("refresh_token", "").ifBlank { null },
            )
        }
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
        val req = Request.Builder().url(tokenUrl).post(formBuilder.build()).build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw OAuthException("Google token refresh failed (${resp.code}): $raw")
            }
            val json = JSONObject(raw)
            return OAuthTokenResponse(
                accessToken = json.getString("access_token"),
                refreshToken = json.optString("refresh_token", "").ifBlank { null },
            )
        }
    }

    companion object {
        const val APPENDONLY_SCOPE = "https://www.googleapis.com/auth/photoslibrary.appendonly"
        const val DEFAULT_REDIRECT_URI = "http://127.0.0.1:8765/callback"
    }
}
