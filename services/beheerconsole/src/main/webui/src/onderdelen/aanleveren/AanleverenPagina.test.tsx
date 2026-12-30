import { act } from "react";
import { afterEach, expect, test, vi } from "vitest";
import { PortaalgegevensProvider } from "../../shell/portaalgegevens";
import { bootsApiNa, json, meld, tekst, toon, uitgesteld } from "../../test/scherm";
import { AanleverenPagina } from "./AanleverenPagina";
import { aanleveren } from "./onderdeel";

afterEach(() => vi.useRealTimers());

const GELUKT = { berichtId: "bericht-7", publicatietijdstip: "2026-12-24T09:00:00Z" };
const INGEVULD = { type: "BSN", waarde: " 999993653 ", onderwerp: "Onderwerp", inhoud: "Tekst" };

const pdf = (naam: string, inhoud = "pdf", type = "application/pdf") => new File([inhoud], naam, { type });

const zwaar = (naam: string, size: number) => Object.defineProperty(pdf(naam), "size", { value: size });

/** Zet waarden zoals de velden ze zelf bijhouden en verstuurt; de controle van de browser kent jsdom niet. */
async function verstuur(velden: Record<string, string> = INGEVULD, bestanden: File[] = [], keer = 1) {
  const scherm = await toon(<AanleverenPagina />);
  const veld = (naam: string) => scherm.querySelector(`[name="${naam}"]`)!;

  await act(async () => {
    for (const [naam, value] of Object.entries(velden)) Object.assign(veld(naam), { value });

    Object.defineProperty(veld("bijlagen"), "files", { value: bestanden, configurable: true });
  });

  for (let i = 0; i < keer; i++) await meld(scherm.querySelector("form"), new Event("submit", { bubbles: true, cancelable: true }));

  return scherm;
}

/** Wacht op het lezen van bestanden, dat buiten React om loopt. */
const totdat = (klaar: () => void) => act(async () => vi.waitFor(klaar));

const verzonden = (api: ReturnType<typeof bootsApiNa>) => JSON.parse(api.mock.calls[0][1]!.body as string);

test("de browser controleert de spelling van het nummer en de tekst niet", async () => {
  const scherm = await toon(<AanleverenPagina />);

  for (const naam of ["waarde", "onderwerp", "inhoud"]) {
    const invoer = scherm.querySelector(`[name="${naam}"]`)?.shadowRoot?.querySelector("input, textarea");

    expect(invoer?.getAttribute("spellcheck"), naam).toBe("false");
  }
});

test.each([
  ["RVO", "De afzender is altijd RVO."],
  [undefined, "De afzender is altijd je eigen organisatie."],
])("bij organisatie %s staat er wie de afzender is", async (organisatie, verwacht) => {
  const scherm = await toon(
    <PortaalgegevensProvider paginatitel="Beheer" organisatie={organisatie}>
      <AanleverenPagina />
    </PortaalgegevensProvider>,
  );

  expect(tekst(scherm).replace(/\s+/g, " ")).toContain(verwacht);
});

test("het bericht gaat met de eigen header naar het portaal, zonder nummer in het adres", async () => {
  const api = bootsApiNa(() => json(GELUKT, 201));

  const scherm = await verstuur();

  expect(api).toHaveBeenCalledTimes(1);
  expect(api.mock.calls[0][0]).toBe("/api/v1/aanleveringen");
  expect(api.mock.calls[0][1]).toMatchObject({ method: "POST", headers: { "X-Beheerportaal": "scherm", "Content-Type": "application/json" } });
  expect(verzonden(api)).toEqual({ ontvanger: { type: "BSN", waarde: "999993653" }, onderwerp: "Onderwerp", inhoud: "Tekst", bijlagen: [] });

  for (const deel of ["Het bericht is aangeleverd", "bericht-7", "24 dec 2026", "10:00"]) expect(tekst(scherm)).toContain(deel);
});

