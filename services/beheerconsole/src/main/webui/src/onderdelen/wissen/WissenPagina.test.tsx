import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, klikIn, tekst, toon, uitgesteld, wacht } from "../../test/scherm";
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

test("lukt het eerste verzoek niet, dan staat er een fout en geen tabel", async () => {
  bootsApiNa(() => json({}, 500));

  const scherm = await toon(<WissenPagina />);

  expect(banners(scherm)).toEqual([
    ["critical", "De gegevens over het wissen zijn niet opgehaald", "het portaal kon de gegevens over het wissen niet ophalen (500)"],
  ]);
  expect(scherm.querySelector("nldd-table")).toBeNull();
  expect(tekst(scherm)).not.toContain("worden opgehaald");
  expect(tekst(scherm)).not.toContain("zijn opgehaald.");
});

test("in de pauze staat er van wanneer de stand is, en na een fout hoe het verder kan", async () => {
  const pauzeer = (scherm: Element) => klikIn(scherm.querySelector("nldd-button"), "button");
  const goed = await toonMet();

  await pauzeer(goed);

  expect(tekst(goed)).toContain("Je ziet de stand van 1 jun 2026, 14:00;");
  expect(tekst(goed)).toContain("zijn opgehaald.");

  bootsApiNa(() => json({}, 500));

  const stuk = await toon(<WissenPagina />);

  await pauzeer(stuk);

  expect(tekst(stuk)).toContain("Hervat het verversen om het opnieuw te proberen.");
});

test("de laatste ronde en de laatste zonder fouten staan elk op hun eigen rij", async () => {
  const scherm = await toonMet({ stand: "FOUTEN", laatsteGeslaagdeRondeOp: "2026-05-30T01:00:04Z" });

  expect(rijen(scherm).slice(0, 2)).toEqual([
    ["Laatste ronde", "1 jun 2026, 03:00", null],
    ["Laatste ronde zonder fouten", "30 mei 2026, 03:00", null],
  ]);
  expect(scherm.querySelector("nldd-link")).toBeNull();
});

test("een gezond magazijn toont een groene stand en zijn cijfers", async () => {
  const scherm = await toonMet({ dashboardUrl: "https://grafana.example/d/x" });

  expect(banners(scherm)).toEqual([["success", "Het wissen loopt", null]]);
  expect(rijen(scherm)).toEqual([
    ["Laatste ronde", "1 jun 2026, 03:00", null],
    ["Laatste ronde zonder fouten", "1 jun 2026, 03:00", null],
    ["Definitief gewist", "1.280 berichten", "In de laatste zeven dagen, bij benadering"],
    ["Wacht nog op wissen", "0 berichten", "Geteld na de laatste ronde of bij de laatste start"],
    ["Fouten in het laatste etmaal", "Geen gemeten", null],
  ]);
  expect(tekst(scherm)).toContain("Gemeten in de omgeving test.");
  expect(scherm.querySelector("nldd-link")?.getAttribute("href")).toBe("https://grafana.example/d/x");
  expect(scherm.querySelector("nldd-link")?.rel).toBe("noopener noreferrer");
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
    ["Wacht nog op wissen", "1 bericht", "Het oudste had 25 uur eerder gewist moeten zijn. Geteld na de laatste ronde of bij de laatste start"],
    [
      "Fouten in het laatste etmaal",
      "1 × bericht gewist zonder registratie in het logboek; 3 × andere fout (nieuw); 1 × ronde voortijdig gestopt; 2 × bericht niet gewist, of dat is onbekend",
      null,
    ],
  ]);
});

test("elke soort fout krijgt zijn eigen gevolg", async () => {
  const toelichting = async (...soorten: string[]) =>
    banners(await toonMet({ stand: "FOUTEN", fouten: soorten.map((soort) => ({ soort, aantal: 1 })) }))[0][2] as string;

  expect(await toelichting("wissen")).toMatch(/^Een bericht dat niet gewist is.*beurt\. Staat er LDV_WISSEN_ONTBREEKT.*logboek\. Laat.*LDV_WISSEN_ONTBREEKT\.$/);
  expect(await toelichting("logboek")).toMatch(/^Van een gewist bericht.*niet vanzelf\. Laat/);
  expect(await toelichting("logboek", "ronde")).toMatch(/^Van een gewist bericht.*Een ronde stopte.*Laat/);
  expect(await toelichting()).toMatch(/^De laatste ronde had fouten; in het laatste etmaal zijn er geen gemeten\. Laat/);
  expect(await toelichting("nieuw")).toMatch(/^Laat/);
});

test.each(["LOOPT_ACHTER", "STAAT_STIL"])("ook bij de stand %s staat wat een fout betekent", async (stand) => {
  const [[, , metFout]] = banners(await toonMet({ stand, fouten: [{ soort: "logboek", aantal: 1 }] }));
  const [[, , zonderFout]] = banners(await toonMet({ stand }));

  expect(metFout).toMatch(/langer bewaard.*registratie in het logboek; die komt niet vanzelf\. Laat/);
  expect(zonderFout).toMatch(/langer bewaard blijven dan de bewaartermijn\. Laat/);
});

