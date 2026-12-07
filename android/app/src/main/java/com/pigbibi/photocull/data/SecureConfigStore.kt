package com.pigbibi.photocull.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.pigbibi.photocull.model.SyncTarget

data class AppConfig(
    val workerBaseUrl: String = "",
    val processorToken: String = "",
    val msClientId: String = "",
    val msRefreshToken: String = "",
    val googleClientId: String = "",
    val googleClientSecret: String = "",
    val googleRefreshToken: String = "",
    val syncTarget: SyncTarget = SyncTarget.BOTH,
    val autoSyncSingletons: Boolean = true,
    val wifiOnly: Boolean = true,
    val backgroundEnabled: Boolean = true,
    val scanSinceDays: Int = 7,
) {
    val hasAiProxy: Boolean
        get() = workerBaseUrl.isNotBlank() && processorToken.isNotBlank()

    val hasOneDriveAuth: Boolean
        get() = msClientId.isNotBlank() && msRefreshToken.isNotBlank()

    val hasGooglePhotosAuth: Boolean
        get() = googleClientId.isNotBlank() && googleRefreshToken.isNotBlank()
}

class SecureConfigStore(context: Context) {
    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            "photocull_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun load(): AppConfig = AppConfig(
        workerBaseUrl = prefs.getString(KEY_WORKER_URL, "")?.trim().orEmpty(),
        processorToken = prefs.getString(KEY_PROCESSOR_TOKEN, "")?.trim().orEmpty(),
        msClientId = prefs.getString(KEY_MS_CLIENT_ID, "")?.trim().orEmpty(),
        msRefreshToken = prefs.getString(KEY_MS_REFRESH_TOKEN, "")?.trim().orEmpty(),
        googleClientId = prefs.getString(KEY_GOOGLE_CLIENT_ID, "")?.trim().orEmpty(),
        googleClientSecret = prefs.getString(KEY_GOOGLE_CLIENT_SECRET, "")?.trim().orEmpty(),
        googleRefreshToken = prefs.getString(KEY_GOOGLE_REFRESH_TOKEN, "")?.trim().orEmpty(),
        syncTarget = SyncTarget.fromWire(prefs.getString(KEY_SYNC_TARGET, SyncTarget.BOTH.wire)),
        autoSyncSingletons = prefs.getBoolean(KEY_AUTO_SYNC_SINGLETONS, true),
        wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
        backgroundEnabled = prefs.getBoolean(KEY_BG_ENABLED, true),
        scanSinceDays = prefs.getInt(KEY_SCAN_SINCE_DAYS, 7).coerceIn(1, 365),
    )

    fun save(config: AppConfig) {
        prefs.edit()
            .putString(KEY_WORKER_URL, config.workerBaseUrl.trim().trimEnd('/'))
            .putString(KEY_PROCESSOR_TOKEN, config.processorToken.trim())
            .putString(KEY_MS_CLIENT_ID, config.msClientId.trim())
            .putString(KEY_MS_REFRESH_TOKEN, config.msRefreshToken.trim())
            .putString(KEY_GOOGLE_CLIENT_ID, config.googleClientId.trim())
            .putString(KEY_GOOGLE_CLIENT_SECRET, config.googleClientSecret.trim())
            .putString(KEY_GOOGLE_REFRESH_TOKEN, config.googleRefreshToken.trim())
            .putString(KEY_SYNC_TARGET, config.syncTarget.wire)
            .putBoolean(KEY_AUTO_SYNC_SINGLETONS, config.autoSyncSingletons)
            .putBoolean(KEY_WIFI_ONLY, config.wifiOnly)
            .putBoolean(KEY_BG_ENABLED, config.backgroundEnabled)
            .putInt(KEY_SCAN_SINCE_DAYS, config.scanSinceDays.coerceIn(1, 365))
            .apply()
    }

    fun updateMsRefreshToken(token: String) {
        if (token.isNotBlank()) {
            prefs.edit().putString(KEY_MS_REFRESH_TOKEN, token.trim()).apply()
        }
    }

    fun updateGoogleRefreshToken(token: String) {
        if (token.isNotBlank()) {
            prefs.edit().putString(KEY_GOOGLE_REFRESH_TOKEN, token.trim()).apply()
        }
    }

    companion object {
        private const val KEY_WORKER_URL = "worker_base_url"
        private const val KEY_PROCESSOR_TOKEN = "processor_token"
        private const val KEY_MS_CLIENT_ID = "ms_client_id"
        private const val KEY_MS_REFRESH_TOKEN = "ms_refresh_token"
        private const val KEY_GOOGLE_CLIENT_ID = "google_client_id"
        private const val KEY_GOOGLE_CLIENT_SECRET = "google_client_secret"
        private const val KEY_GOOGLE_REFRESH_TOKEN = "google_refresh_token"
        private const val KEY_SYNC_TARGET = "sync_target"
        private const val KEY_AUTO_SYNC_SINGLETONS = "auto_sync_singletons"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_BG_ENABLED = "background_enabled"
        private const val KEY_SCAN_SINCE_DAYS = "scan_since_days"
    }
}
