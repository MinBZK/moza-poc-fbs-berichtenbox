import { expect, test } from "vitest";
import { bootsApiNa, json, tekst, toon } from "../../test/scherm";
import { Contracten } from "./Contracten";

const geldig = {
  soort: "AANGEBODEN",
  dienst: "berichtenmagazijn",
  partij: "00000000000000000010",
  partijNaam: "Logius",
  status: "GELDIG",
  geldigVanaf: "2026-01-01T00:00:00Z",
  geldigTot: "2027-06-01T10:00:00Z",
};
const met = (status: string, dienst: string) => ({ ...geldig, status, dienst });

const toonMet = (...contracten: object[]) => {
  bootsApiNa(() => json({ ingericht: true, contracten }));

  return toon(<Contracten />);
};
const banners = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-banner")].map((b) => [b.variant, b.text, b.getAttribute("supporting-text")]);
const rijen = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-table-row:not([slot])")].map((rij) =>
    [...rij.querySelectorAll("nldd-text-cell")].flatMap((c) => [c.getAttribute("text"), c.getAttribute("supporting-text")]),
  );

test("zonder verbinding met een manager is er een neutrale melding en geen oordeel", async () => {
  bootsApiNa(() => json({ ingericht: false, contracten: [] }));

  expect(banners(await toon(<Contracten />))).toEqual([
    ["neutral", "De contracten zijn hier niet te zien", expect.stringContaining("MAGAZIJN_FSC_MANAGER_URL")],
  ]);
});

test("per soort staat er wat het contract betekent, met de naam of anders de OIN", async () => {
  const scherm = await toonMet({ ...geldig, soort: "PUBLICATIE" }, geldig, { ...geldig, soort: "AFGENOMEN", partijNaam: undefined });

  expect(banners(scherm)).toEqual([["success", "De contracten zijn geldig", null]]);
  expect(rijen(scherm).map((r) => r.slice(0, 2))).toEqual([
    ["berichtenmagazijn", "Vindbaar in de directory van Logius"],
    ["berichtenmagazijn", "Te gebruiken door Logius"],
    ["berichtenmagazijn", "Dienst van OIN 00000000000000000010, door jou gebruikt"],
  ]);
});

test("elke status heeft zijn eigen tekst", async () => {
  const statussen = ["GELDIG", "VERLOOPT_BINNENKORT", "VOORGESTELD", "VERLOPEN", "AFGEWEZEN", "INGETROKKEN", "ONBEKEND", "NIEUW"];
  const scherm = await toonMet(...statussen.map((s) => met(s, s)));

  expect(rijen(scherm).map((r) => r.slice(2))).toEqual([
    [expect.stringMatching(/^Geldig tot 1 juni 2027/), null],
    [expect.stringMatching(/^Geldig tot 1 juni 2027/), "Verloopt binnen 28 dagen"],
    ["Nog niet geldig", "Niet iedereen heeft getekend"],
    [expect.stringMatching(/^Verlopen op 1 juni 2027/), null],
    ["Afgewezen", null],
    ["Ingetrokken", null],
    ["Onbekend", "De FSC-manager gaf een status die dit portaal niet kent"],
    ["Onbekend", "De FSC-manager gaf een status die dit portaal niet kent"],
  ]);
});

test("het oordeel volgt het ergste contract en noemt de diensten één keer", async () => {
  expect(banners(await toonMet())).toEqual([["critical", "Je magazijn heeft geen geldig contract", expect.any(String)]]);
  expect(banners(await toonMet(met("VERLOPEN", "a")))[0].slice(0, 2)).toEqual(["critical", "Je magazijn heeft geen geldig contract"]);
  expect(banners(await toonMet(geldig, met("VERLOPEN", "a"), met("VOORGESTELD", "a"), met("ONBEKEND", "b")))).toEqual([
    ["warning", "Niet elk contract is geldig", "a, b"],
  ]);
  expect(banners(await toonMet(geldig, met("VERLOOPT_BINNENKORT", "a")))).toEqual([["warning", "Niet elk contract is nog lang geldig", "a"]]);
});

test("een afgewezen of ingetrokken contract is een besluit en geen storing", async () => {
  const scherm = await toonMet(geldig, met("AFGEWEZEN", "a"), met("INGETROKKEN", "b"));

  expect(banners(scherm)).toEqual([["success", "De contracten zijn geldig", null]]);
  expect(rijen(scherm)).toHaveLength(3);
});

test("een fout toont de melding en geen oordeel", async () => {
  bootsApiNa(() => json({ type: "urn:fbs:fout:configuratie-mismatch" }, 502));

  const scherm = await toon(<Contracten />);

  expect(banners(scherm)).toEqual([["critical", "De contracten zijn niet opgehaald", expect.stringContaining("weigert het certificaat van het portaal")]]);
  expect(tekst(scherm)).not.toContain("worden opgehaald");
});
