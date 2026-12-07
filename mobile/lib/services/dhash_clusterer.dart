import "dart:typed_data";

import "package:image/image.dart" as img;

import "../models/photo_models.dart";

/// Pure-Dart burst clustering matching processor/cluster.py (64-bit dHash + time window).
class DhashClusterer {
  const DhashClusterer({
    this.burstWindowSeconds = 45,
    this.dhashMaxDistance = 14,
    this.includeSingletons = false,
  });

  final int burstWindowSeconds;
  final int dhashMaxDistance;
  final bool includeSingletons;

  /// Computes a 64-bit horizontal difference hash (9x8 grayscale -> 64 bits).
  static int computeDhash(Uint8List imageBytes) {
    final decoded = img.decodeImage(imageBytes);
    if (decoded == null) {
      throw const FormatException("Unsupported or corrupted image bytes");
    }
    final gray = img.grayscale(
      img.copyResize(
        decoded,
        width: 9,
        height: 8,
        interpolation: img.Interpolation.average,
      ),
    );
    var hash = 0;
    for (var y = 0; y < 8; y++) {
      for (var x = 0; x < 8; x++) {
        final left = gray.getPixel(x, y).r;
        final right = gray.getPixel(x + 1, y).r;
        hash = (hash << 1) | (left > right ? 1 : 0);
      }
    }
    return hash;
  }

  /// Counts differing bits between two 64-bit dHash integers.
  static int hammingDistance(int a, int b) {
    var diff = a ^ b;
    var count = 0;
    while (diff != 0) {
      diff &= diff - 1;
      count++;
    }
    return count;
  }

  /// Builds an EXIF-stripped JPEG preview capped at [maxDimension] px.
  static Uint8List buildStrippedPreview(
    Uint8List imageBytes, {
    int maxDimension = 1280,
    int quality = 82,
  }) {
    final decoded = img.decodeImage(imageBytes);
    if (decoded == null) {
      throw const FormatException("Unsupported or corrupted image bytes");
    }
    final oriented = img.bakeOrientation(decoded);
    final resized = oriented.width >= oriented.height
        ? (oriented.width > maxDimension
            ? img.copyResize(oriented, width: maxDimension)
            : oriented)
        : (oriented.height > maxDimension
            ? img.copyResize(oriented, height: maxDimension)
            : oriented);
    resized.exif.clear();
    return Uint8List.fromList(img.encodeJpg(resized, quality: quality));
  }

  /// Groups photos into burst clusters sorted chronologically.
  List<List<LocalPhotoAsset>> clusterPhotos(List<LocalPhotoAsset> assets) {
    if (assets.isEmpty) return const <List<LocalPhotoAsset>>[];

    final sorted = List<LocalPhotoAsset>.from(assets)
      ..sort((a, b) {
        final cmp = a.takenAt.compareTo(b.takenAt);
        return cmp != 0 ? cmp : a.assetId.compareTo(b.assetId);
      });

    final groups = <List<LocalPhotoAsset>>[];
    var current = <LocalPhotoAsset>[sorted.first];

    for (var i = 1; i < sorted.length; i++) {
      final candidate = sorted[i];
      final previous = current.last;
      final deltaSeconds = candidate.takenAt.difference(previous.takenAt).inSeconds.abs();
      final distance = hammingDistance(previous.dhash, candidate.dhash);

      if (deltaSeconds <= burstWindowSeconds && distance <= dhashMaxDistance) {
        current.add(candidate);
      } else {
        if (includeSingletons || current.length >= 2) {
          groups.add(current);
        }
        current = <LocalPhotoAsset>[candidate];
      }
    }

    if (includeSingletons || current.length >= 2) {
      groups.add(current);
    }
    return groups;
  }
}
