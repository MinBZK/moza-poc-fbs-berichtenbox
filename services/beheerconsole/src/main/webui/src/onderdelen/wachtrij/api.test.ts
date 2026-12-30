import { expect, test } from "vitest";
import { bootsApiNa } from "../../test/scherm";
import { haalAanmeldingen } from "./api";

const antwoord = (inhoud: string, status: number, type = "application/json") =>
  new Response(inhoud, { status, headers: { "Content-Type": type } });

const probleem = (type: string) => antwoord(JSON.stringify({ type }), 502, "application/problem+json");

test.each([
  [
    "een configuratiefout",
    probleem("urn:fbs:fout:configuratie-mismatch"),
    "het portaal heeft geen toegang tot het magazijn; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
  ],
  ["een ketenfout", probleem("urn:fbs:fout:keten-fout"), "het magazijn gaf geen bruikbaar antwoord"],
  ["een 502 van een proxy", antwoord("<html>", 502, "text/html"), "het magazijn gaf geen bruikbaar antwoord"],
  ["een andere foutstatus", antwoord("{}", 403), "het portaal kon de wachtrij niet ophalen (403)"],
  ["een HTML-pagina", antwoord("<html>", 200, "text/html"), "het antwoord was geen wachtrij; log mogelijk opnieuw in"],
  ["kapotte JSON", antwoord("{", 200), "het antwoord van het portaal was niet te lezen"],
  ["een antwoord zonder inhoud", antwoord("null", 200), "het antwoord van het portaal was niet te lezen"],
  ["een lijst zonder opgesteldOp", antwoord('{"aanmeldingen":[]}', 200), "dit portaal begrijpt het antwoord niet; laad de pagina opnieuw, mogelijk is er een andere versie"],
  ["een onleesbare opgesteldOp", antwoord('{"aanmeldingen":[],"opgesteldOp":"straks"}', 200), "dit portaal begrijpt het antwoord niet; laad de pagina opnieuw, mogelijk is er een andere versie"],
])("%s geeft een leesbare melding", async (_, gegeven, melding) => {
  bootsApiNa(() => gegeven);

  await expect(haalAanmeldingen("WACHTEND", 0)).rejects.toThrow(new Error(melding));
});

test("een oud antwoord valt op per lijst en per pagina", async () => {
  const lijst = (opgesteldOp: string) => () => antwoord(JSON.stringify({ aanmeldingen: [], opgesteldOp }), 200);

  bootsApiNa(lijst("2026-06-01T12:00:00Z"));
  await haalAanmeldingen("WACHTEND", 0);
  await haalAanmeldingen("WACHTEND", 1);
  await haalAanmeldingen("MISLUKT", 0);
  await expect(haalAanmeldingen("WACHTEND", 0)).rejects.toThrow("er kwam een oud antwoord terug");

  // Een ouder antwoord dat later aankomt, is niet bewaard maar traag.
  bootsApiNa(lijst("2026-06-01T11:59:59Z"));
  await expect(haalAanmeldingen("WACHTEND", 0)).resolves.toMatchObject({ opgesteldOp: "2026-06-01T11:59:59Z" });
});
