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
    rij.querySelector("nldd-badge")?.text,
    rij.querySelector("nldd-text-cell")?.getAttribute("text"),
    rij.querySelector("nldd-text-cell")?.getAttribute("supporting-text") ?? "",
  ]);
const banner = (houder: Element) => {
  const b = houder.querySelector("nldd-banner");

  return b && [b.variant, b.text, b.getAttribute("supporting-text")];
};

beforeEach(() => {
  vi.useFakeTimers();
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
  );

  expect(rijen(houder)).toEqual([
    ["Een", "Actie nodig", "Het staat stil", "Ook: Er is iets"],
    ["Twee", "Ter info", "Hier niet te zien", ""],
    ["Drie", "In orde", "Loopt goed", ""],
    ["Vier", "Let op", "Er is iets", "Kijk ernaar"],
    ["Vijf", "Niet bekend", "Niet opgehaald", "de bron zweeg"],
    ["Zes", "Actie nodig", "Het staat stil", "Ook: Niet opgehaald; Er is iets"],
  ]);
});

test.each([
  [[goed, goed], ["success", "Alles is in orde", null]],
  [[goed, info], ["neutral", "Geen onderdeel vraagt nu aandacht", null]],
  [[info, matig], ["warning", "1 onderdeel vraagt aandacht", "s1"]],
  [[matig, slecht, goed], ["critical", "2 onderdelen vragen aandacht", "s0, s1"]],
  [[goed, weg], ["critical", "1 onderdeel vraagt aandacht", "s1"]],
])("de balk vat samen: %#", async (oordelen, verwacht) => {
  const houder = await start(...oordelen.map((o, i) => scherm(`s${i}`, vast(o))));

  expect(banner(houder)).toEqual(verwacht);
});

test("een trage bron houdt de rest niet op, en tot die er is staat er geen samenvatting", async () => {
  let geef: (o: Oordeel[]) => void = () => {};
  const houder = await start(scherm("Snel", vast(goed)), scherm("Traag", { haal: () => new Promise((klaar) => (geef = klaar)) }));

  expect(rijen(houder)).toEqual([
    ["Snel", "In orde", "Loopt goed", ""],
    ["Traag", undefined, "Wordt opgehaald", ""],
  ]);
  expect(banner(houder)).toBeNull();
  expect(tekst(houder)).toContain("De stand wordt opgehaald.");

  geef([goed]);
  await wacht(0);

  expect(banner(houder)?.[1]).toBe("Alles is in orde");
  expect(tekst(houder)).not.toContain("De stand wordt opgehaald.");
});

test("elke halve minuut volgt een nieuwe stand, behalve van wat alleen bij het openen gelezen wordt", async () => {
  const vaak = vi.fn(async () => [goed]);
  const eens = vi.fn(async () => [goed]);
  const houder = await start(scherm("Vaak", { haal: vaak }), scherm("Eens", { haal: eens, eenmalig: true }));

  vaak.mockResolvedValue([slecht]);
  await wacht(HALVE_MINUUT);

  expect(rijen(houder)).toEqual([
    ["Vaak", "Actie nodig", "Het staat stil", ""],
    ["Eens", "In orde", "Loopt goed", "Opgehaald bij het openen van dit scherm"],
  ]);
  expect([vaak.mock.calls.length, eens.mock.calls.length]).toEqual([2, 1]);
});

test("mislukte het ophalen bij het openen, dan volgt een nieuwe poging tot het lukt", async () => {
  const eens = vi.fn(async () => [weg]);
  const houder = await start(scherm("Eens", { haal: eens, eenmalig: true }));

  await wacht(HALVE_MINUUT);
  eens.mockResolvedValue([goed]);
  await wacht(HALVE_MINUUT);
  expect(banner(houder)?.[1]).toBe("Alles is in orde");

  await wacht(HALVE_MINUUT);
  expect(eens).toHaveBeenCalledTimes(3);
});

test("na pauzeren volgt er niets nieuws, en staat er van wanneer de stand is", async () => {
  const haal = vi.fn(async () => [goed]);
  const houder = await start(scherm("Een", { haal }));

  await klikIn(houder.querySelector("nldd-button"), "button");
  await wacht(3 * HALVE_MINUUT);

  expect(haal).toHaveBeenCalledTimes(1);
  expect(tekst(houder)).toContain("Je ziet de stand van");
});

test("mislukte er iets, dan staat er tijdens de pauze hoe je het opnieuw probeert", async () => {
  const houder = await start(scherm("Een", vast(goed)), scherm("Twee", vast(weg)));

  await klikIn(houder.querySelector("nldd-button"), "button");

  expect(tekst(houder)).toContain("Hervat het verversen om het opnieuw te proberen.");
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
