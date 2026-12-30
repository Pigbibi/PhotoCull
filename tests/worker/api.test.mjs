import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { fileURLToPath } from "node:url";

import { signPayload } from "../../worker/src/auth.js";
import { handleRequest } from "../../worker/src/index.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT_DIR = path.resolve(__dirname, "../..");
const MIGRATION_SQL = fs
  .readdirSync(path.join(ROOT_DIR, "migrations"))
  .filter((name) => /^\d{4}_.*\.sql$/.test(name))
  .sort()
  .map((name) => fs.readFileSync(path.join(ROOT_DIR, "migrations", name), "utf8"))
  .join("\n");

function createMockD1() {
  const sqlite = new DatabaseSync(":memory:");
  sqlite.exec("PRAGMA foreign_keys = ON;");
  sqlite.exec(MIGRATION_SQL);

  function wrapStmt(sql, params = []) {
    return {
      bind(...bound) {
        return wrapStmt(sql, bound);
      },
      async first() {
        const stmt = sqlite.prepare(sql);
        const row = stmt.get(...params);
        return row ?? null;
      },
      async all() {
        const stmt = sqlite.prepare(sql);
        const results = stmt.all(...params);
        return { results };
      },
      async run() {
        const stmt = sqlite.prepare(sql);
        const info = stmt.run(...params);
        return { success: true, meta: info };
      },
    };
  }

  return {
    sqlite,
    prepare(sql) {
      return wrapStmt(sql);
    },
  };
}

function createMockR2() {
  const store = new Map();
  return {
    store,
    async put(key, body, opts = {}) {
      const buf =
        typeof body === "string"
          ? new TextEncoder().encode(body)
          : body instanceof ArrayBuffer
            ? new Uint8Array(body)
            : new Uint8Array(body);
      store.set(key, {
        body: buf,
        httpMetadata: opts.httpMetadata || {},
      });
    },
    async get(key) {
      const item = store.get(key);
      if (!item) return null;
      return {
        body: item.body,
        httpMetadata: item.httpMetadata,
        async json() {
          return JSON.parse(new TextDecoder().decode(item.body));
        },
      };
    },
    async delete(key) {
      store.delete(key);
    },
  };
}

function makeEnv(db, previews) {
  return {
    DB: db,
    PREVIEWS: previews,
    SESSION_SECRET: "test-session-secret-0123456789abcdef",
    PROCESSOR_TOKEN: "test-processor-token-0123456789abcdef",
    ALLOWED_GITHUB_LOGINS: "pigbibi",
    APP_ORIGIN: "https://photocull.example",
  };
}

async function createUserCookie(env, login = "Pigbibi") {
  const sid = "sess_test_1";
  const expires = new Date(Date.now() + 3600_000).toISOString();
  await env.DB.prepare("INSERT INTO sessions (id, github_login, expires_at) VALUES (?, ?, ?)")
    .bind(sid, login, expires)
    .run();
  const signed = await signPayload(
    { sid, login, exp: Date.now() + 3600_000 },
    env.SESSION_SECRET,
  );
  return `photocull_session=${encodeURIComponent(signed)}`;
}

test("unauthorized user and processor requests return 401", async () => {
  const db = createMockD1();
  const r2 = createMockR2();
  const env = makeEnv(db, r2);

  for (const urlPath of [
    "/api/overview",
    "/api/clusters",
    "/api/previews/cl_1/ph_1.jpg",
    "/api/logs",
  ]) {
    const res = await handleRequest(new Request(`https://photocull.example${urlPath}`), env);
    assert.equal(res.status, 401, `${urlPath} should return 401`);
  }

  const badProc = await handleRequest(
    new Request("https://photocull.example/api/processor/approved", {
      headers: { Authorization: "Bearer wrong-token" },
    }),
    env,
  );
  assert.equal(badProc.status, 401);
});

