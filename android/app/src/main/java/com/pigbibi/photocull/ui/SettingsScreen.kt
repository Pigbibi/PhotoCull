package com.pigbibi.photocull.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.pigbibi.photocull.data.AppConfig
import com.pigbibi.photocull.model.SyncTarget
import com.pigbibi.photocull.network.AuthFlowController

@Composable
fun SettingsScreen(
    initialConfig: AppConfig,
    authController: AuthFlowController,
    onRefreshConfig: () -> Unit,
    onSaveConfig: (AppConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val authState by authController.state.collectAsState()

    var workerUrl by rememberSaveable { mutableStateOf(initialConfig.workerBaseUrl) }
    var processorToken by rememberSaveable { mutableStateOf(initialConfig.processorToken) }
    var msClientId by rememberSaveable { mutableStateOf(initialConfig.msClientId) }
    var msRefreshToken by rememberSaveable { mutableStateOf(initialConfig.msRefreshToken) }
    var googleClientId by rememberSaveable { mutableStateOf(initialConfig.googleClientId) }
    var googleClientSecret by rememberSaveable { mutableStateOf(initialConfig.googleClientSecret) }
    var googleRefreshToken by rememberSaveable { mutableStateOf(initialConfig.googleRefreshToken) }
    var googleRedirectUrl by rememberSaveable { mutableStateOf("") }
    var syncTargetWire by rememberSaveable { mutableStateOf(initialConfig.syncTarget.wire) }
    var autoSyncSingletons by rememberSaveable { mutableStateOf(initialConfig.autoSyncSingletons) }
    var wifiOnly by rememberSaveable { mutableStateOf(initialConfig.wifiOnly) }
    var backgroundEnabled by rememberSaveable { mutableStateOf(initialConfig.backgroundEnabled) }
    var scanSinceDays by rememberSaveable { mutableStateOf(initialConfig.scanSinceDays.toString()) }
    var localStatus by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(authState.configVersion) {
        if (authState.configVersion > 0) {
            onRefreshConfig()
        }
    }

    LaunchedEffect(initialConfig.msRefreshToken, initialConfig.googleRefreshToken) {
        if (initialConfig.msRefreshToken.isNotBlank()) {
            msRefreshToken = initialConfig.msRefreshToken
        }
        if (initialConfig.googleRefreshToken.isNotBlank()) {
            googleRefreshToken = initialConfig.googleRefreshToken
            googleRedirectUrl = ""
        }
    }

    val syncTarget = SyncTarget.fromWire(syncTargetWire)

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

    val displayedStatus = authState.statusMessage.ifBlank { localStatus }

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
                            onClick = { syncTargetWire = target.wire },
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
            enabled = !authState.msInFlight,
            onClick = {
                authController.startOneDriveDeviceFlow(currentConfig()) { session ->
                    Handler(Looper.getMainLooper()).post {
                        copyToClipboard(context, session.userCode)
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(session.verificationUri))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                authState.msDeviceSession?.let { "等待登录：设备码 ${it.userCode}（已复制）" }
                    ?: if (authState.msInFlight) "正在连接微软授权…" else "一键登录 OneDrive",
            )
        }

        HorizontalDivider()
        Text("3. Google Photos 授权（仅追加上传 appendonly + PKCE）", style = MaterialTheme.typography.titleMedium)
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
            enabled = !authState.googleInFlight,
            onClick = {
                authController.startGooglePhotosAuth(currentConfig()) { url ->
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (authState.googleInFlight) "等待浏览器完成 Google Photos 授权…" else "第一步：在浏览器授权 Google Photos",
            )
        }
        OutlinedTextField(
            value = googleRedirectUrl,
            onValueChange = { googleRedirectUrl = it },
            label = { Text("备用手动粘贴：跳转后的 127.0.0.1 回调地址（含 code & state）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            enabled = !authState.googleInFlight && googleRedirectUrl.isNotBlank(),
            onClick = {
                authController.submitManualGoogleCallback(currentConfig(), googleRedirectUrl)
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("备用第二步：校验 state 并保存 Google Photos 授权")
        }

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                onSaveConfig(currentConfig())
                localStatus = "设置已加密保存，后台调度已更新"
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存全部设置")
        }

        if (displayedStatus.isNotBlank()) {
            Text(displayedStatus, style = MaterialTheme.typography.bodySmall)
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
