import { MemoryRouter, useLocation } from "react-router-dom";
import { beforeEach, expect, test, vi } from "vitest";
import type { Scherm } from "../../shell/onderdeel";
import type { Oordeel, Stand } from "../../shell/oordeel";
import { klikIn, meld, ruimOp, tekst, toon, wacht } from "../../test/scherm";
import { StartPagina } from "./StartPagina";

const HALVE_MINUUT = 30_000;

const goed: Oordeel = { variant: "success", tekst: "Loopt goed" };
const info: Oordeel = { variant: "neutral", tekst: "Hier niet te zien" };
const matig: Oordeel = { variant: "warning", tekst: "Er is iets", toelichting: "Kijk ernaar." };
const slecht: Oordeel = { variant: "critical", tekst: "Het staat stil" };
const weg: Oordeel = { variant: "critical", tekst: "Niet opgehaald", toelichting: "de bron zweeg", nietOpgehaald: true };

const scherm = (naam: string, stand?: Stand): Scherm => ({ pad: `/${naam}`, rol: "meekijker", menutekst: naam, inhoud: null, stand });
const vast = (...oordelen: Oordeel[]): Stand => ({ haal: async () => oordelen });

const Plek = () => <output>{useLocation().pathname}</output>;

const start = (...schermen: Scherm[]) =>
  toon(
    <MemoryRouter>
      <StartPagina kop="Beheer" uitleg={<p>Uitleg</p>} schermen={schermen} />
      <Plek />
    </MemoryRouter>,
  );

const rijen = (houder: Element) =>
  [...houder.querySelectorAll("nldd-table-row:not([slot])")].map((rij) => [
    rij.querySelector("nldd-link")?.text,
    rij.querySelector("nldd-badge")?.color,
    rij.querySelector("nldd-badge")?.text,
    rij.querySelector("nldd-text-cell")?.getAttribute("text"),
    rij.querySelector("nldd-text-cell")?.getAttribute("supporting-text") ?? "",
  ]);
const banner = (houder: Element) => {
  const b = houder.querySelector("nldd-banner");

  return b && [b.variant, b.text, b.getAttribute("supporting-text")];
};

beforeEach(() => {
  vi.useFakeTimers({ now: new Date("2026-06-01T12:00:00Z") });
});

test("elk scherm met een stand krijgt een rij, met het ergste oordeel voorop", async () => {
  const houder = await start(
    scherm("Een", vast(goed, matig, slecht)),
    scherm("Zonder"),
    scherm("Twee", vast(goed, info)),
    scherm("Drie", vast(goed, { ...goed, tekst: "Ook goed" })),
    scherm("Vier", vast(goed, matig)),
    scherm("Vijf", vast(weg)),
    scherm("Zes", vast(weg, matig, slecht)),
    scherm("Zeven", vast({ ...matig, kort: "Kijk op het scherm" })),
  );

  expect(rijen(houder)).toEqual([
    ["Een", "critical", "Actie nodig", "Het staat stil", "Ook: er is iets"],
    ["Twee", "neutral", "Ter info", "Hier niet te zien", ""],
    ["Drie", "success", "In orde", "Loopt goed", ""],
    ["Vier", "warning", "Let op", "Er is iets", "Kijk ernaar"],
    ["Vijf", "critical", "Niet bekend", "Niet opgehaald", "De bron zweeg"],
    ["Zes", "critical", "Actie nodig", "Het staat stil", "Ook: niet opgehaald; er is iets"],
    ["Zeven", "warning", "Let op", "Er is iets", "Kijk op het scherm"],
  ]);
});

test.each([
  [[goed, goed], ["success", "Alles is in orde", null]],
  [[goed, info], ["neutral", "Geen onderdeel vraagt nu aandacht", "Ter info: s1"]],
  [[info, matig], ["warning", "1 onderdeel vraagt aandacht", "S1"]],
  [[matig, slecht, goed], ["critical", "2 onderdelen vragen aandacht", "S0, s1"]],
  [[goed, weg], ["critical", "Van 1 onderdeel is de stand niet bekend", "s1"]],
  [[weg, weg, matig], ["critical", "1 onderdeel vraagt aandacht", "S2. Niet alles bekend van: s0, s1"]],
  [[weg, info, weg], ["critical", "Van 2 onderdelen is de stand niet bekend", "s0, s2"]],
  [[{ variant: "nieuw", tekst: "?" } as never], ["warning", "1 onderdeel vraagt aandacht", "S0"]],
])("de balk vat samen: %#", async (oordelen, verwacht) => {
  const houder = await start(...oordelen.map((o, i) => scherm(`s${i}`, vast(o))));

  expect(banner(houder)).toEqual(verwacht);
});

