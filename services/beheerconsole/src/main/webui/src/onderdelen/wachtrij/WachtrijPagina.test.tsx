import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, klik, meld, tekst, toon, wacht } from "../../test/scherm";
import { WachtrijPagina } from "./WachtrijPagina";

const NU = new Date("2026-06-01T12:00:00Z");
const HALVE_MINUUT = 30_000;

const lijst = (pagina: number, totaal: number, extra: object = {}) => {
  const van = pagina * 20;

  return {
    aanmeldingen: Array.from({ length: Math.max(0, Math.min(20, totaal - van)) }, (_, i) => ({
      id: van + i + 1,
      doel: "aanmeld",
      wachtSinds: "2026-06-01T11:00:00Z",
      pogingen: 0,
      volgendePoging: "2026-06-01T12:05:00Z",
      ...extra,
    })),
    page: pagina,
    pageSize: 20,
    totalElements: totaal,
    totalPages: Math.ceil(totaal / 20),
  };
};

const paginaUit = (pad: string) => Number(new URL(pad, "http://x").searchParams.get("page"));
const nummers = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-text-cell[row-header]")].map((c) => c.getAttribute("supporting-text"));
const naarPagina = (scherm: Element, page: number) =>
  meld(scherm.querySelector("nldd-pagination"), new CustomEvent("page-change", { detail: { page } }));
const kies = (scherm: Element, value: string) =>
  meld(scherm.querySelector("nldd-segmented-control"), new CustomEvent("change", { detail: { value } }));
const verversknop = (scherm: Element) => scherm.querySelector("nldd-button");

beforeEach(() => {
  vi.useFakeTimers({ now: NU });
});

test.each([
  [0, "Er wachten geen aanmeldingen", 0],
  [1, "Er wacht 1 aanmelding", 1],
  [3, "Er wachten 3 aanmeldingen", 3],
])("%i wachtende aanmeldingen: '%s'", async (totaal, samenvatting, rijen) => {
  bootsApiNa(() => json(lijst(0, totaal)));

  const scherm = await toon(<WachtrijPagina />);

  expect(tekst(scherm)).toContain(samenvatting);
  expect(nummers(scherm)).toHaveLength(rijen);
  expect(scherm.querySelector("nldd-pagination")).toBeNull();
});

test.each([
  ["2026-06-01T11:59:30Z", "minder dan een minuut"],
  ["2026-06-01T11:59:00Z", "1 minuut"],
  ["2026-06-01T11:01:00Z", "59 minuten"],
  ["2026-06-01T11:00:00Z", "1 uur"],
  ["2026-05-30T12:01:00Z", "47 uur"],
  ["2026-05-30T12:00:00Z", "2 dagen"],
])("wacht sinds %s heet '%s'", async (wachtSinds, leeftijd) => {
  bootsApiNa(() => json(lijst(0, 1, { wachtSinds })));

  const scherm = await toon(<WachtrijPagina />);

  expect([...scherm.querySelectorAll("nldd-text-cell")].map((c) => c.getAttribute("supporting-text"))).toContain(leeftijd);
});

test("bladeren vraagt de volgende pagina, en toont tijdens het laden geen oude rijen", async () => {
  let geef: (antwoord: Response) => void = () => {};
  bootsApiNa((pad) => (paginaUit(pad) === 0 ? json(lijst(0, 21)) : new Promise((klaar) => (geef = klaar))));
  const scherm = await toon(<WachtrijPagina />);

  await naarPagina(scherm, 2);

  expect(nummers(scherm)).toEqual([]);
  expect(scherm.querySelector('p[role="status"]')?.textContent).toBe("De wachtrij wordt opgehaald.");

  geef(json(lijst(1, 21)));
  await wacht(0);

  expect(nummers(scherm)).toEqual(["nummer 21"]);
  expect(scherm.querySelector('p[role="status"]')?.textContent).toBe("Pagina 2 van 2 is opgehaald.");
});

