import "dart:convert";
import "dart:typed_data";

import "package:flutter_test/flutter_test.dart";
import "package:http/http.dart" as http;
import "package:http/testing.dart";
import "package:photocull_mobile/services/target_uploader.dart";

void main() {
  test("OneDriveUploader uses simple PUT for small files and sanitizes paths", () async {
    http.Request? captured;
    final mock = MockClient((request) async {
      captured = request;
      return http.Response(jsonEncode({"id": "od-item-123"}), 201);
    });

    final uploader = OneDriveUploader(accessToken: "ms-token", httpClient: mock);
    final id = await uploader.uploadPhoto(
      albumName: "2026/Tokyo:Trip",
      filename: "../IMG_001.HEIC",
      bytes: Uint8List.fromList([1, 2, 3, 4]),
      mimeType: "image/heic",
    );

    expect(id, "od-item-123");
    expect(captured, isNotNull);
    expect(captured!.method, "PUT");
    expect(captured!.headers["Authorization"], "Bearer ms-token");
    expect(captured!.url.path.contains(".."), isFalse);
  });

  test("OneDriveUploader uses chunked upload session for files above limit", () async {
    final ranges = <String>[];
    var chunkCalls = 0;

    final mock = MockClient((request) async {
      if (request.method == "POST" && request.url.path.endsWith("/createUploadSession")) {
        return http.Response(
          jsonEncode({"uploadUrl": "https://upload.example/session-1"}),
          200,
        );
      }
      if (request.method == "PUT" && request.url.toString() == "https://upload.example/session-1") {
        chunkCalls++;
        ranges.add(request.headers["Content-Range"] ?? "");
        if (chunkCalls == 1) {
          return http.Response(jsonEncode({"nextExpectedRanges": ["4-"]}), 202);
        }
        return http.Response(jsonEncode({"id": "od-chunked-999"}), 201);
      }
      return http.Response("unexpected", 400);
    });

    final uploader = OneDriveUploader(
      accessToken: "ms-token",
      httpClient: mock,
      simpleUploadLimitBytes: 4,
      chunkSizeBytes: 4,
    );
    final id = await uploader.uploadPhoto(
      albumName: "Trip",
      filename: "LARGE.HEIC",
      bytes: Uint8List.fromList([1, 2, 3, 4, 5, 6, 7]),
    );

    expect(id, "od-chunked-999");
    expect(ranges, ["bytes 0-3/7", "bytes 4-6/7"]);
  });

  test("OneDriveUploader throws TargetUploadException when chunk upload fails", () async {
    final mock = MockClient((request) async {
      if (request.method == "POST") {
        return http.Response(
          jsonEncode({"uploadUrl": "https://upload.example/session-err"}),
          200,
        );
      }
      return http.Response("server error", 503);
    });

    final uploader = OneDriveUploader(
      accessToken: "ms-token",
      httpClient: mock,
      simpleUploadLimitBytes: 2,
      chunkSizeBytes: 2,
    );

    await expectLater(
      uploader.uploadPhoto(
        albumName: "Trip",
        filename: "ERR.JPG",
        bytes: Uint8List.fromList([1, 2, 3, 4]),
      ),
      throwsA(isA<TargetUploadException>()),
    );
  });

  test("GooglePhotosUploader executes official two-step appendonly upload", () async {
    final steps = <String>[];
    final mock = MockClient((request) async {
      steps.add("${request.method} ${request.url.path}");
      if (request.url.path == "/v1/uploads") {
        expect(request.headers["X-Goog-Upload-Protocol"], "raw");
        return http.Response("upload-tok-xyz", 200);
      }
      if (request.url.path == "/v1/mediaItems:batchCreate") {
        final body = jsonDecode(request.body) as Map<String, Object?>;
        final items = body["newMediaItems"] as List<Object?>;
        final simple =
            (items.first as Map<String, Object?>)["simpleMediaItem"] as Map<String, Object?>;
        expect(simple["uploadToken"], "upload-tok-xyz");
        return http.Response(
          jsonEncode({
            "newMediaItemResults": [
              {
                "mediaItem": {"id": "gp-media-777"},
              },
            ],
          }),
          200,
        );
      }
      return http.Response("not found", 404);
    });

    final uploader = GooglePhotosUploader(accessToken: "gp-token", httpClient: mock);
    final mediaId = await uploader.uploadPhoto(
      albumName: "Vacation",
      filename: "IMG_9.JPG",
      bytes: Uint8List.fromList([9, 8, 7]),
    );

    expect(mediaId, "gp-media-777");
    expect(steps, ["POST /v1/uploads", "POST /v1/mediaItems:batchCreate"]);
  });
}
