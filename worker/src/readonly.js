/**
 * What a read-only verification session may see. This site holds one person's
 * photos, so the role gets the shape of the data, never the content: photos become
 * placeholders, text keeps only its length, and ids are replaced. Fields are
 * listed, so a column added later stays hidden until someone lists it here.
 */

// Raw Ed25519 public keys of the AgentOps broker by key id. They are not secret.
export const BROKER_KEYS = { k1: "lI0X2ZBagKBPqFRhTLLk5F1yBxRkYXXhFhSMN0_-JZA" };
const BROKER_TOKEN = /^ed1\.([A-Za-z0-9_-]{1,1024})\.([A-Za-z0-9_-]{86})$/;
const BROKER_MAX_TTL_SECONDS = 300;

const base64Url = (text) =>
  Uint8Array.from(atob(text.replaceAll("-", "+").replaceAll("_", "/")), (c) => c.charCodeAt(0));

/** Claims of a valid broker session for this origin, otherwise null. */
export async function brokerSession(token, origin, keys = BROKER_KEYS) {
  const parts = BROKER_TOKEN.exec(token);
  if (!parts) return null;
  try {
    const claims = JSON.parse(new TextDecoder().decode(base64Url(parts[1])));
    if (typeof claims?.kid !== "string" || !Object.hasOwn(keys, claims.kid)) return null;
    const key = await crypto.subtle.importKey("raw", base64Url(keys[claims.kid]), { name: "Ed25519" }, false, ["verify"]);
    const signed = new TextEncoder().encode(`ed1.${parts[1]}`);
    if (!(await crypto.subtle.verify("Ed25519", key, base64Url(parts[2]), signed))) return null;
    const { iss, role, aud, iat, exp } = claims;
    const now = Math.floor(Date.now() / 1000);
    if (iss !== "agentops-broker" || role !== "readonly_verify" || aud !== origin) return null;
    if (!Number.isInteger(iat) || !Number.isInteger(exp)) return null;
    if (iat > now + 60 || exp <= now || exp <= iat || exp - iat > BROKER_MAX_TTL_SECONDS) return null;
    return claims;
  } catch {
    return null;
  }
}

const words = (text) => new Set(text.trim().split(/\s+/));
// Numbers, flags and fixed codes. Strings must also look like a code.
const PLAIN = words(`
  action ai_score completed_clusters effective_action error freed_bytes gphotos_status height onedrive_status outcome
  pending_clusters pending_trash_bytes pending_trash_photos photo_count queued_clusters recommended_action size_bytes
  sort_order status synced_gphotos_photos user_action width`);
const TEXT = words("ai_reason album_name camera_model cluster_title filename taken_at title");
const IDS = words("cluster_id id photo_id preview_key");
const NESTED = words("clusters logs photos");
const CODE = /^[A-Za-z0-9_-]{1,64}$/;
const CJK = /[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Hangul}]/u;

/** Same length and punctuation, no words or numbers. */
export const maskText = (text) =>
  text.replace(/\p{L}|\p{N}/gu, (c) => (/\p{N}/u.test(c) ? "0" : CJK.test(c) ? "字" : "x"));

async function alias(id) {
  const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(`readonly:${id}`)));
  return Array.from(hash.slice(0, 12), (b) => b.toString(16).padStart(2, "0")).join("");
}

async function maskField(name, value) {
  if (value === null || typeof value === "boolean") return value;
  if (IDS.has(name)) return typeof value === "object" ? undefined : alias(value);
  if (typeof value === "object") return NESTED.has(name) ? maskReadonly(value) : undefined;
  if (typeof value === "number") return PLAIN.has(name) ? value : undefined;
  if (TEXT.has(name)) return maskText(value);
  return PLAIN.has(name) && CODE.test(value) ? value : undefined;
}

export async function maskReadonly(value) {
  if (Array.isArray(value)) return Promise.all(value.map(maskReadonly));
  if (!value || typeof value !== "object") return null;
  const fields = await Promise.all(Object.entries(value).map(async ([name, v]) => [name, await maskField(name, v)]));
  return Object.fromEntries(fields.filter(([, v]) => v !== undefined));
}

/** A neutral picture whose subject shifts with the key, so frames of a burst differ. */
function placeholder(key) {
  const seed = [...key].reduce((sum, c) => sum + c.charCodeAt(0), 0);
  const x = 420 + (seed % 7) * 60;
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1200 800" width="1200" height="800"><rect width="1200" height="800" fill="#8c8c8c"/><path d="M0 800L480 380L740 580L930 450L1200 640V800Z" fill="#666"/><circle cx="${x}" cy="260" r="70" fill="#d9d9d9"/></svg>`;
  return new Response(svg, { headers: { "Content-Type": "image/svg+xml", "Cache-Control": "no-store" } });
}

const DATA_ROUTES = new Set(["/api/overview", "/api/clusters", "/api/logs"]);

/** Answers an /api/ GET for the read-only role; `load` runs the normal route. */
export async function readonlyResponse(path, load) {
  if (path.startsWith("/api/previews/")) return placeholder(path);
  if (!DATA_ROUTES.has(path)) {
    return Response.json({ error: "Read-only verification session cannot open this route" }, { status: 403 });
  }
  const answer = await load();
  return Response.json(await maskReadonly(await answer.json()), {
    status: answer.status,
    headers: { "Cache-Control": "no-store" },
  });
}
