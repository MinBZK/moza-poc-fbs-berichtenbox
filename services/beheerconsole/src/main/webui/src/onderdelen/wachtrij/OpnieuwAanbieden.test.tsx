import { act } from "react";
import { expect, test } from "vitest";
import type { Rol } from "../../shell/ik";
import { PortaalgegevensProvider } from "../../shell/portaalgegevens";
import { bootsApiNa, json, klik, klikIn, opgesteldNu, tekst, toon, uitgesteld } from "../../test/scherm";
import { WachtrijPagina } from "./WachtrijPagina";

const OPNIEUW = "/api/v1/aanmeldingen/_heraanbieden";

const lijst = (...doelen: string[]) =>
  json({
    aanmeldingen: doelen.map((doel, i) => ({ id: i + 1, doel, wachtSinds: "2026-06-01T11:00:00Z", pogingen: 5, volgendePoging: "2026-06-01T12:00:00Z", oorzaak: "TIMEOUT" })),
    bestemmingen: [...new Set(doelen)].map((doel) => ({ doel, aantal: doelen.filter((d) => d === doel).length })),
    opgesteldOp: opgesteldNu(),
    page: 0,
    pageSize: 20,
    totalElements: doelen.length,
    totalPages: doelen.length > 0 ? 1 : 0,
  });

const knoppen = (scherm: Element) => [...scherm.querySelectorAll("nldd-button")].filter((k) => k.getAttribute("text")?.startsWith("Opnieuw aanbieden"));
const namen = (scherm: Element) => knoppen(scherm).map((k) => k.getAttribute("text"));
const druk = (scherm: Element, nummer = 0) => klikIn(knoppen(scherm)[nummer] ?? null, "button");

async function toonMislukt(rollen: Rol[] = ["meekijker", "beheerder"]) {
  const scherm = await toon(
    <PortaalgegevensProvider paginatitel="Beheer" rollen={rollen}>
      <WachtrijPagina />
    </PortaalgegevensProvider>,
  );

  // Een wachtende aanmelding probeert het magazijn zelf opnieuw.
  expect(tekst(scherm)).toContain("Berichtenuitvraag");
  expect(namen(scherm)).toEqual([]);
  await kies(scherm, "MISLUKT");

  return scherm;
}

const kies = (scherm: Element, status: string) =>
  klik([...scherm.querySelectorAll("nldd-segmented-control-item")].find((i) => i.value === status) ?? null);

const uitkomst = (scherm: Element) => scherm.querySelector('[role="status"] nldd-banner');

/** Het magazijn geeft bij elke volgende vraag om de lijst de volgende uit [lijsten], en daarna steeds de laatste. */
function bootsMagazijnNa(lijsten: string[][], antwoord: () => Response | Promise<Response>) {
  let vraag = 0;

  return bootsApiNa((pad) => {
    if (pad.endsWith(OPNIEUW)) return antwoord();

    return pad.includes("WACHTEND") ? lijst("aanmeld") : lijst(...lijsten[Math.min(vraag++, lijsten.length - 1)]);
  });
}

const verzoeken = (api: ReturnType<typeof bootsApiNa>) => api.mock.calls.filter(([pad]) => pad.endsWith(OPNIEUW)).map(([, opties]) => JSON.parse(String(opties?.body)));

test.each([
  [[], []],
  [["aanmeld"], ["Opnieuw aanbieden aan Berichtenuitvraag"]],
  [["aanmeld", "notificatie", "aanmeld", "archief"], ["Opnieuw aanbieden aan Berichtenuitvraag", "Opnieuw aanbieden aan Notificatieservice", "Opnieuw aanbieden aan archief"]],
])("een beheerder ziet bij %j één knop per bestemming", async (doelen, verwacht) => {
  bootsMagazijnNa([doelen], () => json({ aantal: 1 }));

  expect(namen(await toonMislukt())).toEqual(verwacht);
});

