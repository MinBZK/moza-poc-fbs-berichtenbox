import { beforeEach, expect, test, vi } from "vitest";
import { portaal as magazijn } from "../../portalen/magazijn";
import { portaal as stelsel } from "../../portalen/stelsel";
import type { Portaal } from "../../portalen/portaal";
import { bootsApiNa, json } from "../../test/scherm";

const NU = new Date("2026-06-01T12:00:00Z");

const schermen = (portaal: Portaal) => portaal.onderdelen.flatMap((o) => o.schermen);
const standVan = async (portaal: Portaal, pad: string) =>
  (await schermen(portaal).find((s) => s.pad === pad)!.stand!.haal()).map((o) => [o.variant, o.tekst, o.toelichting]);

/** Antwoordt per begin van het pad; de rest geeft een 500. */
const api = (antwoorden: Record<string, object>) =>
  bootsApiNa((pad) => {
    const gevonden = Object.entries(antwoorden).find(([begin]) => pad.includes(`api/v1/${begin}`));

    return gevonden ? json(gevonden[1]) : json({}, 500);
  });

beforeEach(() => {
  vi.useFakeTimers({ now: NU });
});

test("de startpagina toont de schermen die een stand hebben, en iedereen die haar ziet mag die lezen", () => {
  const met = (portaal: Portaal) => schermen(portaal).filter((s) => s.stand);

  expect(met(magazijn).map((s) => s.pad)).toEqual(["/meldingen", "/wachtrij", "/afhankelijkheden", "/aansluiting", "/wissen"]);
  expect(met(stelsel).map((s) => s.pad)).toEqual(["/meldingen", "/stelsel"]);
  expect([...met(magazijn), ...met(stelsel)].every((s) => s.rol === "meekijker")).toBe(true);
  // Alleen de aansluiting is duur om op te halen; de rest hoort mee te verversen.
  expect([...met(magazijn), ...met(stelsel)].filter((s) => s.stand?.eenmalig).map((s) => s.pad)).toEqual(["/aansluiting"]);
});

const lijst = (totalElements: number, wachtSinds?: string) => ({
  aanmeldingen: wachtSinds ? [{ id: 1, doel: "aanmeld", wachtSinds, pogingen: 1, volgendePoging: wachtSinds }] : [],
  page: 0,
  pageSize: 20,
  totalElements,
  totalPages: 1,
});

test.each([
  [lijst(0), lijst(0), [["success", "Er wachten geen aanmeldingen", undefined], ["success", "Er zijn geen definitief mislukte aanmeldingen", undefined]]],
  [
    lijst(3, "2026-06-01T11:48:00Z"),
    lijst(1),
    [
      ["neutral", "Er wachten 3 aanmeldingen", "De oudste wacht 12 minuten"],
      ["warning", "1 aanmelding is definitief mislukt", expect.stringContaining("niet opnieuw")],
    ],
  ],
])("de wachtrij telt wachtende en mislukte aanmeldingen: %#", async (wachtend, mislukt, verwacht) => {
  api({ "aanmeldingen?status=WACHTEND&page=0": wachtend, "aanmeldingen?status=MISLUKT&page=0": mislukt });

  expect(await standVan(magazijn, "/wachtrij")).toEqual(verwacht);
});

const melding = (ernst: string, status = "ACTIEF", naam = ernst) => ({ id: naam + status, naam, status, ernst, labels: {}, begonnenOp: "", laatstOntvangenOp: "" });

