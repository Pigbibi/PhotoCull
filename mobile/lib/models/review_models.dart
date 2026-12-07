class ReviewPhoto {
  const ReviewPhoto({
    required this.id,
    required this.filename,
    required this.previewKey,
    required this.recommendedAction,
    this.userAction,
    this.aiScore,
    this.aiReason = "",
  });

  final String id;
  final String filename;
  final String previewKey;
  final String recommendedAction;
  final String? userAction;
  final double? aiScore;
  final String aiReason;

  String get effectiveAction {
    final chosen = userAction ?? recommendedAction;
    return chosen == "trash" ? "trash" : "keep";
  }

  factory ReviewPhoto.fromJson(Map<String, Object?> json) {
    final rawScore = json["ai_score"];
    final parsedScore = rawScore is num && rawScore.isFinite ? rawScore.toDouble() : null;
    return ReviewPhoto(
      id: (json["id"] ?? "").toString(),
      filename: (json["filename"] ?? "").toString(),
      previewKey: (json["preview_key"] ?? "").toString(),
      recommendedAction: (json["recommended_action"] ?? "keep").toString(),
      userAction: json["user_action"]?.toString(),
      aiScore: parsedScore,
      aiReason: (json["ai_reason"] ?? "").toString(),
    );
  }
}

class ReviewCluster {
  const ReviewCluster({
    required this.id,
    required this.title,
    required this.albumName,
    required this.status,
    required this.photos,
  });

  final String id;
  final String title;
  final String albumName;
  final String status;
  final List<ReviewPhoto> photos;

  factory ReviewCluster.fromJson(Map<String, Object?> json) {
    final rawPhotos = json["photos"] as List<Object?>? ?? const <Object?>[];
    return ReviewCluster(
      id: (json["id"] ?? "").toString(),
      title: (json["title"] ?? "").toString(),
      albumName: (json["album_name"] ?? "").toString(),
      status: (json["status"] ?? "pending_review").toString(),
      photos: rawPhotos
          .whereType<Map<String, Object?>>()
          .map(ReviewPhoto.fromJson)
          .toList(),
    );
  }
}

/// Pure-Dart state for reviewing one burst set on the light table.
/// Enforces docs/design.md invariant: a set cannot be confirmed until every preview has loaded.
class ReviewSetState {
  ReviewSetState({
    required this.cluster,
    this.selectedIndex = 0,
    String? albumName,
  })  : albumName = albumName ?? cluster.albumName,
        decisions = {
          for (final p in cluster.photos) p.id: p.effectiveAction,
        },
        loadedPreviewIds = <String>{},
        failedPreviewIds = <String>{};

  final ReviewCluster cluster;
  int selectedIndex;
  String albumName;
  final Map<String, String> decisions;
  final Set<String> loadedPreviewIds;
  final Set<String> failedPreviewIds;

  bool get canConfirm =>
      cluster.photos.isNotEmpty &&
      cluster.photos.every((p) => loadedPreviewIds.contains(p.id));

  int get loadedCount =>
      cluster.photos.where((p) => loadedPreviewIds.contains(p.id)).length;

  int get failedCount =>
      cluster.photos.where((p) => failedPreviewIds.contains(p.id)).length;

  ReviewPhoto? get selectedPhoto =>
      cluster.photos.isEmpty
          ? null
          : cluster.photos[selectedIndex.clamp(0, cluster.photos.length - 1)];

  String actionFor(String photoId) => decisions[photoId] == "trash" ? "trash" : "keep";

  void setDecision(String photoId, String action) {
    decisions[photoId] = action == "trash" ? "trash" : "keep";
  }

  void toggleDecision(String photoId) {
    setDecision(photoId, actionFor(photoId) == "keep" ? "trash" : "keep");
  }

  void markPreviewLoaded(String photoId) {
    failedPreviewIds.remove(photoId);
    loadedPreviewIds.add(photoId);
  }

  void markPreviewFailed(String photoId) {
    loadedPreviewIds.remove(photoId);
    failedPreviewIds.add(photoId);
  }

  void clearPreviewFailure(String photoId) {
    failedPreviewIds.remove(photoId);
  }
}
