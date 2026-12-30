import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, klikIn, opgesteldNu, ruimOp, tekst, toon, uitgesteld, wacht } from "../../test/scherm";
import { haalMeldingen, haalMeldingenMetNamen } from "./api";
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

const overzicht = (meldingen: object[], extra: object = {}) => ({
  meldingen,
  opgesteldOp: opgesteldNu(),
  volledigVanaf: "2026-06-01T10:00:00Z",
  laatsteHartslag: "2026-06-01T11:59:30Z",
  ...extra,
});

const klikVerversen = (scherm: Element) => klikIn(scherm.querySelector("nldd-button"), "button");
const GROEN = "Er lopen geen meldingen";
const banners = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-banner")].map((b) => [b.variant, b.text]);

beforeEach(() => {
  vi.useFakeTimers({ now: NU });
});

test.each([
  [[], "Er lopen geen meldingen"],
  [[melding("a", "OPGELOST")], "Er lopen geen meldingen"],
  [[melding("a")], "Er loopt een melding"],
  [[melding("a", "NIEUW")], "Er loopt een melding"],
  [[melding("a"), melding("b"), melding("c", "OPGELOST")], "Er lopen 2 meldingen"],
])("meldingen %#: %s", async (meldingen, verwacht) => {
  bootsApiNa(() => json(overzicht(meldingen)));

  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);

  expect(tekst(scherm)).toContain(verwacht);
  expect(scherm.querySelectorAll("nldd-text-cell[row-header]")).toHaveLength(meldingen.length);
});

// Nu is 12:00 UTC, 14:00 in Nederland. Groen mag alleen als de monitoring leeft en de lijst volledig is.
test.each([
  ["hartslag precies tien minuten oud", { laatsteHartslag: "2026-06-01T11:50:00Z" }, "success", GROEN],
  ["hartslag net te oud", { laatsteHartslag: "2026-06-01T11:49:59Z" }, "critical", "De monitoring zwijgt sinds 13:49"],
  ["net gestart", { volledigVanaf: "2026-06-01T12:05:00Z" }, "neutral", "De lijst is mogelijk nog niet volledig"],
  [
    "nog geen hartslag, kort na de start",
    { laatsteHartslag: undefined, volledigVanaf: "2026-06-01T11:50:00Z" },
    "neutral",
    "Nog geen hartslag van de monitoring",
  ],
  [
    "nog geen hartslag, al lang na de start",
    { laatsteHartslag: undefined, volledigVanaf: "2026-06-01T11:49:59Z" },
    "critical",
    "Nog geen hartslag van de monitoring",
  ],
])("zonder meldingen, %s", async (_, extra, variant, verwacht) => {
  bootsApiNa(() => json(overzicht([], extra)));

  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);

  expect(banners(scherm)).toEqual([[variant, verwacht]]);
});

// De computer van de beheerder loopt een uur voor of achter op de console.
test.each(["2026-06-01T11:00:00Z", "2026-06-01T13:00:00Z"])("de klok van de browser (%s) telt niet mee voor de monitoring", async (browser) => {
  vi.setSystemTime(new Date(browser));
  let opgesteldOp = NU.toISOString();
  let extra: object = { opgesteldOp };
  bootsApiNa(() => json(overzicht([], extra)));
  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);
  expect(banners(scherm)).toEqual([["success", GROEN]]);

  opgesteldOp = "2026-06-01T12:00:00.001Z";
  extra = { opgesteldOp, laatsteHartslag: "2026-06-01T11:49:59Z" };
  await wacht(HALVE_MINUUT);
  expect(banners(scherm)).toEqual([["critical", "De monitoring zwijgt sinds 13:49"]]);

  opgesteldOp = "2026-06-01T12:00:00.002Z";
  extra = { opgesteldOp, volledigVanaf: "2026-06-01T12:05:00Z" };
  await wacht(HALVE_MINUUT);
  expect(banners(scherm)).toEqual([["neutral", "De lijst is mogelijk nog niet volledig"]]);

  await klikVerversen(scherm);
  expect(tekst(scherm)).toContain("Je ziet de stand van 1 jun 2026, 14:00;");
});

test("een mislukte verversing toont de fout met de oude stand, tot het weer lukt", async () => {
  let status = 200;
  bootsApiNa(() => json(overzicht([melding("a")]), status));
  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);

  status = 500;
  await wacht(HALVE_MINUUT);
  expect(banners(scherm)).toEqual([["critical", "De meldingen zijn niet opgehaald"]]);
  expect(tekst(scherm)).toContain("(500). Hieronder de stand van 1 jun 2026, 14:00.");
  expect(tekst(scherm)).toContain("Melding a");

  status = 200;
  await wacht(HALVE_MINUUT);
  expect(banners(scherm)).toEqual([["warning", "Er loopt een melding"]]);
});

