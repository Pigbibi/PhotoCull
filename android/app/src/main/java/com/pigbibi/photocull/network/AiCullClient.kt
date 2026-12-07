package com.pigbibi.photocull.network

import com.pigbibi.photocull.model.AiCullResult
import com.pigbibi.photocull.model.AiPick
import com.pigbibi.photocull.model.CullAction
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Calls the Cloudflare Worker `/api/processor/ai-cull` endpoint so Gemini API keys
 * never live inside the Android APK. Fails safe to all KEEP on any error.
 */
class AiCullClient(
    private val workerBaseUrl: String,
    private val processorToken: String,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    fun scoreBurst(
        contactSheetBase64: String,
        count: Int,
        defaultAlbum: String,
    ): AiCullResult {
        if (workerBaseUrl.isBlank() || processorToken.isBlank() || contactSheetBase64.isBlank()) {
            return defaultKeep(count, defaultAlbum, "未配置云端 AI 代理，默认全部保留")
        }

        val payload = JSONObject()
            .put("contact_sheet_base64", contactSheetBase64)
            .put("count", count)
            .put("default_album", defaultAlbum)
            .toString()

        val req = Request.Builder()
            .url("${workerBaseUrl.trimEnd('/')}/api/processor/ai-cull")
            .header("Authorization", "Bearer $processorToken")
            .header("User-Agent", "PhotoCull-Android/1.0")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return defaultKeep(count, defaultAlbum)
                }
                val body = resp.body?.string().orEmpty()
                parseResponse(body, count, defaultAlbum)
            }
        } catch (_: Exception) {
            defaultKeep(count, defaultAlbum)
        }
    }

    internal fun parseResponse(raw: String, count: Int, defaultAlbum: String): AiCullResult {
        return try {
            val root = JSONObject(raw)
            val album = root.optString("suggested_album", "").trim().ifBlank { defaultAlbum }
            val picksArr = root.optJSONArray("picks") ?: return defaultKeep(count, album)
            val byIndex = LinkedHashMap<Int, AiPick>()
            for (i in 0 until picksArr.length()) {
                val obj = picksArr.optJSONObject(i) ?: continue
                val idx = obj.optInt("index", -1)
                if (idx !in 1..count) continue
                val action = CullAction.fromWire(obj.optString("action", "keep"))
                val score = obj.optDouble("score", 50.0).coerceIn(0.0, 100.0)
                val reason = obj.optString("reason", "").trim().ifBlank {
                    if (action == CullAction.KEEP) "建议保留" else "连拍相似"
                }
                byIndex[idx] = AiPick(idx, action, score, reason)
            }
            if (byIndex.isEmpty()) return defaultKeep(count, album)
            val picks = (1..count).map { idx ->
                byIndex[idx] ?: AiPick(idx, CullAction.KEEP, 50.0, "默认保留")
            }
            AiCullResult(album, picks)
        } catch (_: Exception) {
            defaultKeep(count, defaultAlbum)
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultKeep(
            count: Int,
            defaultAlbum: String,
            reason: String = "AI 暂不可用，保守默认保留",
        ): AiCullResult = AiCullResult(
            suggestedAlbum = defaultAlbum,
            picks = (1..count).map { AiPick(it, CullAction.KEEP, 50.0, reason) },
        )
    }
}
