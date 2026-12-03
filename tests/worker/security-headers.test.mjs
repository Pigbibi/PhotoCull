import assert from "node:assert/strict";
import test from "node:test";
import worker from "../../worker/src/index.js";

test("worker responses include baseline security headers", async () => {
  const res = await worker.fetch(new Request("https://example.test/api/overview"), {});
  assert.equal(res.status, 401);
  assert.equal(res.headers.get("X-Content-Type-Options"), "nosniff");
  assert.equal(res.headers.get("Referrer-Policy"), "no-referrer");
  assert.equal(res.headers.get("X-Frame-Options"), "DENY");
});
