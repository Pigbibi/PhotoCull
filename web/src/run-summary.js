import { hasScore } from "./review-state.js";

/** A missing AI score is shown as a dash, never as NaN or "undefined". */
export const MISSING_SCORE = "—";

/** The action that will actually run: the user's decision wins over the AI pick. */
export function actionOf(photo) {
  return photo?.effective_action || photo?.user_action || photo?.recommended_action;
}

/** Finite scores are rounded for the dense sheet; anything else becomes a dash. */
export function scoreText(photo) {
  if (!hasScore(photo)) return MISSING_SCORE;
  return String(Math.round(Number(photo.ai_score)));
}

/** Contact-sheet frame numbers are two digits, and grow past 99 without padding. */
export function frameNumber(n) {
  return String(n).padStart(2, "0");
}

/**
 * Flatten the finished clusters of a run into one contact sheet.
 * A cluster is a duplicate group; photos keep their cluster order.
 */
// Must match THUMB key layout in processor/executor.py (thumb_key_for).
export const THUMB_PREFIX = "thumbs/";

export function buildRunSummary(clusters) {
  const frames = [];
  let kept = 0;
  let rejected = 0;
  let groups = 0;

  for (const cluster of Array.isArray(clusters) ? clusters : []) {
    const photos = Array.isArray(cluster?.photos) ? cluster.photos : [];
    if (photos.length === 0) continue;
    groups += 1;
    for (const photo of photos) {
      // Undecided frames are neither kept nor rejected.
      const action = actionOf(photo);
      const keep = action === undefined ? null : action === "keep";
      if (keep === true) kept += 1;
      else if (keep === false) rejected += 1;
      frames.push({
        key: `${cluster.id ?? "cluster"}:${photo.id ?? frames.length}`,
        frameNumber: frames.length + 1,
        filename: photo.filename || "",
        // Completed runs delete review previews but keep thumbs/<preview_key>.
        previewKey: photo.preview_key
          ? (cluster.status === "completed" ? `${THUMB_PREFIX}${photo.preview_key}` : photo.preview_key)
          : null,
        keep,
        score: scoreText(photo),
        clusterTitle: cluster.title || "",
      });
    }
  }

  return { kept, rejected, groups, frames };
}
