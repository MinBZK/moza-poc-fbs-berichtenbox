import { expect, test } from "vitest";
import { bootsApiNa, json } from "../../test/scherm";
import { haalAansluiting, haalOrganisatie } from "./api";

const antwoord = (inhoud: string, status: number, type = "application/json") =>
  new Response(inhoud, { status, headers: { "Content-Type": type } });

const probleem = (type: string) => antwoord(JSON.stringify({ type }), 502, "application/problem+json");

test.each([
  [
    "een configuratiefout",
    probleem("urn:fbs:fout:configuratie-mismatch"),
    "het portaal is niet ingesteld op het stelselregister, dus opnieuw proberen helpt niet",
  ],
  ["een ketenfout", probleem("urn:fbs:fout:keten-fout"), "het stelselregister gaf geen bruikbaar antwoord"],
  ["een andere foutstatus", antwoord("{}", 403), "het portaal kon de aansluiting niet ophalen (403)"],
  ["een HTML-pagina", antwoord("<html>", 200, "text/html"), "het antwoord was geen aansluiting; log mogelijk opnieuw in"],
])("%s geeft een leesbare melding", async (_, gegeven, melding) => {
  const api = bootsApiNa(() => gegeven);

  await expect(haalAansluiting()).rejects.toThrow(new Error(melding));
  expect(api.mock.calls[0][0]).toMatch(/api\/v1\/aansluiting$/);
});

const inschrijving = { naam: "RVO", magazijnUrl: "https://magazijn.example" };

test.each([
  ["GELDIG", inschrijving, "RVO"],
  ["NIET_GETOETST", inschrijving, "RVO"],
  ["ONGELDIG", inschrijving, undefined],
  ["GELDIG", undefined, undefined],
])("bij een document dat %s is met inschrijving %j heet de organisatie %s", async (status, gegeven, verwacht) => {
  bootsApiNa(() => json({ oin: "00000001823288444000", verificatie: { status }, inschrijving: gegeven }));

  expect(await haalOrganisatie()).toBe(verwacht);
});
