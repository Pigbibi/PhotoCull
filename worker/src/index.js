import { getSession, handleAuthRoute, isProcessorAuthorized } from "./auth.js";
import {
  approveAllRecommended,
  approveCluster,
  getApprovedClustersForProcessor,
  getClusterById,
  getOverview,
  listClusters,
  listLogs,
  recordClusterResult,
  upsertClusterFromProcessor,
  VALID_SOURCE_TYPES,
} from "./db.js";

const SCAN_REQUEST_KEY = "_control/scan-request.json";
const STATE_DB_KEY = "_control/state.sqlite3";
const MAX_STATE_DB_BYTES = 20 * 1024 * 1024;
const SQLITE_HEADER_BYTES = [
  0x53, 0x51, 0x4c, 0x69, 0x74, 0x65, 0x20, 0x66,
  0x6f, 0x72, 0x6d, 0x61, 0x74, 0x20, 0x33, 0x00,
];

function isValidSqliteBuffer(buf) {
  if (!buf || buf.byteLength < SQLITE_HEADER_BYTES.length || buf.byteLength > MAX_STATE_DB_BYTES) {
    return false;
  }
  const view = new Uint8Array(buf, 0, SQLITE_HEADER_BYTES.length);
  for (let i = 0; i < SQLITE_HEADER_BYTES.length; i += 1) {
    if (view[i] !== SQLITE_HEADER_BYTES[i]) return false;
  }
  return true;
}

function sanitizePreviewKey(rawKey) {
  const decoded = decodeURIComponent(rawKey || "").replace(/^\/+/, "");
  if (!decoded || decoded.includes("..") || decoded.length > 200 || decoded.startsWith("_control/")) {
    return null;
  }
  return decoded;
}

async function readJsonBody(request) {
  try {
    return await request.json();
  } catch {
    return null;
  }
}

