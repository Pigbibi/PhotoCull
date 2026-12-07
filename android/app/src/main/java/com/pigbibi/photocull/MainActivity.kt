package com.pigbibi.photocull

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pigbibi.photocull.background.BackgroundScheduler
import com.pigbibi.photocull.data.AppConfig
import com.pigbibi.photocull.data.SecureConfigStore
import com.pigbibi.photocull.data.SyncLedgerDb
import com.pigbibi.photocull.domain.MomentsCandidateSelector
import com.pigbibi.photocull.media.MediaStoreScanner
import com.pigbibi.photocull.media.SafeTrashHelper
import com.pigbibi.photocull.model.CullAction
import com.pigbibi.photocull.model.LedgerStats
import com.pigbibi.photocull.model.LocalPhoto
import com.pigbibi.photocull.model.PendingBurstCluster
import com.pigbibi.photocull.ui.LightTableScreen
import com.pigbibi.photocull.ui.MomentsScreen
import com.pigbibi.photocull.ui.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var configStore: SecureConfigStore
    private lateinit var ledgerDb: SyncLedgerDb

    private var activeTab by mutableIntStateOf(0)
    private var config by mutableStateOf(AppConfig())
    private var pendingClusters by mutableStateOf<List<PendingBurstCluster>>(emptyList())
    private var stats by mutableStateOf(LedgerStats(0, 0, 0, 0, 0))
    private var bannerMessage by mutableStateOf("")

    private var awaitingTrashClusterId: String? = null
    private var awaitingTrashAlbum: String = ""
    private var awaitingTrashDecisions: Map<Long, CullAction> = emptyMap()
    private var awaitingTrashMediaIds: Set<Long> = emptySet()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { refreshFromDb() }

    private val trashRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val cid = awaitingTrashClusterId ?: return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            ledgerDb.confirmClusterDecisions(
                clusterId = cid,
                albumName = awaitingTrashAlbum,
                decisions = awaitingTrashDecisions,
                trashedMediaIds = awaitingTrashMediaIds,
            )
            BackgroundScheduler.enqueueImmediateSync(this)
            bannerMessage = "已移入系统回收站，保留精选正在后台静默同步…"
        } else {
            bannerMessage = "已取消移入回收站，本组保留待审"
        }
        clearAwaitingTrashState()
        refreshFromDb()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configStore = SecureConfigStore(this)
        ledgerDb = SyncLedgerDb(this)
        restorePendingState(savedInstanceState)

        if (savedInstanceState == null) {
            requestRequiredPermissions()
        }
        refreshFromDb()
        if (intent?.getBooleanExtra(EXTRA_OPEN_REVIEW, false) == true) {
            activeTab = 0
        }

        val authController = (application as PhotoCullApp).authFlowController

        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) {
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = activeTab == 0,
                                onClick = {
                                    activeTab = 0
                                    refreshFromDb()
                                },
                                icon = { Icon(Icons.Outlined.PhotoLibrary, contentDescription = "挑片") },
                                label = { Text("灯箱 (${pendingClusters.size})") },
                            )
                            NavigationBarItem(
                                selected = activeTab == 1,
                                onClick = { activeTab = 1 },
                                icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = "朋友圈") },
                                label = { Text("朋友圈") },
                            )
                            NavigationBarItem(
                                selected = activeTab == 2,
                                onClick = {
                                    activeTab = 2
                                    refreshFromDb()
                                },
                                icon = { Icon(Icons.Outlined.CloudSync, contentDescription = "同步") },
                                label = { Text("同步") },
                            )
                            NavigationBarItem(
                                selected = activeTab == 3,
                                onClick = { activeTab = 3 },
                                icon = { Icon(Icons.Outlined.Settings, contentDescription = "设置") },
                                label = { Text("设置") },
                            )
                        }
                    },
                ) { padding ->
                    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                        when (activeTab) {
                            0 -> ReviewTabContent()
                            1 -> MomentsScreen(
                                config = config,
                                loadCandidates = { days -> loadMomentsCandidates(days) },
                            )
                            2 -> SyncOverviewTab()
                            else -> SettingsScreen(
                                initialConfig = config,
                                authController = authController,
                                onRefreshConfig = { refreshFromDb() },
                                onSaveConfig = { updated ->
                                    configStore.save(updated)
                                    config = updated
                                    if (updated.backgroundEnabled) {
                                        BackgroundScheduler.enableAll(this@MainActivity, updated.wifiOnly)
                                    } else {
                                        BackgroundScheduler.disableAll(this@MainActivity)
                                    }
                                    refreshFromDb()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTab)
        awaitingTrashClusterId?.let { cid ->
            outState.putString(STATE_TRASH_CLUSTER_ID, cid)
            outState.putString(STATE_TRASH_ALBUM, awaitingTrashAlbum)
            val entries = awaitingTrashDecisions.entries.toList()
            outState.putLongArray(STATE_TRASH_DECISION_KEYS, entries.map { it.key }.toLongArray())
            outState.putStringArrayList(
                STATE_TRASH_DECISION_VALS,
                ArrayList(entries.map { it.value.wire }),
            )
            outState.putLongArray(STATE_TRASH_MEDIA_IDS, awaitingTrashMediaIds.toLongArray())
        }
    }

    private fun restorePendingState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        activeTab = savedInstanceState.getInt(STATE_ACTIVE_TAB, 0)
        val cid = savedInstanceState.getString(STATE_TRASH_CLUSTER_ID) ?: return
        awaitingTrashClusterId = cid
        awaitingTrashAlbum = savedInstanceState.getString(STATE_TRASH_ALBUM, "")
        val keys = savedInstanceState.getLongArray(STATE_TRASH_DECISION_KEYS) ?: LongArray(0)
        val vals = savedInstanceState.getStringArrayList(STATE_TRASH_DECISION_VALS) ?: arrayListOf()
        val map = LinkedHashMap<Long, CullAction>()
        for (i in keys.indices) {
            val action = CullAction.fromWire(vals.getOrNull(i))
            map[keys[i]] = action
        }
        awaitingTrashDecisions = map
        awaitingTrashMediaIds = savedInstanceState.getLongArray(STATE_TRASH_MEDIA_IDS)?.toSet().orEmpty()
    }

    private fun clearAwaitingTrashState() {
        awaitingTrashClusterId = null
        awaitingTrashAlbum = ""
        awaitingTrashDecisions = emptyMap()
        awaitingTrashMediaIds = emptySet()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_REVIEW, false)) {
            activeTab = 0
            refreshFromDb()
        }
    }

    override fun onDestroy() {
        ledgerDb.close()
        super.onDestroy()
    }

    private fun requestRequiredPermissions() {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun refreshFromDb() {
        config = configStore.load()
        pendingClusters = ledgerDb.listPendingClusters()
        stats = ledgerDb.readStats(config.syncTarget)
    }

    private suspend fun loadMomentsCandidates(sinceDays: Int): List<LocalPhoto> = withContext(Dispatchers.IO) {
        val kept = ledgerDb.listRecentKeptPhotos(sinceDays = sinceDays, limit = 120)
        val aiScores = ledgerDb.readRecentAiScores(sinceDays = sinceDays)
        val combined = if (kept.size >= 120) {
            kept
        } else {
            val knownIds = kept.map { it.mediaId }.toSet()
            val extra = MediaStoreScanner.scanRecentImages(
                resolver = contentResolver,
                sinceDays = sinceDays,
                knownMediaIds = knownIds,
                maxItems = 120 - kept.size,
            )
            kept + extra
        }
        MomentsCandidateSelector.selectDiverseBest(
            photos = combined,
            aiScores = aiScores,
            maxCandidates = 24,
        )
    }

    private fun handleClusterConfirm(
        cluster: PendingBurstCluster,
        albumName: String,
        decisions: Map<Long, CullAction>,
    ) {
        val trashFrames = cluster.frames.filter { decisions[it.mediaId] == CullAction.TRASH }
        if (trashFrames.isEmpty()) {
            ledgerDb.confirmClusterDecisions(
                clusterId = cluster.clusterId,
                albumName = albumName,
                decisions = decisions,
                trashedMediaIds = emptySet(),
            )
            BackgroundScheduler.enqueueImmediateSync(this)
            bannerMessage = "已确认全部保留，正在后台静默同步到目标云端…"
            refreshFromDb()
            return
        }

        val trashUris = trashFrames.map { Uri.parse(it.contentUri) }
        val req = SafeTrashHelper.buildTrashIntentRequest(contentResolver, trashUris)
        if (req == null) {
            bannerMessage = "无法创建系统回收站请求"
            return
        }
        awaitingTrashClusterId = cluster.clusterId
        awaitingTrashAlbum = albumName
        awaitingTrashDecisions = decisions
        awaitingTrashMediaIds = trashFrames.map { it.mediaId }.toSet()
        trashRequestLauncher.launch(req)
    }

    @Composable
    private fun ReviewTabContent() {
        val first = pendingClusters.firstOrNull()
        if (first != null) {
            LightTableScreen(
                cluster = first,
                totalPendingCount = pendingClusters.size,
                onConfirm = { album, decisions -> handleClusterConfirm(first, album, decisions) },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("暂无待挑片的连拍", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "新拍照片会由后台静默扫描；单张好照片自动双云同步，发现连拍会推送通知提醒。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = {
                    BackgroundScheduler.enqueueImmediateSync(this@MainActivity)
                    bannerMessage = "已触发后台立即扫描与同步…"
                }) {
                    Text("立即扫描新照片 & 同步")
                }
                if (bannerMessage.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(bannerMessage, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    @Composable
    private fun SyncOverviewTab() {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("三端同步概览", style = MaterialTheme.typography.titleLarge)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatLine("目标同步云盘", config.syncTarget.label)
                    StatLine("待审连拍组", "${stats.pendingClusters} 组")
                    StatLine("待上传精选/单张", "${stats.pendingUploads} 张")
                    StatLine("已同步 OneDrive", "${stats.syncedOneDrive} 张")
                    StatLine("已同步 Google Photos", "${stats.syncedGPhotos} 张")
                    StatLine("已安全移入回收站", "${stats.trashedCount} 张")
                    StatLine("后台静默监听", if (config.backgroundEnabled) "已开启（WorkManager）" else "已关闭")
                }
            }

            Button(
                onClick = {
                    BackgroundScheduler.enqueueImmediateSync(this@MainActivity)
                    bannerMessage = "已启动前台服务执行扫描与双云同步…"
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("立即执行后台扫描与同步")
            }

            OutlinedButton(
                onClick = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", packageName, null)
                    }
                    startActivity(intent)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("打开系统应用设置（设为「无限制省电」+「自启动」）")
            }

            if (bannerMessage.isNotBlank()) {
                Text(bannerMessage, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    @Composable
    private fun StatLine(label: String, value: String) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall)
        }
    }

    companion object {
        const val EXTRA_OPEN_REVIEW = "open_review"
        private const val STATE_ACTIVE_TAB = "state_active_tab"
        private const val STATE_TRASH_CLUSTER_ID = "state_trash_cluster_id"
        private const val STATE_TRASH_ALBUM = "state_trash_album"
        private const val STATE_TRASH_DECISION_KEYS = "state_trash_decision_keys"
        private const val STATE_TRASH_DECISION_VALS = "state_trash_decision_vals"
        private const val STATE_TRASH_MEDIA_IDS = "state_trash_media_ids"
    }
}
