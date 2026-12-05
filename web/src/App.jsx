import React, { useCallback, useEffect, useState } from "react";
import {
  approveAllRecommended,
  approveCluster,
  fetchAuthMe,
  fetchClusters,
  fetchLogs,
  logout,
} from "./api.js";
import Review from "./Review.jsx";
import StateArt from "./state-art.jsx";
import ContactSheet from "./ContactSheet.jsx";

const THEME_KEY = "photocull-theme";
const LANG_KEY = "photocull-lang";
const THEMES = ["system", "light", "dark"];
const LANGS = [["zh-CN", "中文"], ["en", "English"]];

const DICT = {
  "zh-CN": {
    subtitle: "旅拍连拍精选",
    loading: "正在加载…",
    loginTitle: "PhotoCull",
    loginDesc: "快速对比连拍照片，一键保留清晰成片并清理重复废片。",
    loginBtn: "使用 GitHub 登录",
    loginDisabled: "暂未开放登录。",
    refresh: "刷新",
    logout: "退出",
    tabHistory: "历史记录",
    close: "关闭",
    gotIt: "知道了",
    submitting: "提交中…",
    approveAll: "全部组按 AI 推荐确认",
    doneTitle: "这批都挑完了",
    emptyPendingDesc: "新照片同步后会出现在这里。",
    emptyHistoryTitle: "暂无已确认记录",
    emptyHistoryDesc: "确认待审组后，进度与结果会显示在这里。",
    albumLabel: "相册",
    keep: "保留",
    trash: "淘汰",
    pendingReason: "待确认",
    recentLogs: "最近执行日志",
    runSummary: "本次运行小结",
    summaryKept: "保留",
    summaryRejected: "淘汰",
    summaryGroups: "重复组",
    fmtFrameAlt: (n, filename, keep, score) => `第 ${n} 帧：${filename}，${keep ? "已保留" : "已淘汰"}，AI 评分 ${score}`,
    loadErr: "加载数据失败",
    loadErrTitle: "暂时加载不了",
    loadErrDesc: "照片和已做的选择都没有改变。请检查网络后重试。",
    retry: "重试",
    notFoundTitle: "没有这个页面",
    notFoundDesc: "链接可能写错了，或页面已经移动。",
    goHome: "返回审片",
    imageErr: "预览图加载失败，先不要判断这一张",
    imagesLoading: "正在加载预览图",
    imageBlocked: "有预览图没加载出来，暂时不能确认本组。",
    reloadImages: "重新加载预览图",
    confirmErr: "确认失败",
    approveAllErr: "批量确认失败",
    fmtApproveAllNotice: (count) => `已按 AI 推荐批量确认 ${count} 组连拍。`,
    settings: "设置",
    themePrefix: "主题：",
    back: "返回审片",
    albumTarget: "保留的照片存到 Google 相册",
    keysHint: "← → 换片，K 保留，X 淘汰",
    zoomHint: "点大图，选择要放大对比的位置",
    confirmSet: "确认本组",
    prevSet: "上一组",
    skipSet: "先看下一组",
    checkNew: "检查新照片",
    approveAllAsk: "将按 AI 推荐确认所有待审组，包括还没显示在页面上的组。你在页面上的改动不会生效。继续吗？",
    fmtProgress: (n, total) => `第 ${n} 组，共 ${total} 组`,
    fmtPhoto: (n, best) => (best ? `第 ${n} 张（AI 最高分）` : `第 ${n} 张`),
    fmtPhotoMeta: (n, total, score, keep, size) => `第 ${n} 张，共 ${total} 张，${score == null ? "未评分" : `AI 评分 ${score}`}，${keep ? "推荐保留" : "建议淘汰"}，${size}`,
    fmtSummary: (keep, trash, size) => `保留 ${keep} 张，淘汰 ${trash} 张，预计释放 ${size}`,
    themeAuto: "跟随系统",
    themeLight: "浅色",
    themeDark: "深色",
    langShort: "中文",
    appearance: "主题与语言",
    themeHeading: "主题",
    langHeading: "语言",
    stApproved: "待执行",
    stExecuting: "执行中",
    stCompleted: "已完成",
    stPartial: "部分失败",
    stPending: "待确认",
  },
  en: {
    subtitle: "Burst Culling Lightbox",
    loading: "Loading…",
    loginTitle: "PhotoCull",
    loginDesc: "Compare burst shots side by side, keep the sharpest frame, and clear duplicates.",
    loginBtn: "Sign in with GitHub",
    loginDisabled: "Sign-in is currently unavailable.",
    refresh: "Refresh",
    logout: "Sign out",
    tabHistory: "History",
    close: "Close",
    gotIt: "Dismiss",
    submitting: "Submitting…",
    approveAll: "Confirm all sets with AI picks",
    doneTitle: "All sets are done",
    emptyPendingDesc: "New photos appear here after they sync.",
    emptyHistoryTitle: "No confirmed sets yet",
    emptyHistoryDesc: "Confirmed sets and sync status will appear here.",
    albumLabel: "Album",
    keep: "Keep",
    trash: "Reject",
    pendingReason: "Pending review",
    recentLogs: "Recent Activity Logs",
    runSummary: "Run summary",
    summaryKept: "kept",
    summaryRejected: "rejected",
    summaryGroups: "duplicate groups",
    fmtFrameAlt: (n, filename, keep, score) => `Frame ${n}: ${filename}, ${keep ? "kept" : "rejected"}, AI score ${score}`,
    loadErr: "Failed to load data",
    loadErrTitle: "Could not load your photos",
    loadErrDesc: "Your photos and choices are unchanged. Check the connection and try again.",
    retry: "Try again",
    notFoundTitle: "Page not found",
    notFoundDesc: "The link may be wrong, or the page has moved.",
    goHome: "Back to review",
    imageErr: "Preview failed to load. Do not judge this photo yet.",
    imagesLoading: "Loading previews",
    imageBlocked: "Some previews failed to load, so this set cannot be confirmed yet.",
    reloadImages: "Reload previews",
    confirmErr: "Confirmation failed",
    approveAllErr: "Bulk confirmation failed",
    fmtApproveAllNotice: (count) => `Confirmed ${count} burst sets with AI picks.`,
    settings: "Settings",
    themePrefix: "Theme: ",
    back: "Back to review",
    albumTarget: "Save kept photos to Google album",
    keysHint: "← → to move, K to keep, X to reject",
    zoomHint: "Click the photo to choose the area to compare",
    confirmSet: "Confirm this set",
    prevSet: "Previous set",
    skipSet: "See next set first",
    checkNew: "Check for new photos",
    approveAllAsk: "This confirms every pending set with the AI picks, including sets not shown here yet, and ignores your changes on this page. Continue?",
    fmtProgress: (n, total) => `Set ${n} of ${total}`,
    fmtPhoto: (n, best) => (best ? `Photo ${n} (top AI score)` : `Photo ${n}`),
    fmtPhotoMeta: (n, total, score, keep, size) => `Photo ${n} of ${total}, ${score == null ? "not scored" : `AI score ${score}`}, ${keep ? "keep suggested" : "reject suggested"}, ${size}`,
    fmtSummary: (keep, trash, size) => `Keep ${keep}, reject ${trash}, frees about ${size}`,
    themeAuto: "System",
    themeLight: "Light",
    themeDark: "Dark",
    langShort: "EN",
    appearance: "Theme and language",
    themeHeading: "Theme",
    langHeading: "Language",
    stApproved: "Queued",
    stExecuting: "Running",
    stCompleted: "Completed",
    stPartial: "Partial",
    stPending: "Pending",
  },
};

