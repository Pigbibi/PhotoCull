import "dart:convert";
import "dart:typed_data";

import "package:http/http.dart" as http;

import "../models/photo_models.dart";

class TargetUploadException implements Exception {
  const TargetUploadException(this.statusCode, this.message);

  final int statusCode;
  final String message;

  @override
  String toString() => "TargetUploadException($statusCode): $message";
}

abstract class TargetUploader {
  TargetProvider get provider;

  Future<String> uploadPhoto({
    required String albumName,
    required String filename,
    required Uint8List bytes,
    String mimeType = "image/jpeg",
  });

  void close() {}
}

/// Uploads kept photos to OneDrive via Microsoft Graph API.
class OneDriveUploader implements TargetUploader {
  OneDriveUploader({
    required this.accessToken,
    this.rootFolder = "PhotoCull",
    http.Client? httpClient,
    this.timeout = const Duration(seconds: 60),
    this.simpleUploadLimitBytes = defaultSimpleUploadLimitBytes,
    this.chunkSizeBytes = defaultChunkSizeBytes,
  }) : _client = httpClient ?? http.Client();

  static const int defaultSimpleUploadLimitBytes = 4 * 1024 * 1024;
  static const int defaultChunkSizeBytes = 327680 * 10; // 3.2 MiB (multiple of 320 KiB)

  final String accessToken;
  final String rootFolder;
  final http.Client _client;
  final Duration timeout;
  final int simpleUploadLimitBytes;
  final int chunkSizeBytes;

  @override
  TargetProvider get provider => TargetProvider.onedrive;

  String _sanitizeSegment(String raw, String fallback) {
    final cleaned = raw
        .replaceAll(RegExp(r'[\/:*?"<>|]+'), "_")
        .replaceAll("..", "_")
        .trim();
    return cleaned.isEmpty ? fallback : cleaned;
  }

  String _encodedPath(String albumName, String filename) {
    final segments = [
      _sanitizeSegment(rootFolder, "PhotoCull"),
      _sanitizeSegment(albumName, "MobilePicks"),
      _sanitizeSegment(filename, "photo.jpg"),
    ];
    return segments.map(Uri.encodeComponent).join("/");
  }

  Map<String, Object?> _decodeMap(int statusCode, String body) {
    try {
      final decoded = jsonDecode(body);
      if (decoded is Map<String, Object?>) return decoded;
      throw TargetUploadException(statusCode, "Expected JSON object response");
    } on FormatException catch (err) {
      throw TargetUploadException(statusCode, "Invalid JSON response: ${err.message}");
    }
  }

  @override
  Future<String> uploadPhoto({
    required String albumName,
    required String filename,
    required Uint8List bytes,
    String mimeType = "image/jpeg",
  }) async {
    final encodedPath = _encodedPath(albumName, filename);
    if (bytes.length <= simpleUploadLimitBytes) {
      return _simpleUpload(encodedPath, bytes, mimeType);
    }
    return _chunkedUpload(encodedPath, bytes);
  }

  Future<String> _simpleUpload(
    String encodedPath,
    Uint8List bytes,
    String mimeType,
  ) async {
    final uri = Uri.parse(
      "https://graph.microsoft.com/v1.0/me/drive/root:/$encodedPath:/content",
    );
    final resp = await _client
        .put(
          uri,
          headers: {
            "Authorization": "Bearer $accessToken",
            "Content-Type": mimeType,
          },
          body: bytes,
        )
        .timeout(timeout);
    if (resp.statusCode < 200 || resp.statusCode >= 300) {
      throw TargetUploadException(resp.statusCode, resp.body);
    }
    final data = _decodeMap(resp.statusCode, resp.body);
    final id = (data["id"] ?? "").toString();
    if (id.isEmpty) {
      throw const TargetUploadException(500, "OneDrive upload response missing item id");
    }
    return id;
  }

