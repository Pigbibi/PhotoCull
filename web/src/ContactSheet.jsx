import React from "react";
import { previewUrl } from "./api.js";
import { buildRunSummary, frameNumber } from "./run-summary.js";

const RING = "M18 52C12 24 34 9 56 8c28-1 37 20 33 45-4 26-25 37-48 35C19 86 9 66 17 42";
const STRIKE = "M14 86L86 14";

/** Kept frames get a wax ring; rejected frames get one light grease-pencil strike. */
function Mark({ keep }) {
  return (
    <svg className={`sheet-mark ${keep ? "sheet-mark-keep" : "sheet-mark-drop"}`} viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true" focusable="false">
      <path d={keep ? RING : STRIKE} vectorEffect="non-scaling-stroke" />
    </svg>
  );
}

/**
 * One finished set as a photographic contact strip: a totals line, then every
 * frame with its number. Decorative marks sit over real, labelled photos.
 */
export default function ContactSheet({ t, clusters }) {
  const { kept, rejected, frames } = buildRunSummary(clusters);
  if (frames.length === 0) return null;

  return (
    <div className="sheet">
      <p className="sheet-totals">
        <span className="sheet-total"><strong>{kept}</strong> {t.summaryKept}</span>
        <span className="sheet-total"><strong>{rejected}</strong> {t.summaryRejected}</span>
      </p>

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
    </div>
  );
}
