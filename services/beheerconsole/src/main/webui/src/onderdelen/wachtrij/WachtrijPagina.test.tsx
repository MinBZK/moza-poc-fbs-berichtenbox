import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, klik, klikIn, opgesteldNu, tekst, toon, uitgesteld, wacht } from "../../test/scherm";
import { WachtrijPagina } from "./WachtrijPagina";

const NU = new Date("2026-06-01T12:00:00Z");
const HALVE_MINUUT = 30_000;

const lijst = (pagina: number, totaal: number, extra: object = {}) => {
  const van = pagina * 20;

  return {
    bestemmingen: totaal > 0 ? [{ doel: "aanmeld", aantal: totaal }] : [],
    aanmeldingen: Array.from({ length: Math.max(0, Math.min(20, totaal - van)) }, (_, i) => ({
      id: van + i + 1,
      doel: "aanmeld",
      wachtSinds: "2026-06-01T11:00:00Z",
      pogingen: 0,
      volgendePoging: "2026-06-01T12:05:00Z",
      ...extra,
    })),
    opgesteldOp: opgesteldNu(),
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
  klikIn(scherm.querySelector("nldd-pagination"), `[aria-label="Ga naar pagina ${page}"]`);
const kies = (scherm: Element, value: string) =>
  klik([...scherm.querySelectorAll("nldd-segmented-control-item")].find((i) => i.value === value) ?? null);
const verversknop = (scherm: Element) => scherm.querySelector("nldd-button");
const klikVerversen = (scherm: Element) => klikIn(verversknop(scherm), "button");
// De eerste statusmelding is die van het verversen.
const voortgang = (scherm: Element) => [...scherm.querySelectorAll('p[role="status"]')].at(-1)?.textContent;
const vraagt = (pad: string) => new URL(pad, "http://x").search;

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
  expect(voortgang(scherm)).toBe("De wachtrij wordt opgehaald.");

  geef(json(lijst(1, 21)));
  await wacht(0);

  expect(nummers(scherm)).toEqual(["nummer 21"]);
  expect(voortgang(scherm)).toBe("Pagina 2 van 2 is opgehaald.");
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

  totaal = 0;
  await wacht(HALVE_MINUUT);
  expect(voortgang(scherm)).toBe("Pagina 1 van 1 is opgehaald.");
  expect(tekst(scherm)).toContain("Er wachten geen aanmeldingen");
});

test.each([1, 3])("een andere keuze vanaf pagina %i begint vooraan, zonder de oude rijen, en bladert binnen die keuze", async (vanaf) => {
  const mislukt = uitgesteld();
  const api = bootsApiNa((pad) => {
    if (vraagt(pad) === "?status=MISLUKT&page=0") return mislukt.belofte;

    return json(lijst(paginaUit(pad), 41));
  });
  const scherm = await toon(<WachtrijPagina />);
  await naarPagina(scherm, vanaf);
  await wacht(0);

  await kies(scherm, "MISLUKT");
  expect(vraagt(api.mock.lastCall![0])).toBe("?status=MISLUKT&page=0");
  expect(nummers(scherm)).toEqual([]);

  mislukt.geef(json(lijst(0, 41)));
  await wacht(0);
  await naarPagina(scherm, 2);

  expect(vraagt(api.mock.lastCall![0])).toBe("?status=MISLUKT&page=1");

  await kies(scherm, "WACHTEND");
  expect(vraagt(api.mock.lastCall![0])).toBe("?status=WACHTEND&page=0");
});

test("een late fout van de vorige keuze staat niet bij de nieuwe", async () => {
  const oud = uitgesteld();
  bootsApiNa((pad) => (pad.includes("WACHTEND") ? oud.belofte : json(lijst(0, 2))));
  const scherm = await toon(<WachtrijPagina />);
  await kies(scherm, "MISLUKT");
  await wacht(0);

  oud.geef(json({}, 500));
  await wacht(0);

  expect(tekst(scherm)).not.toContain("De wachtrij is niet opgehaald");
});