test("full cluster lifecycle: ingest -> preview -> approve -> execute -> complete", async () => {
  const db = createMockD1();
  const r2 = createMockR2();
  const env = makeEnv(db, r2);
  const procHeaders = {
    Authorization: `Bearer ${env.PROCESSOR_TOKEN}`,
  };

  // 1. Processor uploads preview images
  const jpegBytes = new Uint8Array([0xff, 0xd8, 0xff, 0xd9]);
  // Each photo gets a review preview and a lasting thumbnail under thumbs/.
  for (const key of ["cl_1/ph_1.jpg", "cl_1/ph_2.jpg", "thumbs/cl_1/ph_1.jpg", "thumbs/cl_1/ph_2.jpg"]) {
    const putRes = await handleRequest(
      new Request(`https://photocull.example/api/processor/previews/${key}`, {
        method: "PUT",
        headers: { ...procHeaders, "Content-Type": "image/jpeg" },
        body: jpegBytes,
      }),
      env,
    );
    assert.equal(putRes.status, 200);
  }

  // 2. Processor submits burst cluster
  const ingestRes = await handleRequest(
    new Request("https://photocull.example/api/processor/clusters", {
      method: "POST",
      headers: { ...procHeaders, "Content-Type": "application/json" },
      body: JSON.stringify({
        id: "cl_1",
        title: "2026-10-03 14:22 · 连拍 2 张",
        album_name: "2026-10 川西旅拍",
        captured_at: "2026-10-03T14:22:00Z",
        photos: [
          {
            id: "ph_1",
            onedrive_item_id: "OD_1",
            onedrive_etag: '"e1"',
            onedrive_path: "/Pictures/Camera Roll/IMG_1.jpg",
            filename: "IMG_1.jpg",
            size_bytes: 4_000_000,
            taken_at: "2026-10-03T14:22:00Z",
            preview_key: "cl_1/ph_1.jpg",
            recommended_action: "keep",
            ai_score: 92,
            ai_reason: "主体清晰",
            sort_order: 0,
          },
          {
            id: "ph_2",
            onedrive_item_id: "OD_2",
            onedrive_etag: '"e2"',
            onedrive_path: "/Pictures/Camera Roll/IMG_2.jpg",
            filename: "IMG_2.jpg",
            size_bytes: 3_500_000,
            taken_at: "2026-10-03T14:22:02Z",
            preview_key: "cl_1/ph_2.jpg",
            recommended_action: "trash",
            ai_score: 54,
            ai_reason: "轻微抖动",
            sort_order: 1,
          },
        ],
      }),
    }),
    env,
  );
  assert.equal(ingestRes.status, 201);

  // 3. Authenticated user checks overview, preview, and approves with custom album
  const userCookie = await createUserCookie(env);
  const ovRes = await handleRequest(
    new Request("https://photocull.example/api/overview", {
      headers: { Cookie: userCookie },
    }),
    env,
  );
  assert.equal(ovRes.status, 200);
  const ov = await ovRes.json();
  assert.equal(ov.pending_clusters, 1);
  assert.equal(ov.pending_trash_bytes, 3_500_000);

  const prevRes = await handleRequest(
    new Request("https://photocull.example/api/previews/cl_1%2Fph_1.jpg", {
      headers: { Cookie: userCookie },
    }),
    env,
  );
  assert.equal(prevRes.status, 200);
  assert.equal(prevRes.headers.get("Cache-Control"), "private, max-age=3600");

  const approveRes = await handleRequest(
    new Request("https://photocull.example/api/clusters/cl_1/approve", {
      method: "POST",
      headers: { Cookie: userCookie, "Content-Type": "application/json" },
      body: JSON.stringify({
        album_name: "2026-10 稻城亚丁",
        decisions: { ph_1: "keep", ph_2: "trash" },
      }),
    }),
    env,
  );
  assert.equal(approveRes.status, 200);
  const approvedBody = await approveRes.json();
  assert.equal(approvedBody.cluster.status, "approved");
  assert.equal(approvedBody.cluster.album_name, "2026-10 稻城亚丁");

  // 4. Processor fetches approved clusters
  const pollRes = await handleRequest(
    new Request("https://photocull.example/api/processor/approved", {
      headers: procHeaders,
    }),
    env,
  );
  assert.equal(pollRes.status, 200);
  const polled = await pollRes.json();
  assert.equal(polled.clusters.length, 1);
  assert.equal(polled.clusters[0].photos[1].effective_action, "trash");

  // 5. Processor reports execution completion
  const resultRes = await handleRequest(
    new Request("https://photocull.example/api/processor/clusters/cl_1/result", {
      method: "POST",
      headers: { ...procHeaders, "Content-Type": "application/json" },
      body: JSON.stringify({
        status: "completed",
        delete_previews: true,
        results: [
          {
            photo_id: "ph_1",
            onedrive_status: "kept",
            gphotos_status: "uploaded",
            gphotos_media_item_id: "GP_MEDIA_1",
          },
          {
            photo_id: "ph_2",
            onedrive_status: "trashed",
            gphotos_status: "skipped",
          },
        ],
      }),
    }),
    env,
  );
  assert.equal(resultRes.status, 200);
  const resultBody = await resultRes.json();
  assert.equal(resultBody.cluster.status, "completed");

  // Completion removes the review previews and keeps the thumbnails.
  assert.deepEqual([...r2.store.keys()].sort(), ["thumbs/cl_1/ph_1.jpg", "thumbs/cl_1/ph_2.jpg"]);
  const thumbRes = await handleRequest(
    new Request("https://photocull.example/api/previews/thumbs%2Fcl_1%2Fph_1.jpg", {
      headers: { Cookie: userCookie },
    }),
    env,
  );
  assert.equal(thumbRes.status, 200);

  // Overview reflects synced & freed metrics
  const ov2 = await (
    await handleRequest(
      new Request("https://photocull.example/api/overview", {
        headers: { Cookie: userCookie },
      }),
      env,
    )
  ).json();
  assert.equal(ov2.pending_clusters, 0);
  assert.equal(ov2.completed_clusters, 1);
  assert.equal(ov2.synced_gphotos_photos, 1);
  assert.equal(ov2.freed_bytes, 3_500_000);
});

