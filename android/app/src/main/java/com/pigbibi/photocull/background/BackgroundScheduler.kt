package com.pigbibi.photocull.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.pigbibi.photocull.data.SecureConfigStore
import java.util.concurrent.TimeUnit

/**
 * Coordinates Google-Photos-style silent background execution using Android WorkManager:
 * - ContentUriTrigger reacts to new camera photos in MediaStore (with 15s burst settle delay).
 * - Periodic 6h Wi-Fi worker ensures pending uploads always catch up after offline trips.
 * - Immediate expedited trigger runs right after the user confirms a Light Table review set.
 */
object BackgroundScheduler {
    private const val WORK_CONTENT_TRIGGER = "photocull_media_trigger"
    private const val WORK_PERIODIC_SYNC = "photocull_periodic_sync"
    private const val WORK_IMMEDIATE = "photocull_immediate_sync"

    fun enableAll(context: Context, wifiOnly: Boolean) {
        scheduleContentTrigger(context, wifiOnly)
        schedulePeriodicFallback(context, wifiOnly)
    }

    fun disableAll(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(WORK_CONTENT_TRIGGER)
        wm.cancelUniqueWork(WORK_PERIODIC_SYNC)
    }

    fun scheduleContentTrigger(context: Context, wifiOnly: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(15, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(2, TimeUnit.MINUTES)
            .build()

        val req = OneTimeWorkRequestBuilder<PhotoScanAndSyncWorker>()
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_CONTENT_TRIGGER,
            ExistingWorkPolicy.REPLACE,
            req,
        )
    }

    fun schedulePeriodicFallback(context: Context, wifiOnly: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        val req = PeriodicWorkRequestBuilder<PhotoScanAndSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_PERIODIC_SYNC,
            ExistingPeriodicWorkPolicy.UPDATE,
            req,
        )
    }

    fun enqueueImmediateSync(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val req = OneTimeWorkRequestBuilder<PhotoScanAndSyncWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_IMMEDIATE,
            ExistingWorkPolicy.REPLACE,
            req,
        )
    }
}

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val cfg = SecureConfigStore(context).load()
            if (cfg.backgroundEnabled) {
                BackgroundScheduler.enableAll(context, wifiOnly = cfg.wifiOnly)
            }
        }
    }
}
