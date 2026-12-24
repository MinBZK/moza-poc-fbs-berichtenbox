import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, tekst, toon, wacht } from "../../test/scherm";
import { AfhankelijkhedenPagina } from "./AfhankelijkhedenPagina";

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
    { naam: "register", stand: "GEEN_AANROEPEN" },
  );

  expect(rijen(scherm)).toEqual([
    ["Profielservice", expect.stringContaining("aanleveren"), "Bereikbaar", null],
    ["Berichtenuitvraag", expect.stringContaining("pas later"), "Bereikbaar", "4% van de aanroepen mislukte"],
    ["Notificatieservice", expect.stringContaining("notificatie"), "Storing bij de dienst", "Er kwam niet op tijd een antwoord"],
    ["archief", null, "Fout in de eigen koppeling", "Oorzaak: nieuw"],
    ["register", null, "Niet bekend", "Er waren geen aanroepen"],
  ]);
});

test("het oordeel volgt de ergste stand en noemt de diensten", async () => {
  const deels = { ...bereikbaar, naam: "aanmeld", percentageMislukt: 1 };
  const stil = { naam: "notificatie", stand: "GEEN_AANROEPEN" };
  const storing = { naam: "a", stand: "STORING_BIJ_DIENST" };
  const koppeling = { naam: "b", stand: "FOUT_IN_KOPPELING" };

  expect(banners(await toonMet(bereikbaar))).toEqual([["success", "Alle diensten zijn bereikbaar", null]]);
  expect(banners(await toonMet(bereikbaar, stil))).toEqual([["neutral", expect.stringContaining("Niet van elke dienst"), "Notificatieservice"]]);
  expect(banners(await toonMet(deels, stil))).toEqual([["warning", "Een deel van de aanroepen mislukte", "Berichtenuitvraag"]]);
  expect(banners(await toonMet(deels, storing, koppeling))).toEqual([["critical", "Niet elke dienst is bereikbaar", "a, b"]]);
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

  stuk = true;
  await wacht(30_000);

  expect(banners(scherm)).toEqual([["critical", "De afhankelijkheden zijn niet opgehaald", expect.stringContaining("Hieronder de stand van")]]);
  expect(rijen(scherm)).toHaveLength(1);

  stuk = false;
  await wacht(30_000);

  expect(banners(scherm)).toEqual([["success", "Alle diensten zijn bereikbaar", null]]);
});

test("lukt het eerste verzoek niet, dan staat er geen tabel en geen stand", async () => {
  bootsApiNa(() => json({ type: "urn:fbs:fout:configuratie-mismatch" }, 502));

  const scherm = await toon(<AfhankelijkhedenPagina />);

  expect(banners(scherm)).toEqual([["critical", "De afhankelijkheden zijn niet opgehaald", "Prometheus weigert het portaal; opnieuw proberen helpt niet"]]);
  expect(tekst(scherm)).not.toContain("Laatste kwartier");
});