test("approve-all-recommended approves all pending clusters", async () => {
  const db = createMockD1();
  const r2 = createMockR2();
  const env = makeEnv(db, r2);
  const procHeaders = {
    Authorization: `Bearer ${env.PROCESSOR_TOKEN}`,
    "Content-Type": "application/json",
  };

  await handleRequest(
    new Request("https://photocull.example/api/processor/clusters", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({
        id: "cl_bulk",
        title: "2026-10-04 · 单张",
        album_name: "2026-10 旅拍精选",
        photos: [
          {
            id: "ph_bulk",
            onedrive_item_id: "OD_BULK",
            filename: "IMG_BULK.jpg",
            preview_key: "cl_bulk/ph_bulk.jpg",
            recommended_action: "keep",
          },
        ],
      }),
    }),
    env,
  );

  const userCookie = await createUserCookie(env);
  const res = await handleRequest(
    new Request("https://photocull.example/api/clusters/approve-all-recommended", {
      method: "POST",
      headers: { Cookie: userCookie },
    }),
    env,
  );
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.approved_count, 1);
});

test("on-demand scan-request lifecycle between web user and processor", async () => {
  const db = createMockD1();
  const r2 = createMockR2();
  const env = makeEnv(db, r2);
  const procHeaders = { Authorization: `Bearer ${env.PROCESSOR_TOKEN}` };
  const userCookie = await createUserCookie(env);

  const initial = await (await handleRequest(new Request("https://photocull.example/api/processor/scan-request", { headers: procHeaders }), env)).json();
  assert.equal(initial.requested, false);

  const reqRes = await handleRequest(new Request("https://photocull.example/api/scan-request", { method: "POST", headers: { Cookie: userCookie } }), env);
  assert.equal(reqRes.status, 202);

  const blockedPreview = await handleRequest(new Request("https://photocull.example/api/previews/_control%2Fscan-request.json", { headers: { Cookie: userCookie } }), env);
  assert.equal(blockedPreview.status, 400);

  const pending = await (await handleRequest(new Request("https://photocull.example/api/processor/scan-request", { headers: procHeaders }), env)).json();
  assert.equal(pending.requested, true);
  assert.ok(pending.requested_at);

  const delRes = await handleRequest(new Request("https://photocull.example/api/processor/scan-request", { method: "DELETE", headers: procHeaders }), env);
  assert.equal(delRes.status, 200);

  const after = await (await handleRequest(new Request("https://photocull.example/api/processor/scan-request", { headers: procHeaders }), env)).json();
  assert.equal(after.requested, false);
});

