import "dart:convert";
import "dart:typed_data";

import "package:flutter_test/flutter_test.dart";
import "package:http/http.dart" as http;
import "package:http/testing.dart";
import "package:photocull_mobile/models/photo_models.dart";
import "package:photocull_mobile/services/execution_pipeline.dart";
import "package:photocull_mobile/services/photo_source.dart";
import "package:photocull_mobile/services/target_uploader.dart";
import "package:photocull_mobile/services/worker_api_client.dart";

class _FakeSource implements PhotoSource {
  _FakeSource({
    required this.originals,
    required this.trashedIds,
  });

  final Map<String, Uint8List> originals;
  final List<String> trashedIds;
  final List<List<String>> trashBatches = <List<String>>[];

  @override
  SourceType get sourceType => SourceType.iosPhotos;

  @override
  Future<List<LocalPhotoAsset>> scanRecentPhotos({
    required Duration since,
    required int maxItems,
  }) async =>
      const <LocalPhotoAsset>[];

  @override
  Future<Uint8List?> readOriginalBytes(String assetId) async => originals[assetId];

  @override
  Future<List<String>> moveToSystemTrash(List<String> assetIds) async {
    trashBatches.add(assetIds);
    return assetIds.where(trashedIds.contains).toList();
  }
}

class _FakeUploader implements TargetUploader {
  @override
  TargetProvider get provider => TargetProvider.onedrive;

  @override
  Future<String> uploadPhoto({
    required String albumName,
    required String filename,
    required Uint8List bytes,
    String mimeType = "image/jpeg",
  }) async =>
      "remote-$filename";
}

void main() {
  test("MobileExecutionPipeline uploads keepers, batches OS trash, and reports completed", () async {
    Map<String, Object?>? reportedPayload;
    final mockClient = MockClient((request) async {
      if (request.url.path == "/api/processor/approved") {
        return http.Response(
          jsonEncode({
            "clusters": [
              {
                "id": "mob-c1",
                "album_name": "Trip",
                "source_type": "ios_photos",
                "source_device_id": "iphone-1",
                "target_provider": "onedrive",
                "photos": [
                  {
                    "id": "p1",
                    "source_asset_id": "ASSET-KEEP",
                    "filename": "IMG_1.HEIC",
                    "effective_action": "keep",
                  },
                  {
                    "id": "p2",
                    "source_asset_id": "ASSET-TRASH",
                    "filename": "IMG_2.HEIC",
                    "effective_action": "trash",
                  },
                ],
              },
            ],
          }),
          200,
        );
      }
      if (request.url.path == "/api/processor/clusters/mob-c1/result") {
        reportedPayload = jsonDecode(request.body) as Map<String, Object?>;
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      return http.Response("not found", 404);
    });

    final source = _FakeSource(
      originals: {"ASSET-KEEP": Uint8List.fromList([1, 2, 3])},
      trashedIds: ["ASSET-TRASH"],
    );
    final pipeline = MobileExecutionPipeline(
      source: source,
      workerClient: WorkerApiClient(
        baseUrl: "https://photocull.example",
        processorToken: "tok",
        httpClient: mockClient,
      ),
      deviceId: "iphone-1",
      uploaders: {TargetProvider.onedrive: _FakeUploader()},
    );

    final summary = await pipeline.executeApproved();
    expect(summary.processedClusters, 1);
    expect(summary.uploadedPhotos, 1);
    expect(summary.trashedPhotos, 1);
    expect(summary.failedPhotos, 0);
    expect(source.trashBatches, [
      ["ASSET-TRASH"],
    ]);
    expect(reportedPayload, isNotNull);
    expect(reportedPayload!["status"], "completed");
  });

  test("MobileExecutionPipeline marks partial_failed when user declines OS trash prompt", () async {
    Map<String, Object?>? reportedPayload;
    final mockClient = MockClient((request) async {
      if (request.url.path == "/api/processor/approved") {
        return http.Response(
          jsonEncode({
            "clusters": [
              {
                "id": "mob-c2",
                "album_name": "Local",
                "source_type": "ios_photos",
                "source_device_id": "iphone-1",
                "target_provider": "none",
                "photos": [
                  {
                    "id": "p1",
                    "source_asset_id": "ASSET-1",
                    "filename": "IMG_1.HEIC",
                    "effective_action": "keep",
                  },
                  {
                    "id": "p2",
                    "source_asset_id": "ASSET-2",
                    "filename": "IMG_2.HEIC",
                    "effective_action": "trash",
                  },
                ],
              },
            ],
          }),
          200,
        );
      }
      if (request.url.path == "/api/processor/clusters/mob-c2/result") {
        reportedPayload = jsonDecode(request.body) as Map<String, Object?>;
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      return http.Response("not found", 404);
    });

    final source = _FakeSource(originals: const {}, trashedIds: const []);
    final pipeline = MobileExecutionPipeline(
      source: source,
      workerClient: WorkerApiClient(
        baseUrl: "https://photocull.example",
        processorToken: "tok",
        httpClient: mockClient,
      ),
      deviceId: "iphone-1",
    );

    final summary = await pipeline.executeApproved();
    expect(summary.uploadedPhotos, 0);
    expect(summary.trashedPhotos, 0);
    expect(summary.failedPhotos, 1);
    expect(reportedPayload!["status"], "partial_failed");
  });
}
