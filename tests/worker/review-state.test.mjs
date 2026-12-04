import test from "node:test";
import assert from "node:assert/strict";
import { previewState } from "../../web/src/review-state.js";

test("a set can be confirmed only after every preview has loaded", () => {
  const photos = [{ id: "a" }, { id: "b" }];
  assert.deepEqual(previewState(photos, {}, {}), { blocked: false, ready: false });
  assert.deepEqual(previewState(photos, { a: true }, {}), { blocked: false, ready: false });
  assert.deepEqual(previewState(photos, { a: true, b: true }, {}), { blocked: false, ready: true });
  assert.deepEqual(previewState(photos, { a: true, b: true }, { b: true }), { blocked: true, ready: false });
});
