const MAX_COUNT = 24;
const MAX_TARGET = 9;
const MAX_BASE64_LENGTH = 4_200_000; // ~3 MiB JPEG
const VALID_STYLES = new Set(["casual", "poetic", "witty", "minimal"]);
const VALID_LANGUAGES = new Set(["zh", "zh-tw", "en", "ja", "bilingual"]);

const STYLE_GUIDANCE = {
  casual: "relaxed, natural, everyday tone like a real person sharing a moment — never stiff or overly dramatic",
  poetic: "cinematic, restrained, evocative imagery with breathing room — avoid purple prose or clichés",
  witty: "light humor or playful everyday observation — clever and effortless, never cringey",
  minimal: "ultra-clean and concise — each caption under 15 Chinese/Japanese chars or under 10 English words",
};

const LANGUAGE_GUIDANCE = {
  zh: "全部使用自然地道的简体中文（禁止“简直是”“大片”“治愈系”“记录美好生活”等 AI 套话）",
  "zh-tw": "全部使用自然道地的繁體中文（台灣/香港日常口吻，避免生硬翻譯腔與 AI 套話）",
  en: "Write strictly in natural, idiomatic English (like a real person on Instagram/Moments; no cheesy AI phrases like 'memories made', 'breathtaking masterpiece', or hashtag spam)",
  ja: "すべて自然な日本語で書くこと（SNSで本人がつぶやくような自然な表現、大げさな翻訳調やAI定型句は禁止）",
  bilingual: "每条文案写成「自然简体中文 + 换行 + 一句简短地道英文」（中英意境呼应而非逐字直译，无套话）",
};

export function fallbackMomentsResult(
  count,
  targetCount,
  themeHint = "",
  reason = "",
  language = "zh",
) {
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

  const hint = themeHint ? themeHint.trim() : "";
  const captionsByLang = {
    zh: [
      `${hint ? `${hint}，` : ""}挑了几张最近最喜欢的瞬间存个档。`,
      `${hint ? `${hint}，` : ""}好天气和好光线，都留在相册里了。`,
      hint ? `${hint} · 今日切片` : "今日切片，慢慢翻看。",
    ],
    "zh-tw": [
      `${hint ? `${hint}，` : ""}挑了幾張最近最喜歡的瞬間存個檔。`,
      `${hint ? `${hint}，` : ""}好天氣和好光線，都留在相簿裡了。`,
      hint ? `${hint} · 今日切片` : "今日切片，慢慢翻看。",
    ],
    en: [
      hint ? `${hint} — kept the frames I liked most.` : "Kept a few favorite frames from lately.",
      hint ? `Good light around ${hint}.` : "Good light, quiet moments.",
      hint ? `${hint}, in frames.` : "Small moments worth keeping.",
    ],
    ja: [
      hint ? `${hint}、お気に入りのカットだけ残してみた。` : "最近のお気に入りカットをまとめて。",
      hint ? `${hint}のいい光と空気感。` : "いい光と静かな時間。",
      hint ? `${hint}の記録。` : "今日の切り取り。",
    ],
    bilingual: [
      `${hint ? `${hint}，` : ""}留住最喜欢的几帧。\nKeeping the frames I liked most.`,
      `${hint ? `${hint}的` : ""}好光线与松弛时刻。\nGood light, unhurried moments.`,
      `${hint || "今日切片"}。\nLittle frames of the day.`,
    ],
  };

  const defaultReasonByLang = {
    zh: "AI 暂不可用，已按时间均匀挑出候选图供微调。",
    "zh-tw": "AI 暫時無法使用，已按時間均勻挑出候選圖供微調。",
    en: "AI unavailable; selected evenly spaced frames for manual review.",
    ja: "AI利用不可のため、時間順にバランスよく候補を選びました。",
    bilingual: "AI 暂不可用，已均匀挑出候选图。 / AI unavailable; evenly spaced picks.",
  };

  const lang = VALID_LANGUAGES.has(language) ? language : "zh";
  return {
    selected_indices: selected,
    best_index: selected[0],
    photo_reasons: {},
    captions: captionsByLang[lang],
    layout_tip: reason || defaultReasonByLang[lang],
    language: lang,
    is_fallback: true,
  };
}

