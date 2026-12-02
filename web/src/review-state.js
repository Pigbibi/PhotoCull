/** Confirming a set rejects photos, so every preview must have loaded first. */
export function previewState(photos, loaded, failed) {
  const blocked = photos.some((p) => failed[p.id]);
  return { blocked, ready: !blocked && photos.every((p) => loaded[p.id]) };
}
