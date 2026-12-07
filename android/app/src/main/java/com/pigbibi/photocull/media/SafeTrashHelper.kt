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
        return buildTrashPayload(uris) { targets ->
            val pendingIntent = MediaStore.createTrashRequest(resolver, targets, true)
            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
        }
    }

    internal fun <T> buildTrashPayload(
        uris: List<Uri>,
        createRequest: (List<Uri>) -> T,
    ): T? {
        if (uris.isEmpty()) return null
        return createRequest(uris)
    }
}
