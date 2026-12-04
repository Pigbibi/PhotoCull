# Design

Purpose: the owner reviews one burst set at a time, keeps the good photos and confirms the set.

Idea: a contact sheet on a light table. A wax ring marks a keeper, a cross marks a reject, the way editors mark prints.

Requirements: Chinese and English, light and dark, `public/favicon.svg`. Neutral grey surroundings, so the page does not tint photo judgement.

Tokens: the custom properties at the top of `web/src/styles.css`.

Layout: a large uncropped photo with the marked strip below, the decision panel beside it. On phones the panel follows the photo and the main actions stay at the bottom edge.

Status: the ring and cross differ in shape as well as color, and each frame has an accessible label. A set cannot be confirmed until every preview has loaded.

Avoid: a card grid with statistics, because comparing a burst needs one large photo; tinted backgrounds.
