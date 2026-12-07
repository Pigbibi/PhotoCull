import "dart:io";
import "dart:typed_data";

import "package:photo_manager/photo_manager.dart";

import "../models/photo_models.dart";

abstract class PhotoSource {
  SourceType get sourceType;

  Future<List<LocalPhotoAsset>> scanRecentPhotos({
    required Duration since,
    required int maxItems,
  });

  Future<Uint8List?> readOriginalBytes(String assetId);

  /// Requests OS-confirmed move to Recently Deleted / Trash (never silent hard-delete).
  Future<List<String>> moveToSystemTrash(List<String> assetIds);
}

/// Native iOS PhotoKit / Android MediaStore adapter backed by photo_manager.
class PhotoManagerSource implements PhotoSource {
  PhotoManagerSource({bool? isIOS}) : _isIOS = isIOS;

  final bool? _isIOS;

  bool get _runningOnIOS => _isIOS ?? Platform.isIOS;

  @override
  SourceType get sourceType =>
      _runningOnIOS ? SourceType.iosPhotos : SourceType.androidMedia;

  @override
  Future<List<LocalPhotoAsset>> scanRecentPhotos({
    required Duration since,
    required int maxItems,
  }) async {
    final permission = await PhotoManager.requestPermissionExtend();
    if (!permission.hasAccess) {
      throw StateError("Photo library permission was not granted.");
    }

    final cutoff = DateTime.now().subtract(since);
    final albums = await PhotoManager.getAssetPathList(
      type: RequestType.image,
      onlyAll: true,
    );
    if (albums.isEmpty) return const <LocalPhotoAsset>[];

    final recentAlbum = albums.first;
    final collected = <LocalPhotoAsset>[];
    var page = 0;
    const pageSize = 100;

    while (collected.length < maxItems) {
      final batch = await recentAlbum.getAssetListPaged(page: page, size: pageSize);
      if (batch.isEmpty) break;

      var hitOlderThanCutoff = false;
      for (final entity in batch) {
        if (collected.length >= maxItems) break;
        final takenAt = entity.createDateTime;
        if (takenAt.isBefore(cutoff)) {
          hitOlderThanCutoff = true;
          continue;
        }
        final thumb = await entity.thumbnailDataWithSize(
          const ThumbnailSize(320, 320),
          quality: 85,
        );
        if (thumb == null || thumb.isEmpty) continue;

        final file = await entity.file;
        final sizeBytes = (file != null && await file.exists())
            ? await file.length()
            : thumb.length;
        collected.add(
          LocalPhotoAsset(
            assetId: entity.id,
            filename: entity.title ?? "${entity.id}.jpg",
            takenAt: takenAt,
            sizeBytes: sizeBytes,
            thumbnailBytes: thumb,
          ),
        );
      }

      if (hitOlderThanCutoff || batch.length < pageSize) break;
      page++;
    }

    return collected;
  }

  @override
  Future<Uint8List?> readOriginalBytes(String assetId) async {
    final entity = await AssetEntity.fromId(assetId);
    return entity?.originBytes;
  }

  @override
  Future<List<String>> moveToSystemTrash(List<String> assetIds) async {
    if (assetIds.isEmpty) return const <String>[];
    if (!_runningOnIOS) {
      // PhotoManager.editor.deleteWithIds performs a silent permanent delete on Android.
      // Refuse deletion until Android MediaStore.createTrashRequest is wired natively.
      throw UnsupportedError(
        "OS-confirmed Trash is only implemented for iOS PhotoKit; refusing silent hard-delete on Android.",
      );
    }
    return PhotoManager.editor.deleteWithIds(assetIds);
  }
}
