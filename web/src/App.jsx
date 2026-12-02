import React, { useCallback, useEffect, useState } from "react";
import {
  approveAllRecommended,
  approveCluster,
  fetchAuthMe,
  fetchClusters,
  fetchLogs,
  fetchOverview,
  logout,
  previewUrl,
} from "./api.js";

const THEME_KEY = "photocull-theme";
const LANG_KEY = "photocull-lang";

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
    statPending: "待审组数",
    statRelease: "预计释放",
    statSynced: "已同步精选",
    tabPending: "待审",
    tabHistory: "历史记录",
    close: "关闭",
    gotIt: "知道了",
    bulkHint: "点击照片切换「保留 / 淘汰」",
    submitting: "提交中…",
    approveAll: "全部按 AI 推荐确认",
    emptyPendingTitle: "当前没有待审连拍",
    emptyPendingDesc: "新照片同步后会出现在这里。",
    emptyHistoryTitle: "暂无已确认记录",
    emptyHistoryDesc: "确认待审组后，进度与结果会显示在这里。",
    albumLabel: "相册",
    googleAlbum: "Google 相册",
    keep: "保留",
    trash: "淘汰",
    zoom: "放大",
    score: "评分",
    aiRecKeep: "AI 推荐保留",
    aiRecTrash: "AI 建议淘汰",
    aiOriginalPrefix: "AI 原判：",
    pendingReason: "待确认",
    recentLogs: "最近执行日志",
    lightboxHint: "轻点空白处关闭",
    loadErr: "加载数据失败",
    confirmErr: "确认失败",
    approveAllErr: "批量确认失败",
    fmtClusterMeta: (total, keep, trash) => `共 ${total} 张 · 保留 ${keep} · 淘汰 ${trash}`,
    fmtConfirmGroup: (keep, trash) => `确认本组（保留 ${keep} · 淘汰 ${trash}）`,
    fmtApproveAllNotice: (count) => `已按 AI 推荐批量确认 ${count} 组连拍。`,
    themeAuto: "自动",
    themeLight: "浅色",
    themeDark: "深色",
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
    statPending: "Pending Sets",
    statRelease: "Est. Freed",
    statSynced: "Synced Picks",
    tabPending: "Pending",
    tabHistory: "History",
    close: "Close",
    gotIt: "Dismiss",
    bulkHint: "Click any photo to toggle Keep / Reject",
    submitting: "Submitting…",
    approveAll: "Approve All AI Picks",
    emptyPendingTitle: "No pending burst sets",
    emptyPendingDesc: "New synced photos will appear here.",
    emptyHistoryTitle: "No confirmed sets yet",
    emptyHistoryDesc: "Confirmed sets and sync status will appear here.",
    albumLabel: "Album",
    googleAlbum: "Google Album",
    keep: "Keep",
    trash: "Reject",
    zoom: "Zoom",
    score: "Score",
    aiRecKeep: "AI Pick",
    aiRecTrash: "AI Reject",
    aiOriginalPrefix: "AI: ",
    pendingReason: "Pending review",
    recentLogs: "Recent Activity Logs",
    lightboxHint: "Click anywhere to close",
    loadErr: "Failed to load data",
    confirmErr: "Confirmation failed",
    approveAllErr: "Bulk confirmation failed",
    fmtClusterMeta: (total, keep, trash) => `${total} shots · Keep ${keep} · Reject ${trash}`,
    fmtConfirmGroup: (keep, trash) => `Confirm Set (Keep ${keep} · Reject ${trash})`,
    fmtApproveAllNotice: (count) => `Confirmed ${count} burst sets with AI picks.`,
    themeAuto: "Auto",
    themeLight: "Light",
    themeDark: "Dark",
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
      return localStorage.getItem(LANG_KEY) === "en" ? "en" : "zh-CN";
    } catch {
      return "zh-CN";
    }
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

  function cycleTheme() {
    const next = theme === "system" ? "light" : theme === "light" ? "dark" : "system";
    setTheme(next);
    try { localStorage.setItem(THEME_KEY, next); } catch {}
  }

  function toggleLang() {
    const next = lang === "zh-CN" ? "en" : "zh-CN";
    setLang(next);
    try { localStorage.setItem(LANG_KEY, next); } catch {}
  }

  const themeLabel = theme === "light" ? t.themeLight : theme === "dark" ? t.themeDark : t.themeAuto;

  const [auth, setAuth] = useState({ loading: true, authenticated: false, login_enabled: false, user: null });
  const [tab, setTab] = useState("pending");
  const [overview, setOverview] = useState(null);
  const [pendingClusters, setPendingClusters] = useState([]);
  const [historyClusters, setHistoryClusters] = useState([]);
  const [logs, setLogs] = useState([]);
  const [drafts, setDrafts] = useState({});
  const [busyId, setBusyId] = useState(null);
  const [notice, setNotice] = useState(null);
  const [error, setError] = useState(null);
  const [lightboxPhoto, setLightboxPhoto] = useState(null);

  const loadData = useCallback(async () => {
    setError(null);
    try {
      const me = await fetchAuthMe();
      setAuth({ loading: false, ...me });
      if (!me.authenticated) return;

      const [ov, pendingRes, historyRes, logsRes] = await Promise.all([
        fetchOverview(),
        fetchClusters("pending_review"),
        fetchClusters("history"),
        fetchLogs(30),
      ]);
      setOverview(ov);
      const pending = pendingRes.clusters || [];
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
      setError(err.message || t.loadErr);
    }
  }, [t.loadErr]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  function togglePhoto(clusterId, photoId) {
    setDrafts((prev) => {
      const current = prev[clusterId];
      if (!current) return prev;
      const curAction = current.decisions[photoId] || "keep";
      return {
        ...prev,
        [clusterId]: {
          ...current,
          decisions: {
            ...current.decisions,
            [photoId]: curAction === "keep" ? "trash" : "keep",
          },
        },
      };
    });
  }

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
      setError(err.message || t.confirmErr);
    } finally {
      setBusyId(null);
    }
  }

  async function handleApproveAll() {
    setBusyId("ALL");
    setError(null);
    setNotice(null);
    try {
      const res = await approveAllRecommended();
      setNotice(t.fmtApproveAllNotice(res.approved_count || 0));
      await loadData();
    } catch (err) {
      setError(err.message || t.approveAllErr);
    } finally {
      setBusyId(null);
    }
  }

  async function handleLogout() {
    await logout();
    await loadData();
  }

  if (auth.loading) {
    return (
      <div className="app-shell">
        <div className="empty-card">
          <p>{t.loading}</p>
        </div>
      </div>
    );
  }

  if (!auth.authenticated) {
    return (
      <div className="app-shell">
        <header className="topbar">
          <div className="brand-row">
            <img className="brand-icon" src="/favicon.svg" alt="" aria-hidden="true" width="28" height="28" />
            <div className="brand">
              <h1>{t.loginTitle}</h1>
              <p>{t.subtitle}</p>
            </div>
          </div>
          <div className="topbar-actions">
            <button className="btn btn-ghost" type="button" onClick={cycleTheme}>{themeLabel}</button>
            <button className="btn btn-ghost" type="button" onClick={toggleLang}>{lang === "en" ? "中文" : "EN"}</button>
          </div>
        </header>
        <div className="login-card">
          <h2>{t.loginTitle}</h2>
          <p>{t.loginDesc}</p>
          {auth.login_enabled ? (
            <a className="btn btn-primary" href="/api/auth/login">
              {t.loginBtn}
            </a>
          ) : (
            <p>{t.loginDisabled}</p>
          )}
        </div>
      </div>
    );
  }

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand-row">
          <img className="brand-icon" src="/favicon.svg" alt="" aria-hidden="true" width="28" height="28" />
          <div className="brand">
            <h1>PhotoCull</h1>
            <p>{auth.user?.login ? `@${auth.user.login}` : t.subtitle}</p>
          </div>
        </div>
        <div className="topbar-actions">
          <button className="btn btn-ghost" type="button" onClick={cycleTheme}>{themeLabel}</button>
          <button className="btn btn-ghost" type="button" onClick={toggleLang}>{lang === "en" ? "中文" : "EN"}</button>
          <button className="btn btn-ghost" type="button" onClick={loadData}>
            {t.refresh}
          </button>
          <button className="btn btn-ghost" type="button" onClick={handleLogout}>
            {t.logout}
          </button>
        </div>
      </header>

      <section className="stats-grid" aria-label={t.statPending}>
        <div className="stat-card">
          <div className="stat-label">{t.statPending}</div>
          <div className="stat-value">{overview?.pending_clusters ?? 0}</div>
        </div>
        <div className="stat-card">
          <div className="stat-label">{t.statRelease}</div>
          <div className="stat-value">{formatBytes(overview?.pending_trash_bytes)}</div>
        </div>
        <div className="stat-card">
          <div className="stat-label">{t.statSynced}</div>
          <div className="stat-value">{overview?.synced_gphotos_photos ?? 0}</div>
        </div>
      </section>

      <div className="tabs" role="tablist">
        <button
          type="button"
          className={`tab-btn ${tab === "pending" ? "active" : ""}`}
          onClick={() => setTab("pending")}
        >
          {t.tabPending} ({pendingClusters.length})
        </button>
        <button
          type="button"
          className={`tab-btn ${tab === "history" ? "active" : ""}`}
          onClick={() => setTab("history")}
        >
          {t.tabHistory} ({historyClusters.length})
        </button>
      </div>

      {error && (
        <div className="banner error" role="alert">
          <span>{error}</span>
          <button className="btn btn-ghost" type="button" onClick={() => setError(null)}>
            {t.close}
          </button>
        </div>
      )}

      {notice && (
        <div className="banner" role="status">
          <span>{notice}</span>
          <button className="btn btn-ghost" type="button" onClick={() => setNotice(null)}>
            {t.gotIt}
          </button>
        </div>
      )}

      {tab === "pending" && (
        <>
          {pendingClusters.length > 0 && (
            <div className="bulk-bar">
              <span>{t.bulkHint}</span>
              <button
                type="button"
                className="btn btn-secondary"
                disabled={busyId === "ALL"}
                onClick={handleApproveAll}
              >
                {busyId === "ALL" ? t.submitting : t.approveAll}
              </button>
            </div>
          )}

          {pendingClusters.length === 0 ? (
            <div className="empty-card">
              <h2>{t.emptyPendingTitle}</h2>
              <p>{t.emptyPendingDesc}</p>
            </div>
          ) : (
            <div className="cluster-list">
              {pendingClusters.map((cluster) => {
                const draft = drafts[cluster.id] || { album_name: cluster.album_name, decisions: {} };
                let keepCount = 0;
                let trashCount = 0;
                for (const p of cluster.photos) {
                  const act = draft.decisions[p.id] || p.recommended_action;
                  if (act === "keep") keepCount += 1;
                  else trashCount += 1;
                }

                return (
                  <article className="cluster-card" key={cluster.id}>
                    <div className="cluster-header">
                      <div>
                        <h2 className="cluster-title">{cluster.title}</h2>
                        <div className="cluster-meta">
                          {t.fmtClusterMeta(cluster.photos.length, keepCount, trashCount)}
                        </div>
                      </div>
                    </div>

                    <div className="album-row">
                      <label htmlFor={`album-${cluster.id}`}>{t.googleAlbum}</label>
                      <input
                        id={`album-${cluster.id}`}
                        className="album-input"
                        value={draft.album_name || ""}
                        onChange={(e) => updateAlbumName(cluster.id, e.target.value)}
                      />
                    </div>

                    <div className="photo-grid">
                      {cluster.photos.map((photo) => {
                        const action = draft.decisions[photo.id] || photo.recommended_action;
                        const isKeep = action === "keep";
                        const aiDiffers = action !== photo.recommended_action;
                        return (
                          <div
                            key={photo.id}
                            role="button"
                            tabIndex={0}
                            className={`photo-tile ${isKeep ? "keep" : "trash"}`}
                            onClick={() => togglePhoto(cluster.id, photo.id)}
                            onKeyDown={(e) => {
                              if (e.key === "Enter" || e.key === " ") {
                                e.preventDefault();
                                togglePhoto(cluster.id, photo.id);
                              }
                            }}
                          >
                            <div className="photo-media-wrap">
                              <img
                                src={previewUrl(photo.preview_key)}
                                alt={photo.filename}
                                loading="lazy"
                              />
                              <span className="score-pill">{t.score} {Math.round(photo.ai_score)}</span>
                              <button
                                type="button"
                                className="zoom-btn"
                                onClick={(e) => {
                                  e.stopPropagation();
                                  setLightboxPhoto(photo);
                                }}
                              >
                                {t.zoom}
                              </button>
                            </div>
                            <div className="photo-body">
                              <div className="badge-row">
                                <span className={`badge ${isKeep ? "keep" : "trash"}`}>
                                  {isKeep ? t.keep : t.trash}
                                </span>
                                <span className="ai-tag">
                                  {aiDiffers
                                    ? `${t.aiOriginalPrefix}${photo.recommended_action === "keep" ? t.keep : t.trash}`
                                    : photo.recommended_action === "keep"
                                      ? t.aiRecKeep
                                      : t.aiRecTrash}
                                </span>
                              </div>
                              <div className="photo-reason">
                                {photo.ai_reason || t.pendingReason}
                              </div>
                              <div className="photo-file">
                                {photo.filename} · {formatBytes(photo.size_bytes)}
                              </div>
                            </div>
                          </div>
                        );
                      })}
                    </div>

                    <div className="cluster-footer">
                      <button
                        type="button"
                        className="btn btn-primary"
                        disabled={busyId === cluster.id}
                        onClick={() => handleConfirmCluster(cluster)}
                      >
                        {busyId === cluster.id
                          ? t.submitting
                          : t.fmtConfirmGroup(keepCount, trashCount)}
                      </button>
                    </div>
                  </article>
                );
              })}
            </div>
          )}
        </>
      )}

      {tab === "history" && (
        <div className="cluster-list">
          {historyClusters.length === 0 ? (
            <div className="empty-card">
              <h2>{t.emptyHistoryTitle}</h2>
              <p>{t.emptyHistoryDesc}</p>
            </div>
          ) : (
            historyClusters.map((c) => {
              const sb = statusBadge(c.status, t);
              return (
                <article className="history-item" key={c.id}>
                  <div className="history-top">
                    <div>
                      <strong>{c.title}</strong>
                      <div className="cluster-meta">{t.albumLabel}: {c.album_name}</div>
                    </div>
                    <span className={`badge ${sb.cls}`}>{sb.text}</span>
                  </div>
                  <div className="history-photos">
                    {c.photos.map((p) => (
                      <div className="history-photo-row" key={p.id}>
                        <span>{p.filename}</span>
                        <span>
                          {p.effective_action === "keep" ? t.keep : t.trash} · OneDrive:{p.onedrive_status} · GP:{p.gphotos_status}
                        </span>
                      </div>
                    ))}
                  </div>
                </article>
              );
            })
          )}

          {logs.length > 0 && (
            <section className="log-list">
              <h3>{t.recentLogs}</h3>
              {logs.map((l) => (
                <div className="log-row" key={l.id}>
                  [{l.outcome}] {l.cluster_title || l.cluster_id} · {l.action}: {l.detail}
                </div>
              ))}
            </section>
          )}
        </div>
      )}

      {lightboxPhoto && (
        <div className="lightbox" role="dialog" onClick={() => setLightboxPhoto(null)}>
          <img src={previewUrl(lightboxPhoto.preview_key)} alt={lightboxPhoto.filename} />
          <div className="lightbox-caption">
            {lightboxPhoto.filename} — {lightboxPhoto.ai_reason} ({t.lightboxHint})
          </div>
        </div>
      )}
    </div>
  );
}
