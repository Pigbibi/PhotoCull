import React, { useEffect, useRef, useState } from "react";
import { previewUrl } from "./api.js";
import { bestPhoto, hasScore, previewState } from "./review-state.js";

const RING = "M18 52C12 24 34 9 56 8c28-1 37 20 33 45-4 26-25 37-48 35C19 86 9 66 17 42";
const CROSS = "M14 16L87 85M86 14L15 87";

function Mark({ keep }) {
  return (
    <svg className={`mark ${keep ? "mark-keep" : "mark-drop"}`} viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
      <path d={keep ? RING : CROSS} vectorEffect="non-scaling-stroke" />
    </svg>
  );
}

function Crop({ photo, point, caption, onPan }) {
  const dragging = useRef(false);
  const last = useRef(null);
  const onPointerDown = (e) => {
    if (e.button !== 0) return;
    dragging.current = true;
    last.current = { x: e.clientX, y: e.clientY };
    e.currentTarget.setPointerCapture?.(e.pointerId);
  };
  const onPointerMove = (e) => {
    if (!dragging.current || !last.current || !onPan) return;
    const dx = e.clientX - last.current.x;
    const dy = e.clientY - last.current.y;
    last.current = { x: e.clientX, y: e.clientY };
    onPan(dx, dy);
  };
  const stop = () => {
    dragging.current = false;
    last.current = null;
  };
  return (
    <figure>
      <div
        className="crop"
        onPointerDown={onPointerDown}
        onPointerMove={onPointerMove}
        onPointerUp={stop}
        onPointerCancel={stop}
      >
        <img
          src={previewUrl(photo.preview_key)}
          alt=""
          draggable={false}
          style={{ transformOrigin: `${point.x}% ${point.y}%`, objectPosition: `${point.x}% ${point.y}%` }}
        />
      </div>
      <figcaption>{caption}</figcaption>
    </figure>
  );
}

