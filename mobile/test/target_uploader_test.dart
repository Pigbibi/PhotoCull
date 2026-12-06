import "dart:convert";
import "dart:typed_data";

import "package:flutter_test/flutter_test.dart";
import "package:http/http.dart" as http;
import "package:http/testing.dart";
import "package:photocull_mobile/services/target_uploader.dart";

void main() {
  test("OneDriveUploader uses simple PUT upload for files <= 4 MiB", () async {
    http.Request? captured;
    final mockClient = MockClient((request) async {
      captured = request;
      return http.Response(jsonEncode({"id": "od-simple-1"}), 201);
    });

    final uploader = OneDriveUploader(
      accessToken: "ms-token",
      httpClient: mockClient,
    );
    final id = await uploader.uploadPhoto(
      albumName: "Kyoto Trip",
      filename: "IMG_001.JPG",
      bytes: Uint8List.fromList([1, 2, 3, 4]),
    );

    expect(id, "od-simple-1");
    expect(captured, isNotNull);
    expect(captured!.method, "PUT");
    expect(captured!.headers["Authorization"], "Bearer ms-token");
    expect(captured!.url.path, contains("PhotoCull/Kyoto%20Trip/IMG_001.JPG:/content"));
  });

  test("GooglePhotosUploader executes official two-step appendonly upload", () async {
    final requests = <http.Request>[];
    final mockClient = MockClient((request) async {
      requests.add(request);
      if (request.url.path == "/v1/uploads") {
        return http.Response("upload-tok-123", 200);
      }
      if (request.url.path == "/v1/mediaItems:batchCreate") {
        return http.Response(
          jsonEncode({
            "newMediaItemResults": [
              {
                "mediaItem": {"id": "gp-media-456"},
              },
            ],
          }),
          200,
        );
      }
      return http.Response("not found", 404);
    });

    final uploader = GooglePhotosUploader(
      accessToken: "gp-token",
      httpClient: mockClient,
    );
    final id = await uploader.uploadPhoto(
      albumName: "Trip",
      filename: "IMG_002.JPG",
      bytes: Uint8List.fromList([9, 8, 7]),
    );

    expect(id, "gp-media-456");
    expect(requests.length, 2);
    expect(requests[0].headers["X-Goog-Upload-Protocol"], "raw");
    final body = jsonDecode(requests[1].body) as Map<String, Object?>;
    final items = body["newMediaItems"] as List<Object?>;
    expect(items.length, 1);
  });
}