test("multi-source mobile clusters submit, filter approved by source/device, and record generic results", async () => {
  const db = createMockD1();
  const r2 = createMockR2();
  const env = makeEnv(db, r2);
  const procHeaders = {
    Authorization: `Bearer ${env.PROCESSOR_TOKEN}`,
    "Content-Type": "application/json",
  };

  // Submit a legacy OneDrive cluster (defaults to source_type=onedrive, target_provider=gphotos)
  const odRes = await handleRequest(
    new Request("https://photocull.example/api/processor/clusters", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({
        id: "cluster-od-1",
        title: "OneDrive Burst",
        photos: [
          {
            id: "od-p1",
            onedrive_item_id: "od-item-1",
            filename: "IMG_0001.JPG",
            size_bytes: 1000,
            preview_key: "cluster-od-1/od-p1.jpg",
            recommended_action: "keep",
          },
        ],
      }),
    }),
    env,
  );
  assert.equal(odRes.status, 201);
  const odBody = await odRes.json();
  assert.equal(odBody.cluster.source_type, "onedrive");
  assert.equal(odBody.cluster.target_provider, "gphotos");

  // Submit an iOS PhotoKit cluster targeting OneDrive (no onedrive_item_id needed)
  const iosRes = await handleRequest(
    new Request("https://photocull.example/api/processor/clusters", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({
        id: "cluster-ios-1",
        title: "iPhone Burst",
        source_type: "ios_photos",
        source_device_id: "iphone-device-1",
        target_provider: "onedrive",
        photos: [
          {
            id: "ios-p1",
            source_asset_id: "PHASSET-AAA",
            filename: "IMG_1001.HEIC",
            size_bytes: 2000,
            preview_key: "cluster-ios-1/ios-p1.jpg",
            recommended_action: "keep",
          },
          {
            id: "ios-p2",
            source_asset_id: "PHASSET-BBB",
            filename: "IMG_1002.HEIC",
            size_bytes: 1500,
            preview_key: "cluster-ios-1/ios-p2.jpg",
            recommended_action: "trash",
          },
        ],
      }),
    }),
    env,
  );
  assert.equal(iosRes.status, 201);
  const iosBody = await iosRes.json();
  assert.equal(iosBody.cluster.source_type, "ios_photos");
  assert.equal(iosBody.cluster.source_device_id, "iphone-device-1");
  assert.equal(iosBody.cluster.target_provider, "onedrive");
  assert.equal(iosBody.cluster.photos[0].source_asset_id, "PHASSET-AAA");

  // Approve both clusters
  const userCookie = await createUserCookie(env);
  const approveAll = await handleRequest(
    new Request("https://photocull.example/api/clusters/approve-all-recommended", {
      method: "POST",
      headers: { Cookie: userCookie },
    }),
    env,
  );
  assert.equal(approveAll.status, 200);

  // Filter approved clusters by source_type + device_id
  const iosApproved = await (
    await handleRequest(
      new Request(
        "https://photocull.example/api/processor/approved?source_type=ios_photos&device_id=iphone-device-1",
        { headers: procHeaders },
      ),
      env,
    )
  ).json();
  assert.equal(iosApproved.clusters.length, 1);
  assert.equal(iosApproved.clusters[0].id, "cluster-ios-1");

  const otherDeviceApproved = await (
    await handleRequest(
      new Request(
        "https://photocull.example/api/processor/approved?source_type=ios_photos&device_id=iphone-device-2",
        { headers: procHeaders },
      ),
      env,
    )
  ).json();
  assert.equal(otherDeviceApproved.clusters.length, 0);

  const odApproved = await (
    await handleRequest(
      new Request("https://photocull.example/api/processor/approved?source_type=onedrive", {
        headers: procHeaders,
      }),
      env,
    )
  ).json();
  assert.equal(odApproved.clusters.length, 1);
  assert.equal(odApproved.clusters[0].id, "cluster-od-1");

  // Unfiltered legacy processor polls must only claim OneDrive clusters (never steal mobile clusters)
  const legacyApproved = await (
    await handleRequest(
      new Request("https://photocull.example/api/processor/approved", {
        headers: procHeaders,
      }),
      env,
    )
  ).json();
  assert.equal(legacyApproved.clusters.length, 1);
  assert.equal(legacyApproved.clusters[0].id, "cluster-od-1");

  // Record generic result from mobile client
  const resultRes = await handleRequest(
    new Request("https://photocull.example/api/processor/clusters/cluster-ios-1/result", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({
        status: "completed",
        results: [
          {
            photo_id: "ios-p1",
            source_status: "kept",
            target_status: "uploaded",
            target_item_id: "od-uploaded-123",
          },
          {
            photo_id: "ios-p2",
            source_status: "trashed",
            target_status: "skipped",
          },
        ],
      }),
    }),
    env,
  );
  assert.equal(resultRes.status, 200);
  const resultBody = await resultRes.json();
  assert.equal(resultBody.cluster.status, "completed");
  assert.equal(resultBody.cluster.photos[0].target_status, "uploaded");
  assert.equal(resultBody.cluster.photos[0].target_item_id, "od-uploaded-123");
  assert.equal(resultBody.cluster.photos[0].gphotos_status, "skipped");
  assert.equal(resultBody.cluster.photos[0].gphotos_media_item_id, null);
  assert.equal(resultBody.cluster.photos[1].source_status, "trashed");
  assert.equal(resultBody.cluster.photos[1].onedrive_status, "skipped");

  // Reject invalid source_type and target_provider
  const badSource = await handleRequest(
    new Request("https://photocull.example/api/processor/approved?source_type=dropbox", {
      headers: procHeaders,
    }),
    env,
  );
  assert.equal(badSource.status, 400);

  const badTarget = await handleRequest(
    new Request("https://photocull.example/api/processor/clusters", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({
        id: "cluster-bad",
        title: "Bad Target",
        target_provider: "dropbox",
        photos: [
          {
            id: "bad-p1",
            source_asset_id: "A1",
            filename: "a.jpg",
            preview_key: "bad/a.jpg",
            recommended_action: "keep",
          },
        ],
      }),
    }),
    env,
  );
  assert.equal(badTarget.status, 400);
});

