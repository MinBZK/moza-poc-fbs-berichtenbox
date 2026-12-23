import { expect, test } from "vitest";
import { bootsApiNa, json, tekst, toon, uitgesteld } from "../../test/scherm";
import { AansluitingPagina } from "./AansluitingPagina";

const OIN = "00000000000000100000";
const inschrijving = { naam: "RVO", magazijnUrl: "https://magazijn.example/" };
const document_ = {
  uitgever: "00000000000000001000",
  omgeving: "demo",
  versie: "v1",
  uitgegevenOp: "2026-06-01T10:00:00Z",
  geldigTot: "2026-06-02T10:00:00Z",
};
const geldig = { oin: OIN, verificatie: { status: "GELDIG" }, inschrijving, document: document_ };

// De contracten, de certificaten en de instellingen hebben hun eigen test; hier blijven ze aan het laden.
const bootsStelselNa = (antwoord: () => Response | Promise<Response>) =>
  bootsApiNa((pad) => (pad.endsWith("/aansluiting") ? antwoord() : new Promise<Response>(() => {})));

const toonMet = (antwoord: object) => {
  bootsStelselNa(() => json(antwoord));

  return toon(<AansluitingPagina />);
};
const banners = (scherm: Element) => [...scherm.querySelectorAll("nldd-banner")].map((b) => [b.variant, b.text]);
const cellen = (scherm: Element) => [...scherm.querySelectorAll("nldd-text-cell")].map((c) => c.text);

test("een ingeschreven magazijn toont naam, OIN en adres", async () => {
  const scherm = await toonMet(geldig);

  expect(banners(scherm)).toEqual([["success", "Je magazijn staat in het stelseldocument"]]);
  expect(cellen(scherm)).toEqual([
    "Gegeven",
    "In het stelseldocument",
    "Organisatie",
    "RVO",
    "OIN",
    OIN,
    "Adres van het magazijn",
    "https://magazijn.example/",
  ]);
  expect(tekst(scherm)).toContain("voor de omgeving demo, op 1 juni 2026 om 12:00. Het is geldig tot 2 juni 2026 om 12:00.");
  expect(tekst(scherm)).toContain("Klopt de naam of het adres niet?");
});

test("een magazijn dat ontbreekt, noemt de OIN waarop gezocht is", async () => {
  const scherm = await toonMet({ ...geldig, inschrijving: undefined });

  expect(banners(scherm)).toEqual([["critical", "Je magazijn staat niet in het stelseldocument"]]);
  expect(tekst(scherm)).toContain(`Er is geen inschrijving met OIN ${OIN}.`);
  expect(cellen(scherm)).toEqual([]);
  expect(tekst(scherm)).not.toContain("Klopt de naam");
});

test.each([
  ["ONGELDIG", "critical", "Het stelseldocument is niet geldig"],
  ["NIET_GETOETST", "warning", "Het stelseldocument is niet getoetst"],
])("bij %s staat er geen groen oordeel, ook al staat het magazijn erin", async (status, variant, kop) => {
  const scherm = await toonMet({ ...geldig, verificatie: { status, reden: "de reden" } });

  expect(banners(scherm)).toEqual([[variant, kop]]);
  expect(tekst(scherm)).toContain("de reden");
  expect(tekst(scherm)).toContain("Je magazijn staat er wel in, maar op deze gegevens kun je niet vertrouwen.");
  expect(cellen(scherm)).toContain("RVO");
  expect(tekst(scherm)).not.toContain("Klopt de naam");
});

test("een ongeldig document zonder het magazijn zegt dat dit niets bewijst", async () => {
  const scherm = await toonMet({ ...geldig, verificatie: { status: "ONGELDIG", reden: "x" }, inschrijving: undefined });

  expect(tekst(scherm)).toContain(`Er staat geen magazijn in met OIN ${OIN}, maar daar kun je niet op vertrouwen.`);
});

test("van een onleesbaar document zegt het scherm niet of het magazijn erin staat", async () => {
  const scherm = await toonMet({ oin: OIN, verificatie: { status: "ONGELDIG", reden: "x" } });

  expect(banners(scherm)).toEqual([["critical", "Het stelseldocument is niet geldig"]]);
  expect(tekst(scherm)).not.toContain(OIN);
  expect(tekst(scherm)).not.toContain("vertrouwen");
});

test("een onleesbare datum breekt het scherm niet", async () => {
  const scherm = await toonMet({ ...geldig, document: { ...document_, geldigTot: "morgen" } });

  expect(tekst(scherm)).toContain("Het is geldig tot morgen.");
});

test("tijdens het laden staat er nog geen oordeel", async () => {
  const { belofte, geef } = uitgesteld();
  bootsStelselNa(() => belofte);
  const scherm = await toon(<AansluitingPagina />);

  expect(tekst(scherm)).toContain("Het stelseldocument wordt opgehaald.");
  expect(banners(scherm)).toEqual([]);

  geef(json(geldig));
  await expect.poll(() => banners(scherm)).toEqual([["success", "Je magazijn staat in het stelseldocument"]]);
  expect(tekst(scherm)).not.toContain("wordt opgehaald");
});

test("een fout toont de melding en geen oordeel", async () => {
  bootsStelselNa(() => json({ type: "urn:fbs:fout:configuratie-mismatch" }, 502));

  const scherm = await toon(<AansluitingPagina />);

  expect(banners(scherm)).toEqual([["critical", "De aansluiting is niet opgehaald"]]);
  expect(tekst(scherm)).toContain("het portaal is niet ingesteld op het stelselregister");
  expect(tekst(scherm)).not.toContain("wordt opgehaald");
});

test("een storing bij één deel laat de andere delen staan", async () => {
  const antwoorden: Record<string, object> = {
    "/aansluiting": geldig,
    "/contracten": {
      ingericht: true,
      contracten: [{ soort: "PUBLICATIE", dienst: "a", partij: "1", status: "GELDIG", geldigVanaf: "2026-01-01T00:00:00Z", geldigTot: "2027-06-01T10:00:00Z" }],
    },
    "/certificaten": { certificaten: [{ naam: "inway", status: "GELDIG", geldigTot: "2027-06-01T10:00:00Z" }] },
    "/instellingen": { meldingen: [] },
  };
  const goed = [
    "Je magazijn staat in het stelseldocument",
    "De contracten zijn geldig",
    "De gelezen certificaten zijn geldig",
    "Het magazijn meldt geen onveilige instellingen",
  ];
  const mis = ["De aansluiting is niet opgehaald", "De contracten zijn niet opgehaald", "De certificaten zijn niet opgehaald", "De instellingen zijn niet opgehaald"];

  for (const [i, kapot] of Object.keys(antwoorden).entries()) {
    bootsApiNa((pad) =>
      pad.endsWith(kapot) ? json({ type: "urn:fbs:fout:keten-fout" }, 502) : json(antwoorden[pad.slice(pad.lastIndexOf("/"))]),
    );

    expect(banners(await toon(<AansluitingPagina />)).map(([, titel]) => titel)).toEqual(goed.map((t, j) => (i === j ? mis[j] : t)));
  }
});
