import { expect, test } from "vitest";
import { bootsApiNa } from "../../test/scherm";
import { haalMeldingen } from "./api";

const antwoord = (inhoud: string, status: number, type = "application/json") =>
  new Response(inhoud, { status, headers: { "Content-Type": type } });

test.each([
  ["een foutstatus", antwoord("{}", 500), "de console kon de meldingen niet ophalen (500)"],
  ["een HTML-pagina", antwoord("<html>", 200, "text/html"), "het antwoord was geen lijst met meldingen; log mogelijk opnieuw in"],
  ["kapotte JSON", antwoord("{", 200), "het antwoord van de console was niet te lezen"],
])("%s geeft een leesbare melding", async (_, gegeven, melding) => {
  bootsApiNa(() => gegeven);

  await expect(haalMeldingen()).rejects.toThrow(new Error(melding));
});
