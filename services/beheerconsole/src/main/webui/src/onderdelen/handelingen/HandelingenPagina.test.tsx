import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, klikIn, tekst, toon, wacht } from "../../test/scherm";
import { HandelingenPagina } from "./HandelingenPagina";

const lijst = (pagina: number, totaal: number, extra: object = {}) => ({
  handelingen: Array.from({ length: Math.max(0, Math.min(20, totaal - pagina * 20)) }, (_, i) => ({
    id: pagina * 20 + i + 1,
    begonnenOp: "2026-12-24T09:00:00Z",
    beheerder: `beheerder-${pagina * 20 + i + 1}`,
    soort: "BERICHT_AANGELEVERD",
    uitkomst: "GESLAAGD",
    ...extra,
  })),
  page: pagina,
  pageSize: 20,
  totalElements: totaal,
  totalPages: Math.ceil(totaal / 20),
});

const paginaUit = (pad: string) => Number(new URL(pad, "http://x").searchParams.get("page"));
const rijen = (scherm: Element) => scherm.querySelectorAll("nldd-text-cell[row-header]").length;
const naarPagina = (scherm: Element, page: number) =>
  klikIn(scherm.querySelector("nldd-pagination"), `[aria-label="Ga naar pagina ${page}"]`);

beforeEach(() => {
  vi.useFakeTimers({ now: new Date("2026-12-24T12:00:00Z") });
});

test.each([0, 1, 3])("%i handelingen", async (totaal) => {
  bootsApiNa(() => json(lijst(0, totaal)));

  const scherm = await toon(<HandelingenPagina />);

  expect(rijen(scherm)).toBe(totaal);
  expect(tekst(scherm).includes("Er zijn geen handelingen vastgelegd")).toBe(totaal === 0);
  expect(scherm.querySelector("nldd-pagination")).toBeNull();
});

test("een handeling zegt wanneer, wat, wie en of het lukte", async () => {
  bootsApiNa(() => json(lijst(0, 1, { betreft: "bericht-7" })));

  const scherm = await toon(<HandelingenPagina />);

  for (const deel of ["24 dec 2026", "10:00", "Bericht met de hand aangeleverd", "bericht-7", "beheerder-1", "Geslaagd"]) {
    expect(tekst(scherm)).toContain(deel);
  }
});

test.each([
  ["AANMELDINGEN_OPNIEUW_AANGEBODEN", "3 voor aanmeld", "3 voor Berichtenuitvraag"],
  ["AANMELDINGEN_OPNIEUW_AANGEBODEN", "1 voor notificatie", "1 voor Notificatieservice"],
  ["AANMELDINGEN_OPNIEUW_AANGEBODEN", "2 voor iets-nieuws", "2 voor iets-nieuws"],
  ["AANMELDINGEN_OPNIEUW_AANGEBODEN", "aanmeld", "Berichtenuitvraag"],
  ["AANMELDINGEN_OPNIEUW_AANGEBODEN", undefined, null],
  ["BERICHT_AANGELEVERD", "1 voor aanmeld", "1 voor aanmeld"],
  ["LOGBOEKAFWIJKING_AFGEHANDELD", "geval 12: wissen berichtId=1a-2b", "geval 12: wissen van bericht 1a-2b"],
  ["LOGBOEKAFWIJKING_AFGEHANDELD", undefined, null],
])("%s betreft bij '%s': '%s'", async (soort, betreft, verwacht) => {
  bootsApiNa(() => json(lijst(0, 1, { soort, betreft })));

  const scherm = await toon(<HandelingenPagina />);
  const teksten = [...scherm.querySelectorAll("nldd-text-cell")].map((cel) => cel.getAttribute("supporting-text")).filter(Boolean);

  expect(teksten).toEqual(verwacht === null ? [] : [verwacht]);
});

test.each([
  ["MISLUKT", "Mislukt"],
  ["BEGONNEN", "Niet bekend of het gelukt is"],
  ["ONBEKEND", "Een uitkomst die dit portaal niet kent"],
])("uitkomst %s heet '%s'", async (uitkomst, naam) => {
  bootsApiNa(() => json(lijst(0, 1, { uitkomst })));

  expect(tekst(await toon(<HandelingenPagina />))).toContain(naam);
});

test("bladeren vraagt de volgende pagina", async () => {
  bootsApiNa((pad) => json(lijst(paginaUit(pad), 21)));
  const scherm = await toon(<HandelingenPagina />);

  await naarPagina(scherm, 2);
  await wacht(0);

  expect(tekst(scherm)).toContain("beheerder-21");
  expect(rijen(scherm)).toBe(1);
});

test("is de lijst korter geworden, dan toont het scherm de laatste pagina die er is", async () => {
  let totaal = 21;
  bootsApiNa((pad) => json(lijst(paginaUit(pad), totaal)));
  const scherm = await toon(<HandelingenPagina />);

  totaal = 20;
  await naarPagina(scherm, 2);
  await wacht(0);

  expect(rijen(scherm)).toBe(20);
});

test.each([
  ["urn:fbs:fout:configuratie-mismatch", "het magazijn kan niet nagaan wie dit vraagt"],
  ["urn:fbs:fout:keten-fout", "het magazijn gaf geen bruikbaar antwoord"],
])("%s geeft een eigen melding", async (type, melding) => {
  bootsApiNa(() => json({ type }, 502));

  const scherm = await toon(<HandelingenPagina />);

  expect(tekst(scherm)).toContain("De handelingen zijn niet opgehaald");
  expect(tekst(scherm)).toContain(melding);
  expect(tekst(scherm)).not.toContain("geen handelingen vastgelegd");
});