test("een laat antwoord op een verversing van de vorige keuze telt niet meer", async () => {
  const oud = uitgesteld();
  let wachtend = 0;
  bootsApiNa((pad) => {
    if (pad.includes("MISLUKT")) return json(lijst(0, 2));

    return ++wachtend === 1 ? json(lijst(0, 1)) : oud.belofte;
  });
  const scherm = await toon(<WachtrijPagina />);
  await wacht(HALVE_MINUUT);
  await kies(scherm, "MISLUKT");
  await wacht(0);

  oud.geef(json(lijst(0, 5)));
  await wacht(0);

  expect(nummers(scherm)).toHaveLength(2);
});

test.each([
  [0, "Er zijn geen definitief mislukte aanmeldingen"],
  [1, "1 aanmelding is definitief mislukt"],
])("%i mislukte aanmeldingen: '%s'", async (totaal, samenvatting) => {
  bootsApiNa(() => json(lijst(0, totaal)));
  const scherm = await toon(<WachtrijPagina />);

  await kies(scherm, "MISLUKT");
  await wacht(0);

  expect(tekst(scherm)).toContain(samenvatting);
});

test.each([
  [{ oorzaak: "TLS_FOUT", pogingen: 1 }, "De beveiligde verbinding met de bestemming lukte niet", null],
  [{ oorzaak: "ONLEESBAAR", pogingen: 1 }, "De opgeslagen gegevens van de aanmelding of het bericht kloppen niet", null],
  [{ oorzaak: "NIEUW", pogingen: 1 }, "Een oorzaak die dit portaal niet kent", null],
  [{ oorzaak: "HTTP_FOUT", pogingen: 1, httpStatus: 503 }, "De bestemming gaf een foutantwoord", "HTTP-status 503"],
  [{ pogingen: 0 }, "Nog geen mislukte poging", null],
  [{ pogingen: 2 }, "Niet vastgelegd", null],
])("een rij met %j toont '%s'", async (extra, fout, status) => {
  bootsApiNa(() => json(lijst(0, 1, extra)));

  const scherm = await toon(<WachtrijPagina />);
  const cel = scherm.querySelectorAll("nldd-table-row:not([slot]) nldd-text-cell")[3];

  expect(cel.getAttribute("text")).toBe(fout);
  expect(cel.getAttribute("supporting-text")).toBe(status);
});

test.each([
  ["aanmeld", "Berichtenuitvraag"],
  ["notificatie", "Notificatieservice"],
  ["nieuw-doel", "nieuw-doel"],
])("de bestemming %s heet '%s'", async (doel, naam) => {
  bootsApiNa(() => json(lijst(0, 1, { doel })));

  const scherm = await toon(<WachtrijPagina />);

  expect(scherm.querySelector("nldd-text-cell[row-header]")?.getAttribute("text")).toBe(naam);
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

  expect(tekst(scherm)).toContain("Hieronder de stand van 1 jun 2026, 14:00.");
  expect(nummers(scherm)).toHaveLength(1);
});

test("elke halve minuut ververst het scherm, tot de gebruiker pauzeert", async () => {
  const api = bootsApiNa(() => json(lijst(0, 1)));
  const scherm = await toon(<WachtrijPagina />);
  expect(api).toHaveBeenCalledTimes(1);

  await wacht(HALVE_MINUUT - 1);
  expect(api).toHaveBeenCalledTimes(1);
  await wacht(1);
  expect(api).toHaveBeenCalledTimes(2);

  await klikVerversen(scherm);
  await wacht(10 * HALVE_MINUUT);

  expect(api).toHaveBeenCalledTimes(2);
  expect(tekst(scherm)).toContain("Je ziet de stand van 1 jun 2026, 14:00;");
  expect(verversknop(scherm)?.getAttribute("text")).toBe("Verversen hervatten");
});

test("hervatten haalt meteen een verse stand en ververst daarna weer", async () => {
  let totaal = 1;
  const api = bootsApiNa(() => json(lijst(0, totaal)));
  const scherm = await toon(<WachtrijPagina />);
  await klikVerversen(scherm);
  await wacht(HALVE_MINUUT);

  totaal = 2;
  await klikVerversen(scherm);
  await wacht(0);
  expect(nummers(scherm)).toHaveLength(2);
  expect(api).toHaveBeenCalledTimes(2);

  await wacht(HALVE_MINUUT);
  expect(api).toHaveBeenCalledTimes(3);
});