test.each([
  [[], "success", "Er lopen geen meldingen", undefined],
  [[melding("critical", "OPGELOST")], "success", "Er lopen geen meldingen", undefined],
  [[melding("warning"), melding("critical", "OPGELOST")], "warning", "Er loopt een melding", "warning"],
  [[melding("warning"), melding("critical")], "critical", "Er lopen 2 meldingen", "critical; warning"],
  [["a", "b", "**c**"].map((naam) => melding("warning", "ACTIEF", naam)), "warning", "Er lopen 3 meldingen", "a; b; *\u200B*c*\u200B*"],
  [["a", "b", "c", "d", "e"].map((naam) => melding("warning", "ACTIEF", naam)), "warning", "Er lopen 5 meldingen", "a; b; c; en nog 2"],
])("een kritieke melding die loopt, bepaalt de ernst: %#", async (meldingen, variant, verwacht, toelichting) => {
  api({ meldingen: { meldingen, volledigVanaf: "2026-06-01T10:00:00Z", laatsteHartslag: "2026-06-01T11:59:30Z" } });

  expect(await standVan(magazijn, "/meldingen")).toEqual([[variant, verwacht, toelichting]]);
});

test("de aansluiting bestaat uit vier delen, en een deel dat niet lukt verbergt de andere niet", async () => {
  api({
    aansluiting: { oin: "1", verificatie: { status: "GELDIG" }, inschrijving: { naam: "RVO", magazijnUrl: "https://m.example" } },
    contracten: { ingericht: false, contracten: [] },
    instellingen: { meldingen: [{ code: "X", soort: "ONVEILIG", instelling: "Y" }] },
  });

  expect((await standVan(magazijn, "/aansluiting")).map(([variant, tekst]) => [variant, tekst])).toEqual([
    ["success", "Je magazijn staat in het stelseldocument"],
    ["neutral", "De contracten zijn hier niet te zien"],
    ["critical", "De certificaten zijn niet opgehaald"],
    ["critical", "Er staat 1 beveiliging uit"],
  ]);
});

test("afhankelijkheden en wissen zeggen hetzelfde als hun eigen scherm", async () => {
  api({
    afhankelijkheden: { ingericht: true, omgeving: "test", afhankelijkheden: [{ naam: "notificatie", stand: "STORING_BIJ_DIENST", percentageMislukt: 100 }] },
    wissen: { ingericht: true, omgeving: "test", stand: "LOOPT" },
  });

  expect(await standVan(magazijn, "/afhankelijkheden")).toEqual([
    ["critical", "Bij een of meer diensten mislukten de laatste aanroepen", "Notificatieservice"],
  ]);
  expect(await standVan(magazijn, "/wissen")).toEqual([["success", "Het wissen loopt", undefined]]);
});

test.each([
  ["GELDIG", 0, "success", "Er zijn 0 magazijnen aangesloten"],
  ["GELDIG", 1, "success", "Er is 1 magazijn aangesloten"],
  ["GELDIG", 2, "success", "Er zijn 2 magazijnen aangesloten"],
  ["ONGELDIG", 2, "critical", "handtekening klopt niet"],
])("het stelsel met een document dat %s is en %d magazijnen", async (status, aantal, variant, toelichting) => {
  const reden = status === "GELDIG" ? undefined : "handtekening klopt niet";

  api({ stelsel: { verificatie: { status, reden }, organisaties: Array(aantal).fill({ oin: "1", naam: "A", magazijnUrl: "" }) } });

  expect(await standVan(stelsel, "/stelsel")).toEqual([[variant, expect.any(String), toelichting]]);
});

test.each([
  ["magazijn", magazijn, "/meldingen", "De meldingen zijn niet opgehaald"],
  ["magazijn", magazijn, "/wachtrij", "De wachtrij is niet opgehaald"],
  ["magazijn", magazijn, "/afhankelijkheden", "De afhankelijkheden zijn niet opgehaald"],
  ["magazijn", magazijn, "/wissen", "De gegevens over het wissen zijn niet opgehaald"],
  ["stelsel", stelsel, "/stelsel", "Overzicht niet geladen"],
])("een fout is zelf het oordeel: %s %s%s", async (_, portaal, pad, verwacht) => {
  bootsApiNa(() => json({}, 500));

  const [oordeel, ...rest] = await schermen(portaal).find((s) => s.pad === pad)!.stand!.haal();

  expect(rest).toEqual([]);
  expect(oordeel).toMatchObject({ variant: "critical", tekst: verwacht, nietOpgehaald: true, toelichting: expect.stringContaining("500") });
});
