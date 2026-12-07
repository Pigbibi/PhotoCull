package com.pigbibi.photocull.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.pigbibi.photocull.model.CullAction
import com.pigbibi.photocull.model.PendingBurstCluster

private val decisionsMapSaver: Saver<SnapshotStateMap<Long, CullAction>, String> = Saver(
    save = { map ->
        map.entries.joinToString(",") { "${it.key}:${it.value.wire}" }
    },
    restore = { encoded ->
        mutableStateMapOf<Long, CullAction>().apply {
            if (encoded.isNotBlank()) {
                for (pair in encoded.split(",")) {
                    val parts = pair.split(":")
                    val id = parts.getOrNull(0)?.toLongOrNull() ?: continue
                    val action = CullAction.fromWire(parts.getOrNull(1))
                    put(id, action)
                }
            }
        }
    },
)

@Composable
fun GreasePencilMark(
    action: CullAction,
    size: Dp = 22.dp,
    modifier: Modifier = Modifier,
) {
    val isTrash = action == CullAction.TRASH
    val strokeColor = if (isTrash) Color(0xFFB83A2D) else Color(0xFF2B6F4C)
    val label = if (isTrash) "淘汰" else "保留"
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = label },
    ) {
        val strokeWidth = this.size.minDimension * 0.16f
        val pad = this.size.minDimension * 0.16f
        if (isTrash) {
            drawLine(
                color = strokeColor,
                start = Offset(pad, pad),
                end = Offset(this.size.width - pad, this.size.height - pad),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = strokeColor,
                start = Offset(this.size.width - pad, pad),
                end = Offset(pad, this.size.height - pad),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        } else {
            drawOval(
                color = strokeColor,
                topLeft = Offset(pad, pad),
                size = androidx.compose.ui.geometry.Size(
                    this.size.width - pad * 2,
                    this.size.height - pad * 2,
                ),
                style = Stroke(width = strokeWidth),
            )
        }
    }
}

/**
 * Neutral-gray Light Table burst review screen inspired by physical contact sheets (docs/design.md).
 * Loads original local photos directly from MediaStore with zero cloud preview lag.
 */
@Composable
fun LightTableScreen(
    cluster: PendingBurstCluster,
    totalPendingCount: Int,
    onConfirm: (albumName: String, decisions: Map<Long, CullAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val neutralBg = if (isSystemInDarkTheme()) Color(0xFF1C1C1B) else Color(0xFFF2F2F0)
    var selectedIdx by rememberSaveable(cluster.clusterId) { mutableIntStateOf(0) }
    var albumName by rememberSaveable(cluster.clusterId) { mutableStateOf(cluster.albumName) }
    val decisions = rememberSaveable(cluster.clusterId, saver = decisionsMapSaver) {
        mutableStateMapOf<Long, CullAction>().apply {
            cluster.frames.forEach { put(it.mediaId, it.effectiveAction) }
        }
    }

    var scale by remember(selectedIdx, cluster.clusterId) { mutableFloatStateOf(1f) }
    var panOffset by remember(selectedIdx, cluster.clusterId) { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (scale * zoomChange).coerceIn(1f, 4f)
        scale = nextScale
        panOffset = if (nextScale > 1.01f) panOffset + panChange else Offset.Zero
    }

    val safeIdx = selectedIdx.coerceIn(0, (cluster.frames.size - 1).coerceAtLeast(0))
    val current = cluster.frames.getOrNull(safeIdx) ?: return
    val currentAction = decisions[current.mediaId] ?: current.effectiveAction
    val trashCount = decisions.values.count { it == CullAction.TRASH }
    val keepCount = decisions.values.count { it == CullAction.KEEP }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(neutralBg),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = cluster.title,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "待审 $totalPendingCount 组",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Large uncropped photo viewer with pinch-to-zoom
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF141413))
                .transformable(state = transformState),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = Uri.parse(current.contentUri),
                contentDescription = current.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = panOffset.x,
                        translationY = panOffset.y,
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xB8000000))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GreasePencilMark(action = currentAction, size = 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "AI ${current.aiScore.toInt()} 分",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        // Horizontal film strip showing all frames eagerly
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            cluster.frames.forEachIndexed { idx, frame ->
                val isSelected = idx == safeIdx
                val action = decisions[frame.mediaId] ?: frame.effectiveAction
                Box(
                    modifier = Modifier
                        .size(width = 72.dp, height = 72.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Gray,
                            shape = RoundedCornerShape(6.dp),
                        )
                        .clickable { selectedIdx = idx },
                ) {
                    AsyncImage(
                        model = Uri.parse(frame.contentUri),
                        contentDescription = frame.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Text(
                        text = "%02d".format(idx + 1),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .background(Color(0xAA000000))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                    GreasePencilMark(
                        action = action,
                        size = 18.dp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp),
                    )
                }
            }
        }

        // Decision controls & album editor
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                text = "${current.displayName} · ${current.aiReason}",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = albumName,
                onValueChange = { albumName = it },
                label = { Text("同步相册名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { decisions[current.mediaId] = CullAction.KEEP },
                    modifier = Modifier.weight(1f),
                ) {
                    GreasePencilMark(action = CullAction.KEEP, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("保留")
                }
                OutlinedButton(
                    onClick = { decisions[current.mediaId] = CullAction.TRASH },
                    modifier = Modifier.weight(1f),
                ) {
                    GreasePencilMark(action = CullAction.TRASH, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("移入回收站")
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onConfirm(albumName.trim(), decisions.toMap()) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("确认本组（留 $keepCount 张同步 · 删 $trashCount 张进回收站）")
            }
        }
    }
}
