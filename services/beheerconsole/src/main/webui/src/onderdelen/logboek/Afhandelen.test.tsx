import { act } from "react";
import { expect, test } from "vitest";
import type { Rol } from "../../shell/ik";
import { PortaalgegevensProvider } from "../../shell/portaalgegevens";
import { bootsApiNa, json, klik, klikIn, tekst, toon, uitgesteld } from "../../test/scherm";
import { LogboekPagina } from "./LogboekPagina";

const AFHANDELEN = "/api/v1/logboekafwijkingen/_afhandelen";

const lijst = (ids: number[], extra: object = {}) =>
  json({
    afwijkingen: ids.map((id) => ({ id, opgetredenOp: "2026-12-24T09:00:00Z", soort: "OPSLAG_ONZEKER", betreft: `betreft-${id}`, ...extra })),
    page: 0,
    pageSize: 20,
    totalElements: ids.length,
    totalPages: ids.length > 0 ? 1 : 0,
  });

/** Bij elke volgende vraag om de open gevallen de volgende uit [open], en daarna steeds de laatste. */
function bootsMagazijnNa(open: number[][], antwoord: () => Response | Promise<Response> = () => json({ wasAlAfgehandeld: false })) {
  let vraag = 0;

  return bootsApiNa((pad) => {
    if (pad.endsWith(AFHANDELEN)) return antwoord();

    return pad.includes("status=OPEN") ? lijst(open[Math.min(vraag++, open.length - 1)]) : lijst([3], { afgehandeldOp: "2026-12-25T10:30:00Z" });
  });
}

const toonPagina = (rollen: Rol[] = ["meekijker", "beheerder"]) =>
  toon(
    <PortaalgegevensProvider paginatitel="Beheer" rollen={rollen}>
      <LogboekPagina />
    </PortaalgegevensProvider>,
  );

const knoppen = (scherm: Element) => [...scherm.querySelectorAll("nldd-button")].filter((k) => k.getAttribute("text") === "Afhandelen");
const namen = (scherm: Element) => knoppen(scherm).map((k) => k.getAttribute("accessible-label"));
const druk = (scherm: Element, nummer = 0) => klikIn(knoppen(scherm)[nummer] ?? null, "button");
const kies = (scherm: Element, status: string) =>
  klik([...scherm.querySelectorAll("nldd-segmented-control-item")].find((i) => i.value === status) ?? null);
const uitkomst = (scherm: Element) => scherm.querySelector('[role="status"] nldd-banner');
const verzoeken = (api: ReturnType<typeof bootsApiNa>) => api.mock.calls.filter(([pad]) => pad.endsWith(AFHANDELEN)).map(([, opties]) => JSON.parse(String(opties?.body)));

test.each([[[]], [[7]], [[7, 5, 4]]])("een beheerder ziet bij %j een knop per geval", async (ids) => {
  bootsMagazijnNa([ids]);

  expect(namen(await toonPagina())).toEqual(ids.map((id) => `Afhandelen: geval ${id}`));
});

test("een meekijker ziet de gevallen, zonder knop", async () => {
  bootsMagazijnNa([[7]]);

  const scherm = await toonPagina(["meekijker", "logboekinzage"]);

  expect(tekst(scherm)).toContain("betreft-7");
  expect(namen(scherm)).toEqual([]);
  expect(tekst(scherm)).not.toContain("Hersteld?");
});

test("bij de afgehandelde gevallen staat wanneer dat was, zonder knop", async () => {
  bootsMagazijnNa([[7]]);

  const scherm = await toonPagina();

  await kies(scherm, "AFGEHANDELD");

  expect(tekst(scherm)).toContain("geval 3");
  expect(tekst(scherm)).toContain("25 dec 2026, 11:30");
  expect(tekst(scherm)).not.toContain("geval 7");
  expect(namen(scherm)).toEqual([]);
});

