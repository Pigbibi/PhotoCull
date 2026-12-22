import assert from "node:assert/strict";
import fs from "node:fs";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";

import { signPayload } from "../../worker/src/auth.js";
import { handleRequest } from "../../worker/src/index.js";
import { BROKER_KEYS, brokerSession, maskReadonly, maskText } from "../../worker/src/readonly.js";

const ORIGIN = "https://photocull.example";
const VERIFY = "unit-test-only-verify-key";
const migrations = new URL("../../migrations/", import.meta.url);
const now = () => Math.floor(Date.now() / 1000);
const b64 = (bytes) => Buffer.from(bytes).toString("base64url");
const FIXED = {
  status: "completed", recommended_action: "keep", user_action: "trash", onedrive_status: "trashed",
  gphotos_status: "uploaded", action: "approve", outcome: "ok", source_type: "onedrive", target_provider: "gphotos",
};

/** The real schema with a private marker in every text column, including future ones. */
function privateDatabase() {
  const sqlite = new DatabaseSync(":memory:");
  for (const name of fs.readdirSync(migrations).filter((n) => n.endsWith(".sql")).sort()) {
    sqlite.exec(fs.readFileSync(new URL(name, migrations), "utf8"));
  }
  for (const table of ["clusters", "photos", "execution_logs"]) {
    const columns = sqlite.prepare(`PRAGMA table_info(${table})`).all();
    const values = columns.map(({ name, type }) => {
      if (name === "cluster_id" || (table === "clusters" && name === "id")) return "PRIVATE-set";
      return FIXED[name] ?? (type === "TEXT" ? `PRIVATE ${name} 京都 987` : 1);
    });
    sqlite
      .prepare(`INSERT INTO ${table} (${columns.map((c) => c.name).join(",")}) VALUES (${columns.map(() => "?").join(",")})`)
      .run(...values);
  }
  const statement = (sql, params = []) => ({
    bind: (...bound) => statement(sql, bound),
    first: async () => sqlite.prepare(sql).get(...params) ?? null,
    all: async () => ({ results: sqlite.prepare(sql).all(...params) }),
    run: async () => assert.fail("a read-only request wrote to the database"),
  });
  return { prepare: statement };
}

async function get(path, env = {}) {
  const token = await signPayload(
    { iss: "cloud-deploy-kit", role: "readonly_verify", aud: ORIGIN, iat: now(), exp: now() + 300 }, VERIFY,
  );
  return handleRequest(
    new Request(ORIGIN + path, { headers: { Cookie: `__readonly_verify=${encodeURIComponent(token)}` } }),
    { DB: privateDatabase(), SESSION_SECRET: "unit-test-only-session-key", VERIFY_SESSION_SECRET: VERIFY, ...env },
  );
}

test("a read-only session never receives private content", async () => {
  for (const path of ["/api/auth/me", "/api/overview", "/api/clusters?status=history", "/api/clusters?status=all", "/api/logs"]) {
    const res = await get(path);
    const text = await res.text();
    assert.equal(res.status, 200, path);
    assert.ok(!/PRIVATE|京都|987/.test(text), `${path}: ${text}`);
  }
});

test("masked sets keep the shape the review needs", async () => {
  const { clusters: [set] } = await (await get("/api/clusters?status=history")).json();
  const [photo] = set.photos;
  assert.equal(set.status, "completed");
  assert.equal(set.title, "xxxxxxx xxxxx 字字 000");
  assert.deepEqual([photo.effective_action, photo.ai_score, photo.gphotos_status], ["trash", 1, "uploaded"]);
  assert.equal(photo.cluster_id, set.id);
  assert.match(photo.preview_key, /^[0-9a-f]{24}$/);
  const { logs: [log] } = await (await get("/api/logs")).json();
  assert.deepEqual([log.action, log.outcome, log.cluster_title], ["approve", "ok", set.title]);
  assert.ok(!("detail" in log) && !("onedrive_path" in photo) && !("sha256" in photo));
});

test("previews are placeholders and storage is never read", async () => {
  const PREVIEWS = { get: async () => assert.fail("a read-only request read a photo") };
  for (const path of ["/api/previews/PRIVATE.jpg", "/api/previews/thumbs/PRIVATE.jpg", "/api/previews/_control/scan-request.json"]) {
    const res = await get(path, { PREVIEWS });
    assert.equal(res.headers.get("Content-Type"), "image/svg+xml");
    assert.ok(!(await res.text()).includes("PRIVATE"));
  }
});

test("routes outside the list are refused", async () => {
  for (const path of ["/api/clusters/PRIVATE-set", "/api/new-feature"]) assert.equal((await get(path)).status, 403, path);
});

test("unknown fields and unexpected values are dropped", async () => {
  assert.deepEqual(
    await maskReadonly({ later: "x", count: 7, nested: { id: "a" }, status: "a private sentence", width: 2, ok: true }),
    { width: 2, ok: true },
  );
  assert.equal(maskText("Kyoto 京都 2024!"), "xxxxx 字字 0000!");
});

test("broker sessions need a listed key, this origin and a short lifetime", async () => {
  for (const key of Object.values(BROKER_KEYS)) {
    assert.equal((await crypto.subtle.importKey("raw", Buffer.from(key, "base64url"), "Ed25519", false, ["verify"])).type, "public");
  }
  const pair = await crypto.subtle.generateKey("Ed25519", true, ["sign", "verify"]);
  const keys = { k1: b64(await crypto.subtle.exportKey("raw", pair.publicKey)) };
  const sign = async (claims = {}) => {
    const body = b64(JSON.stringify({
      iss: "agentops-broker", role: "readonly_verify", kid: "k1", aud: ORIGIN, iat: now(), exp: now() + 300, ...claims,
    }));
    return `ed1.${body}.${b64(await crypto.subtle.sign("Ed25519", pair.privateKey, Buffer.from(`ed1.${body}`)))}`;
  };
  assert.equal((await brokerSession(await sign(), ORIGIN, keys)).kid, "k1");
  assert.equal(await brokerSession(await sign(), ORIGIN), null, "the deployed key did not sign this");
  for (const claims of [
    { aud: "https://other.example" }, { kid: "k2" }, { kid: "toString" }, { iss: "cloud-deploy-kit" }, { role: "owner" },
    { exp: now() - 1 }, { exp: now() + 400 }, { iat: now() + 120 }, { iat: "1" },
  ]) {
    assert.equal(await brokerSession(await sign(claims), ORIGIN, keys), null, JSON.stringify(claims));
  }
  const token = await sign();
  for (const bad of [token.slice(4), `${token}.x`, "ed1..", `${token.slice(0, -4)}AAAA`]) {
    assert.equal(await brokerSession(bad, ORIGIN, keys), null);
  }
  const res = await handleRequest(
    new Request(`${ORIGIN}/api/clusters`, { headers: { Cookie: `__readonly_verify=${token}` } }), { DB: privateDatabase() },
  );
  assert.equal(res.status, 401, "a session from another key is not a sign-in");
});
