import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, klikIn, tekst, toon, uitgesteld, wacht } from "../../test/scherm";
import { AfhankelijkhedenPagina } from "./AfhankelijkhedenPagina";

const GOED = "Alle diensten waren het laatste kwartier bereikbaar";
const STUK = "Bij een of meer diensten mislukten de laatste aanroepen";
const HALVE_MINUUT = 30_000;

const bereikbaar = { naam: "profielservice", stand: "BEREIKBAAR", percentageMislukt: 0 };
const lijst = (afhankelijkheden: object[], extra: object = {}) => ({ ingericht: true, omgeving: "test", afhankelijkheden, ...extra });

const toonMet = (...afhankelijkheden: object[]) => {
  bootsApiNa(() => json(lijst(afhankelijkheden)));

  return toon(<AfhankelijkhedenPagina />);
};
const banners = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-banner")].map((b) => [b.variant, b.text, b.getAttribute("supporting-text")]);
const rijen = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-table-row:not([slot])")].map((rij) =>
    [...rij.querySelectorAll("nldd-text-cell")].flatMap((c) => [c.getAttribute("text"), c.getAttribute("supporting-text")]),
  );

beforeEach(() => {
  vi.useFakeTimers({ now: new Date("2026-06-01T12:00:00Z") });
});

test("zonder monitoring is er een neutrale melding en geen tabel", async () => {
  bootsApiNa(() => json({ ...lijst([]), ingericht: false }));

  const scherm = await toon(<AfhankelijkhedenPagina />);

  expect(banners(scherm)).toEqual([
    ["neutral", "De afhankelijkheden zijn hier niet te zien", expect.stringContaining("BEHEERPORTAAL_PROMETHEUS_URL")],
  ]);
  expect(scherm.querySelector("nldd-table")).toBeNull();
});

test("zonder meetgegevens noemt de waarschuwing de omgeving", async () => {
  expect(banners(await toonMet())).toEqual([
    ["warning", "Er zijn geen meetgegevens van je magazijn", expect.stringContaining("omgeving test")],
  ]);
});

test("elke stand heeft zijn eigen tekst, en een onbekende dienst of oorzaak blijft leesbaar", async () => {
  const scherm = await toonMet(
    bereikbaar,
    { naam: "aanmeld", stand: "BEREIKBAAR", percentageMislukt: 4 },
    { naam: "notificatie", stand: "STORING_BIJ_DIENST", percentageMislukt: 100, oorzaak: "timeout" },
    { naam: "archief", stand: "FOUT_IN_KOPPELING", percentageMislukt: 100, oorzaak: "nieuw" },
    { naam: "postkamer", stand: "FOUT_IN_KOPPELING", percentageMislukt: 100, oorzaak: "netwerkfout" },
    { naam: "balie", stand: "FOUT_IN_KOPPELING", percentageMislukt: 100, oorzaak: "http_fout" },
    { naam: "receptie", stand: "STORING_BIJ_DIENST", percentageMislukt: 100, oorzaak: "netwerkfout" },
    { naam: "register", stand: "GEEN_AANROEPEN" },
  );

  expect(rijen(scherm)).toEqual([
    ["Profielservice", expect.stringContaining("aanleveren"), "Bereikbaar", null],
    ["Berichtenuitvraag", expect.stringContaining("opnieuw ophalen"), "Wisselend bereikbaar", "4% van de aanroepen mislukte"],
    ["Notificatieservice", expect.stringContaining("notificatie"), "Storing bij de dienst", "Er kwam niet op tijd een antwoord"],
    ["archief", null, "Fout in de eigen koppeling", "Oorzaak: nieuw"],
    ["postkamer", null, "Fout in de eigen koppeling", "Er kwam geen verbinding tot stand, of ze viel weg"],
    ["balie", null, "Fout in de eigen koppeling", expect.stringContaining("nam het verzoek niet aan")],
    ["receptie", null, "Storing bij de dienst", expect.stringContaining("Controleer ook of het ingestelde adres klopt")],
    ["register", null, "Niet bekend", expect.stringContaining("geen aanroepen gemeten")],
  ]);
  expect(tekst(scherm)).toContain("Gemeten in de omgeving test.");
});

test("mislukten alleen de laatste aanroepen, dan staat erbij dat het eerder nog lukte", async () => {
  const scherm = await toonMet(
    { naam: "profielservice", stand: "STORING_BIJ_DIENST", percentageMislukt: 3, oorzaak: "timeout" },
    { naam: "aanmeld", stand: "FOUT_IN_KOPPELING", percentageMislukt: 99, oorzaak: "tls_fout" },
    { naam: "notificatie", stand: "STORING_BIJ_DIENST", percentageMislukt: 40 },
  );

  expect(rijen(scherm).map((rij) => rij.slice(2))).toEqual([
    ["Storing bij de dienst", "Er kwam niet op tijd een antwoord. Eerder dit kwartier lukte het nog"],
    ["Fout in de eigen koppeling", "De beveiligde verbinding lukte niet. Eerder dit kwartier lukte het nog"],
    ["Storing bij de dienst", "Eerder dit kwartier lukte het nog"],
  ]);
  expect(banners(scherm)).toEqual([["critical", STUK, "Profielservice, Berichtenuitvraag, Notificatieservice"]]);
});