test("na een fout bij het bladeren is er een weg terug", async () => {
  bootsApiNa((pad) => (paginaUit(pad) === 0 ? json(lijst(0, 21)) : json({}, 500)));
  const scherm = await toon(<WachtrijPagina />);

  await naarPagina(scherm, 2);
  await wacht(0);
  expect(tekst(scherm)).toContain("De wachtrij is niet opgehaald");

  await naarPagina(scherm, 1);
  await wacht(0);

  expect(tekst(scherm)).not.toContain("De wachtrij is niet opgehaald");
  expect(nummers(scherm)).toHaveLength(20);
});

test("is de wachtrij korter geworden, dan opent de laatste pagina die er nog is", async () => {
  let totaal = 41;
  bootsApiNa((pad) => json(lijst(paginaUit(pad), totaal)));
  const scherm = await toon(<WachtrijPagina />);
  await naarPagina(scherm, 3);
  await wacht(0);
  expect(nummers(scherm)).toEqual(["nummer 41"]);

  totaal = 21;
  await wacht(HALVE_MINUUT);

  expect(nummers(scherm)).toEqual(["nummer 21"]);
});

test("een laat antwoord op de vorige keuze overschrijft de nieuwe niet", async () => {
  let geef: (antwoord: Response) => void = () => {};
  bootsApiNa((pad) => (pad.includes("WACHTEND") ? new Promise((klaar) => (geef = klaar)) : json(lijst(0, 2))));
  const scherm = await toon(<WachtrijPagina />);
  await kies(scherm, "MISLUKT");
  await wacht(0);

  geef(json(lijst(0, 5)));
  await wacht(0);

  expect(tekst(scherm)).toContain("2 aanmeldingen zijn definitief mislukt");
  expect(nummers(scherm)).toHaveLength(2);
});

test("mislukt het verversen, dan blijft de laatste stand staan met zijn tijd", async () => {
  let werkt = true;
  bootsApiNa(() => (werkt ? json(lijst(0, 1)) : json({}, 502)));
  const scherm = await toon(<WachtrijPagina />);

  werkt = false;
  await wacht(HALVE_MINUUT);

  expect(tekst(scherm)).toContain("Hieronder de stand van 14:00.");
  expect(nummers(scherm)).toHaveLength(1);
});

test("elke halve minuut ververst het scherm, tot de gebruiker pauzeert", async () => {
  const api = bootsApiNa(() => json(lijst(0, 1)));
  const scherm = await toon(<WachtrijPagina />);
  expect(api).toHaveBeenCalledTimes(1);

  await wacht(HALVE_MINUUT);
  expect(api).toHaveBeenCalledTimes(2);

  await klik(verversknop(scherm));
  await wacht(10 * HALVE_MINUUT);

  expect(api).toHaveBeenCalledTimes(2);
  expect(tekst(scherm)).toContain("Het verversen staat stil. Dit is de stand van 14:00.");
  expect(verversknop(scherm)?.getAttribute("text")).toBe("Verversen hervatten");
});

test("hervatten haalt meteen een verse stand en ververst daarna weer", async () => {
  let totaal = 1;
  const api = bootsApiNa(() => json(lijst(0, totaal)));
  const scherm = await toon(<WachtrijPagina />);
  await klik(verversknop(scherm));
  await wacht(HALVE_MINUUT);

  totaal = 2;
  await klik(verversknop(scherm));
  await wacht(0);
  expect(nummers(scherm)).toHaveLength(2);
  expect(api).toHaveBeenCalledTimes(2);

  await wacht(HALVE_MINUUT);
  expect(api).toHaveBeenCalledTimes(3);
});

test("ook met het verversen op pauze werkt bladeren, zonder het weer aan te zetten", async () => {
  const api = bootsApiNa((pad) => json(lijst(paginaUit(pad), 21)));
  const scherm = await toon(<WachtrijPagina />);
  await klik(verversknop(scherm));

  await naarPagina(scherm, 2);
  await wacht(10 * HALVE_MINUUT);

  expect(nummers(scherm)).toEqual(["nummer 21"]);
  expect(api).toHaveBeenCalledTimes(2);
});
