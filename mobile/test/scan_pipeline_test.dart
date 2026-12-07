import "dart:convert";
import "dart:typed_data";

import "package:flutter_test/flutter_test.dart";
import "package:http/http.dart" as http;
import "package:http/testing.dart";
import "package:image/image.dart" as img;
import "package:photocull_mobile/models/photo_models.dart";
import "package:photocull_mobile/services/photo_source.dart";
import "package:photocull_mobile/services/scan_pipeline.dart";
import "package:photocull_mobile/services/worker_api_client.dart";

class _FakePhotoSource implements PhotoSource {
  _FakePhotoSource(this.assets, {this.originals = const <String, Uint8List>{}});
  final List<LocalPhotoAsset> assets;
  final Map<String, Uint8List> originals;

  @override
  SourceType get sourceType => SourceType.iosPhotos;

  @override
  Future<List<LocalPhotoAsset>> scanRecentPhotos({
    required Duration since,
    required int maxItems,
  }) async =>
      assets;

  @override
  Future<Uint8List?> readOriginalBytes(String assetId) async => originals[assetId];

  @override
  Future<List<String>> moveToSystemTrash(List<String> assetIds) async => assetIds;
}

Uint8List _sampleJpeg() {
  final canvas = img.Image(width: 32, height: 32);
  for (var y = 0; y < 32; y++) {
    for (var x = 0; x < 32; x++) {
      canvas.setPixelRgb(x, y, x * 8, x * 8, x * 8);
    }
  }
  return Uint8List.fromList(img.encodeJpg(canvas, quality: 85));
}

void main() {
  test("MobileScanPipeline clusters burst photos, uploads previews, and submits with keep default", () async {
    var uploadedPreviews = 0;
    Map<String, Object?>? submittedCluster;

    final mockClient = MockClient((request) async {
      if (request.url.path.startsWith("/api/processor/previews/")) {
        uploadedPreviews++;
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      if (request.url.path == "/api/processor/clusters") {
        submittedCluster = jsonDecode(request.body) as Map<String, Object?>;
        return http.Response(jsonEncode({"skipped": false}), 201);
      }
      return http.Response("not found", 404);
    });

    final thumb = _sampleJpeg();
    final original = _sampleJpeg();
    final t0 = DateTime.utc(2026, 12, 1, 12, 0, 0);
    final pipeline = MobileScanPipeline(
      source: _FakePhotoSource(
        [
          LocalPhotoAsset(assetId: "asset-1", filename: "IMG_1.HEIC", takenAt: t0, sizeBytes: 100, thumbnailBytes: thumb),
          LocalPhotoAsset(
            assetId: "asset-2",
            filename: "IMG_2.HEIC",
            takenAt: t0.add(const Duration(seconds: 3)),
            sizeBytes: 120,
            thumbnailBytes: thumb,
          ),
        ],
        originals: {"asset-1": original, "asset-2": original},
      ),
      workerClient: WorkerApiClient(
        baseUrl: "https://photocull.example",
        processorToken: "tok",
        httpClient: mockClient,
      ),
      deviceId: "iphone-test",
    );

    final summary = await pipeline.scanAndSubmit(targetProvider: TargetProvider.onedrive);
    expect(summary.scannedPhotos, 2);
    expect(summary.formedClusters, 1);
    expect(summary.submittedClusters, 1);
    expect(summary.submittedPhotos, 2);
    expect(summary.failedClusters, 0);
    expect(uploadedPreviews, 2);
    expect(submittedCluster, isNotNull);
    expect(submittedCluster!["source_type"], "ios_photos");
    expect(submittedCluster!["target_provider"], "onedrive");
    final photos = submittedCluster!["photos"] as List<Object?>;
    final firstPhoto = photos.first as Map<String, Object?>;
    expect(firstPhoto["recommended_action"], "keep");
    expect((firstPhoto["sha256"] as String).length, 64);
  });

  test("MobileScanPipeline falls back to thumbnail preview on non-JPEG original and preserves 64-char sha256", () async {
    Map<String, Object?>? submittedCluster;
    final mockClient = MockClient((request) async {
      if (request.url.path.startsWith("/api/processor/previews/")) {
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      if (request.url.path == "/api/processor/clusters") {
        submittedCluster = jsonDecode(request.body) as Map<String, Object?>;
        return http.Response(jsonEncode({"skipped": false}), 201);
      }
      return http.Response("not found", 404);
    });

    final thumb = _sampleJpeg();
    final t0 = DateTime.utc(2026, 12, 1, 13, 0, 0);
    final pipeline = MobileScanPipeline(
      source: _FakePhotoSource(
        [
          LocalPhotoAsset(assetId: "heic-1", filename: "IMG_1.HEIC", takenAt: t0, sizeBytes: 100, thumbnailBytes: thumb),
          LocalPhotoAsset(
            assetId: "missing-orig-2",
            filename: "IMG_2.HEIC",
            takenAt: t0.add(const Duration(seconds: 2)),
            sizeBytes: 100,
            thumbnailBytes: thumb,
          ),
        ],
        originals: {
          // Non-JPEG bytes simulate an undecodable HEIC original
          "heic-1": Uint8List.fromList([0, 0, 0, 24, 102, 116, 121, 112]),
        },
      ),
      workerClient: WorkerApiClient(
        baseUrl: "https://photocull.example",
        processorToken: "tok",
        httpClient: mockClient,
      ),
      deviceId: "iphone-test",
    );

    final summary = await pipeline.scanAndSubmit(targetProvider: TargetProvider.onedrive);
    expect(summary.submittedClusters, 1);
    expect(summary.failedClusters, 0);
    final photos = submittedCluster!["photos"] as List<Object?>;
    for (final raw in photos) {
      expect(((raw as Map<String, Object?>)["sha256"] as String).length, 64);
    }
  });

  test("PhotoManagerSource refuses silent permanent delete on Android", () async {
    final androidSource = PhotoManagerSource(isIOS: false);
    expect(androidSource.sourceType, SourceType.androidMedia);
    await expectLater(
      androidSource.moveToSystemTrash(["asset-1"]),
      throwsA(isA<UnsupportedError>()),
    );
  });

  test("TargetProvider.fromWire fails safe to none on unknown values", () {
    expect(TargetProvider.fromWire("onedrive"), TargetProvider.onedrive);
    expect(TargetProvider.fromWire("gphotos"), TargetProvider.gphotos);
    expect(TargetProvider.fromWire("unknown_cloud"), TargetProvider.none);
    expect(
      ApprovedClusterTask.fromJson({"id": "c1", "photos": <Object?>[]}).targetProvider,
      TargetProvider.none,
    );
  });
}
