import test from "node:test";
import assert from "node:assert/strict";
import {
  MISSING_SCORE,
  actionOf,
  buildRunSummary,
  frameNumber,
  scoreText,
} from "../../web/src/run-summary.js";

test("the sheet shows a dash for every unusable AI score, never NaN", () => {
  assert.equal(scoreText({ ai_score: 92 }), "92");
  assert.equal(scoreText({ ai_score: 0 }), "0");
  assert.equal(scoreText({ ai_score: "87.5" }), "88");

  for (const value of [null, undefined, "", "   ", NaN, Infinity, "not a number"]) {
    const text = scoreText({ ai_score: value });
    assert.equal(text, MISSING_SCORE, `ai_score=${String(value)} should show a dash`);
    assert.ok(!text.includes("NaN"), `ai_score=${String(value)} leaked NaN`);
  }
});

test("the effective action prefers the user's decision over the AI pick", () => {
  assert.equal(actionOf({ effective_action: "trash", user_action: "keep", recommended_action: "keep" }), "trash");
  assert.equal(actionOf({ user_action: "trash", recommended_action: "keep" }), "trash");
  assert.equal(actionOf({ recommended_action: "keep" }), "keep");
  assert.equal(actionOf({}), undefined);
});

test("a run's totals and numbered frames come from its finished clusters", () => {
  const clusters = [
    {
      id: "a",
      title: "Morning burst",
      photos: [
        { id: "a1", filename: "A1.jpg", preview_key: "a/1.jpg", recommended_action: "keep", ai_score: 92 },
        { id: "a2", filename: "A2.jpg", preview_key: "a/2.jpg", recommended_action: "trash", ai_score: 54 },
        { id: "a3", filename: "A3.jpg", preview_key: "a/3.jpg", recommended_action: "trash", ai_score: null },
      ],
    },
    {
      id: "b",
      title: "Afternoon burst",
      photos: [
        { id: "b1", filename: "B1.jpg", preview_key: "b/1.jpg", recommended_action: "trash", user_action: "keep", ai_score: "87.5" },
      ],
    },
    { id: "empty", title: "Still importing", photos: [] },
  ];

  const summary = buildRunSummary(clusters);
  assert.equal(summary.kept, 2);
  assert.equal(summary.rejected, 2);
  assert.equal(summary.groups, 2, "empty clusters are not duplicate groups");
  assert.equal(summary.frames.length, 4);

  assert.deepEqual(summary.frames.map((f) => f.frameNumber), [1, 2, 3, 4]);
  assert.deepEqual(summary.frames.map((f) => f.score), ["92", "54", MISSING_SCORE, "88"]);
  assert.deepEqual(summary.frames.map((f) => f.keep), [true, false, false, true]);
  assert.deepEqual(summary.frames.map((f) => f.filename), ["A1.jpg", "A2.jpg", "A3.jpg", "B1.jpg"]);
  assert.equal(summary.frames[2].score, "—");
  assert.equal(summary.frames[0].clusterTitle, "Morning burst");
});

test("an empty or malformed run is an empty sheet, not an error", () => {
  assert.deepEqual(buildRunSummary([]), { kept: 0, rejected: 0, groups: 0, frames: [] });
  assert.deepEqual(buildRunSummary(undefined), { kept: 0, rejected: 0, groups: 0, frames: [] });
  assert.deepEqual(buildRunSummary([{ id: "x" }, { id: "y", photos: null }]), { kept: 0, rejected: 0, groups: 0, frames: [] });
});

test("frame numbers keep two digits and grow past 99", () => {
  assert.equal(frameNumber(1), "01");
  assert.equal(frameNumber(9), "09");
  assert.equal(frameNumber(10), "10");
  assert.equal(frameNumber(100), "100");
});

test("finished clusters use the kept thumbnail; open clusters use the review preview", () => {
  const summary = buildRunSummary([
    { id: "c1", status: "completed", photos: [{ id: "p1", preview_key: "c1/a.jpg", recommended_action: "keep" }] },
    { id: "c2", status: "reviewing", photos: [{ id: "p2", preview_key: "c2/b.jpg", recommended_action: "keep" }] },
  ]);
  const byCluster = Object.fromEntries(summary.frames.map((f) => [f.key.split(":")[0], f.previewKey]));
  assert.deepEqual(byCluster, { c1: "thumbs/c1/a.jpg", c2: "c2/b.jpg" });
});

test("undecided frames are counted as neither kept nor rejected", () => {
  const summary = buildRunSummary([
    { id: "c1", status: "reviewing", photos: [{ id: "a", preview_key: "c1/a.jpg" }, { id: "b", preview_key: "c1/b.jpg", recommended_action: "keep" }] },
  ]);
  assert.equal(summary.kept, 1);
  assert.equal(summary.rejected, 0);
  assert.equal(summary.frames[0].keep, null);
});