export function buildMomentsPrompt({ count, targetCount, style, language, themeHint }) {
  const styleDesc = STYLE_GUIDANCE[style] || STYLE_GUIDANCE.casual;
  const langDesc = LANGUAGE_GUIDANCE[language] || LANGUAGE_GUIDANCE.zh;
  const hintLine = themeHint ? `User context/keywords: "${themeHint}".\n` : "";
  const gridHint =
    targetCount === 9
      ? "Order them for a 3x3 Moments grid (strong opener at #1, hero BEST photo centered at #5, balanced colors and wide/medium/close-up pacing)."
      : targetCount === 1
        ? "Pick the single strongest, sharpest, best-composed photo overall."
        : `Order the ${targetCount} selected photos with strong visual flow and zero near-duplicates.`;

  return (
    `This is a numbered contact sheet of ${count} candidate photos labeled #1 through #${count} in the top-left corner.\n` +
    hintLine +
    `Act as a demanding photo editor and social copywriter:\n` +
    `1. Strictly evaluate every photo on technical sharpness/focus, lighting & color harmony, composition, subject timing/expression, and lack of clutter. Pick the BEST ${targetCount} distinct photos (no duplicates or blurry/awkward shots). ${gridHint}\n` +
    `2. Identify the single highest-quality hero shot as best_index (must be one of selected_indices).\n` +
    `3. Give a brief highlight note (<= 15 words/chars) for each selected photo in photo_reasons (keyed by string index e.g. "5").\n` +
    `4. Write 3 ready-to-post social captions based on what is actually visible in the chosen photos.\n` +
    `   - Language requirement: ${langDesc}\n` +
    `   - Tone/style requirement: ${styleDesc}\n` +
    `5. Provide a concise 1-sentence layout_tip in the same language.\n` +
    "Return strictly valid JSON with no extra text:\n" +
    '{"selected_indices":[1,4,2,7,5,9,3,8,6],"best_index":5,"photo_reasons":{"5":"光线柔和主体最清晰"},"captions":["...","...","..."],"layout_tip":"..."}'
  );
}

export function parseMomentsResponse(rawText, count, targetCount, themeHint = "", language = "zh") {
  const lang = VALID_LANGUAGES.has(language) ? language : "zh";
  const safeTarget = Math.max(1, Math.min(MAX_TARGET, Math.min(count, targetCount)));
  if (typeof rawText !== "string" || !rawText.trim()) {
    return fallbackMomentsResult(count, safeTarget, themeHint, "", lang);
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
    return fallbackMomentsResult(count, safeTarget, themeHint, "", lang);
  }

  if (!parsed || typeof parsed !== "object") {
    return fallbackMomentsResult(count, safeTarget, themeHint, "", lang);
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
    return fallbackMomentsResult(count, safeTarget, themeHint, "", lang);
  }

  for (let i = 1; i <= count && selected.length < safeTarget; i += 1) {
    if (!seen.has(i)) {
      seen.add(i);
      selected.push(i);
    }
  }

  const rawBest = Number.parseInt(String(parsed.best_index), 10);
  const bestIndex =
    Number.isFinite(rawBest) && selected.includes(rawBest)
      ? rawBest
      : selected.length === 9
        ? selected[4]
        : selected[0];

  const photoReasons = {};
  if (parsed.photo_reasons && typeof parsed.photo_reasons === "object" && !Array.isArray(parsed.photo_reasons)) {
    for (const idx of selected) {
      const val = parsed.photo_reasons[String(idx)];
      if (typeof val === "string" && val.trim()) {
        photoReasons[String(idx)] = val.trim().slice(0, 60);
      }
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
      : fallbackMomentsResult(count, safeTarget, themeHint, "", lang).captions;

  const layoutTip =
    typeof parsed.layout_tip === "string" && parsed.layout_tip.trim()
      ? parsed.layout_tip.trim().slice(0, 140)
      : "已按画质、光线与多样性挑出最佳照片";

  return {
    selected_indices: selected,
    best_index: bestIndex,
    photo_reasons: photoReasons,
    captions: finalCaptions,
    layout_tip: layoutTip,
    language: lang,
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

  const rawLang = typeof body.language === "string" ? body.language.trim().toLowerCase() : "zh";
  const language = VALID_LANGUAGES.has(rawLang) ? rawLang : "zh";

  const themeHint =
    typeof body.theme_hint === "string" ? body.theme_hint.trim().slice(0, 120) : "";

  return {
    count,
    targetCount,
    contactSheetBase64: b64,
    style,
    language,
    themeHint,
  };
}

export async function generateMomentsWithAi(
  { count, targetCount, contactSheetBase64, style, language, themeHint },
  env,
  fetchImpl = fetch,
) {
  const apiKey = String(env?.GEMINI_API_KEY || env?.AI_API_KEY || "").trim();
  if (!apiKey) {
    return fallbackMomentsResult(
      count,
      targetCount,
      themeHint,
      "云端未配置 GEMINI_API_KEY，已生成默认精选供手动微调",
      language,
    );
  }

  const provider = String(env?.AI_PROVIDER || "gemini").trim().toLowerCase();
  const model = String(env?.AI_MODEL || "gemini-flash-latest").trim();
  const baseUrl = String(env?.AI_BASE_URL || "").trim().replace(/\/+$/, "");
  const prompt = buildMomentsPrompt({ count, targetCount, style, language, themeHint });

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
        return fallbackMomentsResult(count, targetCount, themeHint, "", language);
      }
      const data = await resp.json();
      const text = data?.candidates?.[0]?.content?.parts?.[0]?.text || "";
      return parseMomentsResponse(text, count, targetCount, themeHint, language);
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
      return fallbackMomentsResult(count, targetCount, themeHint, "", language);
    }
    const data = await resp.json();
    const text = data?.choices?.[0]?.message?.content || "";
    return parseMomentsResponse(text, count, targetCount, themeHint, language);
  } catch {
    return fallbackMomentsResult(count, targetCount, themeHint, "", language);
  }
}