test.each([
  [[weg, matig], ["critical", "1 onderdeel vraagt aandacht", "Een. Niet alles bekend van: Een"]],
  [[slecht, weg], ["critical", "1 onderdeel vraagt aandacht", "Een. Niet alles bekend van: Een"]],
  [[weg, goed], ["critical", "Van 1 onderdeel is de stand niet bekend", "Een"]],
  [[matig, info], ["warning", "1 onderdeel vraagt aandacht", "Een"]],
])("de balk telt elk oordeel van een onderdeel mee: %#", async (oordelen, verwacht) => {
  expect(banner(await start(scherm("Een", vast(...oordelen))))).toEqual(verwacht);
});

test("een trage bron houdt de rest niet op, en tot die er is staat er geen samenvatting", async () => {
  let geef: (o: Oordeel[]) => void = () => {};
  const houder = await start(scherm("Snel", vast(goed)), scherm("Traag", { haal: () => new Promise((klaar) => (geef = klaar)) }));

  expect(rijen(houder)).toEqual([
    ["Snel", "success", "In orde", "Loopt goed", ""],
    ["Traag", undefined, undefined, "Wordt opgehaald", ""],
  ]);
  expect(banner(houder)).toBeNull();
  expect(tekst(houder)).toContain("De stand wordt opgehaald.");

  geef([goed]);
  await wacht(0);

  expect(banner(houder)?.[1]).toBe("Alles is in orde");
  expect(tekst(houder)).not.toContain("De stand wordt opgehaald.");
  expect(tekst(houder)).toContain("De stand is opgehaald.");
});

test("een schermlezer hoort niet dat de stand er is als er iets mislukte", async () => {
  expect(tekst(await start(scherm("Een", vast(goed)), scherm("Twee", vast(weg))))).not.toContain("De stand is opgehaald.");
});

test("elke halve minuut volgt een nieuwe stand, en van wat duur is hooguit elke vijf minuten", async () => {
  const vaak = vi.fn(async () => [goed]);
  const duur = vi.fn(async () => [goed]);
  const houder = await start(scherm("Vaak", { haal: vaak }), scherm("Duur", { haal: duur, hoogstensElkeMinuten: 5 }));

  vaak.mockResolvedValue([matig]);
  duur.mockResolvedValue([slecht]);
  await wacht(HALVE_MINUUT);

  expect(rijen(houder)).toEqual([
    ["Vaak", "warning", "Let op", "Er is iets", "Kijk ernaar"],
    ["Duur", "success", "In orde", "Loopt goed", "Stand van 1 jun 2026, 14:00; ververst hooguit elke 5 minuten"],
  ]);

  await wacht(8 * HALVE_MINUUT);
  expect([vaak.mock.calls.length, duur.mock.calls.length]).toEqual([10, 1]);

  await wacht(HALVE_MINUUT);
  expect(duur).toHaveBeenCalledTimes(2);
  expect(rijen(houder)[1]).toEqual(["Duur", "critical", "Actie nodig", "Het staat stil", "Stand van 1 jun 2026, 14:05; ververst hooguit elke 5 minuten"]);
});

test.each([[[weg]], [[slecht, weg]]])("ook na een fout blijft wat duur is hooguit elke vijf minuten: %#", async (oordelen) => {
  const duur = vi.fn(async () => oordelen);

  await start(scherm("Duur", { haal: duur, hoogstensElkeMinuten: 5 }));
  await wacht(9 * HALVE_MINUUT);
  expect(duur).toHaveBeenCalledTimes(1);

  await wacht(HALVE_MINUUT);
  expect(duur).toHaveBeenCalledTimes(2);
});

test("na het hervatten is alles vers, ook wat duur is", async () => {
  const duur = vi.fn(async () => [goed]);
  const houder = await start(scherm("Duur", { haal: duur, hoogstensElkeMinuten: 5 }));
  const knop = houder.querySelector("nldd-button");

  await klikIn(knop, "button");
  duur.mockResolvedValue([slecht]);
  await klikIn(knop, "button");

  expect(duur).toHaveBeenCalledTimes(2);
  expect(banner(houder)?.[0]).toBe("critical");
});

test("een ouder antwoord dat later komt, vervangt het nieuwere niet en zet de tijd niet terug", async () => {
  let geef: (o: Oordeel[]) => void = () => {};
  const haal = vi.fn(async () => [goed]).mockImplementationOnce(() => new Promise((klaar) => (geef = klaar)));
  const houder = await start(scherm("Een", { haal }));

  await wacht(2 * HALVE_MINUUT);
  geef([slecht]);
  await wacht(0);

  expect(rijen(houder)[0][3]).toBe("Loopt goed");
  expect(banner(houder)?.[1]).toBe("Alles is in orde");

  await klikIn(houder.querySelector("nldd-button"), "button");
  expect(tekst(houder)).toContain("Je ziet de stand van 1 jun 2026, 14:01;");
});