  Future<String> _chunkedUpload(String encodedPath, Uint8List bytes) async {
    final sessionUri = Uri.parse(
      "https://graph.microsoft.com/v1.0/me/drive/root:/$encodedPath:/createUploadSession",
    );
    final sessionResp = await _client
        .post(
          sessionUri,
          headers: {
            "Authorization": "Bearer $accessToken",
            "Content-Type": "application/json",
          },
          body: jsonEncode({
            "item": {"@microsoft.graph.conflictBehavior": "rename"},
          }),
        )
        .timeout(timeout);
    if (sessionResp.statusCode < 200 || sessionResp.statusCode >= 300) {
      throw TargetUploadException(sessionResp.statusCode, sessionResp.body);
    }
    final sessionData = _decodeMap(sessionResp.statusCode, sessionResp.body);
    final uploadUrl = (sessionData["uploadUrl"] ?? "").toString();
    if (uploadUrl.isEmpty) {
      throw const TargetUploadException(500, "OneDrive upload session missing uploadUrl");
    }

    final total = bytes.length;
    var offset = 0;
    while (offset < total) {
      final end = (offset + chunkSizeBytes < total) ? offset + chunkSizeBytes : total;
      final chunk = Uint8List.sublistView(bytes, offset, end);
      final chunkResp = await _client
          .put(
            Uri.parse(uploadUrl),
            headers: {
              "Content-Length": chunk.length.toString(),
              "Content-Range": "bytes $offset-${end - 1}/$total",
            },
            body: chunk,
          )
          .timeout(timeout);

      if (chunkResp.statusCode == 200 || chunkResp.statusCode == 201) {
        final doneData = _decodeMap(chunkResp.statusCode, chunkResp.body);
        final id = (doneData["id"] ?? "").toString();
        if (id.isEmpty) {
          throw const TargetUploadException(500, "OneDrive chunked upload missing item id");
        }
        return id;
      }
      if (chunkResp.statusCode != 202) {
        throw TargetUploadException(chunkResp.statusCode, chunkResp.body);
      }
      offset = end;
    }

    throw const TargetUploadException(500, "OneDrive chunked upload finished without item id");
  }

  @override
  void close() => _client.close();
}

/// Uploads kept photos to Google Photos using official appendonly two-step upload.
class GooglePhotosUploader implements TargetUploader {
  GooglePhotosUploader({
    required this.accessToken,
    http.Client? httpClient,
    this.timeout = const Duration(seconds: 60),
  }) : _client = httpClient ?? http.Client();

  final String accessToken;
  final http.Client _client;
  final Duration timeout;

  @override
  TargetProvider get provider => TargetProvider.gphotos;

  @override
  Future<String> uploadPhoto({
    required String albumName,
    required String filename,
    required Uint8List bytes,
    String mimeType = "image/jpeg",
  }) async {
    final uploadResp = await _client
        .post(
          Uri.parse("https://photoslibrary.googleapis.com/v1/uploads"),
          headers: {
            "Authorization": "Bearer $accessToken",
            "Content-Type": "application/octet-stream",
            "X-Goog-Upload-Content-Type": mimeType,
            "X-Goog-Upload-Protocol": "raw",
          },
          body: bytes,
        )
        .timeout(timeout);
    if (uploadResp.statusCode < 200 || uploadResp.statusCode >= 300) {
      throw TargetUploadException(uploadResp.statusCode, uploadResp.body);
    }
    final uploadToken = uploadResp.body.trim();
    if (uploadToken.isEmpty) {
      throw const TargetUploadException(500, "Google Photos upload token was empty");
    }

    final createResp = await _client
        .post(
          Uri.parse("https://photoslibrary.googleapis.com/v1/mediaItems:batchCreate"),
          headers: {
            "Authorization": "Bearer $accessToken",
            "Content-Type": "application/json",
          },
          body: jsonEncode({
            "newMediaItems": [
              {
                "description": albumName,
                "simpleMediaItem": {
                  "fileName": filename,
                  "uploadToken": uploadToken,
                },
              },
            ],
          }),
        )
        .timeout(timeout);
    if (createResp.statusCode < 200 || createResp.statusCode >= 300) {
      throw TargetUploadException(createResp.statusCode, createResp.body);
    }

    final decoded = jsonDecode(createResp.body);
    if (decoded is! Map<String, Object?>) {
      throw TargetUploadException(createResp.statusCode, "Unexpected Google Photos response");
    }
    final results = decoded["newMediaItemResults"] as List<Object?>? ?? const <Object?>[];
    if (results.isEmpty || results.first is! Map<String, Object?>) {
      throw const TargetUploadException(500, "Google Photos batchCreate returned no results");
    }
    final first = results.first as Map<String, Object?>;
    final mediaItem = first["mediaItem"] as Map<String, Object?>?;
    final id = (mediaItem?["id"] ?? "").toString();
    if (id.isEmpty) {
      final status = first["status"] as Map<String, Object?>?;
      throw TargetUploadException(
        500,
        (status?["message"] ?? "Google Photos mediaItem creation failed").toString(),
      );
    }
    return id;
  }

  @override
  void close() => _client.close();
}
