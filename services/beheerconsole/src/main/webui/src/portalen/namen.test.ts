import { expect, test } from "vitest";
import { haalEigenNaam } from "../onderdelen/aansluiting/api";
import { haalMagazijnnamen } from "../onderdelen/stelsel/api";
import { bootsApiNa, json, opgesteldNu } from "../test/scherm";
import { portaal as magazijn } from "./magazijn";
import { portaal as stelsel } from "./stelsel";

const A = { oin: "1", naam: "Dienst A", magazijnUrl: "https://a" };
const B = { oin: "2", naam: "Dienst B", magazijnUrl: "https://b" };

test.each([
  ["GELDIG", [], {}],
  ["GELDIG", [A], { "1": "Dienst A" }],
  ["NIET_GETOETST", [A, B], { "1": "Dienst A", "2": "Dienst B" }],
  ["ONGELDIG", [A, B], {}],
])("het stelselportaal kent de namen uit een document dat %s is: %#", async (status, organisaties, verwacht) => {
  bootsApiNa(() => json({ verificatie: { status }, organisaties }));

  expect(await haalMagazijnnamen()).toEqual(verwacht);
});

test.each([
  ["GELDIG", A, { "1": "Dienst A" }],
  ["GELDIG", undefined, {}],
  ["ONGELDIG", A, {}],
])("een magazijnportaal kent alleen zijn eigen naam, uit een document dat %s is: %#", async (status, inschrijving, verwacht) => {
  bootsApiNa(() => json({ oin: "1", verificatie: { status }, inschrijving }));

  expect(await haalEigenNaam()).toEqual(verwacht);
});

test.each([
  ["stelsel", stelsel, "api/v1/stelsel", { verificatie: { status: "GELDIG" }, organisaties: [A, B] }],
  ["magazijn", magazijn, "api/v1/aansluiting", { oin: "1", verificatie: { status: "GELDIG" }, inschrijving: A }],
])("in het portaal %s noemt de stand van de meldingen de naam", async (_, portaal, bron, namen) => {
  const nu = opgesteldNu();
  const melding = { id: "a", naam: "X", status: "ACTIEF", samenvatting: "Magazijn 1 staat stil", labels: { magazijn: "1" }, begonnenOp: nu, laatstOntvangenOp: nu };
  bootsApiNa((pad) => {
    if (pad.endsWith("api/v1/meldingen")) return json({ meldingen: [melding], opgesteldOp: nu, volledigVanaf: "2026-01-01T00:00:00Z", laatsteHartslag: nu });

    return pad.endsWith(bron) ? json(namen) : json({}, 404);
  });
  const { stand } = portaal.onderdelen.flatMap((o) => o.schermen).find((s) => s.pad === "/meldingen")!;

  expect((await stand!.haal()).map((o) => o.toelichting)).toEqual(["Magazijn Dienst A staat stil"]);
});
