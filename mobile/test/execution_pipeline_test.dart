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

class _FakeExecSource implements PhotoSource {
  _FakeExecSource({
    required this.originals,
    required this.trashResult,
  });

  final Map<String, Uint8List> originals;
  final List<String> trashResult;
  final List<List<String>> trashCalls = <List<String>>[];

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
    trashCalls.add(assetIds);
    return trashResult;
  }
}

class _FakeUploader implements TargetUploader {
  _FakeUploader(this.provider);

  @override
  final TargetProvider provider;
  final List<String> uploadedFiles = <String>[];

  @override
  Future<String> uploadPhoto({
    required String albumName,
    required String filename,
    required Uint8List bytes,
    String mimeType = "image/jpeg",
  }) async {
    uploadedFiles.add("$albumName/$filename");
    return "remote-${uploadedFiles.length}";
  }

  @override
  void close() {}
}

void main() {
  test("MobileExecutionPipeline uploads keeps, trashes rejects, and reports completed", () async {
    Map<String, Object?>? reported;
    final mockWorker = MockClient((request) async {
      if (request.url.path == "/api/processor/approved") {
        return http.Response(
          jsonEncode({
            "clusters": [
              {
                "id": "mob-c1",
                "album_name": "Kyoto",
                "source_type": "ios_photos",
                "source_device_id": "iphone-1",
                "target_provider": "onedrive",
                "photos": [
                  {
                    "id": "p1",
                    "source_asset_id": "PH-1",
                    "filename": "IMG_1.HEIC",
                    "effective_action": "keep",
                  },
                  {
                    "id": "p2",
                    "source_asset_id": "PH-2",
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
        reported = jsonDecode(request.body) as Map<String, Object?>;
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      return http.Response("not found", 404);
    });

    final source = _FakeExecSource(
      originals: {"PH-1": Uint8List.fromList([1, 2, 3])},
      trashResult: ["PH-2"],
    );
    final uploader = _FakeUploader(TargetProvider.onedrive);
    final pipeline = MobileExecutionPipeline(
      source: source,
      workerClient: WorkerApiClient(
        baseUrl: "https://photocull.example",
        processorToken: "tok",
        httpClient: mockWorker,
      ),
      deviceId: "iphone-1",
      uploaders: {TargetProvider.onedrive: uploader},
    );

    final summary = await pipeline.executeApproved();
    expect(summary.processedClusters, 1);
    expect(summary.uploadedPhotos, 1);
    expect(summary.trashedPhotos, 1);
    expect(summary.failedPhotos, 0);
    expect(summary.reportFailures, 0);
    expect(uploader.uploadedFiles, ["Kyoto/IMG_1.HEIC"]);
    expect(source.trashCalls, [
      ["PH-2"],
    ]);
    expect(reported!["status"], "completed");
  });

  test("MobileExecutionPipeline isolates reportClusterResult failure across clusters", () async {
    var reportAttempts = 0;
    final mockWorker = MockClient((request) async {
      if (request.url.path == "/api/processor/approved") {
        return http.Response(
          jsonEncode({
            "clusters": [
              {
                "id": "mob-c1",
                "album_name": "A",
                "source_type": "ios_photos",
                "source_device_id": "iphone-1",
                "target_provider": "none",
                "photos": [
                  {
                    "id": "p1",
                    "source_asset_id": "PH-1",
                    "filename": "IMG_1.JPG",
                    "effective_action": "keep",
                  },
                ],
              },
              {
                "id": "mob-c2",
                "album_name": "B",
                "source_type": "ios_photos",
                "source_device_id": "iphone-1",
                "target_provider": "none",
                "photos": [
                  {
                    "id": "p2",
                    "source_asset_id": "PH-2",
                    "filename": "IMG_2.JPG",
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
        reportAttempts++;
        return http.Response("upstream timeout", 502);
      }
      if (request.url.path == "/api/processor/clusters/mob-c2/result") {
        reportAttempts++;
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      return http.Response("not found", 404);
    });

    final source = _FakeExecSource(originals: const {}, trashResult: const []);
    final pipeline = MobileExecutionPipeline(
      source: source,
      workerClient: WorkerApiClient(
        baseUrl: "https://photocull.example",
        processorToken: "tok",
        httpClient: mockWorker,
      ),
      deviceId: "iphone-1",
    );

    final summary = await pipeline.executeApproved();
    expect(summary.processedClusters, 2);
    expect(summary.failedPhotos, 1); // PH-2 was not trashed (user cancelled)
    expect(summary.reportFailures, 1); // mob-c1 report failed, mob-c2 still ran
    expect(reportAttempts, 2);
  });
}
