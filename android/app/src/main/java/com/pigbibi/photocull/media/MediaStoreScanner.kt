package com.pigbibi.photocull.media

import android.content.ContentResolver
import android.content.ContentUris
import android.provider.MediaStore
import com.pigbibi.photocull.model.LocalPhoto

/**
 * Queries non-trashed images from Android MediaStore within a rolling capture window.
 */
object MediaStoreScanner {
    fun scanRecentImages(
        resolver: ContentResolver,
        sinceDays: Int,
        knownMediaIds: Set<Long>,
        maxItems: Int = 80,
        nowMs: Long = System.currentTimeMillis(),
    ): List<LocalPhoto> {
        val cutoffMs = nowMs - sinceDays.coerceAtLeast(1) * 24L * 3600L * 1000L
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.MIME_TYPE,
        )
        val selection = "${MediaStore.MediaColumns.IS_TRASHED} = 0 AND ${MediaStore.Images.Media.SIZE} > 0"
        val sortOrder = "${MediaStore.Images.Media.DATE_TAKEN} DESC, ${MediaStore.Images.Media.DATE_ADDED} DESC"

        val results = mutableListOf<LocalPhoto>()
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            sortOrder,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val takenIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val addedIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)

            while (cursor.moveToNext() && results.size < maxItems) {
                val id = cursor.getLong(idIdx)
                if (id in knownMediaIds) continue
                val takenMs = cursor.getLong(takenIdx).takeIf { it > 0L }
                    ?: (cursor.getLong(addedIdx) * 1000L)
                if (takenMs < cutoffMs) {
                    continue
                }
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                val name = cursor.getString(nameIdx) ?: "IMG_$id.jpg"
                val size = cursor.getLong(sizeIdx)
                val mime = cursor.getString(mimeIdx) ?: "image/jpeg"
                results.add(
                    LocalPhoto(
                        mediaId = id,
                        contentUri = uri.toString(),
                        displayName = name,
                        takenAtMs = takenMs,
                        sizeBytes = size,
                        mimeType = mime,
                    ),
                )
            }
        }
        return results
    }
}
