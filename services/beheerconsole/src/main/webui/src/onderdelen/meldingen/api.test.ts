import { expect, test } from "vitest";
import { bootsApiNa } from "../../test/scherm";
import { haalMeldingen } from "./api";

const antwoord = (inhoud: string, status: number, type = "application/json") =>
  new Response(inhoud, { status, headers: { "Content-Type": type } });

const TIJD = "2026-06-01T12:00:00Z";
const overzicht = (extra: object) => antwoord(JSON.stringify({ meldingen: [], opgesteldOp: TIJD, volledigVanaf: TIJD, ...extra }), 200);

test.each([
  ["een foutstatus", antwoord("{}", 500), "de console kon de meldingen niet ophalen (500)"],
  ["een HTML-pagina", antwoord("<html>", 200, "text/html"), "het antwoord was geen lijst met meldingen; log mogelijk opnieuw in"],
  ["kapotte JSON", antwoord("{", 200), "het antwoord van de console was niet te lezen"],
  ["een antwoord zonder inhoud", antwoord("null", 200), "het antwoord van de console was niet te lezen"],
  ["een antwoord zonder opgesteldOp", overzicht({ opgesteldOp: undefined }), "dit portaal begrijpt het antwoord niet; laad de pagina opnieuw, mogelijk is er een andere versie"],
  ["een onleesbare opgesteldOp", overzicht({ opgesteldOp: "straks" }), "dit portaal begrijpt het antwoord niet; laad de pagina opnieuw, mogelijk is er een andere versie"],
  ["een onleesbare volledigVanaf", overzicht({ volledigVanaf: "straks", laatsteHartslag: TIJD }), "het antwoord van de console was niet te lezen"],
  ["een onleesbare hartslag", overzicht({ laatsteHartslag: "net" }), "het antwoord van de console was niet te lezen"],
])("%s geeft een leesbare melding", async (_, gegeven, melding) => {
  bootsApiNa(() => gegeven);

  await expect(haalMeldingen()).rejects.toThrow(new Error(melding));
});

test.each([undefined, TIJD])("een leesbaar antwoord komt door, met hartslag %s", async (laatsteHartslag) => {
  bootsApiNa(() => overzicht({ laatsteHartslag }));

  expect((await haalMeldingen()).laatsteHartslag).toBe(laatsteHartslag);
});