// Alle tijden komen uit hetzelfde antwoord, dus aan de leeftijd van de hartslag is dit niet te zien.
test("een antwoord dat onderweg bewaard is, stelt niet gerust", async () => {
  const bewaard = overzicht([]);
  bootsApiNa(() => json(bewaard));
  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);
  expect(banners(scherm)).toEqual([["success", GROEN]]);

  await wacht(HALVE_MINUUT);
  expect(banners(scherm)).toEqual([["critical", "De meldingen zijn niet opgehaald"]]);
  expect(tekst(scherm)).toContain("er kwam een oud antwoord terug");

  await wacht(HALVE_MINUUT);
  expect(banners(scherm)).toEqual([["critical", "De meldingen zijn niet opgehaald"]]);
});

test("een rij toont ernst, plaats, tijden en handleiding", async () => {
  const kritiek = {
    ...melding("a"),
    ernst: "critical",
    labels: { magazijn: "**x**", omgeving: "test", onbekend: "y" },
    handleiding: "https://voorbeeld.nl/h",
  };
  const opgelost = { ...melding("b", "OPGELOST"), opgelostOp: "2026-06-01T11:30:00Z" };
  bootsApiNa(() => json(overzicht([kritiek, melding("c"), opgelost, melding("d", "NIEUW")])));

  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);
  const teksten = [...scherm.querySelectorAll("nldd-text-cell")].map((c) => c.getAttribute("text"));

  expect([...scherm.querySelectorAll("nldd-badge")].map((b) => b.getAttribute("text"))).toEqual(["Kritiek", "Waarschuwing", "Opgelost", "Waarschuwing"]);
  // Zonder de onzichtbare scheiding maakt het designsysteem de tekst tussen de sterretjes vet.
  expect(teksten).toContain("omgeving test");
  expect(tekst(scherm)).toContain("magazijn *\u200B*x*\u200B*");
  expect(teksten).toContain("1 jun 2026, 13:00");
  expect(tekst(scherm)).toContain("opgelost 1 jun 2026, 13:30");
  expect([...scherm.querySelectorAll("nldd-link")].map((l) => l.getAttribute("href"))).toEqual(["https://voorbeeld.nl/h"]);
});

test("pauzeren houdt de lijst stil, hervatten haalt meteen een verse stand", async () => {
  let meldingen = [melding("a")];
  const api = bootsApiNa(() => json(overzicht(meldingen)));
  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);
  await wacht(HALVE_MINUUT);
  expect(api).toHaveBeenCalledTimes(2);

  await klikVerversen(scherm);
  meldingen = [melding("a"), melding("b")];
  await wacht(10 * HALVE_MINUUT);
  expect(api).toHaveBeenCalledTimes(2);
  expect(scherm.querySelector('p[role="status"]')?.textContent).toBe("Het verversen is gepauzeerd.");
  expect(tekst(scherm)).toContain("Je ziet de stand van 1 jun 2026, 14:00;");
  expect(tekst(scherm)).toContain("Er loopt een melding");

  await klikVerversen(scherm);
  await wacht(0);
  expect(tekst(scherm)).toContain("Er lopen 2 meldingen");
  expect(tekst(scherm)).toContain("Dit scherm ververst elke halve minuut.");
});

test.each([
  [{}, ["success", GROEN]],
  [{ laatsteHartslag: undefined, volledigVanaf: "2026-06-01T11:59:00Z" }, ["neutral", "Nog geen hartslag van de monitoring"]],
])("hervatten na een lange pauze oordeelt over de monitoring van toen: %j", async (extra, verwacht) => {
  const vers = uitgesteld();
  let gepauzeerd = false;
  bootsApiNa(() => (gepauzeerd ? vers.belofte : json(overzicht([], extra))));
  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);
  await klikVerversen(scherm);
  gepauzeerd = true;
  await wacht(60 * 60_000);

  await klikVerversen(scherm);
  expect(banners(scherm)).toEqual([verwacht]);

  vers.geef(json(overzicht([melding("a")], { laatsteHartslag: "2026-06-01T12:59:30Z" })));
  await wacht(0);
  expect(banners(scherm)).toEqual([["warning", "Er loopt een melding"]]);
});