test("een cijfer dat ontbreekt leest niet als 0 of Geen", async () => {
  const scherm = await toonMet({ aantalWachtend: undefined, achterstandSeconden: undefined, aantalGewist: undefined, fouten: undefined });

  expect(rijen(scherm).slice(2).map(([, antwoord]) => antwoord)).toEqual(["Niet bekend", "Niet bekend", "Niet bekend"]);
});

test.each(["NIEUW", undefined])("stand %s kent dit scherm niet, en breekt het niet", async (stand) => {
  expect(banners(await toonMet({ stand }))).toEqual([["warning", expect.stringContaining("kent de stand"), expect.any(String)]]);
});

test("een ernstiger stand is een nieuwe banner, zodat een schermlezer hem meldt", async () => {
  let stand = "LOOPT";

  bootsApiNa(() => json({ ...loopt, stand }));

  const scherm = await toon(<WissenPagina />);
  const eerst = scherm.querySelector("nldd-banner");

  stand = "STAAT_STIL";
  await wacht(HALVE_MINUUT);

  expect(banners(scherm)).toEqual([["critical", "Het wissen staat stil", expect.stringContaining("niet gestart")]]);
  expect(scherm.querySelector("nldd-banner")).not.toBe(eerst);
});

test.each([
  [3599, "minder dan een uur"],
  [3600, "1 uur"],
  [2 * 86_400 - 1, "47 uur"],
  [2 * 86_400, "2 dagen"],
  [10 * 86_400, "10 dagen"],
])("een achterstand van %i seconden leest als %s", async (achterstandSeconden, duur) => {
  const scherm = await toonMet({ stand: "STAAT_STIL", aantalWachtend: 4, achterstandSeconden });

  expect(rijen(scherm)[3]).toEqual(["Wacht nog op wissen", "4 berichten", expect.stringContaining(`Het oudste had ${duur} eerder gewist moeten zijn. `)]);
});

test.each([
  ["STAAT_STIL", "critical", "Het wissen staat stil"],
  ["LOOPT_ACHTER", "critical", "Het wissen loopt meer dan twee dagen achter"],
  ["NOG_GEEN_RONDE", "neutral", "Er is nog geen ronde gemeten"],
])("de stand %s heeft een eigen melding, met de cijfers eronder", async (stand, variant, tekst) => {
  const scherm = await toonMet({ stand });

  expect(banners(scherm)).toEqual([[variant, tekst, expect.any(String)]]);
  expect(rijen(scherm)).toHaveLength(5);
});

test("zonder ronde zegt de tabel bij een nieuw magazijn iets anders dan bij een stilstand", async () => {
  const laatste = async (stand: string) =>
    rijen(await toonMet({ stand, laatsteRondeOp: undefined, laatsteGeslaagdeRondeOp: undefined }))[0][1];

  expect(await laatste("NOG_GEEN_RONDE")).toBe("Nog niet gemeten");
  expect(await laatste("STAAT_STIL")).toBe("Niet in de laatste zeven dagen");
});

test.each([
  [{ ingericht: false }, "neutral", "Het wissen is hier niet te zien", "BEHEERPORTAAL_PROMETHEUS_URL"],
  [{ ingericht: true, stand: "GEEN_MEETGEGEVENS" }, "warning", "Er zijn geen meetgegevens van je magazijn", "omgeving test"],
])("zonder cijfers is er geen tabel: %o", async (antwoord, variant, text, toelichting) => {
  bootsApiNa(() => json({ omgeving: "test", dashboardUrl: "https://grafana.example/d/x", ...antwoord }));

  const scherm = await toon(<WissenPagina />);

  expect(banners(scherm)).toEqual([[variant, text, expect.stringContaining(toelichting)]]);
  expect(scherm.querySelector("nldd-table")).toBeNull();
  expect(scherm.querySelector("nldd-link")?.getAttribute("href")).toBe("https://grafana.example/d/x");
});

test("na een fout blijft de laatste stand staan, met zijn tijd", async () => {
  let stuk = false;

  bootsApiNa(() => (stuk ? json({}, 500) : json(loopt)));

  const scherm = await toon(<WissenPagina />);

  await wacht(2 * HALVE_MINUUT);
  stuk = true;
  await wacht(4 * HALVE_MINUUT);

  expect(banners(scherm)).toEqual([
    ["critical", "De gegevens over het wissen zijn niet opgehaald", expect.stringContaining("Hieronder de stand van 1 jun 2026, 14:01: Het wissen loopt.")],
  ]);
  expect(rijen(scherm)).toHaveLength(5);

  stuk = false;
  await wacht(HALVE_MINUUT);

  expect(banners(scherm)).toEqual([["success", "Het wissen loopt", null]]);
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
