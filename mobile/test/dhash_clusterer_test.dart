import "dart:typed_data";

import "package:flutter_test/flutter_test.dart";
import "package:image/image.dart" as img;
import "package:photocull_mobile/models/photo_models.dart";
import "package:photocull_mobile/services/dhash_clusterer.dart";

Uint8List _gradientJpeg({required bool reversed}) {
  final canvas = img.Image(width: 64, height: 64);
  for (var y = 0; y < 64; y++) {
    for (var x = 0; x < 64; x++) {
      final v = reversed ? (255 - x * 4) : (x * 4);
      canvas.setPixelRgb(x, y, v, v, v);
    }
  }
  return Uint8List.fromList(img.encodeJpg(canvas, quality: 90));
}

void main() {
  test("computeDhash produces identical hashes for identical images and distant hashes for inverted gradients", () {
    final leftToRight = _gradientJpeg(reversed: false);
    final rightToLeft = _gradientJpeg(reversed: true);

    final h1 = DhashClusterer.computeDhash(leftToRight);
    final h2 = DhashClusterer.computeDhash(leftToRight);
    final h3 = DhashClusterer.computeDhash(rightToLeft);

    expect(DhashClusterer.hammingDistance(h1, h2), 0);
    expect(DhashClusterer.hammingDistance(h1, h3), greaterThan(30));
  });

  test("clusterPhotos groups similar shots within burst window and skips singletons by default", () {
    final baseTime = DateTime.utc(2026, 12, 1, 10, 0, 0);
    final sampleBytes = _gradientJpeg(reversed: false);
    final hashA = DhashClusterer.computeDhash(sampleBytes);
    final hashB = DhashClusterer.computeDhash(_gradientJpeg(reversed: true));

    final assets = [
      LocalPhotoAsset(
        assetId: "a1",
        filename: "IMG_1.JPG",
        takenAt: baseTime,
        sizeBytes: 1000,
        thumbnailBytes: sampleBytes,
        dhash: hashA,
      ),
      LocalPhotoAsset(
        assetId: "a2",
        filename: "IMG_2.JPG",
        takenAt: baseTime.add(const Duration(seconds: 5)),
        sizeBytes: 1000,
        thumbnailBytes: sampleBytes,
        dhash: hashA,
      ),
      LocalPhotoAsset(
        assetId: "b1",
        filename: "IMG_3.JPG",
        takenAt: baseTime.add(const Duration(seconds: 10)),
        sizeBytes: 1000,
        thumbnailBytes: sampleBytes,
        dhash: hashB,
      ),
    ];

    const clusterer = DhashClusterer(burstWindowSeconds: 30, dhashMaxDistance: 12);
    final clusters = clusterer.clusterPhotos(assets);
    expect(clusters.length, 1);
    expect(clusters.first.map((e) => e.assetId).toList(), ["a1", "a2"]);
  });

  test("buildStrippedPreview returns valid JPEG bytes within maxDimension", () {
    final source = _gradientJpeg(reversed: false);
    final preview = DhashClusterer.buildStrippedPreview(source, maxDimension: 32);
    final decoded = img.decodeJpg(preview);
    expect(decoded, isNotNull);
    expect(decoded!.width, lessThanOrEqualTo(32));
    expect(decoded.height, lessThanOrEqualTo(32));
  });
}
