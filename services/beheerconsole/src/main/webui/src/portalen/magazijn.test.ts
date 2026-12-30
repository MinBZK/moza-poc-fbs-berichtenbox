import { expect, test } from "vitest";
import { portaal } from "./magazijn";

// De backend eist dezelfde rol; wijkt die hier af, dan verdwijnt een scherm voor wie het wel mag zien.
test("elk scherm staat onder zijn eigen pad, met zijn rol", () => {
  expect(portaal.onderdelen.flatMap((o) => o.schermen).map((s) => [s.pad, s.menutekst, s.rol])).toEqual([
    ["/", "Start", "meekijker"],
    ["/meldingen", "Meldingen", "meekijker"],
    ["/wachtrij", "Wachtrij", "meekijker"],
    ["/aanleveren", "Bericht aanleveren", "beheerder"],
    ["/afhankelijkheden", "Afhankelijkheden", "meekijker"],
    ["/aansluiting", "Aansluiting", "meekijker"],
    ["/wissen", "Controle op wissen", "meekijker"],
    ["/logboek", "Werklijst logboek", "meekijker"],
    ["/handelingen", "Handelingen", ["beheerder", "logboekinzage"]],
  ]);
});