export async function handleRequest(request, env) {
  const url = new URL(request.url);
  const method = request.method.toUpperCase();

  if (url.pathname.startsWith("/api/auth/")) {
    const authResponse = await handleAuthRoute(request, env, url);
    if (authResponse) return authResponse;
  }

  if (url.pathname.startsWith("/api/processor/")) {
    const ok = await isProcessorAuthorized(request, env);
    if (!ok) {
      return Response.json({ error: "Unauthorized processor token" }, { status: 401 });
    }

    if (url.pathname.startsWith("/api/processor/previews/") && method === "PUT") {
      if (!env?.PREVIEWS) {
        return Response.json({ error: "R2 PREVIEWS binding missing" }, { status: 500 });
      }
      const key = sanitizePreviewKey(url.pathname.slice("/api/processor/previews/".length));
      if (!key) {
        return Response.json({ error: "Invalid preview key" }, { status: 400 });
      }
      const body = await request.arrayBuffer();
      const contentType = request.headers.get("Content-Type") || "image/jpeg";
      await env.PREVIEWS.put(key, body, {
        httpMetadata: { contentType },
      });
      return Response.json({ ok: true, key });
    }

    if (url.pathname === "/api/processor/clusters" && method === "POST") {
      const body = await readJsonBody(request);
      if (!body) return Response.json({ error: "Invalid JSON body" }, { status: 400 });
      const res = await upsertClusterFromProcessor(env.DB, body);
      if (res.error) return Response.json({ error: res.error }, { status: res.status || 400 });
      return Response.json(res, { status: res.skipped ? 200 : 201 });
    }

    if (url.pathname === "/api/processor/approved" && method === "GET") {
      const sourceType = url.searchParams.get("source_type");
      const deviceId = url.searchParams.get("device_id");
      if (sourceType && !VALID_SOURCE_TYPES.has(sourceType.trim())) {
        return Response.json({ error: `Invalid source_type: ${sourceType}` }, { status: 400 });
      }
      const clusters = await getApprovedClustersForProcessor(env.DB, {
        sourceType: sourceType || undefined,
        deviceId: deviceId || undefined,
      });
      return Response.json({ clusters });
    }

    if (url.pathname === "/api/processor/scan-request" && method === "GET") {
      if (!env?.PREVIEWS) {
        return Response.json({ requested: false });
      }
      const obj = await env.PREVIEWS.get(SCAN_REQUEST_KEY);
      if (!obj) {
        return Response.json({ requested: false });
      }
      const payload = await obj.json().catch(() => ({}));
      return Response.json({ requested: true, requested_at: payload.requested_at || null });
    }

    if (url.pathname === "/api/processor/scan-request" && method === "DELETE") {
      if (env?.PREVIEWS) {
        await env.PREVIEWS.delete(SCAN_REQUEST_KEY);
      }
      return Response.json({ ok: true });
    }

    if (url.pathname === "/api/processor/state-db" && method === "GET") {
      if (!env?.PREVIEWS) {
        return Response.json({ error: "R2 PREVIEWS binding missing" }, { status: 500 });
      }
      const obj = await env.PREVIEWS.get(STATE_DB_KEY);
      if (!obj) {
        return new Response("State DB not found", { status: 404 });
      }
      const headers = new Headers();
      headers.set("Content-Type", "application/x-sqlite3");
      headers.set("Cache-Control", "no-store");
      return new Response(obj.body, { status: 200, headers });
    }

    if (url.pathname === "/api/processor/state-db" && method === "PUT") {
      if (!env?.PREVIEWS) {
        return Response.json({ error: "R2 PREVIEWS binding missing" }, { status: 500 });
      }
      const body = await request.arrayBuffer();
      if (!isValidSqliteBuffer(body)) {
        return Response.json({ error: "Invalid SQLite state DB payload" }, { status: 400 });
      }
      await env.PREVIEWS.put(STATE_DB_KEY, body, {
        httpMetadata: { contentType: "application/x-sqlite3" },
      });
      return Response.json({ ok: true, bytes: body.byteLength });
    }

    const resultMatch = url.pathname.match(/^\/api\/processor\/clusters\/([^/]+)\/result$/);
    if (resultMatch && method === "POST") {
      const clusterId = decodeURIComponent(resultMatch[1]);
      const body = await readJsonBody(request);
      if (!body) return Response.json({ error: "Invalid JSON body" }, { status: 400 });
      const res = await recordClusterResult(env.DB, env.PREVIEWS, clusterId, body);
      if (res.error) return Response.json({ error: res.error }, { status: res.status || 400 });
      return Response.json(res);
    }

    return Response.json({ error: "Processor endpoint not found" }, { status: 404 });
  }

  if (url.pathname.startsWith("/api/")) {
    const session = await getSession(request, env);
    if (!session) {
      return Response.json({ error: "Unauthorized" }, { status: 401 });
    }
    if (session.readonlyVerify && method !== "GET" && method !== "HEAD") {
      return Response.json(
        { error: "Read-only verification session cannot modify data" },
        { status: 403 },
      );
    }

    if (url.pathname === "/api/overview" && method === "GET") {
      const overview = await getOverview(env.DB);
      return Response.json(overview);
    }

    if (url.pathname === "/api/scan-request" && method === "POST") {
      if (!env?.PREVIEWS) {
        return Response.json({ error: "R2 PREVIEWS binding missing" }, { status: 500 });
      }
      const requestedAt = new Date().toISOString();
      await env.PREVIEWS.put(
        SCAN_REQUEST_KEY,
        JSON.stringify({ requested_at: requestedAt, requested_by: session.login || "owner" }),
        { httpMetadata: { contentType: "application/json" } },
      );
      return Response.json({ ok: true, requested_at: requestedAt }, { status: 202 });
    }

    if (url.pathname === "/api/clusters" && method === "GET") {
      const status = url.searchParams.get("status") || "pending_review";
      const clusters = await listClusters(env.DB, status);
      return Response.json({ clusters });
    }

    if (url.pathname === "/api/clusters/approve-all-recommended" && method === "POST") {
      const res = await approveAllRecommended(env.DB);
      return Response.json(res);
    }

    const approveMatch = url.pathname.match(/^\/api\/clusters\/([^/]+)\/approve$/);
    if (approveMatch && method === "POST") {
      const clusterId = decodeURIComponent(approveMatch[1]);
      const body = await readJsonBody(request);
      if (!body) return Response.json({ error: "Invalid JSON body" }, { status: 400 });
      const res = await approveCluster(env.DB, clusterId, {
        albumName: body.album_name,
        decisions: body.decisions,
      });
      if (res.error) return Response.json({ error: res.error }, { status: res.status || 400 });
      return Response.json(res);
    }

    const detailMatch = url.pathname.match(/^\/api\/clusters\/([^/]+)$/);
    if (detailMatch && method === "GET") {
      const clusterId = decodeURIComponent(detailMatch[1]);
      const cluster = await getClusterById(env.DB, clusterId);
      if (!cluster) return Response.json({ error: "Cluster not found" }, { status: 404 });
      return Response.json({ cluster });
    }

    if (url.pathname.startsWith("/api/previews/") && method === "GET") {
      if (!env?.PREVIEWS) {
        return Response.json({ error: "R2 PREVIEWS binding missing" }, { status: 500 });
      }
      const key = sanitizePreviewKey(url.pathname.slice("/api/previews/".length));
      if (!key) return Response.json({ error: "Invalid preview key" }, { status: 400 });

      const obj = await env.PREVIEWS.get(key);
      if (!obj) return new Response("Preview not found", { status: 404 });

      const headers = new Headers();
      headers.set("Content-Type", obj.httpMetadata?.contentType || "image/jpeg");
      headers.set("Cache-Control", "private, max-age=3600");
      return new Response(obj.body, { status: 200, headers });
    }

    if (url.pathname === "/api/logs" && method === "GET") {
      const limit = url.searchParams.get("limit") || "50";
      const logs = await listLogs(env.DB, limit);
      return Response.json({ logs });
    }

    return Response.json({ error: "API route not found" }, { status: 404 });
  }

  if (env?.ASSETS) {
    return env.ASSETS.fetch(request);
  }
  return new Response("Not Found", { status: 404 });
}

function withSecurityHeaders(response) {
  const headers = new Headers(response.headers);
  if (!headers.has("X-Content-Type-Options")) {
    headers.set("X-Content-Type-Options", "nosniff");
  }
  if (!headers.has("Referrer-Policy")) {
    headers.set("Referrer-Policy", "no-referrer");
  }
  if (!headers.has("X-Frame-Options")) {
    headers.set("X-Frame-Options", "DENY");
  }
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers,
  });
}

export default {
  async fetch(request, env) {
    const response = await handleRequest(request, env);
    return withSecurityHeaders(response);
  },
};
