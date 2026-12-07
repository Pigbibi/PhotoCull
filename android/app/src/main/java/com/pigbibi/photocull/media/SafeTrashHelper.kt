package com.pigbibi.photocull.media

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest

/**
 * Android 11+ (API 30+) OS-confirmed safe trash helper.
 * Always moves photos to the system Trash via MediaStore.createTrashRequest — never silent hard-delete.
 */
object SafeTrashHelper {
    fun buildTrashIntentRequest(resolver: ContentResolver, uris: List<Uri>): IntentSenderRequest? {
        if (uris.isEmpty()) return null
        val pendingIntent = MediaStore.createTrashRequest(resolver, uris, true)
        return IntentSenderRequest.Builder(pendingIntent.intentSender).build()
    }
}