test("ook een bestemming die pas op een volgende pagina staat, heeft een knop", async () => {
  const bestemmingen = [{ doel: "aanmeld", aantal: 20 }, { doel: "notificatie", aantal: 1 }];

  bootsApiNa(async (pad) => {
    const eerste = await lijst(...Array<string>(pad.includes("WACHTEND") ? 1 : 20).fill("aanmeld")).json();

    return json({ ...eerste, bestemmingen, totalElements: 21, totalPages: 2 });
  });

  expect(namen(await toonMislukt())).toEqual(["Opnieuw aanbieden aan Berichtenuitvraag", "Opnieuw aanbieden aan Notificatieservice"]);
});

test("een meekijker ziet de mislukte aanmeldingen, zonder knop", async () => {
  bootsMagazijnNa([["aanmeld"]], () => json({ aantal: 1 }));

  const scherm = await toonMislukt(["meekijker", "logboekinzage"]);

  expect(tekst(scherm)).toContain("Berichtenuitvraag");
  expect(namen(scherm)).toEqual([]);
});

test.each([
  [0, "Er stonden geen mislukte aanmeldingen meer voor Notificatieservice"],
  [1, "1 aanmelding voor Notificatieservice staat weer in de wachtrij"],
  [12, "12 aanmeldingen voor Notificatieservice staan weer in de wachtrij"],
])("na %i aanmeldingen staat er '%s', en is de lijst meteen opnieuw opgehaald", async (aantal, melding) => {
  const api = bootsMagazijnNa([["aanmeld", "notificatie"], []], () => json({ aantal }));
  const scherm = await toonMislukt();

  await druk(scherm, 1);

  expect(verzoeken(api)).toEqual([{ doel: "notificatie" }]);
  expect(scherm.querySelector('[role="status"] nldd-banner[variant="success"]')?.getAttribute("text")).toBe(melding);
  expect(scherm.querySelector("nldd-table")).toBeNull();
  expect(namen(scherm)).toEqual([]);
});

test("een tweede klik terwijl het loopt, stuurt niets", async () => {
  const antwoord = uitgesteld();
  const api = bootsMagazijnNa([["aanmeld", "notificatie"]], () => antwoord.belofte);
  const scherm = await toonMislukt();

  // Twee klikken in één keer: React heeft de knop dan nog niet bijgewerkt.
  await act(async () => {
    for (const _ of [1, 2]) knoppen(scherm)[0].shadowRoot?.querySelector("button")?.click();
  });
  await druk(scherm, 1);

  expect(verzoeken(api)).toEqual([{ doel: "aanmeld" }]);
  expect(knoppen(scherm).map((k) => k.loading)).toEqual([true, false]);
  expect(tekst(scherm)).toContain("De aanmeldingen worden opnieuw aangeboden.");
});

const probleem = (status: number, type: string) => () => json({ type: `urn:fbs:fout:${type}` }, status);

test.each([
  ["geen toegang", probleem(403, "geen-toegang"), "je mag met dit account"],
  ["een weigering met een reden", () => json({ type: "urn:fbs:fout:geen-toegang", detail: "het adres klopt niet" }, 403), "het adres klopt niet"],
  ["een bestemming die niet bestaat", probleem(400, "ongeldig-verzoek"), "er is niets opnieuw aangeboden"],
  ["een antwoord dat te lang duurt", () => Promise.reject(new DOMException("", "TimeoutError")), "het is niet bekend of het gelukt is"],
  ["een verkeerde inrichting", probleem(502, "configuratie-mismatch"), "niet goed op elkaar ingesteld"],
  ["een magazijn dat niet antwoordt", probleem(502, "keten-fout"), "probeer het gerust nog eens"],
  ["een antwoord zonder aantal", () => json({}), "probeer het gerust nog eens"],
  ["een antwoord dat geen JSON is", () => new Response("<html>"), "probeer het gerust nog eens"],
  ["geen verbinding", () => Promise.reject(new TypeError("Failed to fetch")), "de console is niet bereikbaar; het is niet bekend of het gelukt is"],
])("bij %s staat er wat er mis is, en blijft de knop staan", async (_geval, antwoord, melding) => {
  bootsMagazijnNa([["aanmeld"]], antwoord);

  const scherm = await toonMislukt();

  await druk(scherm);

  expect(scherm.querySelector('nldd-banner[variant="success"]')).toBeNull();
  expect(tekst(scherm)).toContain("Opnieuw aanbieden aan Berichtenuitvraag gaf een fout");
  expect(tekst(scherm)).toContain(melding);
  expect(namen(scherm)).toHaveLength(1);
});

