import { expect, test } from "vitest";
import { bootsApiNa, json, tekst, toon } from "../../test/scherm";
import { Instellingen } from "./Instellingen";

const onveilig = { code: "OUTBOUND_TLS_DISABLED", soort: "ONVEILIG", instelling: "FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT" };
const beheerpoort = { code: "BEHEERPOORT_ONVERSLEUTELD", soort: "ONVEILIG", instelling: "FBS_BEHEERPOORT_TLS" };
const onvolledig = { code: "BEHEERPOORT_TOKEN_TE_KORT", soort: "ONVOLLEDIG", instelling: "BEHEERPOORT_EXTRA_TOKEN" };

const toonMet = (...meldingen: object[]) => {
  bootsApiNa(() => json({ meldingen }));

  return toon(<Instellingen />);
};
const banners = (scherm: Element) => [...scherm.querySelectorAll("nldd-banner")].map((b) => [b.variant, b.text]);
const rijen = (scherm: Element) =>
  [...scherm.querySelectorAll("nldd-table-row:not([slot])")].map((rij) =>
    [...rij.querySelectorAll("nldd-text-cell")].flatMap((c) => [c.getAttribute("text"), c.getAttribute("supporting-text")]),
  );

test("zonder meldingen is er alleen het groene oordeel", async () => {
  const scherm = await toonMet();

  expect(banners(scherm)).toEqual([["success", "Het magazijn meldt geen onveilige instellingen"]]);
  expect(rijen(scherm)).toEqual([]);
});

test("één uitgezette beveiliging zegt wat het gevolg is en waar het zit", async () => {
  const scherm = await toonMet(onveilig);

  expect(banners(scherm)).toEqual([["critical", "Er staat 1 beveiliging uit"]]);
  expect(rijen(scherm)).toEqual([
    [
      "Het logboek dataverwerkingen gaat onversleuteld over het netwerk",
      "Een BSN in het logboek is dan onderweg te lezen.",
      "FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT",
      "In de log: OUTBOUND_TLS_DISABLED",
    ],
  ]);
});

test("wat alleen niet is ingesteld, telt niet als uitgezette beveiliging", async () => {
  const scherm = await toonMet(onveilig, onvolledig, beheerpoort);

  expect(banners(scherm)).toEqual([["critical", "Er staan 2 beveiligingen uit"]]);
  expect(rijen(scherm)).toHaveLength(3);
});

test("twee tokens met dezelfde code staan er allebei", async () => {
  const scherm = await toonMet(onvolledig, { ...onvolledig, instelling: "BEHEERPORTAAL_TOKEN_VOLGEND" });

  expect(banners(scherm)).toEqual([["warning", "Er staat geen beveiliging uit, maar niet alles is ingesteld"]]);
  expect(rijen(scherm).map((r) => r[2])).toEqual(["BEHEERPOORT_EXTRA_TOKEN", "BEHEERPORTAAL_TOKEN_VOLGEND"]);
});

test("een code van een nieuwer magazijn blijft zichtbaar", async () => {
  const scherm = await toonMet({ code: "NIEUW", soort: "ONVEILIG", instelling: "FBS_NIEUW" });

  expect(rijen(scherm)[0]).toEqual([
    "Een melding die dit portaal niet kent",
    "Zoek de code op in de handleiding van het magazijn.",
    "FBS_NIEUW",
    "In de log: NIEUW",
  ]);
});

test("een fout toont de melding en geen oordeel", async () => {
  bootsApiNa(() => json({ type: "urn:fbs:fout:keten-fout" }, 502));

  const scherm = await toon(<Instellingen />);

  expect(banners(scherm)).toEqual([["critical", "De instellingen zijn niet opgehaald"]]);
  expect(tekst(scherm)).toContain("het magazijn gaf geen bruikbaar antwoord");
  expect(tekst(scherm)).not.toContain("worden opgehaald");
});
