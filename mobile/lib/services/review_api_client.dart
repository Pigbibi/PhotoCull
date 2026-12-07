import "dart:convert";

import "package:http/http.dart" as http;

import "../models/review_models.dart";
import "worker_api_client.dart";

/// Client for user-authenticated PhotoCull review endpoints (/api/clusters, /api/previews).
class ReviewApiClient {
  ReviewApiClient({
    required String baseUrl,
    required this.sessionCookie,
    http.Client? httpClient,
    this.timeout = const Duration(seconds: 30),
  })  : baseUrl = baseUrl.replaceAll(RegExp(r"/+$"), ""),
        _client = httpClient ?? http.Client();

  final String baseUrl;
  final String sessionCookie;
  final http.Client _client;
  final Duration timeout;

  Map<String, String> get authHeaders => {
        if (sessionCookie.isNotEmpty) "Cookie": sessionCookie,
        "User-Agent": "PhotoCull-Mobile/0.1",
      };

  Uri previewUri(String previewKey) {
    final encoded = previewKey.split("/").map(Uri.encodeComponent).join("/");
    return Uri.parse("$baseUrl/api/previews/$encoded");
  }

  Future<List<ReviewCluster>> fetchPendingClusters() async {
    final uri = Uri.parse("$baseUrl/api/clusters?status=pending_review");
    final resp = await _client.get(uri, headers: authHeaders).timeout(timeout);
    if (resp.statusCode < 200 || resp.statusCode >= 300) {
      throw WorkerApiException(resp.statusCode, resp.body);
    }
    final decoded = jsonDecode(resp.body);
    if (decoded is! Map<String, Object?>) {
      throw WorkerApiException(resp.statusCode, "Expected JSON object response");
    }
    final raw = decoded["clusters"];
    if (raw is! List<Object?>) {
      throw WorkerApiException(resp.statusCode, "Response missing 'clusters' array");
    }
    return raw
        .whereType<Map<String, Object?>>()
        .map(ReviewCluster.fromJson)
        .toList();
  }

  Future<void> approveCluster({
    required String clusterId,
    required String albumName,
    required Map<String, String> decisions,
  }) async {
    final encodedId = Uri.encodeComponent(clusterId);
    final uri = Uri.parse("$baseUrl/api/clusters/$encodedId/approve");
    final resp = await _client
        .post(
          uri,
          headers: {
            ...authHeaders,
            "Content-Type": "application/json",
          },
          body: jsonEncode({
            "album_name": albumName,
            "decisions": decisions,
          }),
        )
        .timeout(timeout);
    if (resp.statusCode < 200 || resp.statusCode >= 300) {
      throw WorkerApiException(resp.statusCode, resp.body);
    }
  }

  void close() => _client.close();
}
