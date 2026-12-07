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
import com.pigbibi.photocull.model.MomentsLanguage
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
    var targetCount by rememberSaveable { mutableIntStateOf(9) }
    var styleWire by rememberSaveable { mutableStateOf(MomentsStyle.CASUAL.wire) }
    var languageWire by rememberSaveable { mutableStateOf(MomentsLanguage.ZH.wire) }
    var themeHint by rememberSaveable { mutableStateOf("") }
    var selectedCaptionIdx by rememberSaveable { mutableIntStateOf(0) }

    var candidates by remember { mutableStateOf<List<LocalPhoto>>(emptyList()) }
    var excludedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pickedPhotos by remember { mutableStateOf<List<LocalPhoto>>(emptyList()) }
    var bestMediaId by remember { mutableStateOf<Long?>(null) }
    var mediaReasons by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var momentsResult by remember { mutableStateOf<MomentsResult?>(null) }
    var isLoadingPhotos by remember { mutableStateOf(false) }
    var isGenerating by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }

    val activeCandidates = candidates.filter { it.mediaId !in excludedIds }.take(24)
    val selectedStyle = MomentsStyle.fromWire(styleWire)
    val selectedLanguage = MomentsLanguage.fromWire(languageWire)
    val effectiveTarget = minOf(targetCount, activeCandidates.size).coerceAtLeast(1)

    LaunchedEffect(windowDays) {
        isLoadingPhotos = true
        val loaded = runCatching { loadCandidates(windowDays) }.getOrDefault(emptyList())
        candidates = loaded
        excludedIds = emptySet()
        pickedPhotos = emptyList()
        bestMediaId = null
        mediaReasons = emptyMap()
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
        Text("AI 挑最佳照片 & 多语言文案", style = MaterialTheme.typography.titleLarge)
        Text(
            "本地先从近期最多 120 张照片中按高分与场景去重抽出 24 张代表，再交由 AI 严格按清晰度/光线/构图挑出最佳照片并生成多语言文案。",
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

        // 2. Target count selector (1 / 4 / 6 / 9)
        Text("挑选张数", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1 to "最佳 1 张", 4 to "4 宫格", 6 to "6 宫格", 9 to "9 宫格").forEach { (cnt, label) ->
                FilterChip(
                    selected = targetCount == cnt,
                    onClick = { targetCount = cnt },
                    label = { Text(label) },
                )
            }
        }

        // 3. Candidate photo pool
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isLoadingPhotos) {
                    "正在智能筛选候选照片…"
                } else {
                    "候选代表：已选 ${activeCandidates.size}/${candidates.size} 张（点击可微调）"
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
                    val inSelection = pickedPhotos.any { it.mediaId == photo.mediaId }
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(
                                width = if (inSelection) 2.5.dp else if (included) 1.5.dp else 1.dp,
                                color = when {
                                    inSelection -> Color(0xFF2B6F4C)
                                    included -> MaterialTheme.colorScheme.primary
                                    else -> Color.LightGray
                                },
                                shape = RoundedCornerShape(6.dp),
                            )
                            .clickable {
                                if (momentsResult != null) {
                                    pickedPhotos = if (inSelection) {
                                        pickedPhotos.filterNot { it.mediaId == photo.mediaId }
                                    } else if (pickedPhotos.size < targetCount) {
                                        pickedPhotos + photo
                                    } else {
                                        statusText = "已满 $targetCount 张，点击下方预览中的照片可先移出一张"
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
                            text = if (inSelection) "✓" else "${idx + 1}",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .background(if (inSelection) Color(0xCC2B6F4C) else Color(0xAA000000))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            }
        }

        // 4. Language selector
        Text("文案语言", style = MaterialTheme.typography.labelLarge)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MomentsLanguage.entries.forEach { lang ->
                FilterChip(
                    selected = selectedLanguage == lang,
                    onClick = { languageWire = lang.wire },
                    label = { Text(lang.label) },
                )
            }
        }

        // 5. Style + optional theme hint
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
            label = { Text("场景/地点补充（可选，如「京都红叶」「Kyoto sunset」）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            enabled = !isGenerating && activeCandidates.isNotEmpty(),
            onClick = {
                val snapshot = activeCandidates
                val wanted = minOf(targetCount, snapshot.size)
                isGenerating = true
                statusText = "正在请 AI 严格对比画质并生成 ${selectedLanguage.label} 文案…"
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
                            targetCount = wanted,
                            style = selectedStyle,
                            language = selectedLanguage,
                            themeHint = themeHint,
                        )
                    }
                    momentsResult = result
                    pickedPhotos = result.selectedIndices
                        .mapNotNull { oneBased -> snapshot.getOrNull(oneBased - 1) }
                        .take(wanted)
                    bestMediaId = result.bestIndex?.let { oneBased -> snapshot.getOrNull(oneBased - 1)?.mediaId }
                    mediaReasons = result.photoReasons.mapNotNull { (oneBased, note) ->
                        snapshot.getOrNull(oneBased - 1)?.mediaId?.let { id -> id to note }
                    }.toMap()
                    selectedCaptionIdx = 0
                    isGenerating = false
                    statusText = if (result.isFallback) {
                        "云端 AI 暂不可用，已生成本地保底精选（${pickedPhotos.size} 张），可点击微调"
                    } else {
                        "已挑出最佳 ${pickedPhotos.size} 张（金色 BEST 为最佳主图）并生成 ${result.captions.size} 条 ${result.language.label} 文案"
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (isGenerating) {
                    "AI 正在挑最佳照片并写 ${selectedLanguage.label} 文案…"
                } else {
                    "AI 挑最佳 $effectiveTarget 张 + 写 ${selectedLanguage.label} 文案"
                },
            )
        }

        if (statusText.isNotBlank()) {
            Text(statusText, style = MaterialTheme.typography.bodySmall)
        }

        // 6. Preview grid + BEST highlight + 3 caption cards + 1-tap share
        val result = momentsResult
        if (result != null && pickedPhotos.isNotEmpty()) {
            HorizontalDivider()
            Text("AI 精选预览（${pickedPhotos.size}/$targetCount · 点击可移出微调）", style = MaterialTheme.typography.titleMedium)
            if (result.layoutTip.isNotBlank()) {
                Text(
                    "选图与排版思路：${result.layoutTip}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val bestReason = bestMediaId?.let { mediaReasons[it] }.orEmpty()
            if (bestReason.isNotBlank()) {
                Text(
                    "★ BEST 主图点评：$bestReason",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB57A00),
                )
            }

            val cols = when {
                pickedPhotos.size == 1 -> 1
                pickedPhotos.size <= 4 -> 2
                else -> 3
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                pickedPhotos.chunked(cols).forEachIndexed { rowIdx, rowPhotos ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (colIdx in 0 until cols) {
                            val photo = rowPhotos.getOrNull(colIdx)
                            if (photo != null) {
                                val order = rowIdx * cols + colIdx + 1
                                val isBest = photo.mediaId == bestMediaId
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(if (cols == 1) 4f / 3f else 1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(
                                            width = if (isBest) 2.5.dp else 0.dp,
                                            color = if (isBest) Color(0xFFD49A1A) else Color.Transparent,
                                            shape = RoundedCornerShape(6.dp),
                                        )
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
                                    if (isBest) {
                                        Text(
                                            text = "★ BEST",
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .background(Color(0xDDD49A1A))
                                                .padding(horizontal = 5.dp, vertical = 1.dp),
                                        )
                                    }
                                    val note = mediaReasons[photo.mediaId].orEmpty()
                                    if (note.isNotBlank() && cols <= 2) {
                                        Text(
                                            text = note,
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .fillMaxWidth()
                                                .background(Color(0xA6000000))
                                                .padding(horizontal = 6.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            } else {
                                Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
                            }
                        }
                    }
                }
            }

            Text("候选文案 · ${result.language.label}（点击选中）", style = MaterialTheme.typography.titleMedium)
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
                        context.startActivity(Intent.createChooser(shareIntent, "分享精选到朋友圈 / 社交平台"))
                        statusText = "文案已自动复制，请在微信或社交 App 中粘贴文案并发布！"
                    }.onFailure { err ->
                        statusText = "无法打开系统分享面板：${err.message}"
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("复制文案并分享 ${pickedPhotos.size} 张精选")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun copyMomentsCaption(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("PhotoCull Moments Caption", text))
}
