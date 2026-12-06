import React from "react";
import { CROSS_PATH, RING_PATH, SAMPLE_FRAMES } from "./sample-sheet.js";

function SampleMark({ status }) {
  if (status === "keep") {
    return (
      <svg
        className="mark mark-keep sample-mark-keep"
        viewBox="0 0 100 100"
        preserveAspectRatio="none"
        aria-hidden="true"
        focusable="false"
      >
        <path d={RING_PATH} vectorEffect="non-scaling-stroke" />
      </svg>
    );
  }
  if (status === "reject") {
    return (
      <svg
        className="mark sample-mark-reject"
        viewBox="0 0 100 100"
        preserveAspectRatio="none"
        aria-hidden="true"
        focusable="false"
      >
        <path d={CROSS_PATH} vectorEffect="non-scaling-stroke" />
      </svg>
    );
  }
  return null;
}

/**
 * Non-interactive sample contact sheet shown beside the sign-in button.
 * Individual sample images are decorative; the sheet exposes one descriptive label.
 */
export default function SampleSheet({ t }) {
  return (
    <section className="sample-sheet" aria-label={t.sampleSheetAria}>
      <div className="sample-head">
        <span>{t.sampleSheetTitle}</span>
        <span>{t.sampleSheetCount}</span>
      </div>

      <ol className="sample-frames">
        {SAMPLE_FRAMES.map((frame) => (
          <li key={frame.id}>
            <figure className={`sheet-frame sample-frame is-${frame.status}`}>
              <div className="sample-frame-media">
                <div className="sheet-img sample-img">
                  <img
                    src={frame.src}
                    alt=""
                    aria-hidden="true"
                    decoding="async"
                    width="600"
                    height="400"
                  />
                </div>
                <SampleMark status={frame.status} />
              </div>
              <figcaption className="sample-no">{frame.number}</figcaption>
            </figure>
          </li>
        ))}
      </ol>

      <ul className="sample-legend">
        <li>
          <svg className="sample-swatch sample-swatch-keep" viewBox="0 0 100 100" aria-hidden="true" focusable="false">
            <path d={RING_PATH} vectorEffect="non-scaling-stroke" />
          </svg>
          <span>{t.keep}</span>
        </li>
        <li>
          <svg className="sample-swatch sample-swatch-reject" viewBox="0 0 100 100" aria-hidden="true" focusable="false">
            <path d={CROSS_PATH} vectorEffect="non-scaling-stroke" />
          </svg>
          <span>{t.trash}</span>
        </li>
        <li>{t.sampleUnmarked}</li>
      </ul>

      <p className="sample-credit">{t.sampleCredit}</p>
    </section>
  );
}
