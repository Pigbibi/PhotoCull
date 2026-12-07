import "dart:typed_data";

import "package:crypto/crypto.dart";

import "../models/photo_models.dart";
import "dhash_clusterer.dart";
import "photo_source.dart";
import "worker_api_client.dart";

class MobileScanSummary {
  const MobileScanSummary({
    required this.scannedPhotos,
    required this.formedClusters,
    required this.submittedClusters,
    required this.submittedPhotos,
    this.skippedPhotos = 0,
    this.failedClusters = 0,
  });

  final int scannedPhotos;
  final int formedClusters;
  final int submittedClusters;
  final int submittedPhotos;
  final int skippedPhotos;
  final int failedClusters;
}

/// Phase 2 pipeline: scan local/iCloud library -> compute dHash & cluster -> upload stripped previews -> submit to Worker.
class MobileScanPipeline {
  const MobileScanPipeline({
    required this.source,
    required this.workerClient,
    required this.deviceId,
    this.clusterer = const DhashClusterer(),
  });

  final PhotoSource source;
  final WorkerApiClient workerClient;
  final String deviceId;
  final DhashClusterer clusterer;

  Future<MobileScanSummary> scanAndSubmit({
    required TargetProvider targetProvider,
    Duration since = const Duration(days: 14),
    int maxItems = 120,
    int maxClusters = 10,
    String defaultAlbumName = "Mobile Picks",
  }) async {
    final rawAssets = await source.scanRecentPhotos(since: since, maxItems: maxItems);
    final hashedAssets = <LocalPhotoAsset>[];
    var skippedPhotos = 0;

    for (final asset in rawAssets) {
      try {
        final dhash = DhashClusterer.computeDhash(asset.thumbnailBytes);
        hashedAssets.add(asset.copyWith(dhash: dhash));
      } on FormatException {
        skippedPhotos++;
      }
    }

    final clusters = clusterer.clusterPhotos(hashedAssets);
    final capped = clusters.take(maxClusters).toList();
    var submittedClusters = 0;
    var submittedPhotos = 0;
    var failedClusters = 0;

    for (final group in capped) {
      final clusterSeed =
          "${source.sourceType.wireValue}:$deviceId:${group.map((e) => e.assetId).join(",")}";
      final clusterId =
          "mob-${sha256.convert(clusterSeed.codeUnits).toString().substring(0, 16)}";
      final items = <PhotoSubmissionItem>[];

      try {
        for (var i = 0; i < group.length; i++) {
          final asset = group[i];
          final photoId =
              "p-${sha256.convert(asset.assetId.codeUnits).toString().substring(0, 12)}";
          final previewKey = "$clusterId/$photoId.jpg";

          // Prefer original bytes for accurate sha256 and high-res review preview;
          // fall back to JPEG thumbnail when original bytes are unavailable or
          // encoded in a format (e.g. HEIC) that the pure-Dart decoder cannot decode.
          final originalBytes = await source.readOriginalBytes(asset.assetId);
          final String digest;
          final Uint8List previewBytes;
          if (originalBytes != null && originalBytes.isNotEmpty) {
            digest = sha256.convert(originalBytes).toString();
            Uint8List rendered;
            try {
              rendered = DhashClusterer.buildStrippedPreview(originalBytes);
            } on FormatException {
              rendered = DhashClusterer.buildStrippedPreview(asset.thumbnailBytes);
            }
            previewBytes = rendered;
          } else {
            digest = sha256.convert(asset.thumbnailBytes).toString();
            previewBytes = DhashClusterer.buildStrippedPreview(asset.thumbnailBytes);
          }
          await workerClient.uploadPreview(previewKey, previewBytes);

          // Safe default: keep every frame until AI scoring or human review marks rejects.
          items.add(
            PhotoSubmissionItem(
              id: photoId,
              sourceAssetId: asset.assetId,
              filename: asset.filename,
              sizeBytes: asset.sizeBytes,
              sha256: digest,
              takenAt: asset.takenAt,
              previewKey: previewKey,
              recommendedAction: "keep",
              sortOrder: i,
            ),
          );
        }

        final submission = PhotoClusterSubmission(
          id: clusterId,
          title: "Burst (${group.length} shots)",
          albumName: defaultAlbumName,
          capturedAt: group.first.takenAt,
          sourceType: source.sourceType,
          sourceDeviceId: deviceId,
          targetProvider: targetProvider,
          photos: items,
        );

        final response = await workerClient.submitCluster(submission);
        if (response["skipped"] != true) {
          submittedClusters++;
          submittedPhotos += items.length;
        }
      } catch (_) {
        failedClusters++;
      }
    }

    return MobileScanSummary(
      scannedPhotos: rawAssets.length,
      formedClusters: clusters.length,
      submittedClusters: submittedClusters,
      submittedPhotos: submittedPhotos,
      skippedPhotos: skippedPhotos,
      failedClusters: failedClusters,
    );
  }
}
