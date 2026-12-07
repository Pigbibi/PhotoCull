import "../models/photo_models.dart";
import "photo_source.dart";
import "target_uploader.dart";
import "worker_api_client.dart";

class MobileExecutionSummary {
  const MobileExecutionSummary({
    required this.processedClusters,
    required this.uploadedPhotos,
    required this.trashedPhotos,
    required this.failedPhotos,
    this.reportFailures = 0,
  });

  final int processedClusters;
  final int uploadedPhotos;
  final int trashedPhotos;
  final int failedPhotos;
  final int reportFailures;
}

/// Phase 3 pipeline: fetch device-scoped approved clusters -> upload kept originals
/// to target provider -> request OS-confirmed trash -> report results to Worker.
class MobileExecutionPipeline {
  const MobileExecutionPipeline({
    required this.source,
    required this.workerClient,
    required this.deviceId,
    this.uploaders = const <TargetProvider, TargetUploader>{},
  });

  final PhotoSource source;
  final WorkerApiClient workerClient;
  final String deviceId;
  final Map<TargetProvider, TargetUploader> uploaders;

  static String guessMimeType(String filename) {
    final lower = filename.toLowerCase();
    if (lower.endsWith(".png")) return "image/png";
    if (lower.endsWith(".webp")) return "image/webp";
    if (lower.endsWith(".heic") || lower.endsWith(".heif")) return "image/heic";
    return "image/jpeg";
  }

  Future<MobileExecutionSummary> executeApproved() async {
    final clusters = await workerClient.fetchApprovedClusters(
      sourceType: source.sourceType,
      deviceId: deviceId,
    );

    var uploadedCount = 0;
    var trashedCount = 0;
    var failedCount = 0;
    var reportFailures = 0;

    for (final cluster in clusters) {
      final outcomes = <PhotoExecutionOutcome>[];
      final keepTasks = <ApprovedPhotoTask>[];
      final trashTasks = <ApprovedPhotoTask>[];

      for (final photo in cluster.photos) {
        if (photo.effectiveAction == "trash") {
          trashTasks.add(photo);
        } else {
          keepTasks.add(photo);
        }
      }

      for (final photo in keepTasks) {
        if (cluster.targetProvider == TargetProvider.none) {
          outcomes.add(
            PhotoExecutionOutcome(
              photoId: photo.id,
              sourceStatus: "kept",
              targetStatus: "skipped",
            ),
          );
          continue;
        }

        final uploader = uploaders[cluster.targetProvider];
        if (uploader == null) {
          failedCount++;
          outcomes.add(
            PhotoExecutionOutcome(
              photoId: photo.id,
              sourceStatus: "kept",
              targetStatus: "failed",
              errorMessage: "No uploader configured for ${cluster.targetProvider.wireValue}",
            ),
          );
          continue;
        }

        try {
          final originalBytes = await source.readOriginalBytes(photo.sourceAssetId);
          if (originalBytes == null || originalBytes.isEmpty) {
            failedCount++;
            outcomes.add(
              PhotoExecutionOutcome(
                photoId: photo.id,
                sourceStatus: "kept",
                targetStatus: "failed",
                errorMessage: "Original asset bytes unavailable",
              ),
            );
            continue;
          }

          final remoteId = await uploader.uploadPhoto(
            albumName: cluster.albumName,
            filename: photo.filename,
            bytes: originalBytes,
            mimeType: guessMimeType(photo.filename),
          );
          uploadedCount++;
          outcomes.add(
            PhotoExecutionOutcome(
              photoId: photo.id,
              sourceStatus: "kept",
              targetStatus: "uploaded",
              targetItemId: remoteId,
            ),
          );
        } catch (err) {
          failedCount++;
          outcomes.add(
            PhotoExecutionOutcome(
              photoId: photo.id,
              sourceStatus: "kept",
              targetStatus: "failed",
              errorMessage: err.toString(),
            ),
          );
        }
      }

      if (trashTasks.isNotEmpty) {
        final requestedIds = trashTasks.map((p) => p.sourceAssetId).toList();
        var deletedIds = const <String>{};
        String? trashError;

        try {
          final deleted = await source.moveToSystemTrash(requestedIds);
          deletedIds = deleted.toSet();
        } catch (err) {
          trashError = err.toString();
        }

        for (final photo in trashTasks) {
          if (deletedIds.contains(photo.sourceAssetId)) {
            trashedCount++;
            outcomes.add(
              PhotoExecutionOutcome(
                photoId: photo.id,
                sourceStatus: "trashed",
                targetStatus: "skipped",
              ),
            );
          } else {
            failedCount++;
            outcomes.add(
              PhotoExecutionOutcome(
                photoId: photo.id,
                sourceStatus: "failed",
                targetStatus: "skipped",
                errorMessage: trashError ?? "Not moved to system trash",
              ),
            );
          }
        }
      }

      final hasFailure = outcomes.any(
        (o) => o.sourceStatus == "failed" || o.targetStatus == "failed",
      );
      try {
        await workerClient.reportClusterResult(
          clusterId: cluster.id,
          status: hasFailure ? "partial_failed" : "completed",
          results: outcomes,
        );
      } catch (_) {
        // Isolate reporting failures so remaining approved clusters still execute.
        reportFailures++;
      }
    }

    return MobileExecutionSummary(
      processedClusters: clusters.length,
      uploadedPhotos: uploadedCount,
      trashedPhotos: trashedCount,
      failedPhotos: failedCount,
      reportFailures: reportFailures,
    );
  }
}
