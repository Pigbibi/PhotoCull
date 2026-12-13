const FALLBACK_REASON = "AI 暂不可用，保守默认保留";
const MAX_COUNT = 24;
const MAX_BASE64_LENGTH = 4_200_000; // ~3 MiB JPEG

export function defaultKeepResult(count, defaultAlbum, reason = FALLBACK_REASON) {
  const picks = [];
  for (let idx = 1; idx <= count; idx += 1) {
    picks.push({
      index: idx,
      action: "keep",
      score: 50,
      reason,
    });
  }
  return { suggested_album: defaultAlbum, picks };
}

export function buildCullPrompt(count, defaultAlbum) {
  return (
    `这是一组包含 ${count} 张照片的旅行连拍拼图，每张图左上角标注了编号 #1 到 #${count}。\n` +
    "请从对焦清晰度、主体姿态/闭眼、构图平衡和杂物干扰四个维度对比：\n" +
    "1. 为每张照片给出评分 score (0-100)、建议动作 action ('keep' 或 'trash') 和简短中文理由 reason（20字以内）。\n" +
    "2. 同一场景连拍通常保留最佳的 1-2 张，其余建议 trash；如果不确定或各有所长，宁可多保留。\n" +
    `3. 给这组照片建议一个简洁的相册名 suggested_album（默认 '${defaultAlbum}'）。\n` +
    "严格返回合法 JSON，不要输出任何额外解释：\n" +
    '{"suggested_album":"...","picks":[{"index":1,"action":"keep","score":92,"reason":"主体清晰构图最佳"}]}'
  );
}

export function parseCullResponse(rawText, count, defaultAlbum) {
  if (typeof rawText !== "string" || !rawText.trim()) {
    return defaultKeepResult(count, defaultAlbum);
  }

  let cleaned = rawText.trim();
  const fenced = cleaned.match(/```(?:json)?\s*([\s\S]*?)```/i);
  if (fenced) {
    cleaned = fenced[1].trim();
  }

  let parsed;
  try {
    parsed = JSON.parse(cleaned);
  } catch {
    return defaultKeepResult(count, defaultAlbum);
  }

  if (!parsed || typeof parsed !== "object") {
    return defaultKeepResult(count, defaultAlbum);
  }

  const byIndex = new Map();
  if (Array.isArray(parsed.picks)) {
    for (const entry of parsed.picks) {
      if (!entry || typeof entry !== "object") continue;
      const idx = Number.parseInt(String(entry.index), 10);
      if (!Number.isFinite(idx) || idx < 1 || idx > count) continue;

      const rawAction = String(entry.action || "keep").trim().toLowerCase();
      const action = rawAction === "trash" ? "trash" : "keep";
      const parsedScore = Number(entry.score);
      const score = Number.isFinite(parsedScore)
        ? Math.max(0, Math.min(100, parsedScore))
        : 50;
      const reason =
        String(entry.reason || "").trim() ||
        (action === "keep" ? "建议保留" : "连拍相似且质量略逊");
      byIndex.set(idx, { index: idx, action, score, reason });
    }
  }

  if (byIndex.size === 0) {
    return defaultKeepResult(count, defaultAlbum);
  }

  const picks = [];
  for (let idx = 1; idx <= count; idx += 1) {
    picks.push(
      byIndex.get(idx) || {
        index: idx,
        action: "keep",
        score: 50,
        reason: FALLBACK_REASON,
      },
    );
  }

  const album =
    typeof parsed.suggested_album === "string" && parsed.suggested_album.trim()
      ? parsed.suggested_album.trim()
      : defaultAlbum;
  return { suggested_album: album, picks };
}

export function validateCullRequest(body) {
  if (!body || typeof body !== "object") {
    return { error: "Invalid JSON body" };
  }
  const count = Number.parseInt(String(body.count), 10);
  if (!Number.isFinite(count) || count < 1 || count > MAX_COUNT) {
    return { error: `count must be an integer between 1 and ${MAX_COUNT}` };
  }
  const b64 = typeof body.contact_sheet_base64 === "string" ? body.contact_sheet_base64.trim() : "";
  if (!b64 || b64.length > MAX_BASE64_LENGTH) {
    return { error: "contact_sheet_base64 is required and must be <= 3 MiB" };
  }
  const defaultAlbum =
    typeof body.default_album === "string" && body.default_album.trim()
      ? body.default_album.trim().slice(0, 120)
      : "旅拍精选";
  return { count, contactSheetBase64: b64, defaultAlbum };
}

export async function cullBurstWithAi(
  { count, contactSheetBase64, defaultAlbum },
  env,
  fetchImpl = fetch,
) {
  const apiKey = String(env?.GEMINI_API_KEY || env?.AI_API_KEY || "").trim();
  if (!apiKey) {
    return defaultKeepResult(count, defaultAlbum, "云端未配置 GEMINI_API_KEY，默认保留供人工确认");
  }

  const provider = String(env?.AI_PROVIDER || "gemini").trim().toLowerCase();
  const model = String(env?.AI_MODEL || "gemini-flash-latest").trim();
  const baseUrl = String(env?.AI_BASE_URL || "").trim().replace(/\/+$/, "");
  const prompt = buildCullPrompt(count, defaultAlbum);

  try {
    if (provider === "gemini") {
      const root = baseUrl || "https://generativelanguage.googleapis.com";
      const url = `${root}/v1beta/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(apiKey)}`;
      const resp = await fetchImpl(url, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          contents: [
            {
              parts: [
                { text: prompt },
                { inline_data: { mime_type: "image/jpeg", data: contactSheetBase64 } },
              ],
            },
          ],
          generationConfig: { responseMimeType: "application/json" },
        }),
      });
      if (!resp.ok) {
        return defaultKeepResult(count, defaultAlbum);
      }
      const data = await resp.json();
      const text = data?.candidates?.[0]?.content?.parts?.[0]?.text || "";
      return parseCullResponse(text, count, defaultAlbum);
    }

    const root = baseUrl || "https://api.openai.com/v1";
    const resp = await fetchImpl(`${root}/chat/completions`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${apiKey}`,
      },
      body: JSON.stringify({
        model,
        response_format: { type: "json_object" },
        messages: [
          {
            role: "user",
            content: [
              { type: "text", text: prompt },
              {
                type: "image_url",
                image_url: { url: `data:image/jpeg;base64,${contactSheetBase64}` },
              },
            ],
          },
        ],
      }),
    });
    if (!resp.ok) {
      return defaultKeepResult(count, defaultAlbum);
    }
    const data = await resp.json();
    const text = data?.choices?.[0]?.message?.content || "";
    return parseCullResponse(text, count, defaultAlbum);
  } catch {
    return defaultKeepResult(count, defaultAlbum);
  }
}