test.each([
  ["09:30", "2026-12-24T08:30:00.000Z"],
  ["", "2026-12-23T23:00:00.000Z"],
])("datum met tijd '%s' wordt een tijdstip", async (tijd, verwacht) => {
  const api = bootsApiNa(() => json(GELUKT, 201));

  await verstuur({ ...INGEVULD, datum: "2026-12-24", tijd });

  expect(verzonden(api).publicatietijdstip).toBe(verwacht);
});

test.each([1, 2])("%i bijlagen gaan mee als Base64, in volgorde", async (aantal) => {
  const api = bootsApiNa(() => json(GELUKT, 201));
  const namen = ["een.pdf", "twee.PDF"].slice(0, aantal);

  await verstuur(INGEVULD, namen.map((naam, i) => pdf(naam, naam, i === 0 ? "application/pdf" : "")));
  await totdat(() => expect(api).toHaveBeenCalled());

  expect(verzonden(api).bijlagen).toEqual(namen.map((naam) => ({ naam, mimeType: "application/pdf", inhoud: btoa(naam) })));
});

test.each<[string, Record<string, string>, File[]]>([
  ["geen pdf", {}, [pdf("goed.pdf"), pdf("foto.png", "x", "image/png")]],
  ["'notitie.docx' is geen pdf", {}, [pdf("notitie.docx", "x", "")]],
  ["is leeg", {}, [pdf("leeg.pdf", "")]],
  ["samen groter dan 25 MB", {}, [zwaar("a.pdf", 25 * 1024 * 1024), pdf("b.pdf", "x")]],
  ["langer dan 1 MB", { inhoud: "é".repeat(512 * 1024 + 1) }, []],
  ["geen datum", { tijd: "09:30" }, []],
])("'%s' wordt al in het scherm geweigerd", async (reden, velden, bestanden) => {
  const api = bootsApiNa(() => json(GELUKT, 201));

  const scherm = await verstuur({ ...INGEVULD, ...velden }, bestanden);

  expect(tekst(scherm)).toContain("Het bericht is niet aangeleverd");
  expect(tekst(scherm)).toContain(reden);
  expect(api).not.toHaveBeenCalled();
});

test("precies op de grens mag wel", async () => {
  const api = bootsApiNa(() => json(GELUKT, 201));

  await verstuur({ ...INGEVULD, inhoud: "é".repeat(512 * 1024) }, [zwaar("a.pdf", 25 * 1024 * 1024)]);
  await totdat(() => expect(api).toHaveBeenCalled());
});

test("twee keer versturen terwijl het eerste loopt, geeft één bericht", async () => {
  const { belofte, geef } = uitgesteld();
  const api = bootsApiNa(() => belofte);

  const scherm = await verstuur(INGEVULD, [], 2);

  expect(api).toHaveBeenCalledTimes(1);
  expect(tekst(scherm)).toContain("Het bericht wordt aangeleverd");

  await act(async () => geef(json(GELUKT, 201)));

  expect(tekst(scherm)).toContain("Het bericht is aangeleverd");
});

test("na een geslaagde aanlevering is het formulier leeg, na een weigering niet", async () => {
  const reset = vi.spyOn(HTMLFormElement.prototype, "reset");
  let antwoord = json({ type: "urn:fbs:fout:ongeldig-verzoek", detail: "x" }, 400);
  bootsApiNa(() => antwoord);

  const scherm = await verstuur();
  expect(reset).not.toHaveBeenCalled();

  antwoord = json(GELUKT, 201);
  await meld(scherm.querySelector("form"), new Event("submit", { bubbles: true, cancelable: true }));

  expect(reset).toHaveBeenCalledTimes(1);
  expect(tekst(scherm)).not.toContain("niet aangeleverd");
});

const naarInloggen = () => Object.defineProperty(new Response(), "type", { value: "opaqueredirect" });
const probleem = (status: number, code: string, detail?: string) => () => json({ type: `urn:fbs:fout:${code}`, detail }, status);

