import React, { useCallback, useEffect, useRef, useState } from "react";
import {
  approveAllRecommended,
  approveCluster,
  fetchAuthMe,
  fetchClusters,
  fetchLogs,
  logout,
  requestScanNow,
} from "./api.js";
import Review from "./Review.jsx";
import StateArt from "./state-art.jsx";
import ContactSheet from "./ContactSheet.jsx";
import SampleSheet from "./SampleSheet.jsx";

const THEME_KEY = "photocull-theme";
const LANG_KEY = "photocull-lang";
const THEMES = ["system", "light", "dark"];
const LANGS = [["zh-CN", "中文"], ["en", "English"]];

const DICT = {
  "zh-CN": {
    subtitle: "旅拍连拍精选",
    skipToMain: "跳到主要内容",
    cancel: "取消",
    approveAllTitle: "确认按 AI 建议提交全部待确认组",
    approveAllConfirm: "全部按 AI 建议确认",
    shortcutsTitle: "快捷键说明",
    shortcutsBtn: "快捷键 (?)",
    loading: "正在加载…",
    loginTitle: "PhotoCull",
    loginDesc: "逐组对比连拍照片，保留清晰的照片并淘汰重复的。",
    loginBtn: "使用 GitHub 登录",
    loginDisabled: "登录暂未开放。",
    loginNote: "你的照片始终保存在你自己的存储空间中。",
    sampleSheetTitle: "示例印样 · 第 14 组连拍",
    sampleSheetCount: "6 帧",
    sampleUnmarked: "未标记的帧等待你决定",
    sampleCredit: "示例照片：“Heron 2” 与 “Heron 3”，Wikimedia Commons，CC0。",
    sampleSheetAria: "示例印样，共 6 帧：第 01、02 帧标记为保留，第 03、05、06 帧标记为淘汰，第 04 帧未标记。",
    refresh: "刷新",
    scanNow: "立即扫描新照片",
    scanRequestedNotice: "已提交扫描请求，后台将在 10 分钟内拉取新照片。",
    scanRequestErr: "提交扫描请求失败，请重试。",
    logout: "退出登录",
    tabHistory: "历史记录",
    close: "关闭",
    gotIt: "关闭提示",
    submitting: "正在提交…",
    approveAll: "按 AI 建议确认全部待确认组",
    doneTitle: "本批照片已确认完毕",
    emptyPendingDesc: "新照片同步后会出现在这里。",
    emptyHistoryTitle: "暂无已确认记录",
    emptyHistoryDesc: "确认后的照片与同步状态会显示在这里。",
    albumLabel: "相册",
    keep: "保留",
    trash: "淘汰",
    pendingReason: "待确认",
    recentLogs: "最近同步记录",
    runSummary: "已处理批次总览",
    summaryKept: "保留",
    summaryRejected: "淘汰",
    summaryGroups: "重复组",
    fmtFrameAlt: (n, filename, keep, score) => `第 ${n} 帧：${filename}，${keep === null ? "待确认" : keep ? "已保留" : "已淘汰"}，AI 评分 ${score}`,
    loadErr: "数据加载失败",
    loadErrTitle: "无法加载数据",
    loadErrDesc: "请检查网络连接。",
    retry: "重试",
    notFoundTitle: "页面不存在",
    notFoundDesc: "链接有误，或页面已移动。",
    goHome: "返回选片",
    imageErr: "预览图加载失败，请勿判断这张照片。",
    imagesLoading: "正在加载预览图",
    imageBlocked: "部分预览图无法加载，本组暂不能确认。",
    reloadImages: "重新加载预览图",
    confirmErr: "确认失败，请重试。",
    approveAllErr: "批量确认失败，请重试。",
    authExpired: "登录已过期，请重新登录。",
    forbidden: "当前账号无权执行此操作。",
    notFoundRecord: "记录不存在，可能已被删除。",
    alreadyConfirmed: "本组已确认，不能再修改。",
    serverUnavailable: "服务暂时不可用，请稍后重试。",
    fmtApproveAllNotice: (count) => `已按 AI 建议确认 ${count} 个连拍组。`,
    settings: "设置",
    themePrefix: "主题：",
    back: "返回选片",
    albumTarget: "保留的照片存入 Google 相册",
    keysHint: "← → 切换照片，K 保留，X 淘汰，? 快捷键",
    zoomHint: "点击大图选择对比位置",
    confirmSet: "确认本组",
    prevSet: "上一组",
    skipSet: "跳过本组",
    prevPhoto: "上一张照片",
    nextPhoto: "下一张照片",
    checkNew: "查看新照片",
    approveAllAsk: "将按 AI 建议确认全部待确认组，包括尚未显示的组。页面上的改动不会生效。是否继续？",
    fmtProgress: (n, total) => `第 ${n} 组，共 ${total} 组`,
    fmtPhoto: (n, best) => (best ? `第 ${n} 张（评分最高）` : `第 ${n} 张`),
    fmtPhotoMeta: (n, total, score, keep, size) => `第 ${n} 张，共 ${total} 张 · ${size} · ${score == null ? "未评分" : `AI 评分 ${score}`} · ${keep ? "建议保留" : "建议淘汰"}`,
    fmtSummary: (keep, trash, size) => `保留 ${keep} 张 · 淘汰 ${trash} 张 · 预计释放 ${size}`,
    themeAuto: "跟随系统",
    themeLight: "浅色",
    themeDark: "深色",
    langShort: "中文",
    appearance: "主题与语言",
    themeHeading: "主题",
    langHeading: "语言",
    stApproved: "待同步",
    stExecuting: "同步中",
    stCompleted: "已同步",
    stPartial: "部分未同步",
    stPending: "待确认",
    onedriveLabel: "OneDrive",
    gphotosLabel: "Google 相册",
    logUnknownSet: "未知的组",
    logUnknownAction: "同步",
    logApprove: "确认本组",
    logApproveAll: "按 AI 建议确认本组",
    logClusterComplete: "整组同步",
    logOk: "完成",
    logError: "失败",
    sync_pending: "待处理",
    sync_kept: "已保留",
    sync_staged: "已移入暂存目录",
    sync_trashed: "已移入回收站",
    sync_uploaded: "已上传",
    sync_skipped: "未上传",
    sync_failed: "失败",
    sync_unknown: "状态未知",
  },
  en: {
    subtitle: "Burst Culling Lightbox",
    skipToMain: "Skip to main content",
    cancel: "Cancel",
    approveAllTitle: "Confirm all pending sets with AI picks",
    approveAllConfirm: "Confirm all sets",
    shortcutsTitle: "Keyboard shortcuts",
    shortcutsBtn: "Shortcuts (?)",
    loading: "Loading…",
    loginTitle: "PhotoCull",
    loginDesc: "Compare each burst, keep the sharp frames, and reject the repeats.",
    loginBtn: "Sign in with GitHub",
    loginDisabled: "Sign-in is not available yet.",
    loginNote: "Your photos stay in your own storage.",
    sampleSheetTitle: "Sample sheet · burst 14",
    sampleSheetCount: "6 frames",
    sampleUnmarked: "Unmarked frames wait for you",
    sampleCredit: "Sample photos: “Heron 2” and “Heron 3”, Wikimedia Commons, CC0.",
    sampleSheetAria: "Sample contact sheet of 6 frames: frames 01 and 02 marked keep, frames 03, 05, and 06 marked reject, and frame 04 unmarked.",
    refresh: "Refresh",
    scanNow: "Scan for new photos now",
    scanRequestedNotice: "Scan requested. The background processor will scan within 10 minutes.",
    scanRequestErr: "Could not request a scan. Try again.",
    logout: "Sign out",
    tabHistory: "History",
    close: "Close",
    gotIt: "Dismiss",
    submitting: "Submitting…",
    approveAll: "Confirm all pending sets with AI suggestions",
    doneTitle: "All pending sets are confirmed",
    emptyPendingDesc: "New photos appear here after they sync.",
    emptyHistoryTitle: "No confirmed sets yet",
    emptyHistoryDesc: "Confirmed sets and their sync status appear here.",
    albumLabel: "Album",
    keep: "Keep",
    trash: "Reject",
    pendingReason: "Pending review",
    recentLogs: "Recent sync activity",
    runSummary: "Processed sets overview",
    summaryKept: "kept",
    summaryRejected: "rejected",
    summaryGroups: "duplicate groups",
    fmtFrameAlt: (n, filename, keep, score) => `Frame ${n}: ${filename}, ${keep === null ? "pending" : keep ? "kept" : "rejected"}, AI score ${score}`,
    loadErr: "Could not load data",
    loadErrTitle: "Could not load your photos",
    loadErrDesc: "Check the network connection.",
    retry: "Retry",
    notFoundTitle: "Page not found",
    notFoundDesc: "The link is wrong, or the page has moved.",
    goHome: "Back to review",
    imageErr: "The preview failed to load. Do not judge this photo yet.",
    imagesLoading: "Loading previews",
    imageBlocked: "Some previews could not load, so this set cannot be confirmed yet.",
    reloadImages: "Reload previews",
    confirmErr: "Confirmation failed. Try again.",
    approveAllErr: "Bulk confirmation failed. Try again.",
    authExpired: "Your session expired. Sign in again.",
    forbidden: "This account cannot perform this action.",
    notFoundRecord: "This record no longer exists.",
    alreadyConfirmed: "This set is already confirmed and cannot be changed.",
    serverUnavailable: "The service is unavailable. Try again later.",
    fmtApproveAllNotice: (count) => `Confirmed ${count} sets with AI suggestions.`,
    settings: "Settings",
    themePrefix: "Theme: ",
    back: "Back to review",
    albumTarget: "Save kept photos to Google Photos",
    keysHint: "← → to switch photos, K to keep, X to reject, ? shortcuts",
    zoomHint: "Click the photo to choose the comparison area",
    confirmSet: "Confirm this set",
    prevSet: "Previous set",
    skipSet: "Skip this set",
    prevPhoto: "Previous photo",
    nextPhoto: "Next photo",
    checkNew: "Check for new photos",
    approveAllAsk: "This confirms every pending set with the AI suggestions, including sets not shown yet. Your changes on this page will not apply. Continue?",
    fmtProgress: (n, total) => `Set ${n} of ${total}`,
    fmtPhoto: (n, best) => (best ? `Photo ${n} (highest score)` : `Photo ${n}`),
    fmtPhotoMeta: (n, total, score, keep, size) => `Photo ${n} of ${total} · ${size} · ${score == null ? "not scored" : `AI score ${score}`} · ${keep ? "AI suggests keep" : "AI suggests reject"}`,
    fmtSummary: (keep, trash, size) => `Keep ${keep} · reject ${trash} · frees about ${size}`,
    themeAuto: "System",
    themeLight: "Light",
    themeDark: "Dark",
    langShort: "EN",
    appearance: "Theme and language",
    themeHeading: "Theme",
    langHeading: "Language",
    stApproved: "Waiting to sync",
    stExecuting: "Syncing",
    stCompleted: "Synced",
    stPartial: "Partly failed",
    stPending: "Pending review",
    onedriveLabel: "OneDrive",
    gphotosLabel: "Google Photos",
    logUnknownSet: "Unknown set",
    logUnknownAction: "Sync",
    logApprove: "Confirmed this set",
    logApproveAll: "Confirmed this set with AI suggestions",
    logClusterComplete: "Set sync",
    logOk: "Done",
    logError: "Failed",
    sync_pending: "pending",
    sync_kept: "kept",
    sync_staged: "moved to staging",
    sync_trashed: "moved to recycle bin",
    sync_uploaded: "uploaded",
    sync_skipped: "not uploaded",
    sync_failed: "failed",
    sync_unknown: "unknown",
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

function syncLabel(t, status) {
  return t[`sync_${status}`] || t.sync_unknown;
}

function logLabel(t, action) {
  switch (action) {
    case "approve":
      return t.logApprove;
    case "approve_all":
      return t.logApproveAll;
    case "cluster_complete":
      return t.logClusterComplete;
    default:
      return t.logUnknownAction;
  }
}

function errorText(err, t, fallback) {
  if (!err?.status) return fallback;
  if (err.status === 401) return t.authExpired;
  if (err.status === 403) return t.forbidden;
  if (err.status === 404) return t.notFoundRecord;
  if (err.status === 409) return t.alreadyConfirmed;
  if (err.status >= 500) return t.serverUnavailable;
  return fallback;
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
  const approveDialogRef = useRef(null);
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
      setError(errorText(err, t, t.loadErr));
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
      setError(errorText(err, t, t.confirmErr));
    } finally {
      setBusyId(null);
    }
  }

  function requestApproveAll() {
    approveDialogRef.current?.showModal();
  }

  async function executeApproveAll() {
    approveDialogRef.current?.close();
    setBusyId("ALL");
    setError(null);
    setNotice(null);
    try {
      const res = await approveAllRecommended();
      setNotice(t.fmtApproveAllNotice(res.approved_count || 0));
      await loadData();
    } catch (err) {
      setError(errorText(err, t, t.approveAllErr));
    } finally {
      setBusyId(null);
    }
  }

  async function handleRequestScan() {
    setBusyId("SCAN");
    setError(null);
    setNotice(null);
    try {
      await requestScanNow();
      setNotice(t.scanRequestedNotice);
    } catch (err) {
      setError(errorText(err, t, t.scanRequestErr));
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
  const activityLogs = logs.filter((l) => l.action !== "execute_photo");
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
              <button type="button" disabled={busyId !== null} onClick={(e) => { e.currentTarget.closest("details").open = false; handleRequestScan(); }}>{t.scanNow}</button>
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
      <main id="main" className="message-page">
        <StateArt kind="not-found" />
        <h1>{t.notFoundTitle}</h1>
        <p>{t.notFoundDesc}</p>
        <a className="plain-btn" href="/">{t.goHome}</a>
      </main>
    );
  } else if (fullPageError) {
    body = (
      <main id="main" className="message-page" role="alert">
        <StateArt kind="error" />
        <h1>{t.loadErrTitle}</h1>
        <p>{t.loadErrDesc}</p>
        <button className="plain-btn" type="button" onClick={loadData}>{t.retry}</button>
      </main>
    );
  } else if (auth.loading) {
    body = <main id="main" className="message-page"><p>{t.loading}</p></main>;
  } else if (!auth.authenticated) {
    body = (
      <main id="main" className="signin">
        <section className="signin-copy">
          <h1>{t.loginTitle}</h1>
          <p className="signin-lead">{t.loginDesc}</p>
          {auth.login_enabled
            ? <a className="confirm" href="/api/auth/login">{t.loginBtn}</a>
            : <p className="signin-disabled">{t.loginDisabled}</p>}
          <p className="signin-note">{t.loginNote}</p>
        </section>
        <SampleSheet t={t} />
      </main>
    );
  } else if (tab === "history") {
    body = (
      <main id="main" className="history">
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
                    <span>{p.effective_action === "keep" ? t.keep : t.trash} · {t.onedriveLabel} {syncLabel(t, p.onedrive_status)} · {t.gphotosLabel} {syncLabel(t, p.gphotos_status)}</span>
                  </li>
                ))}
              </ul>
            </article>
          );
        })}
        {activityLogs.length > 0 && (
          <section>
            <h2>{t.recentLogs}</h2>
            <ul>
              {activityLogs.map((l) => (
                <li key={l.id}><span>{l.cluster_title || t.logUnknownSet}</span><span>{logLabel(t, l.action)} · {l.outcome === "error" ? t.logError : t.logOk}</span></li>
              ))}
            </ul>
          </section>
        )}
      </main>
    );
  } else if (!cluster) {
    body = (
      <main id="main" className="message-page">
        <StateArt kind="done" />
        <h1>{t.doneTitle}</h1>
        <p>{t.emptyPendingDesc}</p>
        <button className="plain-btn" type="button" onClick={loadData}>{t.checkNew}</button>
        <button className="text-btn" type="button" disabled={busyId !== null} onClick={handleRequestScan}>{t.scanNow}</button>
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
        onApproveAll={requestApproveAll}
        onMove={(step) => setPosition(pendingClusters.indexOf(cluster) + step)}
      />
    );
  }

  return (
    <div className={reviewing ? "app app-review" : "app"}>
      <a className="skip-link" href="#main">{t.skipToMain}</a>
      {header}
      {messages}
      {body}
      <dialog
        ref={approveDialogRef}
        className="confirm-dialog"
        aria-labelledby="approve-all-title"
        onClick={(e) => { if (e.target === e.currentTarget) e.currentTarget.close(); }}
      >
        <h2 id="approve-all-title">{t.approveAllTitle}</h2>
        <p>{t.approveAllAsk}</p>
        <div className="dialog-actions">
          <button type="button" className="plain-btn" onClick={() => approveDialogRef.current?.close()}>{t.cancel}</button>
          <button type="button" className="confirm" disabled={busyId !== null} onClick={executeApproveAll}>{t.approveAllConfirm}</button>
        </div>
      </dialog>
    </div>
  );
}
