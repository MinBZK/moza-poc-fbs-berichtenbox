import { MemoryRouter } from "react-router-dom";
import { expect, test } from "vitest";
import { portaal as magazijn } from "../../portalen/magazijn";
import type { Portaal } from "../../portalen/portaal";
import { portaal as stelsel } from "../../portalen/stelsel";
import { bootsApiNa, json, toon } from "../../test/scherm";

test.each<[string, Portaal, string[]]>([
  ["Beheer van het berichtenmagazijn", magazijn, ["Meldingen", "Wachtrij", "Afhankelijkheden", "Aansluiting", "Controle op wissen", "Werklijst logboek"]],
  ["Beheer van het berichtenstelsel", stelsel, ["Meldingen", "Magazijnen"]],
])("%s: de startpagina toont zijn eigen onderdelen", async (kop, portaal, onderdelen) => {
  bootsApiNa(() => json({}, 500));

  const houder = await toon(<MemoryRouter>{portaal.onderdelen[0].schermen[0].inhoud}</MemoryRouter>);

  expect(houder.querySelector("h1")?.textContent).toBe(kop);
  expect([...houder.querySelectorAll("nldd-link")].map((l) => l.text)).toEqual(onderdelen);
});