const na = (ms: number, oordeel: Oordeel) => () => new Promise<Oordeel[]>((klaar) => setTimeout(() => klaar([oordeel]), ms));

test("de tijd bij een rij is die van het antwoord, de tijd van de hele stand die van het begin", async () => {
  const houder = await start(scherm("Traag", { haal: na(61_000, goed), hoogstensElkeMinuten: 5 }));

  await wacht(61_000);
  expect(rijen(houder)[0][4]).toContain("Stand van 1 jun 2026, 14:01;");

  await klikIn(houder.querySelector("nldd-button"), "button");
  expect(tekst(houder)).toContain("Je ziet de stand van 1 jun 2026, 14:00;");
});

test("wordt een rij erger dan de balk, dan wacht de balk niet op de rest; verder wijzigt hij aan het eind", async () => {
  const een = vi.fn(async () => [goed]);
  const twee = vi.fn(async () => [goed]);
  const houder = await start(scherm("Een", { haal: een }), scherm("Twee", { haal: twee }));

  een.mockImplementation(na(1000, slecht));
  twee.mockImplementation(na(3000, slecht));
  await wacht(HALVE_MINUUT + 2000);
  expect(rijen(houder).map((r) => r[3])).toEqual(["Het staat stil", "Loopt goed"]);
  expect(banner(houder)).toEqual(["critical", "1 onderdeel vraagt aandacht", "Een"]);

  await wacht(1000);
  expect(banner(houder)?.[1]).toBe("2 onderdelen vragen aandacht");

  een.mockImplementation(na(1000, goed));
  await wacht(HALVE_MINUUT - 1000);
  expect(rijen(houder)[0][3]).toBe("Loopt goed");
  expect(banner(houder)?.[1]).toBe("2 onderdelen vragen aandacht");

  await wacht(1000);
  expect(banner(houder)?.[1]).toBe("1 onderdeel vraagt aandacht");
});

test("alleen een kritieke stand krijgt een nieuwe balk", async () => {
  const haal = vi.fn(async () => [goed]);
  const houder = await start(scherm("Een", { haal }));
  const eerste = houder.querySelector("nldd-banner");

  haal.mockResolvedValue([matig]);
  await wacht(HALVE_MINUUT);
  expect(banner(houder)?.[0]).toBe("warning");
  expect(houder.querySelector("nldd-banner")).toBe(eerste);

  haal.mockResolvedValue([slecht]);
  await wacht(HALVE_MINUUT);
  expect(houder.querySelector("nldd-banner")).not.toBe(eerste);
});

test("na pauzeren volgt er niets nieuws, en staat er van wanneer de stand is", async () => {
  const haal = vi.fn(async () => [goed]);
  const houder = await start(scherm("Een", { haal }));

  await wacht(2 * HALVE_MINUUT);
  await klikIn(houder.querySelector("nldd-button"), "button");
  await wacht(3 * HALVE_MINUUT);

  expect(haal).toHaveBeenCalledTimes(3);
  expect(tekst(houder)).toContain("Je ziet de stand van 1 jun 2026, 14:01;");
});

test("mislukte er iets, dan staat er tijdens de pauze hoe je het opnieuw probeert, en van wanneer de rest is", async () => {
  const houder = await start(scherm("Een", vast(goed)), scherm("Twee", vast(slecht, weg)));

  expect(tekst(houder)).not.toContain("Wat wel opgehaald is");
  await klikIn(houder.querySelector("nldd-button"), "button");

  expect(tekst(houder)).toContain("Hervat het verversen om het opnieuw te proberen.");
  expect(tekst(houder)).toContain("Wat wel opgehaald is, is de stand van 1 jun 2026, 14:00.");
});

test("een klik op een onderdeel opent zijn scherm zonder de pagina te laden", async () => {
  const houder = await start(scherm("Een", vast(goed)), scherm("Twee", vast(goed)));
  const link = houder.querySelectorAll("nldd-link")[1];
  const klik = new MouseEvent("click", { bubbles: true, cancelable: true });

  expect(link.getAttribute("href")).toBe("/Twee");
  await meld(link, klik);

  expect(klik.defaultPrevented).toBe(true);
  expect(houder.querySelector("output")?.textContent).toBe("/Twee");
  await ruimOp();
});