test("ook met het verversen op pauze werkt bladeren, zonder het weer aan te zetten", async () => {
  const api = bootsApiNa((pad) => json(lijst(paginaUit(pad), 21)));
  const scherm = await toon(<WachtrijPagina />);
  await klikVerversen(scherm);

  await naarPagina(scherm, 2);
  await wacht(10 * HALVE_MINUUT);

  expect(nummers(scherm)).toEqual(["nummer 21"]);
  expect(api).toHaveBeenCalledTimes(2);
});

test("wacht de oudste meer dan een kwartier, dan waarschuwt de balk, ook op een volgende pagina", async () => {
  bootsApiNa((pad) => {
    const pagina = paginaUit(pad);

    return json(lijst(pagina, 40, { wachtSinds: pagina === 0 ? "2026-06-01T11:00:00Z" : "2026-06-01T11:59:00Z" }));
  });

  const scherm = await toon(<WachtrijPagina />);
  const balk = () => scherm.querySelector("nldd-banner");

  expect([balk()?.variant, balk()?.getAttribute("supporting-text")]).toEqual(["warning", "De oudste wacht 1 uur"]);

  await naarPagina(scherm, 2);
  expect(nummers(scherm)).toHaveLength(20);
  expect([balk()?.variant, balk()?.getAttribute("supporting-text")]).toEqual(["warning", "De oudste wacht 1 uur"]);
});

// De computer van de beheerder loopt een uur voor of achter op de console.
test.each(["2026-06-01T11:00:00Z", "2026-06-01T13:00:00Z"])("de klok van de browser (%s) telt niet mee voor de wachttijd", async (browser) => {
  vi.setSystemTime(new Date(browser));
  let wachtSinds = "2026-06-01T11:44:00Z";
  let opgesteldOp = NU.toISOString();
  bootsApiNa(() => json({ ...lijst(0, 1, { wachtSinds }), opgesteldOp }));
  const scherm = await toon(<WachtrijPagina />);
  const stand = () => {
    const balk = scherm.querySelector("nldd-banner");
    const rij = [...scherm.querySelectorAll("nldd-table-row:not([slot]) nldd-text-cell")][1];

    return [balk?.variant, balk?.getAttribute("supporting-text"), rij.getAttribute("supporting-text")];
  };
  expect(stand()).toEqual(["warning", "De oudste wacht 16 minuten", "16 minuten"]);

  wachtSinds = "2026-06-01T11:46:00Z";
  opgesteldOp = "2026-06-01T12:00:00.001Z";
  await wacht(HALVE_MINUUT);
  expect(stand()).toEqual(["neutral", "De oudste wacht 14 minuten", "14 minuten"]);

  await klikVerversen(scherm);
  expect(tekst(scherm)).toContain("Je ziet de stand van 1 jun 2026, 14:00;");
});

test("op een volgende pagina loopt de wachttijd van de oudste niet door", async () => {
  bootsApiNa((pad) => json(lijst(paginaUit(pad), 21, { wachtSinds: "2026-06-01T11:59:00Z" })));
  const scherm = await toon(<WachtrijPagina />);

  await naarPagina(scherm, 2);
  await wacht(40 * HALVE_MINUUT);

  const balk = scherm.querySelector("nldd-banner");
  expect(nummers(scherm)).toEqual(["nummer 21"]);
  expect([balk?.variant, balk?.getAttribute("supporting-text")]).toEqual(["neutral", "De oudste wacht 1 minuut"]);
});

test("is de oudste verwerkt, dan geldt de volgende", async () => {
  let wachtSinds = "2026-06-01T11:00:00Z";
  bootsApiNa(() => json(lijst(0, 1, { wachtSinds })));
  const scherm = await toon(<WachtrijPagina />);
  const balk = () => scherm.querySelector("nldd-banner");
  expect(balk()?.variant).toBe("warning");

  wachtSinds = "2026-06-01T11:58:30Z";
  await wacht(HALVE_MINUUT);

  expect([balk()?.variant, balk()?.getAttribute("supporting-text")]).toEqual(["neutral", "De oudste wacht 2 minuten"]);
});
