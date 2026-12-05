import React from "react";
import { previewUrl } from "./api.js";
import { buildRunSummary, frameNumber } from "./run-summary.js";

const RING = "M18 52C12 24 34 9 56 8c28-1 37 20 33 45-4 26-25 37-48 35C19 86 9 66 17 42";
const STRIKE = "M14 86L86 14";

/** The stacked-burst mark from the favicon, drawn in the page's own ink and wax. */
function BurstIcon() {
  return (
    <svg className="sheet-burst" viewBox="0 0 64 64" aria-hidden="true" focusable="false">
      <g fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinejoin="round" opacity="0.55">
        <rect x="9" y="12" width="34" height="26" rx="2" />
        <rect x="13" y="16" width="34" height="26" rx="2" />
      </g>
      <rect x="17" y="21" width="36" height="28" rx="2" fill="var(--wax)" />
      <path d="M25 35l6 6 12-13" fill="none" stroke="var(--wax-ink)" strokeWidth="4.5" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Kept frames get a wax ring; rejected frames get one light grease-pencil strike. */
function Mark({ keep }) {
  return (
    <svg className={`sheet-mark ${keep ? "sheet-mark-keep" : "sheet-mark-drop"}`} viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true" focusable="false">
      <path d={keep ? RING : STRIKE} vectorEffect="non-scaling-stroke" />
    </svg>
  );
}

/**
 * A finished run as a photographic contact sheet: one totals line, then every
 * frame with its number. Decorative marks sit over real, labelled photos.
 */
export default function ContactSheet({ t, clusters }) {
  const { kept, rejected, groups, frames } = buildRunSummary(clusters);
  if (frames.length === 0) return null;

  return (
    <section className="sheet" aria-labelledby="run-summary-title">
      <header className="sheet-head">
        <BurstIcon />
        <div className="sheet-heading">
          <h2 id="run-summary-title">{t.runSummary}</h2>
          <p className="sheet-totals">
            <span className="sheet-total"><strong>{kept}</strong> {t.summaryKept}</span>
            <span className="sheet-sep" aria-hidden="true">·</span>
            <span className="sheet-total"><strong>{rejected}</strong> {t.summaryRejected}</span>
            <span className="sheet-sep" aria-hidden="true">·</span>
            <span className="sheet-total"><strong>{groups}</strong> {t.summaryGroups}</span>
          </p>
        </div>
      </header>

      <ol className="sheet-grid">
        {frames.map((frame) => (
          <li key={frame.key}>
            <figure className={`sheet-frame ${frame.keep === null ? "is-pending" : frame.keep ? "is-keep" : "is-drop"}`}>
              <div className="sheet-img" data-missing={frame.previewKey ? undefined : "true"}>
                {frame.previewKey && (
                  <img
                    src={previewUrl(frame.previewKey)}
                    alt={t.fmtFrameAlt(frame.frameNumber, frame.filename, frame.keep, frame.score)}
                    decoding="async"
                    onError={(e) => {
                      e.currentTarget.parentElement.dataset.missing = "true";
                      e.currentTarget.classList.add("is-gone");
                    }}
                  />
                )}
                <Mark keep={frame.keep} />
              </div>
              <figcaption>
                <span className="sheet-no">{frameNumber(frame.frameNumber)}</span>
                <span className="sheet-score">{frame.score}</span>
              </figcaption>
            </figure>
          </li>
        ))}
      </ol>
    </section>
  );
}
