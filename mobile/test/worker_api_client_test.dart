import "dart:convert";
import "dart:typed_data";

import "package:flutter_test/flutter_test.dart";
import "package:http/http.dart" as http;
import "package:http/testing.dart";
import "package:photocull_mobile/models/photo_models.dart";
import "package:photocull_mobile/services/worker_api_client.dart";

void main() {
  test("WorkerApiClient sends auth headers, source/device filters, and generic result payloads", () async {
    final requests = <http.Request>[];
    final mockClient = MockClient((request) async {
      requests.add(request);
      if (request.url.path.startsWith("/api/processor/previews/")) {
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      if (request.url.path == "/api/processor/clusters") {
        return http.Response(jsonEncode({"skipped": false}), 201);
      }
      if (request.url.path == "/api/processor/approved") {
        return http.Response(
          jsonEncode({
            "clusters": [
              {
                "id": "mob-1",
                "album_name": "Mobile Picks",
                "source_type": "ios_photos",
                "source_device_id": "iphone-1",
                "target_provider": "onedrive",
                "photos": [
                  {
                    "id": "p1",
                    "source_asset_id": "PHASSET-1",
                    "filename": "IMG_1.HEIC",
                    "effective_action": "keep",
                  },
                ],
              },
            ],
          }),
          200,
        );
      }
      if (request.url.path == "/api/processor/clusters/mob-1/result") {
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      return http.Response("not found", 404);
    });

    final api = WorkerApiClient(
      baseUrl: "https://photocull.example/",
      processorToken: "test-token",
      httpClient: mockClient,
    );

    await api.uploadPreview("mob-1/p1.jpg", Uint8List.fromList([1, 2, 3]));
    await api.submitCluster(
      PhotoClusterSubmission(
        id: "mob-1",
        title: "Burst (1 shots)",
        albumName: "Mobile Picks",
        capturedAt: DateTime.utc(2026, 12, 1),
        sourceType: SourceType.iosPhotos,
        sourceDeviceId: "iphone-1",
        targetProvider: TargetProvider.onedrive,
        photos: [
          PhotoSubmissionItem(
            id: "p1",
            sourceAssetId: "PHASSET-1",
            filename: "IMG_1.HEIC",
            sizeBytes: 1234,
            sha256: "abc",
            takenAt: DateTime.utc(2026, 12, 1),
            previewKey: "mob-1/p1.jpg",
          ),
        ],
      ),
    );

    final approved = await api.fetchApprovedClusters(
      sourceType: SourceType.iosPhotos,
      deviceId: "iphone-1",
    );
    expect(approved.length, 1);
    expect(approved.first.targetProvider, TargetProvider.onedrive);
    expect(approved.first.photos.first.sourceAssetId, "PHASSET-1");

    await api.reportClusterResult(
      clusterId: "mob-1",
      status: "completed",
      results: const [
        PhotoExecutionOutcome(
          photoId: "p1",
          sourceStatus: "kept",
          targetStatus: "uploaded",
          targetItemId: "od-999",
        ),
      ],
    );

    expect(requests.length, 4);
    expect(requests[0].headers["Authorization"], "Bearer test-token");
    expect(requests[2].url.queryParameters["source_type"], "ios_photos");
    expect(requests[2].url.queryParameters["device_id"], "iphone-1");
    final resultBody = jsonDecode(requests[3].body) as Map<String, Object?>;
    expect(resultBody["status"], "completed");
  });
}
