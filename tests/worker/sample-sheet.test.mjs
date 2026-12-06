import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { CROSS_PATH, RING_PATH, SAMPLE_BURST, SAMPLE_FRAMES } from "../../web/src/sample-sheet.js";

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");

test("sample sheet defines 6 numbered frames with expected keep/reject/unmarked states", () => {
  assert.equal(SAMPLE_BURST, 14);
  assert.equal(SAMPLE_FRAMES.length, 6);
  assert.deepEqual(
    SAMPLE_FRAMES.map((frame) => frame.number),
    ["14-01", "14-02", "14-03", "14-04", "14-05", "14-06"],
  );
  assert.deepEqual(
    SAMPLE_FRAMES.map((frame) => frame.status),
    ["keep", "keep", "reject", "unmarked", "reject", "reject"],
  );
  assert.deepEqual(
    SAMPLE_FRAMES.map((frame) => frame.src),
    [
      "/sample/f1.jpg",
      "/sample/f2.jpg",
      "/sample/f3.jpg",
      "/sample/f4.jpg",
      "/sample/f5.jpg",
      "/sample/f6.jpg",
    ],
  );
});

test("every sample frame asset exists in public/ and is non-empty", () => {
  for (const frame of SAMPLE_FRAMES) {
    const assetPath = path.join(repoRoot, "public", frame.src.replace(/^\/+/, ""));
    const stat = fs.statSync(assetPath);
    assert.ok(stat.isFile() && stat.size > 0, `expected non-empty sample asset at ${assetPath}`);
  }
});

test("sample sheet reuses the app's grease-pencil ring and cross paths", () => {
  const reviewSrc = fs.readFileSync(path.join(repoRoot, "web/src/Review.jsx"), "utf8");
  const contactSheetSrc = fs.readFileSync(path.join(repoRoot, "web/src/ContactSheet.jsx"), "utf8");
  assert.ok(reviewSrc.includes(RING_PATH), "RING_PATH should match Review.jsx");
  assert.ok(reviewSrc.includes(CROSS_PATH), "CROSS_PATH should match Review.jsx");
  assert.ok(contactSheetSrc.includes(RING_PATH), "RING_PATH should match ContactSheet.jsx");
  const sampleSrc = fs.readFileSync(path.join(repoRoot, "web/src/SampleSheet.jsx"), "utf8");
  assert.match(sampleSrc, /<SampleMark status=\{frame\.status\} \/>/, "every sample frame renders its keep or reject mark");
});

test("all new sign-in sample sheet strings exist in every locale and preserve photo titles", () => {
  const appSrc = fs.readFileSync(path.join(repoRoot, "web/src/App.jsx"), "utf8");
  const enStart = appSrc.indexOf("  en: {");
  const dictEnd = appSrc.indexOf("};\n\nfunction formatBytes");
  assert.ok(enStart > 0 && dictEnd > enStart, "expected zh-CN and en dictionaries in App.jsx");

  const zhBlock = appSrc.slice(appSrc.indexOf('  "zh-CN": {'), enStart);
  const enBlock = appSrc.slice(enStart, dictEnd);
  const requiredKeys = [
    "loginDesc",
    "loginNote",
    "sampleSheetTitle",
    "sampleSheetCount",
    "sampleUnmarked",
    "sampleCredit",
    "sampleSheetAria",
  ];

  for (const key of requiredKeys) {
    assert.match(zhBlock, new RegExp(`\\b${key}:`), `zh-CN dictionary missing ${key}`);
    assert.match(enBlock, new RegExp(`\\b${key}:`), `en dictionary missing ${key}`);
  }

  for (const [locale, block] of [["zh-CN", zhBlock], ["en", enBlock]]) {
    const credit = block.match(/\bsampleCredit:\s*("(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'|`[^`]*`)/);
    assert.ok(credit, `${locale} sampleCredit must be a string literal`);
    for (const part of ["“Heron 2”", "“Heron 3”", "Wikimedia Commons", "CC0"]) {
      assert.ok(credit[1].includes(part), `${locale} sampleCredit must keep ${part}`);
    }
  }
});
