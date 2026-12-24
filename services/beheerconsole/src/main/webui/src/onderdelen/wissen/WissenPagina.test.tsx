import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, tekst, toon, uitgesteld, wacht } from "../../test/scherm";
import { WissenPagina } from "./WissenPagina";

const HALVE_MINUUT = 30_000;

const loopt = {
  ingericht: true,
  omgeving: "test",
  stand: "LOOPT",
  laatsteRondeOp: "2026-06-01T01:00:04Z",
  laatsteGeslaagdeRondeOp: "2026-06-01T01:00:04Z",
  aantalWachtend: 0,
  achterstandSeconden: 0,
  aantalGewist: 1280,
  fouten: [] as object[],
};

const toonMet = (extra: object = {}) => {
  bootsApiNa(() => json({ ...loopt, ...extra }));

  return toon(<WissenPagina />);
};
const banners = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-banner")].map((b) => [b.variant, b.text, b.getAttribute("supporting-text")]);
const rijen = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-table-row:not([slot])")].map((rij) => {
    const [vraag, antwoord] = rij.querySelectorAll("nldd-text-cell");

    return [vraag.getAttribute("text"), antwoord.getAttribute("text"), antwoord.getAttribute("supporting-text")];
  });

beforeEach(() => {
  vi.useFakeTimers({ now: new Date("2026-06-01T12:00:00Z") });
});

test("een gezond magazijn toont een groene stand en zijn cijfers", async () => {
  const scherm = await toonMet({ dashboardUrl: "https://grafana.example/d/x" });

  expect(banners(scherm)).toEqual([["success", "Het wissen loopt", null]]);
  expect(rijen(scherm)).toEqual([
    ["Laatste ronde", "1 jun 2026, 03:00", null],
    ["Laatste ronde zonder fouten", "1 jun 2026, 03:00", null],
    ["Definitief gewist", "1.280 berichten", "In de laatste zeven dagen, bij benadering"],
    ["Wacht nog op wissen", "0 berichten", null],
    ["Fouten in het laatste etmaal", "Geen", null],
  ]);
  expect(tekst(scherm)).toContain("Gemeten in de omgeving test.");
  expect(scherm.querySelector("nldd-link")?.getAttribute("href")).toBe("https://grafana.example/d/x");
});

test("fouten en wachtende berichten staan er met uitleg, ook een soort die dit scherm niet kent", async () => {
  const scherm = await toonMet({
    stand: "FOUTEN",
    laatsteGeslaagdeRondeOp: undefined,
    aantalWachtend: 1,
    achterstandSeconden: 90_000,
    aantalGewist: 1,
    fouten: [
      { soort: "logboek", aantal: 1 },
      { soort: "nieuw", aantal: 3 },
      { soort: "ronde", aantal: 1 },
      { soort: "wissen", aantal: 2 },
    ],
  });

  expect(banners(scherm)).toEqual([["warning", "Bij het wissen ging iets mis", expect.stringContaining("hard-delete")]]);
  expect(rijen(scherm).slice(1)).toEqual([
    ["Laatste ronde zonder fouten", "Niet in de laatste zeven dagen", null],
    ["Definitief gewist", "1 bericht", expect.anything()],
    ["Wacht nog op wissen", "1 bericht", "Het oudste had 25 uur eerder gewist moeten zijn"],
    [
      "Fouten in het laatste etmaal",
      "1 × gewist, maar niet vastgelegd in het logboek, 3 × nieuw, 1 × ronde afgebroken, 2 × bericht niet te wissen",
      null,
    ],
  ]);
});

test("wat er wacht is na een herstart nog niet geteld, en dat is geen 0", async () => {
  const scherm = await toonMet({ aantalWachtend: undefined, achterstandSeconden: undefined });

  expect(banners(scherm)).toEqual([["success", "Het wissen loopt", null]]);
  expect(rijen(scherm)[3]).toEqual(["Wacht nog op wissen", "Nog niet geteld", expect.stringContaining("bij een ronde")]);
});

