package com.pigbibi.photocull.network

import com.pigbibi.photocull.model.AiCullResult
import com.pigbibi.photocull.model.AiPick
import com.pigbibi.photocull.model.CullAction
import com.pigbibi.photocull.model.MomentsLanguage
import com.pigbibi.photocull.model.MomentsResult
import com.pigbibi.photocull.model.MomentsStyle
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Calls the Cloudflare Worker AI endpoints (`/api/processor/ai-cull` and `/api/processor/ai-moments`)
 * so Gemini API keys never live inside the Android APK. Always falls back safely on errors.
 */
class AiCullClient(
    private val workerBaseUrl: String,
    private val processorToken: String,
    private val httpClient: OkHttpClient = SharedHttp.client.newBuilder()
        .readTimeout(60, TimeUnit.SECONDS)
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

    fun generateMoments(
        contactSheetBase64: String,
        count: Int,
        targetCount: Int = minOf(9, count),
        style: MomentsStyle = MomentsStyle.CASUAL,
        language: MomentsLanguage = MomentsLanguage.ZH,
        themeHint: String = "",
    ): MomentsResult {
        val safeTarget = targetCount.coerceIn(1, minOf(9, count.coerceAtLeast(1)))
        if (workerBaseUrl.isBlank() || processorToken.isBlank() || contactSheetBase64.isBlank()) {
            return fallbackMoments(
                count = count,
                targetCount = safeTarget,
                themeHint = themeHint,
                language = language,
                reason = "未配置云端 AI 代理，已均匀挑出候选供微调",
            )
        }

        val payload = JSONObject()
            .put("contact_sheet_base64", contactSheetBase64)
            .put("count", count)
            .put("target_count", safeTarget)
            .put("style", style.wire)
            .put("language", language.wire)
            .put("theme_hint", themeHint.trim().take(120))
            .toString()

        val req = Request.Builder()
            .url("${workerBaseUrl.trimEnd('/')}/api/processor/ai-moments")
            .header("Authorization", "Bearer $processorToken")
            .header("User-Agent", "PhotoCull-Android/1.0")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return fallbackMoments(count, safeTarget, themeHint, language)
                }
                val body = resp.body?.string().orEmpty()
                parseMomentsResponse(body, count, safeTarget, themeHint, language)
            }
        } catch (_: Exception) {
            fallbackMoments(count, safeTarget, themeHint, language)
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

    internal fun parseMomentsResponse(
        raw: String,
        count: Int,
        targetCount: Int,
        themeHint: String,
        language: MomentsLanguage = MomentsLanguage.ZH,
    ): MomentsResult {
        val safeTarget = targetCount.coerceIn(1, minOf(9, count.coerceAtLeast(1)))
        return try {
            val root = JSONObject(raw)
            val indicesArr = root.optJSONArray("selected_indices")
                ?: return fallbackMoments(count, safeTarget, themeHint, language)
            val selected = mutableListOf<Int>()
            val seen = HashSet<Int>()
            for (i in 0 until indicesArr.length()) {
                val idx = indicesArr.optInt(i, -1)
                if (idx !in 1..count || idx in seen) continue
                seen.add(idx)
                selected.add(idx)
                if (selected.size >= safeTarget) break
            }
            if (selected.isEmpty()) return fallbackMoments(count, safeTarget, themeHint, language)
            for (i in 1..count) {
                if (selected.size >= safeTarget) break
                if (i !in seen) {
                    seen.add(i)
                    selected.add(i)
                }
            }

            val rawBest = root.optInt("best_index", -1)
            val bestIdx = if (rawBest in selected) {
                rawBest
            } else if (selected.size == 9) {
                selected[4]
            } else {
                selected.first()
            }

            val reasons = LinkedHashMap<Int, String>()
            val reasonsObj = root.optJSONObject("photo_reasons")
            if (reasonsObj != null) {
                for (idx in selected) {
                    val note = reasonsObj.optString(idx.toString(), "").trim()
                    if (note.isNotEmpty()) {
                        reasons[idx] = note.take(60)
                    }
                }
            }

            val resolvedLang = MomentsLanguage.fromWire(root.optString("language", language.wire))

            val captionsArr = root.optJSONArray("captions")
            val captions = mutableListOf<String>()
            if (captionsArr != null) {
                for (i in 0 until captionsArr.length()) {
                    val text = captionsArr.optString(i, "").trim()
                    if (text.isNotEmpty()) captions.add(text)
                    if (captions.size >= 3) break
                }
            }
            val finalCaptions = if (captions.isNotEmpty()) {
                captions
            } else {
                fallbackMoments(count, safeTarget, themeHint, resolvedLang).captions
            }
            val tip = root.optString("layout_tip", "").trim().ifBlank {
                "已按画质、光线与多样性挑出最佳照片"
            }
            val isFallback = root.optBoolean("is_fallback", false)
            MomentsResult(
                selectedIndices = selected,
                bestIndex = bestIdx,
                photoReasons = reasons,
                captions = finalCaptions,
                layoutTip = tip,
                language = resolvedLang,
                isFallback = isFallback,
            )
        } catch (_: Exception) {
            fallbackMoments(count, safeTarget, themeHint, language)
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

        fun fallbackMoments(
            count: Int,
            targetCount: Int,
            themeHint: String = "",
            language: MomentsLanguage = MomentsLanguage.ZH,
            reason: String = "",
        ): MomentsResult {
            val safeCount = count.coerceAtLeast(1)
            val safeTarget = targetCount.coerceIn(1, minOf(9, safeCount))
            val selected = mutableListOf<Int>()
            val seen = HashSet<Int>()
            if (safeTarget == safeCount) {
                for (i in 1..safeCount) selected.add(i)
            } else {
                val step = (safeCount - 1).toDouble() / (safeTarget - 1).coerceAtLeast(1)
                for (k in 0 until safeTarget) {
                    val idx = (1.0 + k * step).roundToInt().coerceIn(1, safeCount)
                    if (seen.add(idx)) selected.add(idx)
                }
                for (i in 1..safeCount) {
                    if (selected.size >= safeTarget) break
                    if (seen.add(i)) selected.add(i)
                }
            }
            val hint = themeHint.trim()
            val captions = when (language) {
                MomentsLanguage.ZH -> listOf(
                    "${if (hint.isNotEmpty()) "$hint，" else ""}挑了几张最近最喜欢的瞬间存个档。",
                    "${if (hint.isNotEmpty()) "$hint，" else ""}好天气和好光线，都留在相册里了。",
                    if (hint.isNotEmpty()) "$hint · 今日切片" else "今日切片，慢慢翻看。",
                )
                MomentsLanguage.ZH_TW -> listOf(
                    "${if (hint.isNotEmpty()) "$hint，" else ""}挑了幾張最近最喜歡的瞬間存個檔。",
                    "${if (hint.isNotEmpty()) "$hint，" else ""}好天氣和好光線，都留在相簿裡了。",
                    if (hint.isNotEmpty()) "$hint · 今日切片" else "今日切片，慢慢翻看。",
                )
                MomentsLanguage.EN -> listOf(
                    if (hint.isNotEmpty()) "$hint — kept the frames I liked most." else "Kept a few favorite frames from lately.",
                    if (hint.isNotEmpty()) "Good light around $hint." else "Good light, quiet moments.",
                    if (hint.isNotEmpty()) "$hint, in frames." else "Small moments worth keeping.",
                )
                MomentsLanguage.JA -> listOf(
                    if (hint.isNotEmpty()) "${hint}、お気に入りのカットだけ残してみた。" else "最近のお気に入りカットをまとめて。",
                    if (hint.isNotEmpty()) "${hint}のいい光と空気感。" else "いい光と静かな時間。",
                    if (hint.isNotEmpty()) "${hint}の記録。" else "今日の切り取り。",
                )
                MomentsLanguage.BILINGUAL -> listOf(
                    "${if (hint.isNotEmpty()) "$hint，" else ""}留住最喜欢的几帧。\nKeeping the frames I liked most.",
                    "${if (hint.isNotEmpty()) "${hint}的" else ""}好光线与松弛时刻。\nGood light, unhurried moments.",
                    "${hint.ifEmpty { "今日切片" }}。\nLittle frames of the day.",
                )
            }
            val defaultTip = when (language) {
                MomentsLanguage.EN -> "AI unavailable; selected evenly spaced frames for review."
                MomentsLanguage.JA -> "AI利用不可のため、時間順にバランスよく候補を選びました。"
                MomentsLanguage.ZH_TW -> "AI 暫時無法使用，已均勻挑出候選供微調。"
                else -> "AI 暂不可用，已均匀挑出候选供微调。"
            }
            return MomentsResult(
                selectedIndices = selected,
                bestIndex = selected.firstOrNull(),
                photoReasons = emptyMap(),
                captions = captions,
                layoutTip = reason.ifBlank { defaultTip },
                language = language,
                isFallback = true,
            )
        }
    }
}
