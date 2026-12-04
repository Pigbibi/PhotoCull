import test from "node:test";
import assert from "node:assert/strict";
import { bestPhoto, hasScore, previewState } from "../../web/src/review-state.js";

test("a set can be confirmed only after every preview has loaded", () => {
  const photos = [{ id: "a" }, { id: "b" }];
  assert.deepEqual(previewState(photos, {}, {}), { blocked: false, ready: false });
  assert.deepEqual(previewState(photos, { a: true }, {}), { blocked: false, ready: false });
  assert.deepEqual(previewState(photos, { a: true, b: true }, {}), { blocked: false, ready: true });
  assert.deepEqual(previewState(photos, { a: true, b: true }, { b: true }), { blocked: true, ready: false });
});

test("only a finite numeric AI score counts as scored", () => {
  assert.equal(hasScore({ ai_score: 92 }), true);
  assert.equal(hasScore({ ai_score: 0 }), true);
  assert.equal(hasScore({ ai_score: "87.5" }), true);
  assert.equal(hasScore({}), false);
  assert.equal(hasScore({ ai_score: null }), false);
  assert.equal(hasScore({ ai_score: undefined }), false);
  assert.equal(hasScore({ ai_score: "" }), false);
  assert.equal(hasScore({ ai_score: "   " }), false);
  assert.equal(hasScore({ ai_score: "not a number" }), false);
  assert.equal(hasScore({ ai_score: NaN }), false);
  assert.equal(hasScore({ ai_score: Infinity }), false);
});

test("the best photo ignores unscored photos, falling back to the first", () => {
  const unscored = { id: "a", ai_score: null };
  const mid = { id: "b", ai_score: 54 };
  const top = { id: "c", ai_score: 92 };
  assert.equal(bestPhoto([unscored, mid, top]), top);
  assert.equal(bestPhoto([top, mid]), top);
  assert.equal(bestPhoto([unscored, { id: "d", ai_score: "not a number" }]), unscored);
  assert.equal(bestPhoto([]), null);
});
