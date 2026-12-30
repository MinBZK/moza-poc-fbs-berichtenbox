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
  await klik([...scherm.querySelectorAll("nldd-segmented-control-item")].find((i) => i.value === "MISLUKT") ?? null);

  return scherm;
}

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

  await druk(scherm);
  await druk(scherm);
  await druk(scherm, 1);

  expect(verzoeken(api)).toEqual([{ doel: "aanmeld" }]);
  expect(tekst(scherm)).toContain("De aanmeldingen worden opnieuw aangeboden.");
});

const probleem = (status: number, type: string) => () => json({ type: `urn:fbs:fout:${type}` }, status);

test.each([
  ["geen toegang", probleem(403, "geen-toegang"), "je mag met dit account"],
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
