import assert from "node:assert/strict";
import test from "node:test";
import { signPayload } from "../../worker/src/auth.js";
import { handleRequest } from "../../worker/src/index.js";

function createMinimalEnv(extra = {}) {
  const db = {
    prepare() {
      return {
        bind() {
          return this;
        },
        async first() {
          return {
            pending_clusters: 0,
            approved_clusters: 0,
            completed_clusters: 0,
            total_photos: 0,
            pending_trash_bytes: 0,
            freed_bytes: 0,
          };
        },
        async all() {
          return { results: [] };
        },
        async run() {
          return { success: true };
        },
      };
    },
  };
  return {
    DB: db,
    SESSION_SECRET: "unit-test-only-session-key",
    VERIFY_SESSION_SECRET: "unit-test-only-verify-key",
    APP_ORIGIN: "https://photocull.example",
    ...extra,
  };
}

async function makeReadonlyCookie(secret, overrides = {}) {
  const nowSec = Math.floor(Date.now() / 1000);
  const payload = {
    iss: "cloud-deploy-kit",
    role: "readonly_verify",
    aud: "https://photocull.example",
    iat: nowSec,
    exp: nowSec + 300,
    ...overrides,
  };
  const token = await signPayload(payload, secret);
  return `__readonly_verify=${encodeURIComponent(token)}`;
}

test("readonly_verify cookie grants GET access and blocks non-GET with 403", async () => {
  const env = createMinimalEnv();
  const cookie = await makeReadonlyCookie(env.VERIFY_SESSION_SECRET);

  const meRes = await handleRequest(
    new Request("https://photocull.example/api/auth/me", {
      headers: { Cookie: cookie },
    }),
    env,
  );
  assert.equal(meRes.status, 200);
  const me = await meRes.json();
  assert.equal(me.authenticated, true);
  assert.equal(me.user.readonly_verify, true);

  const ovRes = await handleRequest(
    new Request("https://photocull.example/api/overview", {
      headers: { Cookie: cookie },
    }),
    env,
  );
  assert.equal(ovRes.status, 200);

  const writeRes = await handleRequest(
    new Request("https://photocull.example/api/clusters/approve-all-recommended", {
      method: "POST",
      headers: { Cookie: cookie },
    }),
    env,
  );
  assert.equal(writeRes.status, 403);

  const logoutRes = await handleRequest(
    new Request("https://photocull.example/api/auth/logout", {
      method: "POST",
      headers: { Cookie: cookie },
    }),
    env,
  );
  assert.equal(logoutRes.status, 200);
  const setCookies = logoutRes.headers.getSetCookie();
  assert.ok(setCookies.some((c) => c.startsWith("__readonly_verify=") && c.includes("Max-Age=0")));
});

test("readonly_verify rejects expired, wrong-audience, excessive-TTL, or disabled secret", async () => {
  const env = createMinimalEnv();
  const nowSec = Math.floor(Date.now() / 1000);

  const expiredCookie = await makeReadonlyCookie(env.VERIFY_SESSION_SECRET, {
    iat: nowSec - 400,
    exp: nowSec - 10,
  });
  const expiredRes = await handleRequest(
    new Request("https://photocull.example/api/overview", {
      headers: { Cookie: expiredCookie },
    }),
    env,
  );
  assert.equal(expiredRes.status, 401);

  const wrongAudCookie = await makeReadonlyCookie(env.VERIFY_SESSION_SECRET, {
    aud: "https://other-site.example",
  });
  const wrongAudRes = await handleRequest(
    new Request("https://photocull.example/api/overview", {
      headers: { Cookie: wrongAudCookie },
    }),
    env,
  );
  assert.equal(wrongAudRes.status, 401);

  const longTtlCookie = await makeReadonlyCookie(env.VERIFY_SESSION_SECRET, {
    iat: nowSec,
    exp: nowSec + 3600,
  });
  const longTtlRes = await handleRequest(
    new Request("https://photocull.example/api/overview", {
      headers: { Cookie: longTtlCookie },
    }),
    env,
  );
  assert.equal(longTtlRes.status, 401);

  const validCookie = await makeReadonlyCookie(env.VERIFY_SESSION_SECRET);
  const disabledEnv = createMinimalEnv({ VERIFY_SESSION_SECRET: "" });
  const disabledRes = await handleRequest(
    new Request("https://photocull.example/api/overview", {
      headers: { Cookie: validCookie },
    }),
    disabledEnv,
  );
  assert.equal(disabledRes.status, 401);
});
