import { expect, test } from "vitest";
import { tijdstipInNederland } from "./datum";

test.each([
  ["winter", "2026-12-24", "09:30", "2026-12-24T08:30:00.000Z"],
  ["zomer", "2026-07-01", "00:00", "2026-06-30T22:00:00.000Z"],
  ["net voor de zomertijd", "2026-03-29", "01:59", "2026-03-29T00:59:00.000Z"],
  ["net na de zomertijd", "2026-03-29", "03:00", "2026-03-29T01:00:00.000Z"],
  ["net voor de wintertijd", "2026-10-25", "01:59", "2026-10-24T23:59:00.000Z"],
  ["dubbel uur", "2026-10-25", "02:30", "2026-10-25T01:30:00.000Z"],
  ["net na de wintertijd", "2026-10-25", "03:00", "2026-10-25T02:00:00.000Z"],
  ["overgeslagen", "2026-03-29", "02:30", "2026-03-29T01:30:00.000Z"],
])("%s: een Nederlandse tijd wordt het juiste tijdstip", (_, dag, tijd, verwacht) => {
  expect(tijdstipInNederland(dag, tijd)).toBe(verwacht);
});
