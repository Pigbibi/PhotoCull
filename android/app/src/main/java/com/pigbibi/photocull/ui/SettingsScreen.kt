package com.pigbibi.photocull.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.pigbibi.photocull.data.AppConfig
import com.pigbibi.photocull.model.SyncTarget
import com.pigbibi.photocull.network.DeviceCodeSession
import com.pigbibi.photocull.network.GoogleOAuthClient
import com.pigbibi.photocull.network.MicrosoftOAuthClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    initialConfig: AppConfig,
    onSaveConfig: (AppConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var workerUrl by remember { mutableStateOf(initialConfig.workerBaseUrl) }
    var processorToken by remember { mutableStateOf(initialConfig.processorToken) }
    var msClientId by remember { mutableStateOf(initialConfig.msClientId) }
    var msRefreshToken by remember { mutableStateOf(initialConfig.msRefreshToken) }
    var googleClientId by remember { mutableStateOf(initialConfig.googleClientId) }
    var googleClientSecret by remember { mutableStateOf(initialConfig.googleClientSecret) }
    var googleRefreshToken by remember { mutableStateOf(initialConfig.googleRefreshToken) }
    var googleRedirectUrl by remember { mutableStateOf("") }
    var syncTarget by remember { mutableStateOf(initialConfig.syncTarget) }
    var autoSyncSingletons by remember { mutableStateOf(initialConfig.autoSyncSingletons) }
    var wifiOnly by remember { mutableStateOf(initialConfig.wifiOnly) }
    var backgroundEnabled by remember { mutableStateOf(initialConfig.backgroundEnabled) }
    var scanSinceDays by remember { mutableStateOf(initialConfig.scanSinceDays.toString()) }

    var deviceSession by remember { mutableStateOf<DeviceCodeSession?>(null) }
    var statusText by remember { mutableStateOf("") }

    fun currentConfig(): AppConfig = AppConfig(
        workerBaseUrl = workerUrl,
        processorToken = processorToken,
        msClientId = msClientId,
        msRefreshToken = msRefreshToken,
        googleClientId = googleClientId,
        googleClientSecret = googleClientSecret,
        googleRefreshToken = googleRefreshToken,
        syncTarget = syncTarget,
        autoSyncSingletons = autoSyncSingletons,
        wifiOnly = wifiOnly,
        backgroundEnabled = backgroundEnabled,
        scanSinceDays = scanSinceDays.toIntOrNull()?.coerceIn(1, 365) ?: 7,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("同步策略", style = MaterialTheme.typography.titleMedium)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SyncTarget.entries.chunked(2).forEach { rowTargets ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowTargets.forEach { target ->
                        FilterChip(
                            selected = syncTarget == target,
                            onClick = { syncTarget = target },
                            label = { Text(target.label) },
                        )
                    }
                }
            }
        }

        SettingSwitchRow(
            title = "后台静默监听新照片（类似 Google Photos）",
            subtitle = "通过 WorkManager + ForegroundService 自动扫描并同步",
            checked = backgroundEnabled,
            onCheckedChange = { backgroundEnabled = it },
        )
        SettingSwitchRow(
            title = "独立单张自动同步双云",
            subtitle = "关闭官方备份后，确保非连拍好照片绝不漏备",
            checked = autoSyncSingletons,
            onCheckedChange = { autoSyncSingletons = it },
        )
        SettingSwitchRow(
            title = "仅 Wi-Fi 下上传原图",
            subtitle = "节省手机流量，连上 Wi-Fi 自动补传",
            checked = wifiOnly,
            onCheckedChange = { wifiOnly = it },
        )

        OutlinedTextField(
            value = scanSinceDays,
            onValueChange = { scanSinceDays = it.filter { ch -> ch.isDigit() } },
            label = { Text("扫描回溯天数（首次切换建议填 1，之后改 30）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        HorizontalDivider()
        Text("1. 云端 AI 评分代理（Cloudflare Worker）", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = workerUrl,
            onValueChange = { workerUrl = it },
            label = { Text("Worker Base URL") },
            placeholder = { Text("https://photocull.example.workers.dev") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = processorToken,
            onValueChange = { processorToken = it },
            label = { Text("Processor Token") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        HorizontalDivider()
        Text("2. OneDrive 授权（微软设备码登录）", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = msClientId,
            onValueChange = { msClientId = it },
            label = { Text("Microsoft Entra Client ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = if (msRefreshToken.isNotBlank()) "状态：已连接 OneDrive" else "状态：未授权",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(
            onClick = {
                if (msClientId.isBlank()) {
                    statusText = "请先填写 Microsoft Client ID"
                    return@OutlinedButton
                }
                scope.launch {
                    statusText = "正在获取微软设备码…"
                    val msClient = MicrosoftOAuthClient()
                    val session = runCatching {
                        withContext(Dispatchers.IO) { msClient.startDeviceCode(msClientId) }
                    }.onFailure { err ->
                        statusText = "获取设备码失败：${err.message}"
                    }.getOrNull() ?: return@launch

                    deviceSession = session
                    copyToClipboard(context, session.userCode)
                    statusText = "设备码 ${session.userCode} 已复制，请在浏览器粘贴登录…"
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.verificationUri)))

                    val deadline = System.currentTimeMillis() + session.expiresInSeconds * 1000L
                    while (System.currentTimeMillis() < deadline) {
                        delay(session.intervalSeconds * 1000L)
                        val tok = runCatching {
                            withContext(Dispatchers.IO) {
                                msClient.pollDeviceTokenOnce(msClientId, session.deviceCode)
                            }
                        }.onFailure { err ->
                            statusText = "微软授权失败：${err.message}"
                            return@launch
                        }.getOrNull()

                        if (tok?.refreshToken != null) {
                            msRefreshToken = tok.refreshToken
                            deviceSession = null
                            onSaveConfig(currentConfig())
                            statusText = "OneDrive 授权成功并已加密保存！"
                            return@launch
                        }
                    }
                    statusText = "设备码已超时，请重试"
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                deviceSession?.let { "等待登录：设备码 ${it.userCode}（已复制）" }
                    ?: "一键登录 OneDrive",
            )
        }

        HorizontalDivider()
        Text("3. Google Photos 授权（仅追加上传 appendonly）", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = googleClientId,
            onValueChange = { googleClientId = it },
            label = { Text("Google OAuth Client ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = googleClientSecret,
            onValueChange = { googleClientSecret = it },
            label = { Text("Google OAuth Client Secret") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = if (googleRefreshToken.isNotBlank()) "状态：已连接 Google Photos" else "状态：未授权",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(
            onClick = {
                if (googleClientId.isBlank()) {
                    statusText = "请先填写 Google Client ID"
                    return@OutlinedButton
                }
                val url = GoogleOAuthClient().buildAuthorizeUrl(googleClientId)
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                statusText = "浏览器授权完成后，复制跳转后的 http://127.0.0.1:... 地址粘贴到下方"
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("第一步：在浏览器授权 Google Photos")
        }
        OutlinedTextField(
            value = googleRedirectUrl,
            onValueChange = { googleRedirectUrl = it },
            label = { Text("粘贴跳转后的回调地址（含 code=...）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = {
                val code = Uri.parse(googleRedirectUrl.trim()).getQueryParameter("code")
                if (code.isNullOrBlank()) {
                    statusText = "回调地址里未找到 code 参数"
                    return@OutlinedButton
                }
                scope.launch {
                    statusText = "正在换取 Google Photos Refresh Token…"
                    runCatching {
                        withContext(Dispatchers.IO) {
                            GoogleOAuthClient().exchangeAuthorizationCode(
                                clientId = googleClientId,
                                clientSecret = googleClientSecret,
                                code = code,
                            )
                        }
                    }.onSuccess { tok ->
                        if (!tok.refreshToken.isNullOrBlank()) {
                            googleRefreshToken = tok.refreshToken
                            googleRedirectUrl = ""
                            onSaveConfig(currentConfig())
                            statusText = "Google Photos 授权成功并已加密保存！"
                        } else {
                            statusText = "Google 未返回 refresh_token，请重新授权"
                        }
                    }.onFailure { err ->
                        statusText = "换取失败：${err.message}"
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("第二步：保存 Google Photos 授权")
        }

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                onSaveConfig(currentConfig())
                statusText = "设置已加密保存，后台调度已更新"
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存全部设置")
        }

        if (statusText.isNotBlank()) {
            Text(statusText, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("PhotoCull Device Code", text))
}
