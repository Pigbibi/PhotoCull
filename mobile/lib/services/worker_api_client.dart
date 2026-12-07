import "dart:convert";
import "dart:typed_data";

import "package:http/http.dart" as http;

import "../models/photo_models.dart";

class WorkerApiException implements Exception {
  const WorkerApiException(this.statusCode, this.message);

  final int statusCode;
  final String message;

  @override
  String toString() => "WorkerApiException($statusCode): $message";
}

/// Client for PhotoCull Cloudflare Worker /api/processor/* endpoints.
class WorkerApiClient {
  WorkerApiClient({
    required String baseUrl,
    required this.processorToken,
    http.Client? httpClient,
    this.timeout = const Duration(seconds: 30),
  })  : baseUrl = baseUrl.replaceAll(RegExp(r"/+$"), ""),
        _client = httpClient ?? http.Client();

  final String baseUrl;
  final String processorToken;
  final http.Client _client;
  final Duration timeout;

  Map<String, String> get _authHeaders => {
        "Authorization": "Bearer $processorToken",
        "User-Agent": "PhotoCull-Mobile/0.1",
      };

  Map<String, Object?> _decodeJsonMap(int statusCode, String body) {
    try {
      final decoded = jsonDecode(body);
      if (decoded is Map<String, Object?>) {
        return decoded;
      }
      throw WorkerApiException(statusCode, "Expected JSON object response");
    } on FormatException catch (err) {
      throw WorkerApiException(statusCode, "Invalid JSON response: ${err.message}");
    }
  }

  Future<void> uploadPreview(String previewKey, Uint8List jpegBytes) async {
    final encodedKey = previewKey.split("/").map(Uri.encodeComponent).join("/");
    final uri = Uri.parse("$baseUrl/api/processor/previews/$encodedKey");
    final resp = await _client
        .put(
          uri,
          headers: {
            ..._authHeaders,
            "Content-Type": "image/jpeg",
          },
          body: jpegBytes,
        )
        .timeout(timeout);
    if (resp.statusCode < 200 || resp.statusCode >= 300) {
      throw WorkerApiException(resp.statusCode, resp.body);
    }
  }

  Future<Map<String, Object?>> submitCluster(PhotoClusterSubmission submission) async {
    final uri = Uri.parse("$baseUrl/api/processor/clusters");
    final resp = await _client
        .post(
          uri,
          headers: {
            ..._authHeaders,
            "Content-Type": "application/json",
          },
          body: jsonEncode(submission.toJson()),
        )
        .timeout(timeout);
    if (resp.statusCode < 200 || resp.statusCode >= 300) {
      throw WorkerApiException(resp.statusCode, resp.body);
    }
    return _decodeJsonMap(resp.statusCode, resp.body);
  }

  Future<List<ApprovedClusterTask>> fetchApprovedClusters({
    required SourceType sourceType,
    required String deviceId,
  }) async {
    final uri = Uri.parse("$baseUrl/api/processor/approved").replace(
      queryParameters: {
        "source_type": sourceType.wireValue,
        if (deviceId.isNotEmpty) "device_id": deviceId,
      },
    );
    final resp = await _client.get(uri, headers: _authHeaders).timeout(timeout);
    if (resp.statusCode < 200 || resp.statusCode >= 300) {
      throw WorkerApiException(resp.statusCode, resp.body);
    }
    final decoded = _decodeJsonMap(resp.statusCode, resp.body);
    final rawList = decoded["clusters"];
    if (rawList is! List<Object?>) {
      throw WorkerApiException(resp.statusCode, "Response missing 'clusters' array");
    }
    return rawList
        .whereType<Map<String, Object?>>()
        .map(ApprovedClusterTask.fromJson)
        .toList();
  }

  Future<void> reportClusterResult({
    required String clusterId,
    required String status,
    required List<PhotoExecutionOutcome> results,
  }) async {
    final encodedId = Uri.encodeComponent(clusterId);
    final uri = Uri.parse("$baseUrl/api/processor/clusters/$encodedId/result");
    final resp = await _client
        .post(
          uri,
          headers: {
            ..._authHeaders,
            "Content-Type": "application/json",
          },
          body: jsonEncode({
            "status": status,
            "results": results.map((r) => r.toJson()).toList(),
          }),
        )
        .timeout(timeout);
    if (resp.statusCode < 200 || resp.statusCode >= 300) {
      throw WorkerApiException(resp.statusCode, resp.body);
    }
  }

  void close() => _client.close();
}