test("is de sessie verlopen, dan is er zeker niets gebeurd", async () => {
  bootsMagazijnNa([["aanmeld"]], () => ({ type: "opaqueredirect", status: 0 }) as Response);

  const scherm = await toonMislukt();

  await druk(scherm);

  expect(tekst(scherm)).toContain("sessie is verlopen");
  expect(tekst(scherm)).not.toContain("niet bekend of het gelukt is");
});

test("bleef alleen het antwoord weg, dan zegt het scherm dat er niets meer mislukt is", async () => {
  bootsMagazijnNa([["aanmeld", "notificatie"], ["notificatie"]], () => json({}, 502));

  const scherm = await toonMislukt();

  await druk(scherm);

  expect(namen(scherm)).toEqual(["Opnieuw aanbieden aan Notificatieservice"]);
  expect(tekst(scherm)).not.toContain("aan Berichtenuitvraag gaf een fout");
  expect(uitkomst(scherm)?.getAttribute("text")).toBe("Er staan geen mislukte aanmeldingen meer voor Berichtenuitvraag");
});

test("wie tijdens het verzoek naar Wachtend wisselt, ziet de uitkomst toch", async () => {
  const antwoord = uitgesteld();

  bootsMagazijnNa([["aanmeld"]], () => antwoord.belofte);

  const scherm = await toonMislukt();

  await druk(scherm);
  await kies(scherm, "WACHTEND");
  await act(async () => antwoord.geef(json({}, 502)));

  expect(namen(scherm)).toEqual([]);
  expect(uitkomst(scherm)?.getAttribute("text")).toBe("Opnieuw aanbieden aan Berichtenuitvraag gaf een fout");
});

test("lukt het aanbieden, maar het ophalen van de lijst daarna niet, dan staan beide er", async () => {
  let aangeboden = false;

  bootsApiNa((pad) => {
    if (pad.endsWith(OPNIEUW)) {
      aangeboden = true;

      return json({ aantal: 2 });
    }

    return aangeboden ? json({}, 502) : lijst("aanmeld");
  });

  const scherm = await toonMislukt();

  await druk(scherm);

  expect(uitkomst(scherm)?.getAttribute("text")).toContain("2 aanmeldingen voor Berichtenuitvraag staan weer");
  expect(tekst(scherm)).toContain("De wachtrij is niet opgehaald");
});

test("na een fout kan het nog eens, en dan verdwijnt de fout meteen", async () => {
  const tweede = uitgesteld();
  let keer = 0;
  const api = bootsMagazijnNa([["aanmeld"]], () => (keer++ === 0 ? json({}, 502) : tweede.belofte));
  const scherm = await toonMislukt();

  await druk(scherm);
  expect(tekst(scherm)).toContain("gaf een fout");

  await druk(scherm);
  expect(tekst(scherm)).not.toContain("gaf een fout");

  await act(async () => tweede.geef(json({ aantal: 2 })));
  expect(verzoeken(api)).toHaveLength(2);
  expect(tekst(scherm)).toContain("2 aanmeldingen voor Berichtenuitvraag staan weer in de wachtrij");
});