test.each([
  ["een lege lijst", () => json(overzicht([]))],
  ["een fout", () => json({}, 500)],
])("komt %s van een ouder verzoek na een nieuwer antwoord, dan blijft het nieuwere staan", async (_, laat) => {
  const oud = uitgesteld();
  const antwoorden = [oud.belofte, json(overzicht([melding("a")]))];
  bootsApiNa(() => antwoorden.shift()!);
  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);
  await wacht(HALVE_MINUUT);
  expect(banners(scherm)).toEqual([["warning", "Er loopt een melding"]]);

  oud.geef(laat());
  await wacht(0);

  expect(banners(scherm)).toEqual([["warning", "Er loopt een melding"]]);
});

test("een traag antwoord telt, ook als er al een nieuwer verzoek loopt", async () => {
  const traag = uitgesteld();
  const antwoorden = [traag.belofte, uitgesteld().belofte];
  bootsApiNa(() => antwoorden.shift()!);
  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);
  await wacht(HALVE_MINUUT);

  traag.geef(json(overzicht([melding("a")])));
  await wacht(0);

  expect(tekst(scherm)).toContain("Er loopt een melding");
});

test("na een fout tijdens de pauze staat er hoe je het opnieuw probeert", async () => {
  bootsApiNa(() => json({}, 500));
  const scherm = await toon(<MeldingenPagina haal={haalMeldingen} />);
  expect(tekst(scherm)).not.toContain("Hervat het verversen");

  await klikVerversen(scherm);

  expect(tekst(scherm)).toContain("Hervat het verversen om het opnieuw te proberen.");
});

test("een gesloten scherm haalt niets meer op", async () => {
  const api = bootsApiNa(() => json(overzicht([])));
  await toon(<MeldingenPagina haal={haalMeldingen} />);

  await ruimOp();
  await vi.advanceTimersByTimeAsync(10 * HALVE_MINUUT);

  expect(api).toHaveBeenCalledTimes(1);
});

test("een melding noemt de organisatie bij haar naam, met de OIN erbij", async () => {
  const over = (id: string, oin: string) => ({ ...melding(id), samenvatting: `Magazijn ${oin} meldt niets aan bij aanmeld`, labels: { omgeving: "test", magazijn: oin, doel: "aanmeld" } });
  bootsApiNa(() => json(overzicht([over("a", "00000000000000000001"), over("b", "00000000000000000002"), melding("c")])));

  const scherm = await toon(<MeldingenPagina haal={() => haalMeldingenMetNamen(async () => ({ "00000000000000000001": "Dienst $& **A**" }))} />);
  const cellen = [...scherm.querySelectorAll("nldd-table-row:not([slot])")].map((rij) =>
    [...rij.querySelectorAll("nldd-text-cell")].slice(0, 2).map((c) => [c.getAttribute("text"), c.getAttribute("supporting-text")]),
  );

  const naam = "Dienst $& *\u200B*A*\u200B*";
  expect(cellen).toEqual([
    [[`Magazijn ${naam} meldt niets aan bij Berichtenuitvraag`, null], [`${naam}, omgeving test, doel aanmeld`, "magazijn 00000000000000000001"]],
    [["Magazijn 00000000000000000002 meldt niets aan bij Berichtenuitvraag", null], ["omgeving test, doel aanmeld", "magazijn 00000000000000000002"]],
    [["Melding c", null], ["omgeving test", null]],
  ]);
  expect(scherm.querySelector("nldd-banner")?.getAttribute("supporting-text")).toContain(`Magazijn ${naam} meldt niets aan bij Berichtenuitvraag`);
});

test.each([
  ["aanmeld", "Een aanmelding voor aanmeld wacht", "Een aanmelding voor Berichtenuitvraag wacht"],
  ["notificatie", "Mislukte aanmeldingen voor notificatie", "Mislukte aanmeldingen voor Notificatieservice"],
  ["iets.nieuws", "Mislukte aanmeldingen voor iets.nieuws", "Mislukte aanmeldingen voor iets.nieuws"],
  [undefined, "Er komt geen aanmeld binnen", "Er komt geen aanmeld binnen"],
  ["aanmeld", undefined, "MagazijnTraag"],
])("een melding over de bestemming %s noemt haar bij haar naam: %s", async (doel, samenvatting, verwacht) => {
  bootsApiNa(() => json(overzicht([{ ...melding("a"), samenvatting, labels: { omgeving: "test", ...(doel && { doel }) } }])));

  const scherm = await toon(<MeldingenPagina haal={() => haalMeldingenMetNamen(async () => ({}))} />);
  const cellen = [...scherm.querySelectorAll("nldd-table-row:not([slot]) nldd-text-cell")].map((c) => c.getAttribute("text"));

  expect(cellen.slice(0, 2)).toEqual([verwacht, doel ? `omgeving test, doel ${doel}` : "omgeving test"]);
});
