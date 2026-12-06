import "dart:convert";

import "package:flutter_test/flutter_test.dart";
import "package:http/http.dart" as http;
import "package:http/testing.dart";
import "package:photocull_mobile/models/review_models.dart";
import "package:photocull_mobile/services/review_api_client.dart";

void main() {
  test("ReviewSetState blocks confirm until every preview has loaded", () {
    final cluster = ReviewCluster(
      id: "c1",
      title: "Burst 1",
      albumName: "Trip",
      status: "pending_review",
      photos: const [
        ReviewPhoto(
          id: "p1",
          filename: "IMG_1.JPG",
          previewKey: "c1/p1.jpg",
          recommendedAction: "keep",
          aiScore: 9.2,
        ),
        ReviewPhoto(
          id: "p2",
          filename: "IMG_2.JPG",
          previewKey: "c1/p2.jpg",
          recommendedAction: "trash",
          userAction: "keep",
          aiScore: 6.1,
        ),
      ],
    );

    final state = ReviewSetState(cluster: cluster);
    expect(state.canConfirm, isFalse);
    expect(state.actionFor("p1"), "keep");
    expect(state.actionFor("p2"), "keep"); // user_action overrides recommended_action

    state.toggleDecision("p2");
    expect(state.actionFor("p2"), "trash");

    state.markPreviewLoaded("p1");
    expect(state.canConfirm, isFalse);
    expect(state.loadedCount, 1);

    state.markPreviewLoaded("p2");
    expect(state.canConfirm, isTrue);
    expect(state.loadedCount, 2);
  });

  test("ReviewApiClient fetches pending clusters and submits approve payload", () async {
    http.Request? approveReq;
    final mockClient = MockClient((request) async {
      if (request.url.path == "/api/clusters") {
        return http.Response(
          jsonEncode({
            "clusters": [
              {
                "id": "c1",
                "title": "Burst 1",
                "album_name": "Trip",
                "status": "pending_review",
                "photos": [
                  {
                    "id": "p1",
                    "filename": "IMG_1.JPG",
                    "preview_key": "c1/p1.jpg",
                    "recommended_action": "keep",
                    "ai_score": 8.5,
                  },
                ],
              },
            ],
          }),
          200,
        );
      }
      if (request.url.path == "/api/clusters/c1/approve") {
        approveReq = request;
        return http.Response(jsonEncode({"ok": true}), 200);
      }
      return http.Response("not found", 404);
    });

    final api = ReviewApiClient(
      baseUrl: "https://photocull.example",
      sessionCookie: "photocull_session=abc",
      httpClient: mockClient,
    );

    final clusters = await api.fetchPendingClusters();
    expect(clusters.length, 1);
    expect(clusters.first.photos.first.aiScore, 8.5);

    await api.approveCluster(
      clusterId: "c1",
      albumName: "Kyoto",
      decisions: const {"p1": "keep"},
    );

    expect(approveReq, isNotNull);
    expect(approveReq!.headers["Cookie"], "photocull_session=abc");
    final body = jsonDecode(approveReq!.body) as Map<String, Object?>;
    expect(body["album_name"], "Kyoto");
    expect((body["decisions"] as Map<String, Object?>)["p1"], "keep");
  });
}
