import { expect, test } from "vitest";
import { portaal } from "./magazijn";

// De backend eist dezelfde rol; wijkt die hier af, dan verdwijnt een scherm voor wie het wel mag zien.
test("elk scherm staat onder zijn eigen pad, met zijn rol", () => {
  expect(portaal.onderdelen.flatMap((o) => o.schermen).map((s) => [s.pad, s.menutekst, s.rol])).toEqual([
    ["/", "Start", "meekijker"],
    ["/wachtrij", "Wachtrij", "meekijker"],
    ["/aanleveren", "Bericht aanleveren", "beheerder"],
    ["/aansluiting", "Aansluiting", "meekijker"],
    ["/afhankelijkheden", "Afhankelijkheden", "meekijker"],
    ["/wissen", "Controle op wissen", "meekijker"],
    ["/meldingen", "Meldingen", "meekijker"],
    ["/handelingen", "Handelingen", ["beheerder", "logboekinzage"]],
  ]);
});