// Answers like the central AI gateway: first the token, then the chat completion.
function gatewayFetch(answer, calls = []) {
  return async (url, init) => {
    calls.push({ url, headers: init.headers, body: init.body && JSON.parse(init.body) });
    if (url.endsWith("/v1/token/machine")) {
      return Response.json({ token: "short-lived-token", expires_at: 0 });
    }
    return Response.json({ choices: [{ message: { content: answer } }] });
  };
}

test("processor ai-cull endpoint validates payloads, parses the AI answer, and fails safe to keep", async () => {
  const db = createMockD1();
  const r2 = createMockR2();
  const baseEnv = makeEnv(db, r2);
  const procHeaders = {
    Authorization: `Bearer ${baseEnv.PROCESSOR_TOKEN}`,
    "Content-Type": "application/json",
  };

  // Unauthorized rejected
  const unauth = await handleRequest(
    new Request("https://photocull.example/api/processor/ai-cull", {
      method: "POST",
      body: JSON.stringify({ count: 2, contact_sheet_base64: "AAAA" }),
    }),
    makeEnv(db, r2),
  );
  assert.equal(unauth.status, 401);

  // Invalid count rejected
  const badCount = await handleRequest(
    new Request("https://photocull.example/api/processor/ai-cull", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({ count: 0, contact_sheet_base64: "AAAA" }),
    }),
    makeEnv(db, r2),
  );
  assert.equal(badCount.status, 400);

  // A missing gateway fails safe to all keep
  const noKeyRes = await handleRequest(
    new Request("https://photocull.example/api/processor/ai-cull", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({
        count: 2,
        contact_sheet_base64: "AAAA",
        default_album: "2026-12 旅拍精选",
      }),
    }),
    makeEnv(db, r2),
  );
  assert.equal(noKeyRes.status, 200);
  const noKeyJson = await noKeyRes.json();
  assert.equal(noKeyJson.suggested_album, "2026-12 旅拍精选");
  assert.deepEqual(
    noKeyJson.picks.map((p) => p.action),
    ["keep", "keep"],
  );

  // Valid gateway response parses keep/trash, album name, and defaults missing index to keep
  const calls = [];
  const envWithGateway = {
    ...makeEnv(db, r2),
    AI_GATEWAY_URL: "https://gateway.example/",
    AI_GATEWAY_SECRET: "test-gateway-secret",
    FETCH_IMPL: gatewayFetch(
      '```json\n{"suggested_album":"京都夜景","picks":[{"index":1,"action":"keep","score":93,"reason":"构图稳定清晰"},{"index":2,"action":"trash","score":41,"reason":"明显抖糊"}]}\n```',
      calls,
    ),
  };
  const aiRes = await handleRequest(
    new Request("https://photocull.example/api/processor/ai-cull", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({
        count: 3,
        contact_sheet_base64: "AAAA",
        default_album: "默认相册",
      }),
    }),
    envWithGateway,
  );
  assert.equal(aiRes.status, 200);
  const aiJson = await aiRes.json();
  assert.deepEqual(
    calls.map((c) => c.url),
    ["https://gateway.example/v1/token/machine", "https://gateway.example/v1/chat/completions"],
  );
  assert.equal(calls[0].headers["x-caller-id"], "photocull");
  assert.equal(calls[0].headers.Authorization, "Bearer test-gateway-secret");
  assert.equal(calls[1].headers.Authorization, "Bearer short-lived-token");
  assert.equal(calls[1].body.model, "vision");
  assert.equal(calls[1].body.messages[0].content[1].image_url.url, "data:image/jpeg;base64,AAAA");
  assert.equal(aiJson.suggested_album, "京都夜景");
  assert.deepEqual(
    aiJson.picks.map((p) => p.action),
    ["keep", "trash", "keep"],
  );

  // Upstream failure fails safe to all keep
  const envFail = {
    ...envWithGateway,
    FETCH_IMPL: async () => new Response("upstream error", { status: 503 }),
  };
  const failRes = await handleRequest(
    new Request("https://photocull.example/api/processor/ai-cull", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({ count: 2, contact_sheet_base64: "AAAA" }),
    }),
    envFail,
  );
  assert.equal(failRes.status, 200);
  const failJson = await failRes.json();
  assert.deepEqual(
    failJson.picks.map((p) => p.action),
    ["keep", "keep"],
  );
});