function formatBytes(bytes) {
  const num = Number(bytes || 0);
  if (num <= 0) return "0 MB";
  const mb = num / (1024 * 1024);
  if (mb < 1024) return `${mb.toFixed(1)} MB`;
  return `${(mb / 1024).toFixed(2)} GB`;
}

function statusBadge(status, t) {
  switch (status) {
    case "approved":
      return { text: t.stApproved, cls: "warn" };
    case "executing":
      return { text: t.stExecuting, cls: "warn" };
    case "completed":
      return { text: t.stCompleted, cls: "keep" };
    case "partial_failed":
      return { text: t.stPartial, cls: "trash" };
    default:
      return { text: t.stPending, cls: "warn" };
  }
}

export default function App() {
  const [theme, setTheme] = useState(() => {
    try {
      const v = localStorage.getItem(THEME_KEY);
      return v === "light" || v === "dark" ? v : "system";
    } catch {
      return "system";
    }
  });
  const [lang, setLang] = useState(() => {
    try {
      const saved = localStorage.getItem(LANG_KEY);
      if (saved === "en" || saved === "zh-CN") return saved;
    } catch {}
    return (navigator.language || "").toLowerCase().startsWith("zh") ? "zh-CN" : "en";
  });
  const t = DICT[lang] || DICT["zh-CN"];

  useEffect(() => {
    const meta = document.querySelector('meta[name="color-scheme"]');
    if (theme === "light" || theme === "dark") {
      document.documentElement.setAttribute("data-theme", theme);
      if (meta) meta.content = theme;
    } else {
      document.documentElement.removeAttribute("data-theme");
      if (meta) meta.content = "light dark";
    }
  }, [theme]);

  useEffect(() => {
    document.documentElement.lang = lang;
  }, [lang]);

  function chooseTheme(next) {
    setTheme(next);
    try { localStorage.setItem(THEME_KEY, next); } catch {}
  }

  function chooseLang(next) {
    setLang(next);
    try { localStorage.setItem(LANG_KEY, next); } catch {}
  }

  const themeLabel = theme === "light" ? t.themeLight : theme === "dark" ? t.themeDark : t.themeAuto;

  const [auth, setAuth] = useState({ loading: true, authenticated: false, login_enabled: false, user: null });
  const [tab, setTab] = useState("pending");
  const [pendingClusters, setPendingClusters] = useState([]);
  const [historyClusters, setHistoryClusters] = useState([]);
  const [logs, setLogs] = useState([]);
  const [drafts, setDrafts] = useState({});
  const [busyId, setBusyId] = useState(null);
  const [notice, setNotice] = useState(null);
  const [error, setError] = useState(null);
  const [position, setPosition] = useState(0);
  const [loadFailed, setLoadFailed] = useState(false);

  const loadData = useCallback(async () => {
    setError(null);
    try {
      const me = await fetchAuthMe();
      if (!me.authenticated) {
        setLoadFailed(false);
        setAuth({ loading: false, ...me });
        return;
      }

      const [pendingRes, historyRes, logsRes] = await Promise.all([
        fetchClusters("pending_review"),
        fetchClusters("history"),
        fetchLogs(30),
      ]);
      // A set being imported can arrive before its photos; it appears on the next load.
      const pending = (pendingRes.clusters || []).filter((c) => c.photos?.length > 0);
      setLoadFailed(false);
      setAuth({ loading: false, ...me });
      setPendingClusters(pending);
      setHistoryClusters(historyRes.clusters || []);
      setLogs(logsRes.logs || []);

      setDrafts((prev) => {
        const next = {};
        for (const c of pending) {
          const existing = prev[c.id];
          const decisions = {};
          for (const p of c.photos) {
            decisions[p.id] = existing?.decisions?.[p.id] || p.user_action || p.recommended_action;
          }
          next[c.id] = {
            album_name: existing?.album_name ?? c.album_name,
            decisions,
          };
        }
        return next;
      });
    } catch (err) {
      setAuth((prev) => ({ ...prev, loading: false }));
      setLoadFailed(true);
      setError(err.status ? err.message || t.loadErr : t.loadErr);
    }
  }, [t.loadErr]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const decide = useCallback((clusterId, photoId, action) => {
    setDrafts((prev) => {
      const current = prev[clusterId];
      if (!current) return prev;
      return { ...prev, [clusterId]: { ...current, decisions: { ...current.decisions, [photoId]: action } } };
    });
  }, []);

  function updateAlbumName(clusterId, value) {
    setDrafts((prev) => ({
      ...prev,
      [clusterId]: {
        ...(prev[clusterId] || {}),
        album_name: value,
      },
    }));
  }

  async function handleConfirmCluster(cluster) {
    const draft = drafts[cluster.id];
    if (!draft) return;
    setBusyId(cluster.id);
    setError(null);
    setNotice(null);
    try {
      await approveCluster(cluster.id, {
        album_name: draft.album_name,
        decisions: draft.decisions,
      });
      setNotice(lang === "en" ? `Confirmed "${cluster.title}".` : `已确认「${cluster.title}」。`);
      await loadData();
    } catch (err) {
      setError(err.status ? err.message || t.confirmErr : t.confirmErr);
    } finally {
      setBusyId(null);
    }
  }

  async function handleApproveAll() {
    if (!window.confirm(t.approveAllAsk)) return;
    setBusyId("ALL");
    setError(null);
    setNotice(null);
    try {
      const res = await approveAllRecommended();
      setNotice(t.fmtApproveAllNotice(res.approved_count || 0));
      await loadData();
    } catch (err) {
      setError(err.status ? err.message || t.approveAllErr : t.approveAllErr);
    } finally {
      setBusyId(null);
    }
  }

  async function handleLogout() {
    await logout();
    await loadData();
  }

  const cluster = pendingClusters[Math.min(position, pendingClusters.length - 1)];
  const notFound = window.location.pathname !== "/";
  const reviewing = !notFound && auth.authenticated && tab === "pending" && cluster;
  const clusterId = cluster?.id;
  const decideCurrent = useCallback((photoId, action) => decide(clusterId, photoId, action), [decide, clusterId]);

  const header = (
    <header className="topbar">
      <img src="/favicon.svg" alt="" width="32" height="32" />
      <strong className="brand">PhotoCull</strong>
      {reviewing && (
        <span className="progress">
          {t.fmtProgress(pendingClusters.indexOf(cluster) + 1, pendingClusters.length)}
        </span>
      )}
      {auth.authenticated && tab === "history" && (
        <button className="text-btn" type="button" onClick={() => setTab("pending")}>{t.back}</button>
      )}
      <div className={`topbar-actions${reviewing ? "" : " push"}`}>
        <details className="settings">
          <summary className="pill" aria-label={`${t.appearance}: ${t.langShort} · ${themeLabel}`}>
            <span aria-hidden="true">🌐</span>
            <span>{t.langShort}</span>
            <span aria-hidden="true">·</span>
            <span>{themeLabel}</span>
          </summary>
          <div className="menu">
            <p className="hint menu-label">{t.themeHeading}</p>
            {THEMES.map((value) => {
              const label = value === "light" ? t.themeLight : value === "dark" ? t.themeDark : t.themeAuto;
              const active = theme === value;
              return (
                <button key={value} type="button" aria-pressed={active} onClick={(e) => { chooseTheme(value); e.currentTarget.closest("details").open = false; }}>
                  {active ? "✓ " : ""}{label}
                </button>
              );
            })}
            <p className="hint menu-label">{t.langHeading}</p>
            {LANGS.map(([value, label]) => {
              const active = lang === value;
              return (
                <button key={value} type="button" aria-pressed={active} onClick={(e) => { chooseLang(value); e.currentTarget.closest("details").open = false; }}>
                  {active ? "✓ " : ""}{label}
                </button>
              );
            })}
          </div>
        </details>
        {auth.authenticated && (
          <details className="settings">
            <summary className="text-btn">{t.settings}</summary>
            <div className="menu">
              <button type="button" onClick={(e) => { setTab("history"); e.currentTarget.closest("details").open = false; }}>{t.tabHistory} ({historyClusters.length})</button>
              <button type="button" onClick={loadData}>{t.refresh}</button>
              <button type="button" onClick={handleLogout}>{t.logout}{auth.user?.login ? ` @${auth.user.login}` : ""}</button>
            </div>
          </details>
        )}
      </div>
    </header>
  );

  const fullPageError = loadFailed && !cluster && tab !== "history";
  const messages = !fullPageError && (error || notice) && (
    <div className="messages">
      {error && (
        <div className="banner error" role="alert">
          <span>{error}</span>
          <button className="text-btn" type="button" onClick={() => setError(null)}>{t.close}</button>
        </div>
      )}
      {notice && (
        <div className="banner" role="status">
          <span>{notice}</span>
          <button className="text-btn" type="button" onClick={() => setNotice(null)}>{t.gotIt}</button>
        </div>
      )}
    </div>
  );

  let body;
  if (notFound) {
    body = (
      <main className="message-page">
        <StateArt kind="not-found" />
        <h1>{t.notFoundTitle}</h1>
        <p>{t.notFoundDesc}</p>
        <a className="plain-btn" href="/">{t.goHome}</a>
      </main>
    );
  } else if (fullPageError) {
    body = (
      <main className="message-page" role="alert">
        <StateArt kind="error" />
        <h1>{t.loadErrTitle}</h1>
        <p>{t.loadErrDesc}</p>
        <button className="plain-btn" type="button" onClick={loadData}>{t.retry}</button>
      </main>
    );
  } else if (auth.loading) {
    body = <main className="message-page"><p>{t.loading}</p></main>;
  } else if (!auth.authenticated) {
    body = (
      <main className="message-page">
        <StateArt kind="signed-out" />
        <h1>{t.loginTitle}</h1>
        <p>{t.loginDesc}</p>
        {auth.login_enabled
          ? <a className="confirm" href="/api/auth/login">{t.loginBtn}</a>
          : <p>{t.loginDisabled}</p>}
      </main>
    );
  } else if (tab === "history") {
    body = (
      <main className="history">
        <h1>{t.tabHistory}</h1>
        {historyClusters.length > 0 && <ContactSheet t={t} clusters={historyClusters} />}
        {historyClusters.length === 0 && (
          <div className="history-empty">
            <StateArt kind="empty-history" />
            <p className="hint">{t.emptyHistoryTitle}{lang === "en" ? ". " : "。"}{t.emptyHistoryDesc}</p>
          </div>
        )}
        {historyClusters.map((c) => {
          const sb = statusBadge(c.status, t);
          return (
            <article key={c.id}>
              <h2>{c.title} <span className={`badge ${sb.cls}`}>{sb.text}</span></h2>
              <p className="hint">{t.albumLabel}: {c.album_name}</p>
              <ul>
                {c.photos.map((p) => (
                  <li key={p.id}>
                    <span>{p.filename}</span>
                    <span>{p.effective_action === "keep" ? t.keep : t.trash}, OneDrive: {p.onedrive_status}, Google Photos: {p.gphotos_status}</span>
                  </li>
                ))}
              </ul>
            </article>
          );
        })}
        {logs.length > 0 && (
          <section>
            <h2>{t.recentLogs}</h2>
            <ul>
              {logs.map((l) => (
                <li key={l.id}><span>{l.cluster_title || l.cluster_id}</span><span>[{l.outcome}] {l.action}: {l.detail}</span></li>
              ))}
            </ul>
          </section>
        )}
      </main>
    );
  } else if (!cluster) {
    body = (
      <main className="message-page">
        <StateArt kind="done" />
        <h1>{t.doneTitle}</h1>
        <p>{t.emptyPendingDesc}</p>
        <button className="plain-btn" type="button" onClick={loadData}>{t.checkNew}</button>
      </main>
    );
  } else {
    body = (
      <Review
        key={cluster.id}
        t={t}
        cluster={cluster}
        position={pendingClusters.indexOf(cluster)}
        total={pendingClusters.length}
        draft={drafts[cluster.id] || { album_name: cluster.album_name, decisions: {} }}
        busy={busyId !== null}
        formatBytes={formatBytes}
        onDecide={decideCurrent}
        onAlbum={(value) => updateAlbumName(cluster.id, value)}
        onConfirm={() => handleConfirmCluster(cluster)}
        onApproveAll={handleApproveAll}
        onMove={(step) => setPosition(pendingClusters.indexOf(cluster) + step)}
      />
    );
  }

  return (
    <div className={reviewing ? "app app-review" : "app"}>
      {header}
      {messages}
      {body}
    </div>
  );
}
