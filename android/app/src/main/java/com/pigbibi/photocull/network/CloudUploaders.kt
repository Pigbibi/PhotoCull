package com.pigbibi.photocull.network

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class CloudUploadException(val statusCode: Int, message: String) : RuntimeException(message)

/**
 * Uploads kept photos to OneDrive via Microsoft Graph (simple PUT <= 4 MiB, chunked session > 4 MiB).
 */
class OneDriveUploader(
    private val accessToken: String,
    private val rootFolder: String = "PhotoCull",
    private val graphBaseUrl: String = "https://graph.microsoft.com/v1.0",
    private val simpleLimitBytes: Int = DEFAULT_SIMPLE_LIMIT,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE,
    private val httpClient: OkHttpClient = defaultUploadClient(),
) {
    fun uploadPhoto(
        albumName: String,
        filename: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): String {
        val encodedPath = encodedRemotePath(albumName, filename)
        return if (bytes.size <= simpleLimitBytes) {
            simpleUpload(encodedPath, bytes, mimeType)
        } else {
            chunkedUpload(encodedPath, bytes)
        }
    }

    internal fun encodedRemotePath(albumName: String, filename: String): String {
        fun clean(raw: String, fallback: String): String {
            val sanitized = raw
                .replace(Regex("""[\\/:*?"<>|]+"""), "_")
                .replace("..", "_")
                .trim()
            return sanitized.ifEmpty { fallback }
        }
        fun enc(seg: String): String =
            URLEncoder.encode(seg, StandardCharsets.UTF_8.name()).replace("+", "%20")

        return listOf(
            clean(rootFolder, "PhotoCull"),
            clean(albumName, "Picks"),
            clean(filename, "photo.jpg"),
        ).joinToString("/") { enc(it) }
    }

    private fun simpleUpload(encodedPath: String, bytes: ByteArray, mimeType: String): String {
        val req = Request.Builder()
            .url("${graphBaseUrl.trimEnd('/')}/me/drive/root:/$encodedPath:/content")
            .header("Authorization", "Bearer $accessToken")
            .put(bytes.toRequestBody(mimeType.toMediaType()))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudUploadException(resp.code, "OneDrive upload failed (${resp.code}): $raw")
            }
            val id = JSONObject(raw).optString("id", "")
            if (id.isBlank()) throw CloudUploadException(500, "OneDrive response missing item id")
            return id
        }
    }

    private fun chunkedUpload(encodedPath: String, bytes: ByteArray): String {
        val sessionBody = JSONObject()
            .put("item", JSONObject().put("@microsoft.graph.conflictBehavior", "rename"))
            .toString()
        val sessionReq = Request.Builder()
            .url("${graphBaseUrl.trimEnd('/')}/me/drive/root:/$encodedPath:/createUploadSession")
            .header("Authorization", "Bearer $accessToken")
            .post(sessionBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val uploadUrl = httpClient.newCall(sessionReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudUploadException(resp.code, "OneDrive createUploadSession failed (${resp.code}): $raw")
            }
            JSONObject(raw).optString("uploadUrl", "").ifBlank {
                throw CloudUploadException(500, "OneDrive upload session missing uploadUrl")
            }
        }

        var offset = 0
        val total = bytes.size
        while (offset < total) {
            val end = minOf(offset + chunkSizeBytes, total)
            val chunk = bytes.copyOfRange(offset, end)
            val putReq = Request.Builder()
                .url(uploadUrl)
                .header("Content-Range", "bytes $offset-${end - 1}/$total")
                .put(chunk.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            httpClient.newCall(putReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code == 200 || resp.code == 201) {
                    val id = JSONObject(raw).optString("id", "")
                    if (id.isBlank()) throw CloudUploadException(500, "OneDrive chunked response missing item id")
                    return id
                }
                if (resp.code != 202) {
                    throw CloudUploadException(resp.code, "OneDrive chunk upload failed (${resp.code}): $raw")
                }
            }
            offset = end
        }
        throw CloudUploadException(500, "OneDrive chunked upload finished without item id")
    }

    companion object {
        const val DEFAULT_SIMPLE_LIMIT = 4 * 1024 * 1024
        const val DEFAULT_CHUNK_SIZE = 327_680 * 10 // 3.2 MiB (multiple of 320 KiB)

        private fun defaultUploadClient(): OkHttpClient = SharedHttp.client.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Official Google Photos two-step appendonly uploader (never uses readonly or delete).
 */
class GooglePhotosUploader(
    private val accessToken: String,
    private val apiBaseUrl: String = "https://photoslibrary.googleapis.com",
    private val httpClient: OkHttpClient = SharedHttp.client.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build(),
) {
    fun uploadPhoto(
        albumName: String,
        filename: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): String {
        val uploadReq = Request.Builder()
            .url("${apiBaseUrl.trimEnd('/')}/v1/uploads")
            .header("Authorization", "Bearer $accessToken")
            .header("X-Goog-Upload-Content-Type", mimeType)
            .header("X-Goog-Upload-Protocol", "raw")
            .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()

        val uploadToken = httpClient.newCall(uploadReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful || raw.isBlank()) {
                throw CloudUploadException(resp.code, "Google Photos upload bytes failed (${resp.code}): $raw")
            }
            raw
        }

        val createBody = JSONObject()
            .put(
                "newMediaItems",
                JSONArray().put(
                    JSONObject()
                        .put("description", albumName)
                        .put(
                            "simpleMediaItem",
                            JSONObject()
                                .put("fileName", filename)
                                .put("uploadToken", uploadToken),
                        ),
                ),
            )
            .toString()

        val createReq = Request.Builder()
            .url("${apiBaseUrl.trimEnd('/')}/v1/mediaItems:batchCreate")
            .header("Authorization", "Bearer $accessToken")
            .post(createBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(createReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CloudUploadException(resp.code, "Google Photos batchCreate failed (${resp.code}): $raw")
            }
            val results = JSONObject(raw).optJSONArray("newMediaItemResults")
            val first = results?.optJSONObject(0)
                ?: throw CloudUploadException(500, "Google Photos batchCreate returned empty results")
            val id = first.optJSONObject("mediaItem")?.optString("id", "").orEmpty()
            if (id.isBlank()) {
                val msg = first.optJSONObject("status")?.optString("message", "unknown error")
                throw CloudUploadException(500, "Google Photos media creation failed: $msg")
            }
            return id
        }
    }
}
