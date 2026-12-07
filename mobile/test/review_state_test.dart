import "dart:convert";

// ignore: deprecated_member_use
import "package:flutter/material.dart";
import "package:flutter_test/flutter_test.dart";
import "package:http/http.dart" as http;
import "package:http/testing.dart";
import "package:photocull_mobile/models/review_models.dart";
import "package:photocull_mobile/services/review_api_client.dart";
import "package:photocull_mobile/widgets/light_table_review_page.dart";

ReviewCluster _sampleCluster() {
  return const ReviewCluster(
    id: "cl-1",
    title: "Kyoto Burst",
    albumName: "Kyoto",
    status: "pending_review",
    photos: [
      ReviewPhoto(
        id: "p1",
        filename: "IMG_1.JPG",
        previewKey: "cl-1/p1.jpg",
        recommendedAction: "keep",
        aiScore: 92,
        aiReason: "Sharp focus",
      ),
      ReviewPhoto(
        id: "p2",
        filename: "IMG_2.JPG",
        previewKey: "cl-1/p2.jpg",
        recommendedAction: "trash",
        aiScore: 61,
        aiReason: "Slight blur",
      ),
    ],
  );
}

void main() {
  test("ReviewSetState enforces all-previews-loaded confirm gate and user overrides", () {
    final state = ReviewSetState(cluster: _sampleCluster());
    expect(state.canConfirm, isFalse);
    expect(state.actionFor("p1"), "keep");
    expect(state.actionFor("p2"), "trash");

    state.toggleDecision("p2");
    expect(state.actionFor("p2"), "keep");

    state.markPreviewLoaded("p1");
    expect(state.canConfirm, isFalse);

    state.markPreviewFailed("p2");
    expect(state.failedCount, 1);
    expect(state.canConfirm, isFalse);

    state.markPreviewLoaded("p2");
    expect(state.failedCount, 0);
    expect(state.canConfirm, isTrue);
  });

  test("ReviewApiClient encodes preview path segments and approves decisions", () async {
    Map<String, Object?>? approvedBody;
    final mock = MockClient((request) async {
      if (request.url.path == "/api/clusters") {
        return http.Response(
          jsonEncode({
            "clusters": [
              {
                "id": "cl-1",
                "title": "Kyoto Burst",
                "album_name": "Kyoto",
                "status": "pending_review",
                "photos": [
                  {
                    "id": "p1",
                    "filename": "IMG_1.JPG",
                    "preview_key": "cl-1/p1.jpg",
                    "recommended_action": "keep",
                  },
                ],
              },
            ],
          }),
          200,
        );
      }
      if (request.url.path == "/api/clusters/cl-1/approve") {
        approvedBody = jsonDecode(request.body) as Map<String, Object?>;
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      return http.Response("not found", 404);
    });

    final client = ReviewApiClient(
      baseUrl: "https://photocull.example",
      sessionCookie: "photocull_session=abc",
      httpClient: mock,
    );

    expect(
      client.previewUri("cl-1/p 1.jpg").toString(),
      "https://photocull.example/api/previews/cl-1/p%201.jpg",
    );

    final clusters = await client.fetchPendingClusters();
    expect(clusters.length, 1);

    await client.approveCluster(
      clusterId: "cl-1",
      albumName: "Kyoto Picks",
      decisions: const {"p1": "keep"},
    );
    expect(approvedBody!["album_name"], "Kyoto Picks");
  });

  testWidgets("LightTableReviewPage keeps Confirm disabled until all previews load and supports retry", (tester) async {
    var approvedCalled = false;
    final mock = MockClient((request) async {
      if (request.url.path == "/api/clusters/cl-1/approve") {
        approvedCalled = true;
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      return http.Response("not found", 404);
    });

    final client = ReviewApiClient(
      baseUrl: "https://photocull.example",
      sessionCookie: "photocull_session=abc",
      httpClient: mock,
    );

    final loadCallbacks = <String, VoidCallback>{};
    final failCallbacks = <String, VoidCallback>{};

    await tester.pumpWidget(
      MaterialApp(
        home: LightTableReviewPage(
          cluster: _sampleCluster(),
          reviewClient: client,
          previewImageBuilder: (context, photo, fit, epoch, onLoaded, onError) {
            loadCallbacks[photo.id] = onLoaded;
            failCallbacks[photo.id] = onError;
            return ColoredBox(
              color: Colors.grey,
              child: Text("img-${photo.id}-$epoch"),
            );
          },
        ),
      ),
    );

    // Confirm button is initially disabled and GreasePencilMark exposes Semantics labels.
    final confirmFinder = find.byType(FilledButton);
    expect(tester.widget<FilledButton>(confirmFinder).onPressed, isNull);
    expect(find.bySemanticsLabel("Keep"), findsWidgets);
    expect(find.bySemanticsLabel("Reject"), findsWidgets);

    // Simulate one preview failing -> Retry button surfaces.
    failCallbacks["p2"]!.call();
    await tester.pumpAndSettle();
    expect(find.text("Retry"), findsOneWidget);
    await tester.tap(find.text("Retry"));
    await tester.pumpAndSettle();

    // Load both previews -> Confirm button enables and calls approve API.
    loadCallbacks["p1"]!.call();
    loadCallbacks["p2"]!.call();
    await tester.pumpAndSettle();

    expect(tester.widget<FilledButton>(confirmFinder).onPressed, isNotNull);
    await tester.tap(confirmFinder);
    await tester.pumpAndSettle();
    expect(approvedCalled, isTrue);
  });
}
