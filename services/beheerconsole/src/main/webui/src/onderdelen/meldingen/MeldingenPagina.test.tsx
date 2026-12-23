import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, klik, ruimOp, tekst, toon, wacht } from "../../test/scherm";
import { MeldingenPagina } from "./MeldingenPagina";

const NU = new Date("2026-06-01T12:00:00Z");
const HALVE_MINUUT = 30_000;

const melding = (id: string, status = "ACTIEF") => ({
  id,
  naam: "MagazijnTraag",
  status,
  ernst: "warning",
  samenvatting: `Melding ${id}`,
  labels: { omgeving: "test" },
  begonnenOp: "2026-06-01T11:00:00Z",
  laatstOntvangenOp: "2026-06-01T11:59:00Z",
});

const overzicht = (meldingen: object[], laatsteHartslag: string | undefined = "2026-06-01T11:59:30Z") => ({
  meldingen,
  volledigVanaf: "2026-06-01T10:00:00Z",
  laatsteHartslag,
});

const verversknop = (scherm: Element) => scherm.querySelector("nldd-button");

beforeEach(() => {
  vi.useFakeTimers({ now: NU });
});

test.each([
  [[], "Er lopen geen meldingen"],
  [[melding("a", "OPGELOST")], "Er lopen geen meldingen"],
  [[melding("a")], "Er loopt een melding"],
  [[melding("a"), melding("b"), melding("c", "OPGELOST")], "Er lopen 2 meldingen"],
])("meldingen %#: %s", async (meldingen, verwacht) => {
  bootsApiNa(() => json(overzicht(meldingen)));

  const scherm = await toon(<MeldingenPagina />);

  expect(tekst(scherm)).toContain(verwacht);
  expect(scherm.querySelectorAll("nldd-text-cell[row-header]")).toHaveLength(meldingen.length);
});

test("zwijgt de monitoring, dan staat er niet dat er geen meldingen lopen", async () => {
  bootsApiNa(() => json(overzicht([], "2026-06-01T11:49:00Z")));

  const scherm = await toon(<MeldingenPagina />);

  expect(tekst(scherm)).toContain("De monitoring zwijgt sinds 13:49");
  expect(tekst(scherm)).not.toContain("Er lopen geen meldingen");
});

test("pauzeren houdt de lijst stil, hervatten haalt meteen een verse stand", async () => {
  let meldingen = [melding("a")];
  const api = bootsApiNa(() => json(overzicht(meldingen)));
  const scherm = await toon(<MeldingenPagina />);
  await wacht(HALVE_MINUUT);
  expect(api).toHaveBeenCalledTimes(2);

  await klik(verversknop(scherm));
  meldingen = [melding("a"), melding("b")];
  await wacht(10 * HALVE_MINUUT);
  expect(api).toHaveBeenCalledTimes(2);
  expect(tekst(scherm)).toContain("Het verversen staat stil. Dit is de stand van 14:00.");
  expect(tekst(scherm)).toContain("Er loopt een melding");

  await klik(verversknop(scherm));
  await wacht(0);
  expect(tekst(scherm)).toContain("Er lopen 2 meldingen");
  expect(tekst(scherm)).toContain("Dit scherm ververst elke halve minuut.");
});

test("een gesloten scherm haalt niets meer op", async () => {
  const api = bootsApiNa(() => json(overzicht([])));
  await toon(<MeldingenPagina />);

  await ruimOp();
  await vi.advanceTimersByTimeAsync(10 * HALVE_MINUUT);

  expect(api).toHaveBeenCalledTimes(1);
});
