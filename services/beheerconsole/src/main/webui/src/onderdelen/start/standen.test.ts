import { beforeEach, expect, test, vi } from "vitest";
import { portaal as magazijn } from "../../portalen/magazijn";
import { portaal as stelsel } from "../../portalen/stelsel";
import type { Portaal } from "../../portalen/portaal";
import { bootsApiNa, json } from "../../test/scherm";
import { certificaatoordeel, contractoordeel } from "../aansluiting/oordeel";
import { oordeel as afhankelijkhedenoordeel } from "../afhankelijkheden/oordeel";
import { oordeel as wisoordeel } from "../wissen/oordeel";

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

  expect(met(magazijn).map((s) => s.pad)).toEqual(["/meldingen", "/wachtrij", "/afhankelijkheden", "/aansluiting", "/wissen", "/logboek"]);
  expect(met(stelsel).map((s) => s.pad)).toEqual(["/meldingen", "/stelsel"]);
  expect([...met(magazijn), ...met(stelsel)].every((s) => s.rol === "meekijker")).toBe(true);
  // Alleen de aansluiting is duur om op te halen; de rest hoort mee te verversen.
  expect([...met(magazijn), ...met(stelsel)].filter((s) => s.stand?.hoogstensElkeMinuten).map((s) => s.pad)).toEqual(["/aansluiting"]);
});

const lijst = (totalElements: number, ...sinds: string[]) => ({
  aanmeldingen: sinds.map((wachtSinds, id) => ({ id, doel: "aanmeld", wachtSinds, pogingen: 1, volgendePoging: wachtSinds })),
  opgesteldOp: NU.toISOString(),
  page: 0,
  pageSize: 20,
  totalElements,
  totalPages: 1,
});
const GEEN_MISLUKTE = ["success", "Er zijn geen definitief mislukte aanmeldingen", undefined];

test.each([
  [lijst(0), lijst(0), [["success", "Er wachten geen aanmeldingen", undefined], GEEN_MISLUKTE]],
  [
    lijst(3, "2026-06-01T11:48:00Z", "2026-06-01T11:58:00Z"),
    lijst(1),
    [
      ["neutral", "Er wachten 3 aanmeldingen", "De oudste wacht 12 minuten"],
      ["warning", "1 aanmelding is definitief mislukt", expect.stringContaining("niet vanzelf opnieuw")],
    ],
  ],
  [lijst(1, "2026-06-01T11:45:00Z"), lijst(0), [["neutral", "Er wacht 1 aanmelding", "De oudste wacht 15 minuten"], GEEN_MISLUKTE]],
  [lijst(1, "2026-06-01T11:44:59Z"), lijst(0), [["warning", "Er wacht 1 aanmelding", "De oudste wacht 15 minuten"], GEEN_MISLUKTE]],
  [lijst(1, "onleesbaar"), lijst(0), [["neutral", "Er wacht 1 aanmelding", undefined], GEEN_MISLUKTE]],
])("de wachtrij telt wachtende en mislukte aanmeldingen: %#", async (wachtend, mislukt, verwacht) => {
  api({ "aanmeldingen?status=WACHTEND&page=0": wachtend, "aanmeldingen?status=MISLUKT&page=0": mislukt });

  expect(await standVan(magazijn, "/wachtrij")).toEqual(verwacht);
});

test.each([
  [0, "success", "Er staan geen gevallen open"],
  [1, "warning", "1 geval op de werklijst moet worden nagekeken"],
  [12, "warning", "12 gevallen op de werklijst moeten worden nagekeken"],
])("het logboek telt %i open gevallen", async (totalElements, variant, tekst) => {
  api({ "logboekafwijkingen?status=OPEN&page=0": { afwijkingen: [], page: 0, pageSize: 20, totalElements, totalPages: 1 } });

  expect(await standVan(magazijn, "/logboek")).toEqual([[variant, tekst, undefined]]);
});

test("zonder antwoord zegt de stand van het logboek dat hij niet is opgehaald", async () => {
  api({});

  expect(await standVan(magazijn, "/logboek")).toEqual([["critical", "De werklijst van het logboek is niet opgehaald", expect.any(String)]]);
});

test.each(["2026-06-01T11:00:00Z", "2026-06-01T13:00:00Z"])("ook hier telt de klok van de browser (%s) niet mee", async (browser) => {
  vi.setSystemTime(new Date(browser));
  api({
    "aanmeldingen?status=WACHTEND&page=0": lijst(1, "2026-06-01T11:44:00Z"),
    // Een eigen tijd: de wachttijd hoort bij de lijst waar de aanmelding in staat.
    "aanmeldingen?status=MISLUKT&page=0": { ...lijst(0), opgesteldOp: "2026-06-01T12:30:00Z" },
    meldingen: { meldingen: [], opgesteldOp: NU.toISOString(), volledigVanaf: "2026-06-01T10:00:00Z", laatsteHartslag: "2026-06-01T11:59:30Z" },
  });

  expect((await standVan(magazijn, "/wachtrij"))[0]).toEqual(["warning", "Er wacht 1 aanmelding", "De oudste wacht 16 minuten"]);
  expect(await standVan(magazijn, "/meldingen")).toEqual([["success", "Er lopen geen meldingen", undefined]]);
});

