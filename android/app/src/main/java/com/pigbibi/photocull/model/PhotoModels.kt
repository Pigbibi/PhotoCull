package com.pigbibi.photocull.model

enum class CullAction(val wire: String) {
    KEEP("keep"),
    TRASH("trash");

    companion object {
        fun fromWire(value: String?): CullAction =
            if (value?.trim()?.lowercase() == "trash") TRASH else KEEP
    }
}

enum class SyncTarget(val wire: String, val label: String) {
    BOTH("both", "OneDrive + Google Photos"),
    ONEDRIVE("onedrive", "仅 OneDrive"),
    GPHOTOS("gphotos", "仅 Google Photos"),
    NONE("none", "仅本机清理");

    companion object {
        fun fromWire(value: String?): SyncTarget =
            entries.firstOrNull { it.wire == value?.trim()?.lowercase() } ?: BOTH
    }
}

data class LocalPhoto(
    val mediaId: Long,
    val contentUri: String,
    val displayName: String,
    val takenAtMs: Long,
    val sizeBytes: Long,
    val mimeType: String,
    val dhash: Long = 0L,
    val colorHist: FloatArray = FloatArray(0),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LocalPhoto) return false
        return mediaId == other.mediaId &&
            contentUri == other.contentUri &&
            displayName == other.displayName &&
            takenAtMs == other.takenAtMs &&
            sizeBytes == other.sizeBytes &&
            mimeType == other.mimeType &&
            dhash == other.dhash &&
            colorHist.contentEquals(other.colorHist)
    }

    override fun hashCode(): Int {
        var result = mediaId.hashCode()
        result = 31 * result + contentUri.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + takenAtMs.hashCode()
        result = 31 * result + sizeBytes.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + dhash.hashCode()
        result = 31 * result + colorHist.contentHashCode()
        return result
    }
}

data class AiPick(
    val index: Int,
    val action: CullAction,
    val score: Double,
    val reason: String,
)

data class AiCullResult(
    val suggestedAlbum: String,
    val picks: List<AiPick>,
)

data class ReviewFrame(
    val mediaId: Long,
    val contentUri: String,
    val displayName: String,
    val sizeBytes: Long,
    val takenAtMs: Long,
    val aiAction: CullAction,
    val aiScore: Double,
    val aiReason: String,
    val userAction: CullAction?,
) {
    val effectiveAction: CullAction
        get() = userAction ?: aiAction
}

data class PendingBurstCluster(
    val clusterId: String,
    val title: String,
    val albumName: String,
    val capturedAtMs: Long,
    val frames: List<ReviewFrame>,
)

data class PendingUploadItem(
    val mediaId: Long,
    val contentUri: String,
    val displayName: String,
    val mimeType: String,
    val albumName: String,
    val oneDriveItemId: String?,
    val gphotosMediaId: String?,
)

data class LedgerStats(
    val pendingClusters: Int,
    val pendingUploads: Int,
    val syncedOneDrive: Int,
    val syncedGPhotos: Int,
    val trashedCount: Int,
)

enum class MomentsStyle(val wire: String, val label: String) {
    CASUAL("casual", "松弛日常"),
    POETIC("poetic", "文艺电影感"),
    WITTY("witty", "幽默俏皮"),
    MINIMAL("minimal", "极简短句");

    companion object {
        fun fromWire(value: String?): MomentsStyle =
            entries.firstOrNull { it.wire == value?.trim()?.lowercase() } ?: CASUAL
    }
}

enum class MomentsLanguage(val wire: String, val label: String) {
    ZH("zh", "简体中文"),
    ZH_TW("zh-tw", "繁體中文"),
    EN("en", "English"),
    JA("ja", "日本語"),
    BILINGUAL("bilingual", "中英双语");

    companion object {
        fun fromWire(value: String?): MomentsLanguage =
            entries.firstOrNull { it.wire == value?.trim()?.lowercase() } ?: ZH
    }
}

data class MomentsResult(
    val selectedIndices: List<Int>,
    val bestIndex: Int?,
    val photoReasons: Map<Int, String> = emptyMap(),
    val captions: List<String>,
    val layoutTip: String,
    val language: MomentsLanguage = MomentsLanguage.ZH,
    val isFallback: Boolean = false,
)
