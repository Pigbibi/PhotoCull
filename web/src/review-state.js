/** Confirming a set rejects photos, so every preview must have loaded first. */
export function previewState(photos, loaded, failed) {
  const blocked = photos.some((p) => failed[p.id]);
  return { blocked, ready: !blocked && photos.every((p) => loaded[p.id]) };
}

/** A photo has a usable AI score only when ai_score is a finite number. */
export function hasScore(photo) {
  const raw = photo?.ai_score;
  if (raw === null || raw === undefined) return false;
  if (typeof raw === "string" && raw.trim() === "") return false;
  return Number.isFinite(Number(raw));
}

/**
 * Highest AI score among scored photos, so unscored photos never win.
 * When no photo is scored, fall back to the first photo.
 */
export function bestPhoto(photos) {
  if (!Array.isArray(photos) || photos.length === 0) return null;
  let best = null;
  for (const photo of photos) {
    if (!hasScore(photo)) continue;
    if (best === null || Number(photo.ai_score) > Number(best.ai_score)) best = photo;
  }
  return best ?? photos[0];
}
