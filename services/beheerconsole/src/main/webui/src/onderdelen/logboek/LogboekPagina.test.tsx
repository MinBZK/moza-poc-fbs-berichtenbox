import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, klik, klikIn, tekst, toon, uitgesteld, wacht } from "../../test/scherm";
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

const kies = (scherm: Element, value: string) =>
  klik([...scherm.querySelectorAll("nldd-segmented-control-item")].find((i) => i.value === value) ?? null);
const vraagt = (pad: string) => new URL(pad, "http://x").search;
const HALVE_MINUUT = 30_000;

beforeEach(() => {
  vi.useFakeTimers({ now: new Date("2026-12-24T12:00:00Z") });
});

test.each([0, 1, 3])("%i gevallen", async (totaal) => {
  bootsApiNa(() => json(lijst(0, totaal)));

  const scherm = await toon(<LogboekPagina />);

  expect(rijen(scherm)).toBe(totaal);
  expect(tekst(scherm).includes("Er staan geen gevallen open")).toBe(totaal === 0);
  expect(scherm.querySelector("nldd-pagination")).toBeNull();
});

test("een geval zegt wanneer, wat er mis is, om welke verwerking het gaat en wat te doen", async () => {
  bootsApiNa(() => json(lijst(0, 1)));

  const scherm = await toon(<LogboekPagina />);

  for (const deel of ["24 dec 2026", "10:00", "Niet zeker of de wijziging is opgeslagen", "geval-1", "Laat nakijken of de wijziging is doorgevoerd"]) {
    expect(tekst(scherm)).toContain(deel);
  }

  expect(scherm.querySelector("nldd-link")?.getAttribute("href")).toMatch(/operator-handleiding\.md#uitkomst-van-een-verwerking-in-het-logboek$/);
});

test.each([
  ["UITKOMST_ONTBREEKT", "Mislukt, maar het logboek toont"],
  ["ZONDER_LOGREGEL", "de regel in het logboek ontbreekt"],
  ["WISSEN_ONTBREEKT", "Een bericht is gewist, of misschien gewist"],
  ["ONBEKEND", "Een soort geval die dit portaal niet kent"],
  ["NIEUW", "Een soort geval die dit portaal niet kent"],
])("soort %s heet '%s'", async (soort, naam) => {
  bootsApiNa(() => json(lijst(0, 1, { soort })));

  expect(tekst(await toon(<LogboekPagina />))).toContain(naam);
});

test("de verwerking staat er leesbaar", async () => {
  bootsApiNa(() => json(lijst(0, 1, { betreft: "verwijderen berichtId=1a-2b" })));

  expect(tekst(await toon(<LogboekPagina />))).toContain("verwijderen van bericht 1a-2b");
});

test("bladeren vraagt de volgende pagina", async () => {
  bootsApiNa((pad) => json(lijst(paginaUit(pad), 21)));
  const scherm = await toon(<LogboekPagina />);

  await naarPagina(scherm, 2);
  await wacht(0);

  expect(tekst(scherm)).toContain("geval-21");
  expect(rijen(scherm)).toBe(1);
  expect(tekst(scherm)).toContain("21 gevallen op de werklijst");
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
  expect(tekst(scherm)).not.toContain("geen gevallen open");
});

test.each([1, 3])("een andere keuze vanaf pagina %i begint vooraan, zonder de oude rijen, en bladert binnen die keuze", async (vanaf) => {
  const afgehandeld = uitgesteld();
  const api = bootsApiNa((pad) => (vraagt(pad) === "?status=AFGEHANDELD&page=0" ? afgehandeld.belofte : json(lijst(paginaUit(pad), 41))));
  const scherm = await toon(<LogboekPagina />);
  await naarPagina(scherm, vanaf);
  await wacht(0);

  await kies(scherm, "AFGEHANDELD");
  expect(vraagt(api.mock.lastCall![0])).toBe("?status=AFGEHANDELD&page=0");
  expect(rijen(scherm)).toBe(0);

  afgehandeld.geef(json(lijst(0, 41)));
  await wacht(0);
  await naarPagina(scherm, 2);
  expect(vraagt(api.mock.lastCall![0])).toBe("?status=AFGEHANDELD&page=1");

  await kies(scherm, "OPEN");
  expect(vraagt(api.mock.lastCall![0])).toBe("?status=OPEN&page=0");
});

test.each([
  ["antwoord", () => json(lijst(0, 5))],
  ["fout", () => json({}, 500)],
])("een laat(e) %s van de vorige keuze telt niet meer", async (_wat, laat) => {
  const oud = uitgesteld();
  bootsApiNa((pad) => (pad.includes("OPEN") ? oud.belofte : json(lijst(0, 2))));
  const scherm = await toon(<LogboekPagina />);
  await kies(scherm, "AFGEHANDELD");
  await wacht(0);

  oud.geef(laat());
  await wacht(0);

  expect(rijen(scherm)).toBe(2);
  expect(tekst(scherm)).not.toContain("De werklijst is niet opgehaald");
});

test("tijdens het bladeren staan de oude rijen er niet, en na een fout is er een weg terug", async () => {
  const tweede = uitgesteld();
  bootsApiNa((pad) => (paginaUit(pad) === 0 ? json(lijst(0, 21)) : tweede.belofte));
  const scherm = await toon(<LogboekPagina />);

  await naarPagina(scherm, 2);
  expect(rijen(scherm)).toBe(0);

  tweede.geef(json({}, 500));
  await wacht(0);
  expect(tekst(scherm)).toContain("De werklijst is niet opgehaald");

  await naarPagina(scherm, 1);
  expect(tekst(scherm)).not.toContain("De werklijst is niet opgehaald");
  await wacht(0);
  expect(rijen(scherm)).toBe(20);
});

test("mislukt het verversen, dan blijft de laatste stand staan met zijn tijd, tot het weer lukt", async () => {
  let werkt = true;
  bootsApiNa(() => (werkt ? json(lijst(0, 1)) : json({}, 502)));
  const scherm = await toon(<LogboekPagina />);

  werkt = false;
  await wacht(HALVE_MINUUT);
  expect(tekst(scherm)).toContain("Hieronder de stand van 24 dec 2026, 13:00");
  expect(tekst(scherm)).not.toContain("1 geval op de werklijst");
  expect(rijen(scherm)).toBe(1);

  werkt = true;
  await wacht(HALVE_MINUUT);
  expect(tekst(scherm)).not.toContain("De werklijst is niet opgehaald");
  expect(tekst(scherm)).toContain("1 geval op de werklijst");
});