test("het oordeel volgt de ergste stand en noemt de diensten", async () => {
  const deels = { ...bereikbaar, naam: "aanmeld", percentageMislukt: 1 };
  const stil = { naam: "notificatie", stand: "GEEN_AANROEPEN" };
  const storing = { naam: "a", stand: "STORING_BIJ_DIENST" };
  const koppeling = { naam: "b", stand: "FOUT_IN_KOPPELING" };

  expect(banners(await toonMet(bereikbaar))).toEqual([["success", GOED, null]]);
  expect(banners(await toonMet(bereikbaar, stil))).toEqual([["neutral", expect.stringContaining("Niet van elke dienst"), "Notificatieservice"]]);
  expect(banners(await toonMet(deels, stil))).toEqual([["warning", "Een deel van de aanroepen mislukte", "Berichtenuitvraag"]]);
  expect(banners(await toonMet(deels, storing, koppeling))).toEqual([["critical", STUK, "a, b"]]);
  expect(banners(await toonMet(stil, storing))).toEqual([["critical", STUK, "a"]]);
});

test("de link naar het dashboard staat er alleen als er een is", async () => {
  const link = (scherm: Element) => scherm.querySelector("nldd-link")?.getAttribute("href");

  expect(link(await toonMet(bereikbaar))).toBeUndefined();

  bootsApiNa(() => json(lijst([], { dashboardUrl: "https://grafana.example/d/x" })));

  expect(link(await toon(<AfhankelijkhedenPagina />))).toBe("https://grafana.example/d/x");
});

test("valt de monitoring weg, dan blijft de oude stand staan met zijn tijd, zonder oordeel", async () => {
  let stuk = false;

  bootsApiNa(() => (stuk ? json({ type: "urn:fbs:fout:keten-fout" }, 502) : json(lijst([bereikbaar]))));

  const scherm = await toon(<AfhankelijkhedenPagina />);

  await wacht(2 * HALVE_MINUUT);
  stuk = true;
  await wacht(4 * HALVE_MINUUT);

  expect(banners(scherm)).toEqual([
    ["critical", "De afhankelijkheden zijn niet opgehaald", expect.stringContaining("Hieronder de stand van 1 jun 2026, 14:01.")],
  ]);
  expect(rijen(scherm)).toHaveLength(1);

  stuk = false;
  await wacht(HALVE_MINUUT);

  expect(banners(scherm)).toEqual([["success", GOED, null]]);
});

test("was er nog geen stand om te tonen, dan verwijst de fout er ook niet naar", async () => {
  let stuk = false;

  bootsApiNa(() => (stuk ? json({}, 500) : json(lijst([]))));

  const scherm = await toon(<AfhankelijkhedenPagina />);

  stuk = true;
  await wacht(HALVE_MINUUT);

  expect(banners(scherm)).toEqual([["critical", "De afhankelijkheden zijn niet opgehaald", "het portaal kon de afhankelijkheden niet ophalen (500)"]]);
});

test.each([
  ["antwoord", () => json(lijst([{ naam: "a", stand: "GEEN_AANROEPEN" }]))],
  ["een fout", () => json({}, 500)],
])("een ouder verzoek dat later klaar is, wijzigt niets: %s", async (_, laat) => {
  const traag = uitgesteld();
  let eerste = true;

  bootsApiNa(() => {
    if (!eerste) return json(lijst([bereikbaar]));

    eerste = false;

    return traag.belofte;
  });

  const scherm = await toon(<AfhankelijkhedenPagina />);

  expect(tekst(scherm)).toContain("De afhankelijkheden worden opgehaald.");

  await wacht(HALVE_MINUUT);
  traag.geef(laat());
  await wacht(0);

  expect(banners(scherm)).toEqual([["success", GOED, null]]);
  expect(tekst(scherm)).toContain("De afhankelijkheden zijn opgehaald.");
});

test("in de pauze staat er van wanneer de stand is, en na een fout hoe het verder kan", async () => {
  const pauzeer = (scherm: Element) => klikIn(scherm.querySelector("nldd-button"), "button");
  const goed = await toonMet(bereikbaar);

  await pauzeer(goed);

  expect(tekst(goed)).toContain("Je ziet de stand van 1 jun 2026, 14:00;");

  bootsApiNa(() => json({}, 500));

  const stuk = await toon(<AfhankelijkhedenPagina />);

  await pauzeer(stuk);

  expect(tekst(stuk)).toContain("Hervat het verversen om het opnieuw te proberen.");
});

test("lukt het eerste verzoek niet, dan staat er geen tabel en geen stand", async () => {
  bootsApiNa(() => json({ type: "urn:fbs:fout:configuratie-mismatch" }, 502));

  const scherm = await toon(<AfhankelijkhedenPagina />);

  expect(banners(scherm)).toEqual([["critical", "De afhankelijkheden zijn niet opgehaald", expect.stringContaining("weigert het portaal")]]);
  expect(tekst(scherm)).not.toContain("Laatste kwartier");
});

test("een stand die dit scherm niet kent, breekt het scherm niet", async () => {
  const scherm = await toonMet(bereikbaar, { naam: "aanmeld", stand: "NIEUW" });

  expect(banners(scherm)).toEqual([["warning", "Dit scherm kent niet elke stand", "Berichtenuitvraag"]]);
  expect(rijen(scherm)[1].slice(2)).toEqual(["Niet bekend", expect.stringContaining("kent deze stand niet")]);
});