test("zonder afgehandelde gevallen zegt het scherm dat", async () => {
  bootsApiNa(() => lijst([]));

  const scherm = await toonPagina();

  await kies(scherm, "AFGEHANDELD");

  expect(tekst(scherm)).toContain("Er zijn nog geen afgehandelde gevallen");
  expect(tekst(scherm)).not.toContain("Er staan geen gevallen open");
});

test.each([
  [false, "Geval 5 is afgehandeld"],
  [true, "Geval 5 was al afgehandeld"],
])("na het afhandelen (was het al: %s) staat er '%s', en is het geval weg", async (wasAlAfgehandeld, melding) => {
  const api = bootsMagazijnNa([[7, 5], [7]], () => json({ wasAlAfgehandeld }));
  const scherm = await toonPagina();

  await druk(scherm, 1);

  expect(verzoeken(api)).toEqual([{ id: 5 }]);
  expect(uitkomst(scherm)?.getAttribute("text")).toBe(melding);
  expect(namen(scherm)).toEqual(["Afhandelen: geval 7"]);
  expect(tekst(scherm)).toContain("1 geval in het logboek vraagt herstel");
});

test("een tweede klik terwijl het loopt, stuurt niets", async () => {
  const antwoord = uitgesteld();
  const api = bootsMagazijnNa([[7, 5]], () => antwoord.belofte);
  const scherm = await toonPagina();

  // Twee klikken in één keer: React heeft de knop dan nog niet bijgewerkt.
  await act(async () => {
    for (const _ of [1, 2]) knoppen(scherm)[0].shadowRoot?.querySelector("button")?.click();
  });
  await druk(scherm, 1);

  expect(verzoeken(api)).toEqual([{ id: 7 }]);
  expect(knoppen(scherm).map((k) => k.loading)).toEqual([true, false]);
});

const probleem = (status: number, type: string) => () => json({ type: `urn:fbs:fout:${type}` }, status);

test.each([
  ["geen toegang", probleem(403, "geen-toegang"), "je mag met dit account"],
  ["een weigering met een reden", () => json({ type: "urn:fbs:fout:geen-toegang", detail: "het adres klopt niet" }, 403), "het adres klopt niet"],
  ["een antwoord dat te lang duurt", () => Promise.reject(new DOMException("", "TimeoutError")), "het is niet bekend of het gelukt is"],
  ["een verkeerde inrichting", probleem(502, "configuratie-mismatch"), "niet goed op elkaar ingesteld"],
  ["een magazijn dat niet antwoordt", probleem(502, "keten-fout"), "staat het geval nog in de lijst, probeer het dan gerust nog eens"],
  ["een antwoord zonder uitkomst", () => json({}), "staat het geval nog in de lijst, probeer het dan gerust nog eens"],
  ["een antwoord dat geen JSON is", () => new Response("<html>"), "staat het geval nog in de lijst, probeer het dan gerust nog eens"],
  ["geen verbinding", () => Promise.reject(new TypeError("Failed to fetch")), "de console is niet bereikbaar; het is niet bekend of het gelukt is"],
])("bij %s staat er wat er mis is, en blijft de knop staan", async (_geval, antwoord, melding) => {
  bootsMagazijnNa([[7]], antwoord);

  const scherm = await toonPagina();

  await druk(scherm);

  expect(uitkomst(scherm)?.getAttribute("text")).toBe("Geval 7 afhandelen gaf een fout");
  expect(uitkomst(scherm)?.getAttribute("supporting-text")).toContain(melding);
  expect(namen(scherm)).toHaveLength(1);
});

test("is de sessie verlopen, dan is er zeker niets gebeurd", async () => {
  bootsMagazijnNa([[7]], () => ({ type: "opaqueredirect", status: 0 }) as Response);

  const scherm = await toonPagina();

  await druk(scherm);

  expect(tekst(scherm)).toContain("sessie is verlopen");
  expect(tekst(scherm)).not.toContain("niet bekend of het gelukt is");
});