test.each([
  [3599, "minder dan een uur"],
  [3600, "1 uur"],
  [2 * 86_400 - 1, "47 uur"],
  [2 * 86_400, "2 dagen"],
  [10 * 86_400, "10 dagen"],
])("een achterstand van %i seconden leest als %s", async (achterstandSeconden, duur) => {
  const scherm = await toonMet({ stand: "STAAT_STIL", aantalWachtend: 4, achterstandSeconden });

  expect(rijen(scherm)[3]).toEqual(["Wacht nog op wissen", "4 berichten", `Het oudste had ${duur} eerder gewist moeten zijn`]);
});

test.each([
  ["STAAT_STIL", "critical", "Het wissen staat stil"],
  ["NOG_GEEN_RONDE", "neutral", "Er is nog geen ronde geweest"],
])("de stand %s heeft een eigen melding, met de cijfers eronder", async (stand, variant, tekst) => {
  const scherm = await toonMet({ stand });

  expect(banners(scherm)).toEqual([[variant, tekst, expect.any(String)]]);
  expect(rijen(scherm)).toHaveLength(5);
});

test.each([
  [{ ingericht: false }, "neutral", "Het wissen is hier niet te zien", "BEHEERPORTAAL_PROMETHEUS_URL"],
  [{ ingericht: true, stand: "GEEN_MEETGEGEVENS" }, "warning", "Er zijn geen meetgegevens van je magazijn", "omgeving test"],
])("zonder cijfers is er geen tabel: %o", async (antwoord, variant, text, toelichting) => {
  bootsApiNa(() => json({ omgeving: "test", ...antwoord }));

  const scherm = await toon(<WissenPagina />);

  expect(banners(scherm)).toEqual([[variant, text, expect.stringContaining(toelichting)]]);
  expect(scherm.querySelector("nldd-table")).toBeNull();
});

test("na een fout blijft de laatste stand staan, met zijn tijd", async () => {
  let stuk = false;

  bootsApiNa(() => (stuk ? json({}, 500) : json(loopt)));

  const scherm = await toon(<WissenPagina />);

  await wacht(2 * HALVE_MINUUT);
  stuk = true;
  await wacht(4 * HALVE_MINUUT);

  expect(banners(scherm)).toEqual([
    ["critical", "De gegevens over het wissen zijn niet opgehaald", expect.stringContaining("Hieronder de stand van 1 jun 2026, 14:01.")],
  ]);
  expect(rijen(scherm)).toHaveLength(5);
});

test("was er geen stand met cijfers, dan verwijst de fout er ook niet naar", async () => {
  let stuk = false;

  bootsApiNa(() => (stuk ? json({}, 500) : json({ ingericht: true, omgeving: "test", stand: "GEEN_MEETGEGEVENS" })));

  const scherm = await toon(<WissenPagina />);

  stuk = true;
  await wacht(HALVE_MINUUT);

  expect(banners(scherm)).toEqual([[expect.anything(), expect.anything(), "het portaal kon de gegevens over het wissen niet ophalen (500)"]]);
});

test.each([
  ["antwoord", () => json({ ...loopt, stand: "STAAT_STIL" })],
  ["een fout", () => json({}, 500)],
])("een ouder verzoek dat later klaar is, wijzigt niets: %s", async (_, laat) => {
  const traag = uitgesteld();
  let eerste = true;

  bootsApiNa(() => {
    if (!eerste) return json(loopt);

    eerste = false;

    return traag.belofte;
  });

  const scherm = await toon(<WissenPagina />);

  expect(tekst(scherm)).toContain("De gegevens over het wissen worden opgehaald.");

  await wacht(HALVE_MINUUT);
  traag.geef(laat());
  await wacht(0);

  expect(banners(scherm)).toEqual([["success", "Het wissen loopt", null]]);
});
