import { expect, test } from "vitest";
import { bootsApiNa } from "../../test/scherm";
import { haalAfhankelijkheden } from "./api";

const antwoord = (inhoud: string, status: number, type = "application/json") =>
  new Response(inhoud, { status, headers: { "Content-Type": type } });

const probleem = (type: string) => antwoord(JSON.stringify({ type }), 502, "application/problem+json");

test.each([
  [
    "een configuratiefout",
    probleem("urn:fbs:fout:configuratie-mismatch"),
    "de monitoring (Prometheus) weigert het portaal; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
  ],
  [
    "een ketenfout",
    probleem("urn:fbs:fout:keten-fout"),
    "de monitoring (Prometheus) gaf geen bruikbaar antwoord, dus of de diensten bereikbaar zijn is nu niet bekend",
  ],
  ["een andere foutstatus", antwoord("{}", 403), "het portaal kon de afhankelijkheden niet ophalen (403)"],
  ["een HTML-pagina", antwoord("<html>", 200, "text/html"), "het antwoord was geen lijst met afhankelijkheden; log mogelijk opnieuw in"],
])("%s geeft een leesbare melding", async (_, gegeven, melding) => {
  const api = bootsApiNa(() => gegeven);

  await expect(haalAfhankelijkheden()).rejects.toThrow(new Error(melding));
  expect(api.mock.calls[0][0]).toMatch(/api\/v1\/afhankelijkheden$/);
});
