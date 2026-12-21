import React from "react";
import StateArt from "./state-art.jsx";
import ContactSheet from "./ContactSheet.jsx";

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

/** "2 uploaded, 4 not uploaded": one line per destination instead of one per file. */
function syncCounts(t, photos, field) {
  const counts = new Map();
  for (const p of photos) counts.set(syncLabel(t, p[field]), (counts.get(syncLabel(t, p[field])) || 0) + 1);
  return [...counts].map(([label, n]) => `${n} ${label}`).join(t.listSep);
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

/** Finished sets, one contact strip each, followed by the recent sync log. */
export default function History({ t, lang, clusters, logs }) {
  return (
    <main id="main" className="history">
      <h1>{t.tabHistory}</h1>
      {clusters.length === 0 && (
        <div className="history-empty">
          <StateArt kind="empty-history" />
          <p className="hint">{t.emptyHistoryTitle}{lang === "en" ? ". " : "。"}{t.emptyHistoryDesc}</p>
        </div>
      )}
      {clusters.map((c) => {
        const sb = statusBadge(c.status, t);
        return (
          <article key={c.id}>
            <h2>{c.title} <span className={`badge ${sb.cls}`}>{sb.text}</span></h2>
            <p className="hint">{t.albumLabel}: {c.album_name}</p>
            <ContactSheet t={t} clusters={[c]} />
            <p className="sync-line">{t.onedriveLabel}: {syncCounts(t, c.photos, "onedrive_status")}</p>
            <p className="sync-line">{t.gphotosLabel}: {syncCounts(t, c.photos, "gphotos_status")}</p>
            <details className="files"><summary>{t.fileDetails} ({c.photos.length})</summary>
            <ul>
              {c.photos.map((p) => (
                <li key={p.id}>
                  <span>{p.filename}</span>
                  <span>{p.effective_action === "keep" ? t.keep : t.trash} · {t.onedriveLabel} {syncLabel(t, p.onedrive_status)} · {t.gphotosLabel} {syncLabel(t, p.gphotos_status)}</span>
                </li>
              ))}
            </ul></details>
          </article>
        );
      })}
      {logs.length > 0 && (
        <section>
          <h2>{t.recentLogs}</h2>
          <ul>
            {logs.map((l) => (
              <li key={l.id}><span>{l.cluster_title || t.logUnknownSet}</span><span>{logLabel(t, l.action)} · {l.outcome === "error" ? t.logError : t.logOk}</span></li>
            ))}
          </ul>
        </section>
      )}
    </main>
  );
}
