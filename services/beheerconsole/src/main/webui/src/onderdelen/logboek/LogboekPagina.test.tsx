import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, klikIn, tekst, toon, wacht } from "../../test/scherm";
import { LogboekPagina } from "./LogboekPagina";

const lijst = (pagina: number, totaal: number, extra: object = {}) => ({
  afwijkingen: Array.from({ length: Math.max(0, Math.min(20, totaal - pagina * 20)) }, (_, i) => ({
    id: pagina * 20 + i + 1,
    opgetredenOp: "2026-12-24T09:00:00Z",
    soort: "OPSLAG_ONZEKER",
    betreft: `geval-${pagina * 20 + i + 1}`,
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

test.each([0, 1, 3])("%i gevallen", async (totaal) => {
  bootsApiNa(() => json(lijst(0, totaal)));

  const scherm = await toon(<LogboekPagina />);

  expect(rijen(scherm)).toBe(totaal);
  expect(tekst(scherm).includes("Er zijn geen gevallen om te herstellen")).toBe(totaal === 0);
  expect(scherm.querySelector("nldd-pagination")).toBeNull();
});

test("een geval zegt wanneer, wat er mis is, om welke verwerking het gaat en wat te doen", async () => {
  bootsApiNa(() => json(lijst(0, 1)));

  const scherm = await toon(<LogboekPagina />);

  for (const deel of ["24 dec 2026", "10:00", "Niet zeker of de wijziging is opgeslagen", "geval-1", "Zoek het bericht op in het magazijn"]) {
    expect(tekst(scherm)).toContain(deel);
  }

  expect(scherm.querySelector("nldd-link")?.getAttribute("href")).toMatch(/operator-handleiding\.md#uitkomst-van-een-verwerking-in-het-logboek$/);
});

test.each([
  ["UITKOMST_ONTBREEKT", "Mislukt, maar het logboek toont"],
  ["ZONDER_LOGREGEL", "de regel in het logboek ontbreekt"],
  ["WISSEN_ONTBREEKT", "Definitief gewist zonder regel"],
  ["ONBEKEND", "Een geval dat dit portaal niet kent"],
  ["NIEUW", "Een geval dat dit portaal niet kent"],
])("soort %s heet '%s'", async (soort, naam) => {
  bootsApiNa(() => json(lijst(0, 1, { soort })));

  expect(tekst(await toon(<LogboekPagina />))).toContain(naam);
});

test("bladeren vraagt de volgende pagina", async () => {
  bootsApiNa((pad) => json(lijst(paginaUit(pad), 21)));
  const scherm = await toon(<LogboekPagina />);

  await naarPagina(scherm, 2);
  await wacht(0);

  expect(tekst(scherm)).toContain("geval-21");
  expect(rijen(scherm)).toBe(1);
});

test("is de lijst korter geworden, dan toont het scherm de laatste pagina die er is", async () => {
  let totaal = 21;
  bootsApiNa((pad) => json(lijst(paginaUit(pad), totaal)));
  const scherm = await toon(<LogboekPagina />);

  totaal = 20;
  await naarPagina(scherm, 2);
  await wacht(0);

  expect(rijen(scherm)).toBe(20);
});

test.each([
  ["urn:fbs:fout:configuratie-mismatch", "het portaal heeft geen toegang tot het magazijn"],
  ["urn:fbs:fout:keten-fout", "het magazijn gaf geen bruikbaar antwoord"],
])("%s geeft een eigen melding", async (type, melding) => {
  bootsApiNa(() => json({ type }, 502));

  const scherm = await toon(<LogboekPagina />);

  expect(tekst(scherm)).toContain("De werklijst is niet opgehaald");
  expect(tekst(scherm)).toContain(melding);
  expect(tekst(scherm)).not.toContain("geen gevallen om te herstellen");
});
