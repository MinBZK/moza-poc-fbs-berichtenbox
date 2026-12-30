import { beforeEach, expect, test, vi } from "vitest";
import { bootsApiNa, json, opgesteldNu, tekst, toon, wacht } from "../../test/scherm";
import type { HaalNamen } from "./namen";
import { meldingen } from "./onderdeel";

const NU = "2026-06-01T12:00:00Z";

function bootsMeldingNa(samenvatting?: string) {
  const melding = { id: "a", naam: "MagazijnX", status: "ACTIEF", samenvatting, labels: { magazijn: "1" }, begonnenOp: NU, laatstOntvangenOp: NU };

  bootsApiNa(() => json({ meldingen: [melding], opgesteldOp: opgesteldNu(), volledigVanaf: "2026-01-01T00:00:00Z", laatsteHartslag: NU }));
}

async function toonScherm(haalNamen: HaalNamen) {
  const scherm = await toon(meldingen(haalNamen).schermen[0].inhoud);

  await wacht(2_000);

  return tekst(scherm);
}

async function haalToelichting(haalNamen: HaalNamen) {
  const oordelen = meldingen(haalNamen).schermen[0].stand!.haal();

  await wacht(2_000);

  return (await oordelen).map((o) => o.toelichting);
}

const bekend: HaalNamen = async () => ({ "1": "Dienst A" });

beforeEach(() => {
  vi.useFakeTimers({ now: new Date(NU) });
  vi.spyOn(console, "warn").mockImplementation(() => {});
});

// Een storing bij de namen mag een melding niet verbergen, op het scherm noch op de startpagina.
test.each<[string, HaalNamen, string]>([
  ["faalt", () => Promise.reject(new Error("weg")), "Magazijn 1 staat stil"],
  ["antwoordt niet", () => new Promise(() => {}), "Magazijn 1 staat stil"],
  ["kent het magazijn niet", async () => ({ "2": "Dienst B" }), "Magazijn 1 staat stil"],
  ["kent het magazijn", bekend, "Magazijn Dienst A staat stil"],
])("als de bron van de namen %s, staat de melding er", async (_geval, haalNamen, verwacht) => {
  bootsMeldingNa("Magazijn 1 staat stil");

  expect(await toonScherm(haalNamen)).toContain(verwacht);
  expect(await haalToelichting(haalNamen)).toEqual([verwacht]);
});

test("een fout bij de namen staat in de console van de browser", async () => {
  const fout = new Error("weg");

  bootsMeldingNa("Magazijn 1 staat stil");
  await haalToelichting(() => Promise.reject(fout));

  expect(console.warn).toHaveBeenCalledWith(expect.any(String), fout);
});

test.each([
  [undefined, "MagazijnX"],
  ["Magazijn 1 en nog eens 1", "Magazijn Dienst A en nog eens Dienst A"],
])("de samenvatting %j wordt '%s'", async (samenvatting, verwacht) => {
  bootsMeldingNa(samenvatting);

  expect(await toonScherm(bekend)).toContain(verwacht);
});
