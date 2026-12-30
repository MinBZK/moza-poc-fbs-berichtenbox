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

  expect(tekst(scherm)).toContain("Er zijn geen afgehandelde gevallen");
  expect(tekst(scherm)).toContain("Een afgehandeld geval verdwijnt na de bewaartermijn.");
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
  expect(tekst(scherm)).toContain("1 geval op de werklijst moet worden nagekeken");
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
  expect(knoppen(scherm).map((k) => k.disabled)).toEqual([false, true]);
});

const probleem = (status: number, type: string) => () => json({ type: `urn:fbs:fout:${type}` }, status);

test.each([
  ["geen toegang", probleem(403, "geen-toegang"), "je mag met dit account"],
  ["een weigering met een reden", () => json({ type: "urn:fbs:fout:geen-toegang", detail: "het adres klopt niet" }, 403), "het adres klopt niet"],
  ["een geval dat het magazijn niet kent", probleem(400, "ongeldig-verzoek"), "er is niets afgehandeld"],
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
  expect(knoppen(scherm)[0].loading).toBeFalsy();
});

test("is de sessie verlopen, dan is er zeker niets gebeurd, en herlaadt de pagina de melding niet weg", async () => {
  let verlopen = false;
  const api = bootsApiNa(() => (verlopen ? ({ type: "opaqueredirect", status: 0 } as Response) : lijst([7])));
  const scherm = await toonPagina();

  verlopen = true;
  await druk(scherm);

  expect(tekst(scherm)).toContain("sessie is verlopen");
  expect(tekst(scherm)).not.toContain("niet bekend of het gelukt is");
  expect(api.mock.lastCall![0]).toContain(AFHANDELEN);
});

test("gevallen gaan na elkaar, ook na een fout", async () => {
  const open = [3, 2, 1];
  let stuk = true;
  const api = bootsApiNa((pad) => {
    if (!pad.endsWith(AFHANDELEN)) return lijst(open);
    if (stuk) return json({}, 502);

    open.shift();

    return json({ wasAlAfgehandeld: false });
  });
  const scherm = await toonPagina();

  await druk(scherm);
  expect(uitkomst(scherm)?.getAttribute("text")).toBe("Geval 3 afhandelen gaf een fout");

  stuk = false;

  for (const id of [3, 2, 1]) {
    await druk(scherm);
    expect(uitkomst(scherm)?.getAttribute("text")).toBe(`Geval ${id} is afgehandeld`);
  }

  expect(verzoeken(api)).toEqual([3, 3, 2, 1].map((id) => ({ id })));
  expect(tekst(scherm)).toContain("Er staan geen gevallen open");
});

test("tijdens een nieuwe poging staat de vorige uitkomst er niet meer", async () => {
  const tweede = uitgesteld();
  let vraag = 0;
  bootsMagazijnNa([[7, 5], [5]], () => (vraag++ === 0 ? json({ wasAlAfgehandeld: false }) : tweede.belofte));
  const scherm = await toonPagina();
  await druk(scherm);

  await druk(scherm);

  expect(uitkomst(scherm)).toBeNull();
});

test("is het toch gelukt na een fout, dan is het geval meteen weg", async () => {
  bootsMagazijnNa([[7, 5], [5]], probleem(502, "keten-fout"));
  const scherm = await toonPagina();

  await druk(scherm);

  expect(namen(scherm)).toEqual(["Afhandelen: geval 5"]);
});

test("zolang de lijst na het afhandelen niet ververst is, is het geval niet nog eens af te handelen", async () => {
  const ververst = uitgesteld();
  let vraag = 0;
  bootsApiNa((pad) => {
    if (pad.endsWith(AFHANDELEN)) return json({ wasAlAfgehandeld: false });

    return vraag++ === 0 ? lijst([7, 5]) : ververst.belofte;
  });
  const scherm = await toonPagina();

  await druk(scherm);

  expect(tekst(scherm)).toContain("betreft-7");
  expect(namen(scherm)).toEqual(["Afhandelen: geval 5"]);
});

test.each([
  ["gelukt", () => json({ wasAlAfgehandeld: false })],
  ["mislukt", () => json({}, 502)],
])("na het afhandelen (%s) blijft de focus op de pagina, bij de uitkomst of op de knop", async (_geval, antwoord) => {
  bootsMagazijnNa([[7, 5], [5]], antwoord);
  const scherm = await toonPagina();

  knoppen(scherm)[0].shadowRoot?.querySelector("button")?.focus();
  expect(document.activeElement).toBe(knoppen(scherm)[0]);
  await druk(scherm);

  expect(document.activeElement).not.toBe(document.body);
});

test("staat de focus ergens anders, dan blijft hij daar", async () => {
  bootsMagazijnNa([[7], []]);
  const scherm = await toonPagina();
  const elders = document.body.appendChild(document.createElement("input"));

  elders.focus();
  await druk(scherm);

  expect(uitkomst(scherm)).not.toBeNull();
  expect(document.activeElement).toBe(elders);
});

test.each([
  [21, 2, 20, 20],
  [41, 3, 40, 20],
  [61, 4, 25, 5],
  [21, 2, 0, 0],
])("van %i gevallen op pagina %i het laatste afhandelen, met daarna %i, toont de laatste pagina die er is", async (vooraf, pagina, erna, rijen) => {
  let totaal = vooraf;
  const api = bootsApiNa((pad) => {
    if (pad.endsWith(AFHANDELEN)) {
      totaal = erna;

      return json({ wasAlAfgehandeld: false });
    }

    const page = Number(new URL(pad, "http://x").searchParams.get("page"));
    const ids = Array.from({ length: Math.max(0, Math.min(20, totaal - page * 20)) }, (_, i) => page * 20 + i + 1);

    return json({
      afwijkingen: ids.map((id) => ({ id, opgetredenOp: "2026-12-24T09:00:00Z", soort: "OPSLAG_ONZEKER", betreft: `betreft-${id}` })),
      page,
      pageSize: 20,
      totalElements: totaal,
      totalPages: Math.ceil(totaal / 20),
    });
  });
  const scherm = await toonPagina();
  await klikIn(scherm.querySelector("nldd-pagination"), `[aria-label="Ga naar pagina ${pagina}"]`);
  await act(async () => {});

  await druk(scherm);
  await act(async () => {});

  expect(knoppen(scherm)).toHaveLength(rijen);
  expect(uitkomst(scherm)?.getAttribute("text")).toContain("is afgehandeld");
  expect(new URL(api.mock.lastCall![0], "http://x").searchParams.get("page")).toBe(String(Math.max(0, Math.ceil(erna / 20) - 1)));
  expect(api.mock.calls.some(([pad]) => pad.includes("page=-1"))).toBe(false);
});
