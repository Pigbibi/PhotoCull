import "dart:typed_data";

enum SourceType {
  iosPhotos("ios_photos"),
  androidMedia("android_media"),
  onedrive("onedrive");

  const SourceType(this.wireValue);
  final String wireValue;

  static SourceType fromWire(String value) {
    return SourceType.values.firstWhere(
      (e) => e.wireValue == value,
      orElse: () => SourceType.onedrive,
    );
  }
}

enum TargetProvider {
  onedrive("onedrive"),
  gphotos("gphotos"),
  none("none");

  const TargetProvider(this.wireValue);
  final String wireValue;

  static TargetProvider fromWire(String value) {
    return TargetProvider.values.firstWhere(
      (e) => e.wireValue == value,
      orElse: () => TargetProvider.gphotos,
    );
  }
}

class LocalPhotoAsset {
  const LocalPhotoAsset({
    required this.assetId,
    required this.filename,
    required this.takenAt,
    required this.sizeBytes,
    required this.thumbnailBytes,
    this.sha256 = "",
    this.dhash = 0,
  });

  final String assetId;
  final String filename;
  final DateTime takenAt;
  final int sizeBytes;
  final Uint8List thumbnailBytes;
  final String sha256;
  final int dhash;

  LocalPhotoAsset copyWith({
    String? sha256,
    int? dhash,
  }) {
    return LocalPhotoAsset(
      assetId: assetId,
      filename: filename,
      takenAt: takenAt,
      sizeBytes: sizeBytes,
      thumbnailBytes: thumbnailBytes,
      sha256: sha256 ?? this.sha256,
      dhash: dhash ?? this.dhash,
    );
  }
}

class PhotoClusterSubmission {
  const PhotoClusterSubmission({
    required this.id,
    required this.title,
    required this.albumName,
    required this.capturedAt,
    required this.sourceType,
    required this.sourceDeviceId,
    required this.targetProvider,
    required this.photos,
  });

  final String id;
  final String title;
  final String albumName;
  final DateTime capturedAt;
  final SourceType sourceType;
  final String sourceDeviceId;
  final TargetProvider targetProvider;
  final List<PhotoSubmissionItem> photos;

  Map<String, Object?> toJson() => {
        "id": id,
        "title": title,
        "album_name": albumName,
        "captured_at": capturedAt.toUtc().toIso8601String(),
        "source_type": sourceType.wireValue,
        "source_device_id": sourceDeviceId,
        "target_provider": targetProvider.wireValue,
        "photos": photos.map((p) => p.toJson()).toList(),
      };
}

class PhotoSubmissionItem {
  const PhotoSubmissionItem({
    required this.id,
    required this.sourceAssetId,
    required this.filename,
    required this.sizeBytes,
    required this.sha256,
    required this.takenAt,
    required this.previewKey,
    this.recommendedAction = "keep",
    this.aiScore = 0,
    this.aiReason = "",
    this.sortOrder = 0,
  });

  final String id;
  final String sourceAssetId;
  final String filename;
  final int sizeBytes;
  final String sha256;
  final DateTime takenAt;
  final String previewKey;
  final String recommendedAction;
  final double aiScore;
  final String aiReason;
  final int sortOrder;

  Map<String, Object?> toJson() => {
        "id": id,
        "source_asset_id": sourceAssetId,
        "filename": filename,
        "size_bytes": sizeBytes,
        "sha256": sha256,
        "taken_at": takenAt.toUtc().toIso8601String(),
        "preview_key": previewKey,
        "recommended_action": recommendedAction == "trash" ? "trash" : "keep",
        "ai_score": aiScore,
        "ai_reason": aiReason,
        "sort_order": sortOrder,
      };
}

class ApprovedPhotoTask {
  const ApprovedPhotoTask({
    required this.id,
    required this.sourceAssetId,
    required this.filename,
    required this.effectiveAction,
  });

  final String id;
  final String sourceAssetId;
  final String filename;
  final String effectiveAction;

  factory ApprovedPhotoTask.fromJson(Map<String, Object?> json) {
    final rawAction = (json["effective_action"] ?? json["user_action"] ?? json["recommended_action"] ?? "keep").toString();
    return ApprovedPhotoTask(
      id: (json["id"] ?? "").toString(),
      sourceAssetId: (json["source_asset_id"] ?? json["onedrive_item_id"] ?? "").toString(),
      filename: (json["filename"] ?? "").toString(),
      effectiveAction: rawAction == "trash" ? "trash" : "keep",
    );
  }
}

class ApprovedClusterTask {
  const ApprovedClusterTask({
    required this.id,
    required this.albumName,
    required this.sourceType,
    required this.sourceDeviceId,
    required this.targetProvider,
    required this.photos,
  });

  final String id;
  final String albumName;
  final SourceType sourceType;
  final String sourceDeviceId;
  final TargetProvider targetProvider;
  final List<ApprovedPhotoTask> photos;

  factory ApprovedClusterTask.fromJson(Map<String, Object?> json) {
    final rawPhotos = (json["photos"] as List<Object?>? ?? const <Object?>[]);
    return ApprovedClusterTask(
      id: (json["id"] ?? "").toString(),
      albumName: (json["album_name"] ?? "").toString(),
      sourceType: SourceType.fromWire((json["source_type"] ?? "onedrive").toString()),
      sourceDeviceId: (json["source_device_id"] ?? "").toString(),
      targetProvider: TargetProvider.fromWire((json["target_provider"] ?? "gphotos").toString()),
      photos: rawPhotos
          .whereType<Map<String, Object?>>()
          .map(ApprovedPhotoTask.fromJson)
          .toList(),
    );
  }
}

class PhotoExecutionOutcome {
  const PhotoExecutionOutcome({
    required this.photoId,
    required this.sourceStatus,
    required this.targetStatus,
    this.targetItemId,
    this.errorMessage,
  });

  final String photoId;
  final String sourceStatus;
  final String targetStatus;
  final String? targetItemId;
  final String? errorMessage;

  Map<String, Object?> toJson() => {
        "photo_id": photoId,
        "source_status": sourceStatus,
        "target_status": targetStatus,
        if (targetItemId != null) "target_item_id": targetItemId,
        if (errorMessage != null) "error_message": errorMessage,
      };
}
