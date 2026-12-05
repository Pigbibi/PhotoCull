import React from "react";

// Contact-sheet geometry shared by the empty, error and history states.
const FRAME_X = [15, 69, 123, 177];
const FRAME_Y = 36;
const FRAME_W = 48;
const FRAME_H = 40;
const HOLES_X = [13, 33, 53, 73, 93, 113, 133, 153, 173, 193, 213];

function Sprockets({ xs, top, bottom, width = 8, height = 5 }) {
  return (
    <g className="art-holes">
      {xs.map((x) => (
        <React.Fragment key={x}>
          <rect x={x} y={top} width={width} height={height} rx={1} />
          <rect x={x} y={bottom} width={width} height={height} rx={1} />
        </React.Fragment>
      ))}
    </g>
  );
}

function Strip({ children }) {
  return (
    <g>
      <rect className="art-strip" x={6} y={24} width={228} height={64} rx={5} />
      <Sprockets xs={HOLES_X} top={27} bottom={80} />
      {children}
    </g>
  );
}

function Frame({ x, y = FRAME_Y, width = FRAME_W, height = FRAME_H, className = "" }) {
  return (
    <rect
      className={`art-frame${className ? ` ${className}` : ""}`}
      x={x}
      y={y}
      width={width}
      height={height}
      rx={2}
    />
  );
}

/**
 * Small contact-sheet illustrations for the non-review screens.
 * Decorative only: every screen keeps its real text as the accessible content.
 */
export default function StateArt({ kind }) {
  let art = null;

  if (kind === "done") {
    art = (
      <Strip>
        {FRAME_X.map((x, index) => (
          <g key={x}>
            <Frame x={x} />
            <ellipse
              className="wax-ring"
              cx={x + FRAME_W / 2}
              cy={56}
              rx={25}
              ry={23.5}
              transform={`rotate(${index % 2 === 0 ? -3 : 3} ${x + FRAME_W / 2} 56)`}
            />
          </g>
        ))}
      </Strip>
    );
  } else if (kind === "empty-history") {
    art = (
      <Strip>
        {FRAME_X.map((x) => (
          <Frame key={x} x={x} className="art-frame-blank" />
        ))}
      </Strip>
    );
  } else if (kind === "error") {
    // The third frame is split by a jagged tear; the strip base shows through.
    art = (
      <Strip>
        {FRAME_X.slice(0, 2).map((x) => (
          <Frame key={x} x={x} />
        ))}
        <path className="art-torn-frame" d="M123 36h21l3 13-4 10 3 17h-23z" />
        <path className="art-torn-frame" d="M149 36h22v40h-20l-3-17 4-10z" />
        <path className="art-tear" d="M144 36l3 13-4 10 3 17" />
        <path className="art-tear" d="M149 36l3 13-4 10 3 17" />
        <Frame x={FRAME_X[3]} />
      </Strip>
    );
  } else if (kind === "not-found") {
    art = (
      <g>
        <rect className="art-strip" x={52} y={22} width={136} height={68} rx={5} />
        <Sprockets xs={[60, 84, 108, 132, 156, 180]} top={26} bottom={82} />
        <rect className="art-frame" x={78} y={34} width={84} height={44} rx={3} />
        <path className="art-cross" d="M88 43l64 26M152 43L88 69" />
      </g>
    );
  } else if (kind === "signed-out") {
    art = (
      <g>
        <rect className="art-lid" x={40} y={20} width={72} height={14} rx={7} />
        <rect className="art-canister" x={44} y={32} width={64} height={56} rx={10} />
        <circle className="art-spool" cx={76} cy={60} r={14} />
        <circle className="art-hub" cx={76} cy={60} r={4} />
        <rect className="art-slot" x={104} y={45} width={8} height={26} rx={3} />
        <rect className="art-strip" x={108} y={42} width={124} height={32} rx={3} />
        <Sprockets xs={[114, 134, 154, 174, 194, 214]} top={45} bottom={67} width={7} height={4} />
        <Frame x={120} y={50} width={44} height={16} />
        <Frame x={170} y={50} width={44} height={16} />
      </g>
    );
  }

  if (!art) return null;

  return (
    <svg
      className="state-art"
      viewBox="0 0 240 104"
      aria-hidden="true"
      focusable="false"
      role="presentation"
    >
      {art}
    </svg>
  );
}

export { StateArt };
