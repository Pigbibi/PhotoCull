const MAX_COUNT = 24;
const MAX_TARGET = 9;
const MAX_BASE64_LENGTH = 4_200_000; // ~3 MiB JPEG
const VALID_STYLES = new Set(["casual", "poetic", "witty", "minimal"]);

const STYLE_GUIDANCE = {
  casual: "松弛日常、像真人随手分享生活，口语自然、不端着、不堆砌鸡汤词",
  poetic: "文艺电影感、细腻克制，有画面与情绪留白，不要浮夸辞藻",
  witty: "轻幽默带一点生活梗或小吐槽，轻松好玩，不尬不油腻",
  minimal: "极简高级，每条控制在 15 字以内的短句，干净利落",
};

export function fallbackMomentsResult(count, targetCount, themeHint = "", reason = "") {
  const safeTarget = Math.max(1, Math.min(MAX_TARGET, Math.min(count, targetCount)));
  const selected = [];
  if (safeTarget === count) {
    for (let i = 1; i <= count; i += 1) selected.push(i);
  } else {
    const step = (count - 1) / Math.max(1, safeTarget - 1);
    const seen = new Set();
    for (let k = 0; k < safeTarget; k += 1) {
      const idx = Math.max(1, Math.min(count, Math.round(1 + k * step)));
      if (!seen.has(idx)) {
        seen.add(idx);
        selected.push(idx);
      }
    }
    for (let i = 1; i <= count && selected.length < safeTarget; i += 1) {
      if (!seen.has(i)) {
        seen.add(i);
        selected.push(i);
      }
    }
  }

  const hint = themeHint ? `${themeHint}，` : "";
  return {
    selected_indices: selected,
    captions: [
      `${hint}挑了几张最近喜欢的瞬间，拼成九宫格存个档。`,
      `${hint}好天气和好心情，都留在相册里了。`,
      themeHint ? `${themeHint} · 今日切片` : "今日切片，慢慢翻看。",
    ],
    layout_tip: reason || "AI 暂不可用，已按时间均匀挑出候选图供微调。",
    is_fallback: true,
  };
}

export function buildMomentsPrompt({ count, targetCount, style, themeHint }) {
  const styleDesc = STYLE_GUIDANCE[style] || STYLE_GUIDANCE.casual;
  const hintLine = themeHint ? `用户补充的场景/关键词：「${themeHint}」。\n` : "";
  return (
    `这是一张包含 ${count} 张候选照片的拼图，每张图左上角标注了编号 #1 到 #${count}。\n` +
    hintLine +
    `请帮用户发一条高质量微信朋友圈：\n` +
    `1. 从 #1 到 #${count} 中精选出视觉最丰富、不重复、构图和光线最好的 ${targetCount} 张照片（编号不可重复），并按最适合九宫格展示的顺序排列` +
    (targetCount === 9 ? "（第 1 张抓眼球，第 5 张居中放 C 位主图，整体色调与景别交替平衡）。\n" : "。\n") +
    `2. 结合画面内容写 3 条可直接复制发送的中文朋友圈文案（风格要求：${styleDesc}）。禁止出现“简直是”“大片”“治愈系”“记录美好生活”等 AI 套话。\n` +
    "3. 用一句话（30字以内）说明选图和排版思路（layout_tip）。\n" +
    "严格返回合法 JSON，不要输出任何额外解释：\n" +
    '{"selected_indices":[1,4,2,7,5,9,3,8,6],"captions":["文案1","文案2","文案3"],"layout_tip":"远景开篇，第5张人像居中，冷暖色调错落"}'
  );
}

