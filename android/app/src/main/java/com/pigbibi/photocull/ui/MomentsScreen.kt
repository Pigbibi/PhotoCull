package com.pigbibi.photocull.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.pigbibi.photocull.data.AppConfig
import com.pigbibi.photocull.domain.PhotoImageOps
import com.pigbibi.photocull.model.LocalPhoto
import com.pigbibi.photocull.model.MomentsResult
import com.pigbibi.photocull.model.MomentsStyle
import com.pigbibi.photocull.network.AiCullClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MomentsScreen(
    config: AppConfig,
    loadCandidates: suspend (sinceDays: Int) -> List<LocalPhoto>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var windowDays by rememberSaveable { mutableIntStateOf(7) }
    var styleWire by rememberSaveable { mutableStateOf(MomentsStyle.CASUAL.wire) }
    var themeHint by rememberSaveable { mutableStateOf("") }
    var selectedCaptionIdx by rememberSaveable { mutableIntStateOf(0) }

    var candidates by remember { mutableStateOf<List<LocalPhoto>>(emptyList()) }
    var excludedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pickedPhotos by remember { mutableStateOf<List<LocalPhoto>>(emptyList()) }
    var momentsResult by remember { mutableStateOf<MomentsResult?>(null) }
    var isLoadingPhotos by remember { mutableStateOf(false) }
    var isGenerating by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }

    val activeCandidates = candidates.filter { it.mediaId !in excludedIds }.take(24)
    val selectedStyle = MomentsStyle.fromWire(styleWire)

    LaunchedEffect(windowDays) {
        isLoadingPhotos = true
        val loaded = runCatching { loadCandidates(windowDays) }.getOrDefault(emptyList())
        candidates = loaded
        excludedIds = emptySet()
        pickedPhotos = emptyList()
        momentsResult = null
        isLoadingPhotos = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("AI 朋友圈九宫格 & 文案", style = MaterialTheme.typography.titleLarge)
        Text(
            "从精选/近期照片中自动挑出最多 9 张不重复的构图佳作，生成 3 条自然文案，一键复制到剪贴板并调起微信分享。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // 1. Time window filter
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1 to "今天", 3 to "近3天", 7 to "近7天", 30 to "近30天").forEach { (days, label) ->
                FilterChip(
                    selected = windowDays == days,
                    onClick = { windowDays = days },
                    label = { Text(label) },
                )
            }
        }

        // 2. Candidate photo pool
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isLoadingPhotos) {
                    "正在读取相册…"
                } else {
                    "候选池：已选 ${activeCandidates.size}/${candidates.size} 张（点击可剔除/恢复）"
                },
                style = MaterialTheme.typography.labelLarge,
            )
            if (excludedIds.isNotEmpty()) {
                OutlinedButton(onClick = { excludedIds = emptySet() }) {
                    Text("全选")
                }
            }
        }

        if (candidates.isEmpty() && !isLoadingPhotos) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "该时间范围内暂未读到照片，可切换更长时间范围或确认已授予相册读取权限。",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(14.dp),
                )
            }
        } else if (candidates.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                candidates.forEachIndexed { idx, photo ->
                    val included = photo.mediaId !in excludedIds
                    val inNineGrid = pickedPhotos.any { it.mediaId == photo.mediaId }
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(
                                width = if (inNineGrid) 2.5.dp else if (included) 1.5.dp else 1.dp,
                                color = when {
                                    inNineGrid -> Color(0xFF2B6F4C)
                                    included -> MaterialTheme.colorScheme.primary
                                    else -> Color.LightGray
                                },
                                shape = RoundedCornerShape(6.dp),
                            )
                            .clickable {
                                if (momentsResult != null) {
                                    // Fine-tune the 9-grid directly once generated
                                    pickedPhotos = if (inNineGrid) {
                                        pickedPhotos.filterNot { it.mediaId == photo.mediaId }
                                    } else if (pickedPhotos.size < 9) {
                                        pickedPhotos + photo
                                    } else {
                                        statusText = "九宫格已满 9 张，点击下方九宫格中的照片可先移出一张"
                                        pickedPhotos
                                    }
                                } else {
                                    excludedIds = if (included) {
                                        excludedIds + photo.mediaId
                                    } else {
                                        excludedIds - photo.mediaId
                                    }
                                }
                            },
                    ) {
                        AsyncImage(
                            model = Uri.parse(photo.contentUri),
                            contentDescription = photo.displayName,
                            contentScale = ContentScale.Crop,
                            alpha = if (included) 1f else 0.3f,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Text(
                            text = if (inNineGrid) "✓" else "${idx + 1}",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .background(if (inNineGrid) Color(0xCC2B6F4C) else Color(0xAA000000))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            }
        }

        // 3. Style + optional theme hint
        Text("文案风格", style = MaterialTheme.typography.labelLarge)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MomentsStyle.entries.chunked(2).forEach { rowStyles ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowStyles.forEach { st ->
                        FilterChip(
                            selected = selectedStyle == st,
                            onClick = { styleWire = st.wire },
                            label = { Text(st.label) },
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = themeHint,
            onValueChange = { themeHint = it.take(120) },
            label = { Text("场景/地点补充（可选，如「京都红叶」「海边咖啡」）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            enabled = !isGenerating && activeCandidates.isNotEmpty(),
            onClick = {
                val snapshot = activeCandidates
                val targetCount = minOf(9, snapshot.size)
                isGenerating = true
                statusText = "正在生成拼图并请 AI 挑选 $targetCount 图与文案…"
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        val uris = snapshot.map { Uri.parse(it.contentUri) }
                        val sheetB64 = PhotoImageOps.buildContactSheetBase64(
                            resolver = context.contentResolver,
                            uris = uris,
                            cellWidth = 300,
                            cellHeight = 225,
                            cols = 4,
                        ).orEmpty()
                        AiCullClient(config.workerBaseUrl, config.processorToken).generateMoments(
                            contactSheetBase64 = sheetB64,
                            count = snapshot.size,
                            targetCount = targetCount,
                            style = selectedStyle,
                            themeHint = themeHint,
                        )
                    }
                    momentsResult = result
                    pickedPhotos = result.selectedIndices
                        .mapNotNull { oneBased -> snapshot.getOrNull(oneBased - 1) }
                        .take(9)
                    selectedCaptionIdx = 0
                    isGenerating = false
                    statusText = if (result.isFallback) {
                        "云端 AI 暂不可用，已生成本地保底九宫格（${pickedPhotos.size} 张），可点击微调"
                    } else {
                        "已挑出 ${pickedPhotos.size} 图并生成 ${result.captions.size} 条文案（点九宫格可移除微调）"
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (isGenerating) "AI 正在看图挑 9 张并写文案…" else "AI 挑 9 图 + 写朋友圈文案",
            )
        }

        if (statusText.isNotBlank()) {
            Text(statusText, style = MaterialTheme.typography.bodySmall)
        }

        // 4. 3x3 preview grid + 3 caption cards + 1-tap share
        val result = momentsResult
        if (result != null && pickedPhotos.isNotEmpty()) {
            HorizontalDivider()
            Text("九宫格预览（${pickedPhotos.size}/9 · 点击可移出微调）", style = MaterialTheme.typography.titleMedium)
            if (result.layoutTip.isNotBlank()) {
                Text(
                    "排版思路：${result.layoutTip}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                pickedPhotos.chunked(3).forEachIndexed { rowIdx, rowPhotos ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (colIdx in 0 until 3) {
                            val photo = rowPhotos.getOrNull(colIdx)
                            if (photo != null) {
                                val order = rowIdx * 3 + colIdx + 1
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(4.dp))
                                        .clickable {
                                            pickedPhotos = pickedPhotos.filterNot { it.mediaId == photo.mediaId }
                                        },
                                ) {
                                    AsyncImage(
                                        model = Uri.parse(photo.contentUri),
                                        contentDescription = photo.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    Text(
                                        text = "$order",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .background(Color(0xAA000000))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
                            }
                        }
                    }
                }
            }

            Text("候选朋友圈文案（点击选中）", style = MaterialTheme.typography.titleMedium)
            val safeCapIdx = selectedCaptionIdx.coerceIn(0, (result.captions.size - 1).coerceAtLeast(0))
            result.captions.forEachIndexed { idx, caption ->
                val isSelected = idx == safeCapIdx
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable { selectedCaptionIdx = idx },
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(caption, style = MaterialTheme.typography.bodyMedium)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    selectedCaptionIdx = idx
                                    copyMomentsCaption(context, caption)
                                    statusText = "文案 ${idx + 1} 已复制到剪贴板"
                                },
                            ) {
                                Text("复制这条")
                            }
                        }
                    }
                }
            }

            val activeCaption = result.captions.getOrNull(safeCapIdx).orEmpty()
            Button(
                onClick = {
                    if (activeCaption.isNotBlank()) {
                        copyMomentsCaption(context, activeCaption)
                    }
                    val uris = ArrayList<Uri>(pickedPhotos.map { Uri.parse(it.contentUri) })
                    val shareIntent = if (uris.size == 1) {
                        Intent(Intent.ACTION_SEND).apply {
                            type = "image/*"
                            putExtra(Intent.EXTRA_STREAM, uris.first())
                            putExtra(Intent.EXTRA_TEXT, activeCaption)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    } else {
                        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                            type = "image/*"
                            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                            putExtra(Intent.EXTRA_TEXT, activeCaption)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(shareIntent, "分享到朋友圈 / 微信"))
                        statusText = "文案已自动复制，请在微信朋友圈粘贴文案并发布！"
                    }.onFailure { err ->
                        statusText = "无法打开系统分享面板：${err.message}"
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("复制文案并分享 ${pickedPhotos.size} 图到朋友圈")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun copyMomentsCaption(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("PhotoCull Moments Caption", text))
}
