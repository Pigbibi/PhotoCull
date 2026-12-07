package com.pigbibi.photocull

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.pigbibi.photocull.background.BackgroundScheduler
import com.pigbibi.photocull.data.SecureConfigStore
import com.pigbibi.photocull.network.AuthFlowController

class PhotoCullApp : Application() {
    lateinit var authFlowController: AuthFlowController
        private set

    override fun onCreate() {
        super.onCreate()
        authFlowController = AuthFlowController(applicationContext)
        createNotificationChannels()
        val cfg = SecureConfigStore(this).load()
        if (cfg.backgroundEnabled) {
            BackgroundScheduler.enableAll(this, wifiOnly = cfg.wifiOnly)
        }
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SYNC_PROGRESS,
                "后台同步进度",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "静默上传精选原图到 OneDrive 与 Google Photos 时的前台服务进度通知"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_BURST_ALERT,
                "新连拍待审提醒",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "后台发现并评分完成的新旅游连拍提醒"
            },
        )
    }

    companion object {
        const val CHANNEL_SYNC_PROGRESS = "photocull_sync_progress"
        const val CHANNEL_BURST_ALERT = "photocull_burst_alert"
    }
}
