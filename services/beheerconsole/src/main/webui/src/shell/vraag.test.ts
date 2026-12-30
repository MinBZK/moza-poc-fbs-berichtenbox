import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa } from "../test/scherm";
import { GeenAntwoord, HERLADEN, NietBereikbaar, SessieVerlopen, vraag } from "./vraag";

const NU = Date.parse("2026-06-01T12:00:00Z");
const reload = vi.fn();

// Zo ziet fetch een redirect naar de inlogpagina met `redirect: "manual"`; zelf te maken is hij niet.
const naarInloggen = () => Object.defineProperty(new Response(), "type", { value: "opaqueredirect" });

beforeEach(() => {
  vi.useFakeTimers({ now: NU });
  reload.mockReset();
  vi.stubGlobal("location", { reload });
});

test("een gewoon antwoord komt ongewijzigd terug, ook bij een foutstatus", async () => {
  const antwoord = new Response("{}", { status: 502 });
  const api = bootsApiNa(() => antwoord);

  await expect(vraag("api/v1/ik")).resolves.toBe(antwoord);

  expect(api).toHaveBeenCalledWith("/api/v1/ik", expect.objectContaining({ cache: "no-store", redirect: "manual", signal: expect.any(AbortSignal) }));
  expect(reload).not.toHaveBeenCalled();
});

test.each([
  ["nog nooit", undefined],
  ["een minuut geleden", NU - 60_000],
])("is de sessie verlopen en herlaadde de pagina %s, dan laadt hij opnieuw", async (_, vorige) => {
  if (vorige) sessionStorage.setItem(HERLADEN, String(vorige));

  bootsApiNa(naarInloggen);
  const klaar = vi.fn();
  vraag("api/v1/ik").then(klaar, klaar);
  await vi.advanceTimersByTimeAsync(0);

  expect(reload).toHaveBeenCalledTimes(1);
  expect(sessionStorage.getItem(HERLADEN)).toBe(String(NU));
  expect(klaar).not.toHaveBeenCalled();
});

test("hielp herladen net niet, dan volgt een melding in plaats van een lus", async () => {
  sessionStorage.setItem(HERLADEN, String(NU - 59_999));
  bootsApiNa(naarInloggen);

  await expect(vraag("api/v1/ik")).rejects.toThrow(SessieVerlopen);
  expect(reload).not.toHaveBeenCalled();
});

test.each([
  [new TypeError("Failed to fetch"), NietBereikbaar],
  [new DOMException("signal timed out", "TimeoutError"), GeenAntwoord],
])("faalt het verzoek met %s, dan staat er een Nederlandse melding", async (oorzaak, verwacht) => {
  bootsApiNa(() => Promise.reject(oorzaak));

  await expect(vraag("api/v1/ik")).rejects.toThrow(verwacht);
});