const melding = (ernst: string, status = "ACTIEF", naam = ernst) => ({ id: naam + status, naam, status, ernst, labels: {}, begonnenOp: "", laatstOntvangenOp: "" });

test.each([
  [[], "success", "Er lopen geen meldingen", undefined],
  [[melding("critical", "OPGELOST")], "success", "Er lopen geen meldingen", undefined],
  [[melding("warning"), melding("critical", "OPGELOST")], "warning", "Er loopt een melding", "warning"],
  [[melding("warning"), melding("critical")], "critical", "Er lopen 2 meldingen", "critical; warning"],
  [[melding("critical", "NIEUW")], "critical", "Er loopt een melding", "critical"],
  [[{ ...melding("warning"), samenvatting: "Er wacht iets" }], "warning", "Er loopt een melding", "Er wacht iets"],
  [["a", "b", "**c**"].map((naam) => melding("warning", "ACTIEF", naam)), "warning", "Er lopen 3 meldingen", "a; b; *\u200B*c*\u200B*"],
  [["a", "b", "c", "d", "e"].map((naam) => melding("warning", "ACTIEF", naam)), "warning", "Er lopen 5 meldingen", "a; b; c; en nog 2"],
])("een kritieke melding die loopt, bepaalt de ernst: %#", async (meldingen, variant, verwacht, toelichting) => {
  api({ meldingen: { meldingen, opgesteldOp: "2026-06-01T12:00:00Z", volledigVanaf: "2026-06-01T10:00:00Z", laatsteHartslag: "2026-06-01T11:59:30Z" } });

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

const REDEN = "handtekening klopt niet";

test.each([
  ["GELDIG", 0, "warning", "Er zijn geen magazijnen aangesloten", "Het stelseldocument is geldig, maar er staat geen magazijn in"],
  ["ONGELDIG", 0, "critical", "Het stelseldocument is niet geldig", REDEN],
  ["GELDIG", 1, "success", "Het stelseldocument is geldig", "Er is 1 magazijn aangesloten"],
  ["GELDIG", 2, "success", "Het stelseldocument is geldig", "Er zijn 2 magazijnen aangesloten"],
  ["ONGELDIG", 2, "critical", "Het stelseldocument is niet geldig", REDEN],
  ["NIET_GETOETST", 1, "warning", "Het stelseldocument is niet getoetst", REDEN],
  ["NIEUW", 1, "warning", "Dit scherm kent de stand van het stelseldocument niet", REDEN],
])("het stelsel met een document dat %s is en %d magazijnen", async (status, aantal, ...verwacht) => {
  const reden = status === "GELDIG" ? undefined : REDEN;

  api({ stelsel: { verificatie: { status, reden }, organisaties: Array(aantal).fill({ oin: "1", naam: "A", magazijnUrl: "" }) } });

  expect(await standVan(stelsel, "/stelsel")).toEqual([verwacht]);
});

test("zonder stelseldocument staat dat er, en niet dat het overzicht ontbreekt", async () => {
  bootsApiNa(() => json({}, 502));

  expect(await standVan(stelsel, "/stelsel")).toEqual([["critical", "Geen stelseldocument", expect.any(String)]]);
});

test.each([
  ["een HTML-pagina", () => new Response("<html>", { headers: { "Content-Type": "text/html" } }), /log mogelijk opnieuw in$/],
  ["kapotte JSON", () => new Response("{", { headers: { "Content-Type": "application/json" } }), /^het antwoord van de console was niet te lezen$/],
])("%s in plaats van het stelseloverzicht geeft een leesbare melding", async (_, antwoord, verwacht) => {
  bootsApiNa(antwoord);

  expect(await standVan(stelsel, "/stelsel")).toEqual([["critical", "Het overzicht van magazijnen is niet opgehaald", expect.stringMatching(verwacht)]]);
});

const contract = (dienst: string, status: string) => ({ soort: "AFGENOMEN", dienst, partij: "1", status }) as never;
const certificaat = (naam: string, status: string) => ({ naam, status }) as never;

test.each([
  [[contract("a", "VERLOOPT_BINNENKORT")], "warning", "Niet elk contract is nog lang geldig", "a"],
  [[contract("g", "GELDIG"), contract("a", "VERLOPEN")], "warning", "Niet elk contract is geldig", "a"],
  [[contract("g", "GELDIG"), contract("a", "VOORGESTELD")], "warning", "Niet elk contract is geldig", "a"],
  [[contract("g", "GELDIG"), contract("a", "NIEUW"), contract("a", "ONBEKEND")], "warning", "Niet elk contract is geldig", "a"],
  [[contract("g", "GELDIG"), contract("a", "VERLOPEN"), contract("b", "VERLOOPT_BINNENKORT")], "warning", "Niet elk contract is geldig", "a"],
  [[contract("g", "GELDIG"), contract("a", "AFGEWEZEN"), contract("b", "INGETROKKEN")], "success", "De contracten zijn geldig", undefined],
])("het oordeel over de contracten: %#", (contracten, variant, tekst, toelichting) => {
  expect(contractoordeel({ ingericht: true, contracten })).toEqual({ variant, tekst, toelichting });
});

test("wat een scherm niet kent, wordt nooit groen", () => {
  expect(certificaatoordeel([certificaat("g", "GELDIG"), certificaat("x", "NIEUW")])).toMatchObject({ variant: "warning", toelichting: "x" });
  expect(certificaatoordeel([])).toMatchObject({ variant: "warning", tekst: "Er zijn geen certificaten gelezen" });
});

test.each([
  [["NIEUW"], "warning", "Dit scherm kent niet elke stand", "NIEUW"],
  [["GEEN_AANROEPEN"], "neutral", "Niet van elke dienst is bekend of hij bereikbaar was", "GEEN_AANROEPEN"],
  [["GEEN_AANROEPEN", "BEREIKBAAR", "NIEUW"], "warning", "Dit scherm kent niet elke stand", "NIEUW"],
  [["NIEUW", "FOUT_IN_KOPPELING"], "critical", "Bij een of meer diensten mislukten de laatste aanroepen", "FOUT_IN_KOPPELING"],
])("een stand die niet bekend is, weegt zwaarder dan geen aanroepen: %j", (standen, variant, tekst, toelichting) => {
  const afhankelijkheden = standen.map((stand) => ({ naam: stand, stand }));

  expect(afhankelijkhedenoordeel({ ingericht: true, omgeving: "test", afhankelijkheden } as never)).toEqual({ variant, tekst, toelichting });
});

const GEEN_MONITORING = "Dit portaal heeft geen verbinding met de monitoring";
const TE_LANG = "Er kunnen berichten langer bewaard blijven dan de bewaartermijn.";
const wissen = (stand: string) => wisoordeel({ ingericht: true, omgeving: "test", stand } as never);

test.each([
  ["contracten", contractoordeel({ ingericht: false, contracten: [] }), "Dit portaal heeft geen verbinding met een FSC-manager"],
  ["afhankelijkheden", afhankelijkhedenoordeel({ ingericht: false, omgeving: "test", afhankelijkheden: [] }), GEEN_MONITORING],
  ["wissen zonder monitoring", wisoordeel({ ingericht: false, omgeving: "test" }), GEEN_MONITORING],
  ["wissen met fouten", wissen("FOUTEN"), "Op het scherm staat wat er misging en wat je kunt doen"],
  ["wissen dat achterloopt", wissen("LOOPT_ACHTER"), TE_LANG],
  ["wissen dat stilstaat", wissen("STAAT_STIL"), TE_LANG],
])("aanwijzingen voor de technisch beheerder staan niet op de startpagina: %s", (_, { kort, toelichting }, verwacht) => {
  expect(kort).toBe(verwacht);
  expect(toelichting).not.toBe(verwacht);
});

test("een antwoord dat het portaal niet begrijpt, heet geen storing bij de bron", async () => {
  const console_ = vi.spyOn(console, "error").mockImplementation(() => {});

  api({ afhankelijkheden: { ingericht: true, omgeving: "test" } });

  expect(await standVan(magazijn, "/afhankelijkheden")).toEqual([["critical", "Dit portaal begrijpt de gegevens niet", expect.any(String)]]);
  expect(console_).toHaveBeenCalled();
});

test.each([
  ["magazijn", magazijn, "/meldingen", "De meldingen zijn niet opgehaald"],
  ["magazijn", magazijn, "/wachtrij", "De wachtrij is niet opgehaald"],
  ["magazijn", magazijn, "/afhankelijkheden", "De afhankelijkheden zijn niet opgehaald"],
  ["magazijn", magazijn, "/wissen", "De gegevens over het wissen zijn niet opgehaald"],
  ["stelsel", stelsel, "/stelsel", "Het overzicht van magazijnen is niet opgehaald"],
])("een fout is zelf het oordeel: %s %s%s", async (_, portaal, pad, verwacht) => {
  bootsApiNa(() => json({}, 500));

  const [oordeel, ...rest] = await schermen(portaal).find((s) => s.pad === pad)!.stand!.haal();

  expect(rest).toEqual([]);
  expect(oordeel).toMatchObject({ variant: "critical", tekst: verwacht, nietOpgehaald: true, toelichting: expect.stringContaining("500") });
});
