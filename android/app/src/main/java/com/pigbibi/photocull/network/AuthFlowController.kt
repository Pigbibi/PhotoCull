package com.pigbibi.photocull.network

import android.content.Context
import com.pigbibi.photocull.data.AppConfig
import com.pigbibi.photocull.data.SecureConfigStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthFlowState(
    val msInFlight: Boolean = false,
    val msDeviceSession: DeviceCodeSession? = null,
    val googleInFlight: Boolean = false,
    val pendingGoogleAuth: GoogleAuthRequest? = null,
    val statusMessage: String = "",
    val configVersion: Int = 0,
)

/**
 * Application-scoped OAuth coordinator so OneDrive device-code polling and Google PKCE+state
 * loopback exchange survive Activity rotation, backgrounding, and browser switches, and never
 * spawn duplicate concurrent flows on rapid taps.
 */
class AuthFlowController(
    private val appContext: Context,
    private val msClient: MicrosoftOAuthClient = MicrosoftOAuthClient(),
    private val googleClient: GoogleOAuthClient = GoogleOAuthClient(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AuthFlowState())
    val state: StateFlow<AuthFlowState> = _state.asStateFlow()

    fun startOneDriveDeviceFlow(
        baseConfig: AppConfig,
        onDeviceCodeReady: (DeviceCodeSession) -> Unit,
    ) {
        if (_state.value.msInFlight) return
        val clientId = baseConfig.msClientId.trim()
        if (clientId.isBlank()) {
            _state.update { it.copy(statusMessage = "请先填写 Microsoft Client ID") }
            return
        }

        _state.update { it.copy(msInFlight = true, statusMessage = "正在获取微软设备码…") }
        scope.launch {
            try {
                val session = msClient.startDeviceCode(clientId)
                _state.update {
                    it.copy(
                        msDeviceSession = session,
                        statusMessage = "设备码 ${session.userCode} 已复制，请在浏览器粘贴登录…",
                    )
                }
                onDeviceCodeReady(session)

                val deadline = System.currentTimeMillis() + session.expiresInSeconds * 1000L
                while (System.currentTimeMillis() < deadline) {
                    delay(session.intervalSeconds * 1000L)
                    val tok = msClient.pollDeviceTokenOnce(clientId, session.deviceCode)
                    if (tok?.refreshToken != null) {
                        val store = SecureConfigStore(appContext)
                        store.save(baseConfig.copy(msRefreshToken = tok.refreshToken))
                        _state.update {
                            it.copy(
                                msInFlight = false,
                                msDeviceSession = null,
                                statusMessage = "OneDrive 授权成功并已加密保存！",
                                configVersion = it.configVersion + 1,
                            )
                        }
                        return@launch
                    }
                }
                _state.update {
                    it.copy(
                        msInFlight = false,
                        msDeviceSession = null,
                        statusMessage = "设备码已超时，请重试",
                    )
                }
            } catch (err: Exception) {
                _state.update {
                    it.copy(
                        msInFlight = false,
                        msDeviceSession = null,
                        statusMessage = "微软授权失败：${err.message}",
                    )
                }
            }
        }
    }

    fun startGooglePhotosAuth(
        baseConfig: AppConfig,
        onAuthorizeUrlReady: (String) -> Unit,
    ) {
        if (_state.value.googleInFlight) return
        val clientId = baseConfig.googleClientId.trim()
        if (clientId.isBlank()) {
            _state.update { it.copy(statusMessage = "请先填写 Google Client ID") }
            return
        }

        val authReq = googleClient.createAuthRequest(clientId)
        _state.update {
            it.copy(
                googleInFlight = true,
                pendingGoogleAuth = authReq,
                statusMessage = "请在浏览器完成 Google Photos 授权，应用会自动接收回调（也可手动粘贴回调地址）…",
            )
        }
        onAuthorizeUrlReady(authReq.authorizeUrl)

        scope.launch {
            try {
                val code = googleClient.awaitLoopbackCallback(expectedState = authReq.state)
                if (code == null) {
                    _state.update {
                        it.copy(
                            googleInFlight = false,
                            statusMessage = "等待浏览器自动回调超时，可手动复制 127.0.0.1 回调地址粘贴到下方",
                        )
                    }
                    return@launch
                }
                completeGoogleExchangeInternal(baseConfig, authReq, code)
            } catch (err: Exception) {
                _state.update {
                    it.copy(
                        googleInFlight = false,
                        statusMessage = "Google 回调处理失败：${err.message}",
                    )
                }
            }
        }
    }

    fun submitManualGoogleCallback(baseConfig: AppConfig, callbackUrl: String) {
        val pending = _state.value.pendingGoogleAuth
        if (pending == null) {
            _state.update { it.copy(statusMessage = "请先点击第一步生成带校验码的授权链接") }
            return
        }
        scope.launch {
            _state.update { it.copy(googleInFlight = true, statusMessage = "正在校验 state 并换取 Refresh Token…") }
            try {
                val code = googleClient.parseAndVerifyCallbackUrl(callbackUrl, expectedState = pending.state)
                completeGoogleExchangeInternal(baseConfig, pending, code)
            } catch (err: Exception) {
                _state.update {
                    it.copy(
                        googleInFlight = false,
                        statusMessage = "换取失败：${err.message}",
                    )
                }
            }
        }
    }

    private fun completeGoogleExchangeInternal(
        baseConfig: AppConfig,
        authReq: GoogleAuthRequest,
        code: String,
    ) {
        val tok = googleClient.exchangeAuthorizationCode(
            clientId = baseConfig.googleClientId,
            clientSecret = baseConfig.googleClientSecret,
            code = code,
            codeVerifier = authReq.codeVerifier,
            redirectUri = authReq.redirectUri,
        )
        if (tok.refreshToken.isNullOrBlank()) {
            _state.update {
                it.copy(
                    googleInFlight = false,
                    statusMessage = "Google 未返回 refresh_token，请重新点击第一步授权",
                )
            }
            return
        }
        val store = SecureConfigStore(appContext)
        store.save(baseConfig.copy(googleRefreshToken = tok.refreshToken))
        _state.update {
            it.copy(
                googleInFlight = false,
                pendingGoogleAuth = null,
                statusMessage = "Google Photos 授权成功并已加密保存！",
                configVersion = it.configVersion + 1,
            )
        }
    }
}