test.each<[string, () => Response]>([
  ["BSN voldoet niet aan elfproef", probleem(400, "ongeldig-verzoek", "BSN voldoet niet aan elfproef")],
  ["ontvangt geen berichten", probleem(409, "conflict", "ontvangt geen berichten")],
  ["te groot", () => new Response("", { status: 413 })],
  ["geen berichten aanleveren", probleem(403, "geen-toegang")],
  ["probeer het later opnieuw", probleem(503, "tijdelijk-niet-beschikbaar")],
  ["niet van de schermen", probleem(403, "geen-toegang", "niet van de schermen")],
  ["geen berichten aanleveren", () => new Response("", { status: 403 })],
  ["niet goed op elkaar ingesteld", probleem(502, "configuratie-mismatch")],
  ["nieuw tabblad", naarInloggen],
])("zeker niet aangeleverd: '%s'", async (reden, antwoord) => {
  bootsApiNa(antwoord);

  const scherm = await verstuur();

  expect(tekst(scherm)).toContain("Het bericht is niet aangeleverd");
  expect(tekst(scherm)).toContain(reden);
});

test.each<[string, () => Response | Promise<Response>]>([
  ["een fout in de keten", probleem(502, "keten-fout")],
  ["een fout in het portaal", probleem(500, "interne-fout")],
  ["een 503 van een proxy", () => new Response("<html>", { status: 503 })],
  ["een 201 zonder bericht", () => json({}, 201)],
  ["een onleesbare 201", () => new Response("<html>", { status: 201 })],
  ["geen antwoord op tijd", () => Promise.reject(new DOMException("x", "TimeoutError"))],
  ["een verbroken verbinding", () => Promise.reject(new TypeError("x"))],
])("niet bekend of het lukte: %s", async (_, antwoord) => {
  vi.useFakeTimers({ toFake: ["Date"], now: new Date("2026-12-24T09:42:00Z") });
  bootsApiNa(antwoord);

  const scherm = await verstuur();

  expect(tekst(scherm)).toContain("Het is niet bekend of het bericht is aangeleverd");
  for (const deel of ["24 dec 2026", "10:42", "volgens de klok van deze computer", "Open Handelingen in een nieuw tabblad", "Niet bekend of het gelukt is"]) expect(tekst(scherm)).toContain(deel);
});

test("een bestand dat niet te lezen is, wordt niet verstuurd", async () => {
  const api = bootsApiNa(() => json(GELUKT, 201));
  vi.spyOn(FileReader.prototype, "readAsDataURL").mockImplementation(function (this: FileReader) {
    this.onerror?.(new ProgressEvent("error") as ProgressEvent<FileReader>);
  });

  const scherm = await verstuur(INGEVULD, [pdf("weg.pdf")]);

  expect(tekst(scherm)).toContain("'weg.pdf' is niet te lezen");
  expect(api).not.toHaveBeenCalled();
});

// Het portaal wacht zelf een minuut op het magazijn; wie eerder opgeeft, mist de uitkomst.
test("het scherm wacht langer dan het portaal", async () => {
  const wachttijd = vi.spyOn(AbortSignal, "timeout");
  bootsApiNa(() => json(GELUKT, 201));

  await verstuur();

  expect(wachttijd.mock.calls[0][0]).toBeGreaterThan(60_000);
});

test.each([
  ["1234567", false],
  ["12345678", true],
  [" 12345678901234567890 ", true],
  ["123456789012345678901", false],
  ["1234 5678", false],
])("nummer '%s' past in het veld: %s", async (nummer, goed) => {
  const scherm = await toon(<AanleverenPagina />);
  const patroon = scherm.querySelector<HTMLElement & { match: string }>("#waarde-cijfers")!.match;

  expect(new RegExp(patroon).test(nummer)).toBe(goed);
});

test("alleen een beheerder ziet dit scherm in het menu", () => {
  expect(aanleveren.schermen.map((s) => s.rol)).toEqual(["beheerder"]);
});
