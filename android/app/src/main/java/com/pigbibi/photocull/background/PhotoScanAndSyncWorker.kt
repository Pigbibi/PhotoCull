package com.pigbibi.photocull.background

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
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
import com.pigbibi.photocull.network.OAuthException
import com.pigbibi.photocull.network.OneDriveUploader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SyncPolicy {
    const val SETTLE_WINDOW_MS = 180_000L
    const val MAX_RETRY_ATTEMPTS = 3

    enum class FailureDisposition {
        RETHROW_CANCELLATION,
        PERMANENT_FAILURE,
        RETRY,
    }

    /**
     * Both singletons and multi-frame bursts must sit outside the 3-minute settle window
     * before being recorded so mid-burst triggers never split an ongoing shooting sequence.
     */
    fun isGroupSettled(group: List<LocalPhoto>, nowMs: Long): Boolean {
        if (group.isEmpty()) return false
        val latestTakenMs = group.maxOf { it.takenAtMs }
        return latestTakenMs <= nowMs - SETTLE_WINDOW_MS
    }

    fun classifyFailure(error: Throwable, runAttemptCount: Int): FailureDisposition {
        if (error is CancellationException) return FailureDisposition.RETHROW_CANCELLATION
        if (error is OAuthException || error is IllegalArgumentException || error is SecurityException) {
            return FailureDisposition.PERMANENT_FAILURE
        }
        return if (runAttemptCount >= MAX_RETRY_ATTEMPTS) {
            FailureDisposition.PERMANENT_FAILURE
        } else {
            FailureDisposition.RETRY
        }
    }
}

/**
 * Silent background engine running under Android WorkManager + ForegroundService (dataSync):
 * 1. Incrementally scans new local photos & clusters handheld bursts (dHash + RGB histogram).
 * 2. Waits until a burst or singleton settles (>3 min since latest shot) before scoring/recording.
 * 3. Queues settled singletons directly for cloud backup so no standalone shot is ever missed.
 * 4. Scores settled burst contact sheets via Cloudflare Worker Gemini proxy and posts a review alert.
 * 5. Uploads all confirmed keeps & singletons idempotently to OneDrive + Google Photos.
 * 6. Re-arms ContentUriTrigger so future camera shots are picked up automatically like Google Photos.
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
            runUploadPhase(cfg, store, db)

            if (newClusters > 0) {
                notifyPendingBursts(newClusters)
            }

            if (cfg.backgroundEnabled) {
                BackgroundScheduler.scheduleContentTrigger(applicationContext, wifiOnly = cfg.wifiOnly)
            }
            Result.success()
        } catch (err: Throwable) {
            if (cfg.backgroundEnabled) {
                BackgroundScheduler.scheduleContentTrigger(applicationContext, wifiOnly = cfg.wifiOnly)
            }
            when (SyncPolicy.classifyFailure(err, runAttemptCount)) {
                SyncPolicy.FailureDisposition.RETHROW_CANCELLATION -> throw err
                SyncPolicy.FailureDisposition.PERMANENT_FAILURE -> {
                    Log.e(TAG, "Permanent sync failure (attempt=$runAttemptCount): ${err.message}")
                    Result.failure()
                }
                SyncPolicy.FailureDisposition.RETRY -> {
                    Log.w(TAG, "Transient sync failure (attempt=$runAttemptCount), scheduling retry: ${err.message}")
                    Result.retry()
                }
            }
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
        var newlyCreatedBursts = 0

        for (group in clusters) {
            if (!SyncPolicy.isGroupSettled(group, nowMs)) {
                continue
            }
            val defaultAlbum = defaultAlbumName(group.first().takenAtMs)
            if (group.size == 1) {
                db.recordSingletonPhoto(group.first(), defaultAlbum, autoSync = cfg.autoSyncSingletons)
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

    private suspend fun runUploadPhase(cfg: AppConfig, store: SecureConfigStore, db: SyncLedgerDb): Int {
        if (cfg.syncTarget == SyncTarget.NONE) return 0
        val pending = db.listPendingUploads(cfg.syncTarget, limit = 40)
        if (pending.isEmpty()) return 0

        val needOneDrive = cfg.syncTarget == SyncTarget.BOTH || cfg.syncTarget == SyncTarget.ONEDRIVE
        val needGPhotos = cfg.syncTarget == SyncTarget.BOTH || cfg.syncTarget == SyncTarget.GPHOTOS

        var authError: OAuthException? = null
        val oneDriveUploader = if (needOneDrive && cfg.hasOneDriveAuth) {
            try {
                val tok = MicrosoftOAuthClient().refreshAccessToken(cfg.msClientId, cfg.msRefreshToken)
                tok.refreshToken?.let { store.updateMsRefreshToken(it) }
                OneDriveUploader(accessToken = tok.accessToken)
            } catch (e: OAuthException) {
                Log.e(TAG, "OneDrive OAuth refresh failed: ${e.message}")
                authError = e
                null
            }
        } else {
            null
        }

        val gphotosUploader = if (needGPhotos && cfg.hasGooglePhotosAuth) {
            try {
                val tok = GoogleOAuthClient().refreshAccessToken(
                    cfg.googleClientId,
                    cfg.googleClientSecret,
                    cfg.googleRefreshToken,
                )
                tok.refreshToken?.let { store.updateGoogleRefreshToken(it) }
                GooglePhotosUploader(accessToken = tok.accessToken)
            } catch (e: OAuthException) {
                Log.e(TAG, "Google Photos OAuth refresh failed: ${e.message}")
                authError = e
                null
            }
        } else {
            null
        }

        if (oneDriveUploader == null && gphotosUploader == null) {
            authError?.let { throw it }
            return 0
        }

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
                }.onFailure { err ->
                    Log.w(TAG, "OneDrive upload failed for ${item.displayName}: ${err.message}")
                }
            }
            if (gphotosUploader != null && item.gphotosMediaId == null) {
                runCatching {
                    val id = gphotosUploader.uploadPhoto(item.albumName, item.displayName, bytes, item.mimeType)
                    db.markGPhotosUploaded(item.mediaId, id)
                    uploadedOps++
                }.onFailure { err ->
                    Log.w(TAG, "Google Photos upload failed for ${item.displayName}: ${err.message}")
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
        }.onFailure { err ->
            Log.w(TAG, "Foreground promotion unavailable: ${err.message}")
        }
    }

    private fun notifyPendingBursts(newCount: Int) {
        val manager = NotificationManagerCompat.from(applicationContext)
        if (!manager.areNotificationsEnabled()) {
            Log.i(TAG, "Notifications disabled; skipping alert for $newCount pending burst(s)")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Log.i(TAG, "POST_NOTIFICATIONS not granted; skipping burst alert")
            return
        }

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
            manager.notify(NOTIFICATION_ALERT_ID, n)
        }.onFailure { err ->
            Log.w(TAG, "Failed to post burst notification: ${err.message}")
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
        private const val TAG = "PhotoScanAndSyncWorker"
        private const val NOTIFICATION_SYNC_ID = 4101
        private const val NOTIFICATION_ALERT_ID = 4102
    }
}
