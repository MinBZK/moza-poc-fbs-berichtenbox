import { afterEach, vi } from "vitest";
import { ruimOp } from "./scherm";

Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });

afterEach(async () => {
  await ruimOp();
  vi.useRealTimers();
  sessionStorage.clear();
});

// Wat het designsysteem gebruikt en jsdom niet kent. Leeg volstaat: er is hier geen opmaak om te meten en
// geen formulier om te versturen.
Object.assign(globalThis, {
  ResizeObserver: class {
    observe() {}
    unobserve() {}
    disconnect() {}
  },
  scrollTo() {},
  // Altijd "nee": de brede weergave.
  matchMedia: (media: string) => Object.assign(new EventTarget(), { media, matches: false }),
});
Object.assign(ElementInternals.prototype, { setFormValue() {}, setValidity() {} });
