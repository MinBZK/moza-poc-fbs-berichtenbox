import { expect, test } from "vitest";
import { bootsApiNa, json, tekst, toon } from "../../test/scherm";
import { Certificaten } from "./Certificaten";

const geldig = { naam: "inway", adres: "inway:443", status: "GELDIG", geldigVanaf: "2026-01-01T00:00:00Z", geldigTot: "2027-06-01T10:00:00Z" };
const binnenkort = { ...geldig, naam: "manager", status: "VERLOOPT_BINNENKORT" };
const verlopen = { ...geldig, naam: "outway", status: "VERLOPEN" };
const nogNiet = { ...geldig, naam: "nieuw", status: "NOG_NIET_GELDIG" };
const nietGelezen = { naam: "publiek", status: "NIET_GELEZEN", reden: "Het stelseldocument is niet opgehaald." };

const toonMet = (...certificaten: object[]) => {
  bootsApiNa(() => json({ certificaten }));

  return toon(<Certificaten />);
};
const banners = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-banner")].map((b) => [b.variant, b.text, b.getAttribute("supporting-text")]);
const rijen = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-table-row:not([slot])")].map((rij) =>
    [...rij.querySelectorAll("nldd-text-cell")].flatMap((c) => [c.getAttribute("text"), c.getAttribute("supporting-text")]),
  );

test("alles geldig: een groen oordeel en per certificaat de einddatum", async () => {
  const scherm = await toonMet(geldig);

  expect(banners(scherm)).toEqual([["success", "De gelezen certificaten zijn geldig", null]]);
  expect(rijen(scherm)).toEqual([["inway", "inway:443", expect.stringMatching(/^Geldig tot 1 juni 2027 .*12:00$/), null]]);
});

test("elke status heeft zijn eigen tekst", async () => {
  const scherm = await toonMet(geldig, binnenkort, verlopen, nogNiet, nietGelezen, { ...geldig, naam: "x", status: "NIEUW" });

  expect(rijen(scherm).map((r) => r.slice(2))).toEqual([
    [expect.stringMatching(/^Geldig tot 1 juni 2027/), null],
    [expect.stringMatching(/^Geldig tot 1 juni 2027/), "Verloopt binnen 28 dagen"],
    [expect.stringMatching(/^Verlopen op 1 juni 2027/), null],
    [expect.stringMatching(/^Pas geldig vanaf 1 januari 2026/), null],
    ["Niet gelezen", "Het stelseldocument is niet opgehaald."],
    ["Niet bekend", expect.stringContaining("kent deze stand niet")],
  ]);
});

test("het oordeel volgt het ergste certificaat en noemt welke", async () => {
  expect(banners(await toonMet(geldig, nietGelezen))).toEqual([["warning", "Niet elk certificaat is gelezen", "publiek"]]);
  expect(banners(await toonMet(nietGelezen, binnenkort))).toEqual([["warning", "Niet elk certificaat is nog lang geldig", "manager"]]);
  expect(banners(await toonMet(binnenkort, verlopen, nogNiet))).toEqual([["critical", "Niet elk certificaat is geldig", "outway, nieuw"]]);
});

test("een fout toont de melding en geen oordeel", async () => {
  bootsApiNa(() => json({ type: "urn:fbs:fout:intern" }, 500));

  const scherm = await toon(<Certificaten />);

  expect(banners(scherm)).toEqual([["critical", "De certificaten zijn niet opgehaald", expect.any(String)]]);
  expect(tekst(scherm)).not.toContain("worden gelezen");
});