/** One burst set per screen: large photo, marked contact strip, detail comparison. */
export default function Review({ t, cluster, position, total, draft, busy, formatBytes, onDecide, onAlbum, onConfirm, onApproveAll, onMove }) {
  const { photos } = cluster;
  const actionOf = (p) => draft.decisions[p.id] || p.recommended_action;
  const [index, setIndex] = useState(() => Math.max(0, photos.findIndex((p) => p.recommended_action === "keep")));
  const [point, setPoint] = useState({ x: 50, y: 50 });
  const strip = useRef(null);
  const helpPopover = useRef(null);
  const [failed, setFailed] = useState({});
  const [loaded, setLoaded] = useState({});
  const [attempt, setAttempt] = useState(0);
  // Confirming rejects photos, so it needs every preview to be visible first.
  const { blocked, ready } = previewState(photos, loaded, failed);
  const markFailed = (id) => setFailed((prev) => ({ ...prev, [id]: true }));
  const current = photos[Math.min(index, photos.length - 1)];
  const best = bestPhoto(photos);
  const topScored = best && hasScore(best) ? best : null;
  const other = current === best ? photos.find((p) => p !== best) : best;
  const kept = photos.filter((p) => actionOf(p) === "keep").length;
  const freed = photos.filter((p) => actionOf(p) !== "keep").reduce((sum, p) => sum + Number(p.size_bytes || 0), 0);
  const keep = actionOf(current) === "keep";
  const score = hasScore(current) ? Math.round(Number(current.ai_score)) : null;
  const caption = (p) => t.fmtPhoto(photos.indexOf(p) + 1, p === topScored);

  useEffect(() => {
    function onKey(e) {
      if (
        e.metaKey ||
        e.ctrlKey ||
        e.altKey ||
        e.target.closest?.("input, select, textarea, details, dialog") ||
        document.querySelector("dialog[open]")
      ) return;
      const step = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
      if (step) {
        e.preventDefault();
        setIndex((i) => (i + step + photos.length) % photos.length);
      } else if (!busy && (e.key === "k" || e.key === "K")) onDecide(current.id, "keep");
      else if (!busy && (e.key === "x" || e.key === "X")) onDecide(current.id, "trash");
      else if (e.key === "?" && typeof helpPopover.current?.togglePopover === "function") {
        e.preventDefault();
        helpPopover.current.togglePopover();
      }
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [photos.length, current.id, busy, onDecide]);

  useEffect(() => {
    strip.current?.children[index]?.scrollIntoView({ block: "nearest", inline: "nearest" });
  }, [index]);

  function pickPoint(e) {
    const img = e.currentTarget;
    if (!img.naturalWidth) return;
    const box = img.getBoundingClientRect();
    // The photo is letterboxed, so map the click to the picture itself.
    const scale = Math.min(box.width / img.naturalWidth, box.height / img.naturalHeight);
    const w = img.naturalWidth * scale;
    const h = img.naturalHeight * scale;
    const clamp = (v) => Math.max(0, Math.min(100, v));
    setPoint({
      x: clamp(((e.clientX - box.left - (box.width - w) / 2) / w) * 100),
      y: clamp(((e.clientY - box.top - (box.height - h) / 2) / h) * 100),
    });
  }

  function panPoint(dx, dy) {
    const clamp = (v) => Math.max(0, Math.min(100, v));
    setPoint((prev) => ({
      x: clamp(prev.x - dx * 0.25),
      y: clamp(prev.y - dy * 0.25),
    }));
  }

  const techMeta = [
    current.width && current.height ? `${current.width}×${current.height}` : null,
    current.taken_at ? String(current.taken_at).slice(0, 16).replace("T", " ") : null,
    current.camera_model || null,
    formatBytes(current.size_bytes),
  ].filter(Boolean);

  return (
    <main id="main" className="review">
      <section className="view" aria-label={cluster.title}>
        <div className="big">
          <img key={`${current.id}-${attempt}`} src={previewUrl(current.preview_key)} alt={current.filename} onClick={pickPoint} onError={() => markFailed(current.id)} />
          {failed[current.id] && <p className="image-error" role="alert">{t.imageErr}</p>}
        </div>
        <div className="strip" ref={strip}>
          {photos.map((p, i) => {
            const isKeep = actionOf(p) === "keep";
            return (
              <button
                type="button"
                key={p.id}
                className={isKeep ? "frame" : "frame frame-drop"}
                aria-current={i === index}
                aria-label={`${caption(p)} ${isKeep ? t.keep : t.trash}`}
                onClick={() => setIndex(i)}
              >
                {failed[p.id]
                  ? <span className="frame-missing" aria-hidden="true">?</span>
                  : <img key={attempt} src={previewUrl(p.preview_key)} alt="" onLoad={() => setLoaded((prev) => ({ ...prev, [p.id]: true }))} onError={() => markFailed(p.id)} />}
                <Mark keep={isKeep} />
              </button>
            );
          })}
        </div>
      </section>

      <section className="side">
        <div className="set-head">
          <h1>{cluster.title}</h1>
          <label className="album">
            <span>{t.albumTarget}</span>
            <input value={draft.album_name || ""} disabled={busy} onChange={(e) => onAlbum(e.target.value)} />
          </label>
        </div>

        <div className="verdict">
          <h2>{current.ai_reason || t.pendingReason}</h2>
          <p>{t.fmtPhotoMeta(photos.indexOf(current) + 1, photos.length, score, current.recommended_action === "keep", formatBytes(current.size_bytes))}</p>
          {techMeta.length > 0 && <p className="exif-strip">{techMeta.join(" · ")}</p>}
          <p className="filename">{current.filename}</p>
        </div>

        <div className="decide">
          <button type="button" className="keep" aria-pressed={keep} disabled={busy} onClick={() => onDecide(current.id, "keep")}>{t.keep}</button>
          <button type="button" aria-pressed={!keep} disabled={busy} onClick={() => onDecide(current.id, "trash")}>{t.trash}</button>
        </div>
        <div className="keys-bar keys">
          <span className="hint">{t.keysHint}</span>
          <button type="button" className="text-btn key-help-btn" popoverTarget="photocull-shortcuts">{t.shortcutsBtn}</button>
        </div>
        <div id="photocull-shortcuts" ref={helpPopover} popover="auto" className="shortcut-popover">
          <h3>{t.shortcutsTitle}</h3>
          <dl>
            <div><dt><kbd>←</kbd> <kbd>→</kbd></dt><dd>{t.prevPhoto} / {t.nextPhoto}</dd></div>
            <div><dt><kbd>K</kbd></dt><dd>{t.keep}</dd></div>
            <div><dt><kbd>X</kbd></dt><dd>{t.trash}</dd></div>
            <div><dt><kbd>?</kbd></dt><dd>{t.shortcutsTitle}</dd></div>
          </dl>
        </div>

        {other && !blocked && (
          <div className="compare">
            <Crop photo={current} point={point} caption={caption(current)} onPan={panPoint} />
            <Crop photo={other} point={point} caption={caption(other)} onPan={panPoint} />
            <p className="hint">{t.zoomHint}</p>
          </div>
        )}

        <div className="finish">
          <p aria-live="polite">{t.fmtSummary(kept, photos.length - kept, formatBytes(freed))}</p>
          {!ready && (
            <p className={blocked ? "blocked" : "hint"} role={blocked ? "alert" : undefined}>
              {blocked && <>{t.imageBlocked}{" "}</>}
              <button type="button" className="text-btn" onClick={() => { setFailed({}); setLoaded({}); setAttempt((n) => n + 1); }}>{t.reloadImages}</button>
            </p>
          )}
          <button type="button" className="confirm" disabled={busy || !ready} onClick={onConfirm}>
            {busy ? t.submitting : ready || blocked ? t.confirmSet : t.imagesLoading}
          </button>
          <div className="more">
            {total > 1 && <button type="button" className="text-btn" onClick={() => onMove(-1)} disabled={busy || position === 0}>{t.prevSet}</button>}
            {total > 1 && <button type="button" className="text-btn" onClick={() => onMove(1)} disabled={busy || position === total - 1}>{t.skipSet}</button>}
            <button type="button" className="text-btn" disabled={busy} onClick={onApproveAll}>{t.approveAll}</button>
          </div>
        </div>
      </section>
    </main>
  );
}
