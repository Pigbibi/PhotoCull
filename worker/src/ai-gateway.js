// Calls the central AI gateway. It holds the vendor keys and the budget and chooses the model.
const CALLER_ID = "photocull";
const MAX_TOKENS = 4096;

function settings(env) {
  return {
    origin: String(env?.AI_GATEWAY_URL || "").trim().replace(/\/+$/, ""),
    secret: String(env?.AI_GATEWAY_SECRET || "").trim(),
  };
}

export function gatewayConfigured(env) {
  const { origin, secret } = settings(env);
  return Boolean(origin && secret);
}

async function post(url, headers, body, fetchImpl) {
  const resp = await fetchImpl(url, { method: "POST", headers, body });
  if (!resp.ok) {
    throw new Error(`AI gateway answered HTTP ${resp.status}`);
  }
  return resp.json();
}

/** Asks about one JPEG and returns the raw JSON text of the answer. Throws when the gateway fails. */
export async function askAboutImage(prompt, jpegBase64, env, fetchImpl = fetch) {
  const { origin, secret } = settings(env);
  const { token } = await post(
    `${origin}/v1/token/machine`,
    { "x-caller-id": CALLER_ID, Authorization: `Bearer ${secret}` },
    undefined,
    fetchImpl,
  );
  const answer = await post(
    `${origin}/v1/chat/completions`,
    { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
    JSON.stringify({
      model: "vision",
      max_tokens: MAX_TOKENS,
      response_format: { type: "json_object" },
      messages: [
        {
          role: "user",
          content: [
            { type: "text", text: prompt },
            { type: "image_url", image_url: { url: `data:image/jpeg;base64,${jpegBase64}` } },
          ],
        },
      ],
    }),
    fetchImpl,
  );
  return answer?.choices?.[0]?.message?.content || "";
}
