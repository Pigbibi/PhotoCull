package com.pigbibi.photocull.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.pigbibi.photocull.model.AiCullResult
import com.pigbibi.photocull.model.CullAction
import com.pigbibi.photocull.model.LedgerStats
import com.pigbibi.photocull.model.LocalPhoto
import com.pigbibi.photocull.model.PendingBurstCluster
import com.pigbibi.photocull.model.PendingUploadItem
import com.pigbibi.photocull.model.ReviewFrame
import com.pigbibi.photocull.model.SyncTarget

/**
 * Local SQLite ledger ensuring every photo on the phone is scanned once, bursts await
 * human review, singletons never miss cloud backup, and cloud uploads stay strictly idempotent.
 */
class SyncLedgerDb(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE clusters (
                cluster_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                album_name TEXT NOT NULL,
                captured_at_ms INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'pending_review',
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE photos (
                media_id INTEGER PRIMARY KEY,
                content_uri TEXT NOT NULL,
                display_name TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                taken_at_ms INTEGER NOT NULL,
                cluster_id TEXT,
                album_name TEXT NOT NULL DEFAULT '旅拍精选',
                ai_action TEXT NOT NULL DEFAULT 'keep',
                ai_score REAL NOT NULL DEFAULT 50,
                ai_reason TEXT NOT NULL DEFAULT '',
                user_action TEXT,
                ready_for_sync INTEGER NOT NULL DEFAULT 0,
                onedrive_item_id TEXT,
                gphotos_media_id TEXT,
                trashed INTEGER NOT NULL DEFAULT 0,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_photos_cluster ON photos(cluster_id)")
        db.execSQL("CREATE INDEX idx_photos_sync ON photos(ready_for_sync, trashed)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial schema version 1
    }

    fun getKnownMediaIds(): Set<Long> {
        val ids = HashSet<Long>()
        readableDatabase.rawQuery("SELECT media_id FROM photos", null).use { c ->
            while (c.moveToNext()) {
                ids.add(c.getLong(0))
            }
        }
        return ids
    }

    fun recordSingletonPhoto(photo: LocalPhoto, albumName: String, autoSync: Boolean) {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("media_id", photo.mediaId)
            put("content_uri", photo.contentUri)
            put("display_name", photo.displayName)
            put("mime_type", photo.mimeType)
            put("size_bytes", photo.sizeBytes)
            put("taken_at_ms", photo.takenAtMs)
            putNull("cluster_id")
            put("album_name", albumName)
            put("ai_action", CullAction.KEEP.wire)
            put("ai_score", 90.0)
            put("ai_reason", "独立单张")
            put("user_action", CullAction.KEEP.wire)
            put("ready_for_sync", if (autoSync) 1 else 0)
            put("trashed", 0)
            put("updated_at_ms", now)
        }
        writableDatabase.insertWithOnConflict("photos", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun recordPendingBurstCluster(
        clusterId: String,
        title: String,
        frames: List<LocalPhoto>,
        aiResult: AiCullResult,
    ) {
        if (frames.isEmpty()) return
        val now = System.currentTimeMillis()
        val picksByIdx = aiResult.picks.associateBy { it.index }

        val db = writableDatabase
        db.beginTransaction()
        try {
            val clusterCv = ContentValues().apply {
                put("cluster_id", clusterId)
                put("title", title)
                put("album_name", aiResult.suggestedAlbum)
                put("captured_at_ms", frames.first().takenAtMs)
                put("status", "pending_review")
                put("updated_at_ms", now)
            }
            db.insertWithOnConflict("clusters", null, clusterCv, SQLiteDatabase.CONFLICT_REPLACE)

            frames.forEachIndexed { idx, photo ->
                val pick = picksByIdx[idx + 1]
                val cv = ContentValues().apply {
                    put("media_id", photo.mediaId)
                    put("content_uri", photo.contentUri)
                    put("display_name", photo.displayName)
                    put("mime_type", photo.mimeType)
                    put("size_bytes", photo.sizeBytes)
                    put("taken_at_ms", photo.takenAtMs)
                    put("cluster_id", clusterId)
                    put("album_name", aiResult.suggestedAlbum)
                    put("ai_action", (pick?.action ?: CullAction.KEEP).wire)
                    put("ai_score", pick?.score ?: 50.0)
                    put("ai_reason", pick?.reason ?: "默认保留")
                    putNull("user_action")
                    put("ready_for_sync", 0)
                    put("trashed", 0)
                    put("updated_at_ms", now)
                }
                db.insertWithOnConflict("photos", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun listPendingClusters(): List<PendingBurstCluster> {
        val db = readableDatabase
        val result = mutableListOf<PendingBurstCluster>()
        db.rawQuery(
            "SELECT cluster_id, title, album_name, captured_at_ms FROM clusters WHERE status = 'pending_review' ORDER BY captured_at_ms DESC",
            null,
        ).use { cc ->
            while (cc.moveToNext()) {
                val cid = cc.getString(0)
                val title = cc.getString(1)
                val album = cc.getString(2)
                val capturedAt = cc.getLong(3)
                val frames = mutableListOf<ReviewFrame>()
                db.rawQuery(
                    """
                    SELECT media_id, content_uri, display_name, size_bytes, taken_at_ms,
                           ai_action, ai_score, ai_reason, user_action
                    FROM photos
                    WHERE cluster_id = ?
                    ORDER BY taken_at_ms ASC, display_name ASC
                    """.trimIndent(),
                    arrayOf(cid),
                ).use { pc ->
                    while (pc.moveToNext()) {
                        frames.add(
                            ReviewFrame(
                                mediaId = pc.getLong(0),
                                contentUri = pc.getString(1),
                                displayName = pc.getString(2),
                                sizeBytes = pc.getLong(3),
                                takenAtMs = pc.getLong(4),
                                aiAction = CullAction.fromWire(pc.getString(5)),
                                aiScore = pc.getDouble(6),
                                aiReason = pc.getString(7),
                                userAction = pc.getString(8)?.let { CullAction.fromWire(it) },
                            ),
                        )
                    }
                }
                if (frames.isNotEmpty()) {
                    result.add(PendingBurstCluster(cid, title, album, capturedAt, frames))
                }
            }
        }
        return result
    }

    fun confirmClusterDecisions(
        clusterId: String,
        albumName: String,
        decisions: Map<Long, CullAction>,
        trashedMediaIds: Set<Long>,
    ) {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cCv = ContentValues().apply {
                put("album_name", albumName.ifBlank { "旅拍精选" })
                put("status", "confirmed")
                put("updated_at_ms", now)
            }
            db.update("clusters", cCv, "cluster_id = ?", arrayOf(clusterId))

            for ((mediaId, action) in decisions) {
                val wasTrashed = action == CullAction.TRASH && mediaId in trashedMediaIds
                val pCv = ContentValues().apply {
                    put("album_name", albumName.ifBlank { "旅拍精选" })
                    put("user_action", action.wire)
                    put("ready_for_sync", if (action == CullAction.KEEP) 1 else 0)
                    put("trashed", if (wasTrashed) 1 else 0)
                    put("updated_at_ms", now)
                }
                db.update("photos", pCv, "media_id = ?", arrayOf(mediaId.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun listPendingUploads(target: SyncTarget, limit: Int = 40): List<PendingUploadItem> {
        if (target == SyncTarget.NONE) return emptyList()
        val needClause = when (target) {
            SyncTarget.BOTH -> "(onedrive_item_id IS NULL OR gphotos_media_id IS NULL)"
            SyncTarget.ONEDRIVE -> "onedrive_item_id IS NULL"
            SyncTarget.GPHOTOS -> "gphotos_media_id IS NULL"
            SyncTarget.NONE -> return emptyList()
        }
        val items = mutableListOf<PendingUploadItem>()
        readableDatabase.rawQuery(
            """
            SELECT media_id, content_uri, display_name, mime_type, album_name, onedrive_item_id, gphotos_media_id
            FROM photos
            WHERE ready_for_sync = 1 AND trashed = 0 AND $needClause
            ORDER BY taken_at_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                items.add(
                    PendingUploadItem(
                        mediaId = c.getLong(0),
                        contentUri = c.getString(1),
                        displayName = c.getString(2),
                        mimeType = c.getString(3),
                        albumName = c.getString(4),
                        oneDriveItemId = c.getString(5),
                        gphotosMediaId = c.getString(6),
                    ),
                )
            }
        }
        return items
    }

    fun markOneDriveUploaded(mediaId: Long, remoteId: String) {
        val cv = ContentValues().apply {
            put("onedrive_item_id", remoteId)
            put("updated_at_ms", System.currentTimeMillis())
        }
        writableDatabase.update("photos", cv, "media_id = ?", arrayOf(mediaId.toString()))
    }

    fun markGPhotosUploaded(mediaId: Long, remoteId: String) {
        val cv = ContentValues().apply {
            put("gphotos_media_id", remoteId)
            put("updated_at_ms", System.currentTimeMillis())
        }
        writableDatabase.update("photos", cv, "media_id = ?", arrayOf(mediaId.toString()))
    }

    fun listRecentKeptPhotos(
        sinceDays: Int,
        limit: Int = 24,
        nowMs: Long = System.currentTimeMillis(),
    ): List<LocalPhoto> {
        val cutoffMs = nowMs - sinceDays.coerceAtLeast(1) * 24L * 3600L * 1000L
        val items = mutableListOf<LocalPhoto>()
        readableDatabase.rawQuery(
            """
            SELECT media_id, content_uri, display_name, taken_at_ms, size_bytes, mime_type
            FROM photos
            WHERE trashed = 0
              AND taken_at_ms >= ?
              AND (user_action = 'keep' OR (user_action IS NULL AND ai_action = 'keep'))
            ORDER BY taken_at_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(cutoffMs.toString(), limit.coerceIn(1, 200).toString()),
        ).use { c ->
            while (c.moveToNext()) {
                items.add(
                    LocalPhoto(
                        mediaId = c.getLong(0),
                        contentUri = c.getString(1),
                        displayName = c.getString(2),
                        takenAtMs = c.getLong(3),
                        sizeBytes = c.getLong(4),
                        mimeType = c.getString(5),
                    ),
                )
            }
        }
        return items
    }

    fun readRecentAiScores(sinceDays: Int, nowMs: Long = System.currentTimeMillis()): Map<Long, Double> {
        val cutoffMs = nowMs - sinceDays.coerceAtLeast(1) * 24L * 3600L * 1000L
        val scores = HashMap<Long, Double>()
        readableDatabase.rawQuery(
            "SELECT media_id, ai_score FROM photos WHERE trashed = 0 AND taken_at_ms >= ?",
            arrayOf(cutoffMs.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                scores[c.getLong(0)] = c.getDouble(1)
            }
        }
        return scores
    }

    fun readStats(target: SyncTarget): LedgerStats {
        val db = readableDatabase
        fun queryCount(sql: String): Int =
            db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

        val pendingClusters = queryCount("SELECT COUNT(*) FROM clusters WHERE status = 'pending_review'")
        val pendingUploads = listPendingUploads(target, limit = 1000).size
        val syncedOd = queryCount("SELECT COUNT(*) FROM photos WHERE onedrive_item_id IS NOT NULL")
        val syncedGp = queryCount("SELECT COUNT(*) FROM photos WHERE gphotos_media_id IS NOT NULL")
        val trashed = queryCount("SELECT COUNT(*) FROM photos WHERE trashed = 1")
        return LedgerStats(pendingClusters, pendingUploads, syncedOd, syncedGp, trashed)
    }

    companion object {
        private const val DB_NAME = "photocull_ledger.db"
        private const val DB_VERSION = 1
    }
}