export function parseMomentsResponse(rawText, count, targetCount, themeHint = "") {
  const safeTarget = Math.max(1, Math.min(MAX_TARGET, Math.min(count, targetCount)));
  if (typeof rawText !== "string" || !rawText.trim()) {
    return fallbackMomentsResult(count, safeTarget, themeHint);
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
    return fallbackMomentsResult(count, safeTarget, themeHint);
  }

  if (!parsed || typeof parsed !== "object") {
    return fallbackMomentsResult(count, safeTarget, themeHint);
  }

  const selected = [];
  const seen = new Set();
  if (Array.isArray(parsed.selected_indices)) {
    for (const rawIdx of parsed.selected_indices) {
      const idx = Number.parseInt(String(rawIdx), 10);
      if (!Number.isFinite(idx) || idx < 1 || idx > count || seen.has(idx)) continue;
      seen.add(idx);
      selected.push(idx);
      if (selected.length >= safeTarget) break;
    }
  }

  if (selected.length === 0) {
    return fallbackMomentsResult(count, safeTarget, themeHint);
  }

  for (let i = 1; i <= count && selected.length < safeTarget; i += 1) {
    if (!seen.has(i)) {
      seen.add(i);
      selected.push(i);
    }
  }

  const captions = Array.isArray(parsed.captions)
    ? parsed.captions
        .map((item) => String(item || "").trim())
        .filter((text) => text.length > 0)
        .slice(0, 3)
    : [];

  const finalCaptions =
    captions.length > 0
      ? captions
      : fallbackMomentsResult(count, safeTarget, themeHint).captions;

  const layoutTip =
    typeof parsed.layout_tip === "string" && parsed.layout_tip.trim()
      ? parsed.layout_tip.trim().slice(0, 120)
      : "已按视觉节奏和画面多样性完成九宫格排布";

  return {
    selected_indices: selected,
    captions: finalCaptions,
    layout_tip: layoutTip,
    is_fallback: false,
  };
}

export function validateMomentsRequest(body) {
  if (!body || typeof body !== "object") {
    return { error: "Invalid JSON body" };
  }
  const count = Number.parseInt(String(body.count), 10);
  if (!Number.isFinite(count) || count < 1 || count > MAX_COUNT) {
    return { error: `count must be an integer between 1 and ${MAX_COUNT}` };
  }
  const rawTarget =
    body.target_count === undefined || body.target_count === null
      ? Math.min(MAX_TARGET, count)
      : Number.parseInt(String(body.target_count), 10);
  if (!Number.isFinite(rawTarget) || rawTarget < 1 || rawTarget > MAX_TARGET) {
    return { error: `target_count must be an integer between 1 and ${MAX_TARGET}` };
  }
  const targetCount = Math.min(count, rawTarget);

  const b64 =
    typeof body.contact_sheet_base64 === "string" ? body.contact_sheet_base64.trim() : "";
  if (!b64 || b64.length > MAX_BASE64_LENGTH) {
    return { error: "contact_sheet_base64 is required and must be <= 3 MiB" };
  }

  const rawStyle = typeof body.style === "string" ? body.style.trim().toLowerCase() : "casual";
  const style = VALID_STYLES.has(rawStyle) ? rawStyle : "casual";

  const themeHint =
    typeof body.theme_hint === "string" ? body.theme_hint.trim().slice(0, 120) : "";

  return {
    count,
    targetCount,
    contactSheetBase64: b64,
    style,
    themeHint,
  };
}

export async function generateMomentsWithAi(
  { count, targetCount, contactSheetBase64, style, themeHint },
  env,
  fetchImpl = fetch,
) {
  const apiKey = String(env?.AI_API_KEY || "").trim();
  if (!apiKey) {
    return fallbackMomentsResult(
      count,
      targetCount,
      themeHint,
      "云端未配置 AI_API_KEY，已生成默认九宫格供手动微调",
    );
  }

  const provider = String(env?.AI_PROVIDER || "gemini").trim().toLowerCase();
  const model = String(env?.AI_MODEL || "gemini-flash-latest").trim();
  const baseUrl = String(env?.AI_BASE_URL || "").trim().replace(/\/+$/, "");
  const prompt = buildMomentsPrompt({ count, targetCount, style, themeHint });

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
        return fallbackMomentsResult(count, targetCount, themeHint);
      }
      const data = await resp.json();
      const text = data?.candidates?.[0]?.content?.parts?.[0]?.text || "";
      return parseMomentsResponse(text, count, targetCount, themeHint);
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
      return fallbackMomentsResult(count, targetCount, themeHint);
    }
    const data = await resp.json();
    const text = data?.choices?.[0]?.message?.content || "";
    return parseMomentsResponse(text, count, targetCount, themeHint);
  } catch {
    return fallbackMomentsResult(count, targetCount, themeHint);
  }
}
