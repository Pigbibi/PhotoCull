# Design

Purpose: the owner reviews one burst set at a time, keeps the good photos, and confirms the set.

Idea: a contact sheet on a neutral light table. A wax-yellow ring marks a keeper and a white cross marks a reject, the way editors mark prints—without tinted surroundings biasing photo color judgement.

## Semantic Tokens

Defined at the top of `web/src/styles.css` using `color-scheme: light dark` and native `light-dark()` with `html[data-theme="light" | "dark"]` overrides:

- Neutral Surround & Surface: `--table` (`#e6e6e6` / `#1d1d1d`), `--sheet` (`#f7f7f7` / `#2a2a2a`)
- Film: `--film` (`#0c0c0c`) and `--film-no` (`#d9a441`) are the same in both themes; contact sheets on the sign-in and history screens are black photographic paper with amber edge numbers
- Ink & Rule: `--ink` (`#1b1b1b` / `#f0f0f0`), `--ink-2` (`#555555` / `#b3b3b3`), `--rule` (`#c9c9c9` / `#444444`)
- Editorial Marks & Status: `--wax` (`#f5b301`, keeper ring), `--ok`, `--warn`, `--bad`

## Typography & Layout

- System CJK/Latin sans stack with `font-variant-numeric: tabular-nums` for set counters, AI scores, technical EXIF metadata, and freed-storage estimates.
- Desktop (`>= 821px`): full-viewport (`100dvh`) split between uncropped main photo + contact strip on the left and a sidebar on the right. The sidebar reads top to bottom as evidence then decision: AI reason, detail crops, Keep/Reject, confirm. Bulk confirm sits below a rule, apart from the per-set controls. On short windows the crops move below the decision and the confirm block sticks to the bottom edge.
- The strip shrinks its frames so a normal burst fits without scrolling; longer bursts scroll.
- History shows each set as one contact strip with a one-line result per destination; per-photo status is behind a disclosure.
- Mobile (`<= 820px`): main photo and strip first, decision details below, Keep/Reject + Confirm fixed to the bottom edge with `env(safe-area-inset-bottom)` clearance.

## Interactive & Accessibility Contract

- Keyboard shortcuts (`←`/`→` navigate frames, `K` keep, `X` reject, `?` shortcut popover) with input/details guards; visible 3px `:focus-visible` ring and `.skip-link` to `#main`.
- Native `<dialog>` confirmation for bulk AI approval (`approveAll`)—no blocking `window.confirm()`; pointer drag-pan on comparison loupe crops.
- Ring and cross differ in shape as well as color, each frame carries an accessible label, and confirming a set is blocked until every preview image loads.
- Browser baseline: Baseline 2024+ (`light-dark()`, `100dvh`, native `<dialog>`, Popover API).

## Do / Don't

- Keep the CSS lean and focused (single light-table mental model).
- Do not introduce tinted backgrounds, decorative card grids, or summary dashboards that compete with the full-size photo.
