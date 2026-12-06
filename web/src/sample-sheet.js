// Shared grease-pencil mark paths matching web/src/Review.jsx and web/src/ContactSheet.jsx.
export const RING_PATH = "M18 52C12 24 34 9 56 8c28-1 37 20 33 45-4 26-25 37-48 35C19 86 9 66 17 42";
export const CROSS_PATH = "M14 16L87 85M86 14L15 87";

export const SAMPLE_BURST = 14;

/**
 * Six static sample frames shown on the signed-out screen so visitors can see
 * how PhotoCull marks a burst before signing in.
 */
export const SAMPLE_FRAMES = Object.freeze([
  Object.freeze({ id: "14-01", number: "14-01", src: "/sample/f1.jpg", status: "keep" }),
  Object.freeze({ id: "14-02", number: "14-02", src: "/sample/f2.jpg", status: "keep" }),
  Object.freeze({ id: "14-03", number: "14-03", src: "/sample/f3.jpg", status: "reject" }),
  Object.freeze({ id: "14-04", number: "14-04", src: "/sample/f4.jpg", status: "unmarked" }),
  Object.freeze({ id: "14-05", number: "14-05", src: "/sample/f5.jpg", status: "reject" }),
  Object.freeze({ id: "14-06", number: "14-06", src: "/sample/f6.jpg", status: "reject" }),
]);
