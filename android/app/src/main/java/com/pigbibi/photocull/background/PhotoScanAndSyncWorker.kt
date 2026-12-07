package com.pigbibi.photocull.background

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.pigbibi.photocull.MainActivity
import com.pigbibi.photocull.PhotoCullApp
import com.pigbibi.photocull.R
import com.pigbibi.photocull.data.AppConfig
import com.pigbibi.photocull.data.SecureConfigStore
import com.pigbibi.photocull.data.SyncLedgerDb
import com.pigbibi.photocull.domain.BurstClusterer
import com.pigbibi.photocull.domain.PhotoImageOps
import com.pigbibi.photocull.media.MediaStoreScanner
import com.pigbibi.photocull.model.LocalPhoto
import com.pigbibi.photocull.model.SyncTarget
import com.pigbibi.photocull.network.AiCullClient
import com.pigbibi.photocull.network.GoogleOAuthClient
import com.pigbibi.photocull.network.GooglePhotosUploader
import com.pigbibi.photocull.network.MicrosoftOAuthClient
import com.pigbibi.photocull.network.OneDriveUploader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Silent background engine running under Android WorkManager + ForegroundService (dataSync):
 * 1. Incrementally scans new local photos & clusters handheld bursts (dHash + RGB histogram).
 * 2. Queues singletons directly for cloud backup so no standalone shot is ever missed.
 * 3. Scores burst contact sheets via Cloudflare Worker Gemini proxy and posts a review notification.
 * 4. Uploads all confirmed keeps & singletons idempotently to OneDrive + Google Photos.
 * 5. Re-arms ContentUriTrigger so future camera shots are picked up automatically like Google Photos.
 */
class PhotoScanAndSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = SecureConfigStore(applicationContext)
        val cfg = store.load()
        val db = SyncLedgerDb(applicationContext)

        try {
            setForegroundSafely("正在后台扫描新照片并同步精选…")

            val newClusters = runScanPhase(cfg, db)
            val uploaded = runUploadPhase(cfg, store, db)

            if (newClusters > 0) {
                notifyPendingBursts(newClusters)
            }

            if (cfg.backgroundEnabled) {
                BackgroundScheduler.scheduleContentTrigger(applicationContext, wifiOnly = cfg.wifiOnly)
            }
            Result.success()
        } catch (_: Exception) {
            if (cfg.backgroundEnabled) {
                BackgroundScheduler.scheduleContentTrigger(applicationContext, wifiOnly = cfg.wifiOnly)
            }
            Result.retry()
        } finally {
            db.close()
        }
    }

    private fun runScanPhase(cfg: AppConfig, db: SyncLedgerDb): Int {
        val resolver = applicationContext.contentResolver
        val known = db.getKnownMediaIds()
        val recent = MediaStoreScanner.scanRecentImages(
            resolver = resolver,
            sinceDays = cfg.scanSinceDays,
            knownMediaIds = known,
            maxItems = 80,
        )
        if (recent.isEmpty()) return 0

        val enriched = mutableListOf<LocalPhoto>()
        for (photo in recent) {
            val features = PhotoImageOps.extractFeatures(resolver, Uri.parse(photo.contentUri)) ?: continue
            enriched.add(photo.copy(dhash = features.dhash, colorHist = features.colorHist))
        }
        if (enriched.isEmpty()) return 0

        val clusters = BurstClusterer.clusterPhotos(enriched)
        val aiClient = AiCullClient(cfg.workerBaseUrl, cfg.processorToken)
        val nowMs = System.currentTimeMillis()
        val settleCutoffMs = nowMs - 180_000L // keep very recent shots (<3 min) unsettled in case user is still bursting
        var newlyCreatedBursts = 0

        for (group in clusters) {
            val defaultAlbum = defaultAlbumName(group.first().takenAtMs)
            if (group.size == 1) {
                val solo = group.first()
                if (solo.takenAtMs <= settleCutoffMs) {
                    db.recordSingletonPhoto(solo, defaultAlbum, autoSync = cfg.autoSyncSingletons)
                }
                continue
            }

            val uris = group.map { Uri.parse(it.contentUri) }
            val sheetB64 = PhotoImageOps.buildContactSheetBase64(resolver, uris).orEmpty()
            val aiResult = aiClient.scoreBurst(sheetB64, group.size, defaultAlbum)
            val clusterId = clusterIdFor(group)
            val tsLabel = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(Date(group.first().takenAtMs))
            db.recordPendingBurstCluster(
                clusterId = clusterId,
                title = "$tsLabel · 连拍 ${group.size} 张",
                frames = group,
                aiResult = aiResult,
            )
            newlyCreatedBursts++
        }
        return newlyCreatedBursts
    }

    private fun runUploadPhase(cfg: AppConfig, store: SecureConfigStore, db: SyncLedgerDb): Int {
        if (cfg.syncTarget == SyncTarget.NONE) return 0
        val pending = db.listPendingUploads(cfg.syncTarget, limit = 40)
        if (pending.isEmpty()) return 0

        val needOneDrive = cfg.syncTarget == SyncTarget.BOTH || cfg.syncTarget == SyncTarget.ONEDRIVE
        val needGPhotos = cfg.syncTarget == SyncTarget.BOTH || cfg.syncTarget == SyncTarget.GPHOTOS

        val oneDriveUploader = if (needOneDrive && cfg.hasOneDriveAuth) {
            val tok = MicrosoftOAuthClient().refreshAccessToken(cfg.msClientId, cfg.msRefreshToken)
            tok.refreshToken?.let { store.updateMsRefreshToken(it) }
            OneDriveUploader(accessToken = tok.accessToken)
        } else {
            null
        }

        val gphotosUploader = if (needGPhotos && cfg.hasGooglePhotosAuth) {
            val tok = GoogleOAuthClient().refreshAccessToken(
                cfg.googleClientId,
                cfg.googleClientSecret,
                cfg.googleRefreshToken,
            )
            tok.refreshToken?.let { store.updateGoogleRefreshToken(it) }
            GooglePhotosUploader(accessToken = tok.accessToken)
        } else {
            null
        }

        if (oneDriveUploader == null && gphotosUploader == null) return 0

        val resolver = applicationContext.contentResolver
        var uploadedOps = 0
        pending.forEachIndexed { idx, item ->
            setForegroundSafely("正在同步精选 (${idx + 1}/${pending.size})：${item.displayName}")
            val bytes = resolver.openInputStream(Uri.parse(item.contentUri))?.use { it.readBytes() }
                ?: return@forEachIndexed
            if (bytes.isEmpty()) return@forEachIndexed

            if (oneDriveUploader != null && item.oneDriveItemId == null) {
                runCatching {
                    val id = oneDriveUploader.uploadPhoto(item.albumName, item.displayName, bytes, item.mimeType)
                    db.markOneDriveUploaded(item.mediaId, id)
                    uploadedOps++
                }
            }
            if (gphotosUploader != null && item.gphotosMediaId == null) {
                runCatching {
                    val id = gphotosUploader.uploadPhoto(item.albumName, item.displayName, bytes, item.mimeType)
                    db.markGPhotosUploaded(item.mediaId, id)
                    uploadedOps++
                }
            }
        }
        return uploadedOps
    }

    private suspend fun setForegroundSafely(message: String) {
        runCatching {
            val notification: Notification = NotificationCompat.Builder(
                applicationContext,
                PhotoCullApp.CHANNEL_SYNC_PROGRESS,
            )
                .setSmallIcon(R.drawable.ic_launcher_photocull)
                .setContentTitle("PhotoCull 后台同步")
                .setContentText(message)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
            setForeground(
                ForegroundInfo(
                    NOTIFICATION_SYNC_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                ),
            )
        }
    }

    private fun notifyPendingBursts(newCount: Int) {
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_REVIEW, true)
        }
        val pi = PendingIntent.getActivity(
            applicationContext,
            1001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(applicationContext, PhotoCullApp.CHANNEL_BURST_ALERT)
            .setSmallIcon(R.drawable.ic_launcher_photocull)
            .setContentTitle("发现 $newCount 组新连拍待挑片")
            .setContentText("点此打开灯箱确认保留/移入回收站，精选自动双云同步")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching {
            NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_ALERT_ID, n)
        }
    }

    private fun defaultAlbumName(takenAtMs: Long): String {
        val ym = SimpleDateFormat("yyyy-MM", Locale.US).format(Date(takenAtMs))
        return "$ym 旅拍精选"
    }

    private fun clusterIdFor(group: List<LocalPhoto>): String {
        val joined = group.map { it.mediaId }.sorted().joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(joined.toByteArray())
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return "and_$hex"
    }

    companion object {
        private const val NOTIFICATION_SYNC_ID = 4101
        private const val NOTIFICATION_ALERT_ID = 4102
    }
}