test("processor ai-moments endpoint picks 9-grid, generates captions, and falls back safely", async () => {
  const db = createMockD1();
  const r2 = createMockR2();
  const baseEnv = makeEnv(db, r2);
  const procHeaders = {
    Authorization: `Bearer ${baseEnv.PROCESSOR_TOKEN}`,
    "Content-Type": "application/json",
  };

  // Unauthorized rejected
  const unauth = await handleRequest(
    new Request("https://photocull.example/api/processor/ai-moments", {
      method: "POST",
      body: JSON.stringify({ count: 12, contact_sheet_base64: "AAAA" }),
    }),
    makeEnv(db, r2),
  );
  assert.equal(unauth.status, 401);

  // Invalid target_count rejected
  const badTarget = await handleRequest(
    new Request("https://photocull.example/api/processor/ai-moments", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({ count: 12, target_count: 15, contact_sheet_base64: "AAAA" }),
    }),
    makeEnv(db, r2),
  );
  assert.equal(badTarget.status, 400);

  // Valid gateway JSON parsed, deduplicated, and topped up to target_count
  const envWithGateway = {
    ...makeEnv(db, r2),
    AI_GATEWAY_URL: "https://gateway.example/",
    AI_GATEWAY_SECRET: "test-gateway-secret",
    FETCH_IMPL: gatewayFetch(
      JSON.stringify({
        selected_indices: [12, 3, 12, 99, 5, 1, 8, 2, 7, 10, 4],
        best_index: 5,
        photo_reasons: { "5": "Golden hour light and sharpest focus", "12": "Clean framing" },
        captions: [
          "Quiet autumn dusk in Kyoto, kept the best light.",
          "Twenty thousand steps and one calm sunset.",
          "Late October leaves, just right.",
        ],
        layout_tip: "Hero sunset centered at #5 with balanced tones.",
      }),
    ),
  };
  const okRes = await handleRequest(
    new Request("https://photocull.example/api/processor/ai-moments", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({
        count: 12,
        target_count: 9,
        contact_sheet_base64: "AAAA",
        style: "poetic",
        language: "en",
        theme_hint: "Kyoto autumn",
      }),
    }),
    envWithGateway,
  );
  assert.equal(okRes.status, 200);
  const okJson = await okRes.json();
  assert.equal(okJson.is_fallback, false);
  assert.equal(okJson.language, "en");
  assert.equal(okJson.best_index, 5);
  assert.equal(okJson.photo_reasons["5"], "Golden hour light and sharpest focus");
  assert.deepEqual(okJson.selected_indices, [12, 3, 5, 1, 8, 2, 7, 10, 4]);
  assert.equal(okJson.captions.length, 3);
  assert.equal(okJson.layout_tip, "Hero sunset centered at #5 with balanced tones.");

  // Upstream failure returns localized deterministic evenly spaced fallback without crashing
  const envFail = {
    ...envWithGateway,
    FETCH_IMPL: async () => new Response("error", { status: 502 }),
  };
  const failRes = await handleRequest(
    new Request("https://photocull.example/api/processor/ai-moments", {
      method: "POST",
      headers: procHeaders,
      body: JSON.stringify({
        count: 12,
        target_count: 4,
        language: "ja",
        contact_sheet_base64: "AAAA",
        theme_hint: "京都",
      }),
    }),
    envFail,
  );
  assert.equal(failRes.status, 200);
  const failJson = await failRes.json();
  assert.equal(failJson.is_fallback, true);
  assert.equal(failJson.language, "ja");
  assert.equal(failJson.selected_indices.length, 4);
  assert.equal(new Set(failJson.selected_indices).size, 4);
  assert.ok(failJson.selected_indices.includes(failJson.best_index));
  assert.ok(failJson.captions[0].includes("京都"));
});
