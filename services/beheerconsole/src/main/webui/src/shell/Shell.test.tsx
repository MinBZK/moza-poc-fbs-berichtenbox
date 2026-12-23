import { MemoryRouter } from "react-router-dom";
import { expect, test } from "vitest";
import { toon } from "../test/scherm";
import type { Onderdeel } from "./onderdeel";
import { Shell } from "./Shell";

const onderdelen: Onderdeel[] = [
  {
    naam: "proef",
    schermen: [
      { pad: "/", rol: "meekijker", menutekst: "Start", icoon: "house", inhoud: null },
      { pad: "/beheer", rol: "beheerder", menutekst: "Beheer", icoon: "bell", inhoud: null },
    ],
  },
];

const shell = (rollen: string[]) =>
  toon(
    <MemoryRouter>
      <Shell titel="Proef" onderdelen={onderdelen} ik={{ naam: "Alex", rollen } as never}>
        <p>inhoud</p>
      </Shell>
    </MemoryRouter>,
  );

// jsdom kent geen opmaak, dus het scrollen zelf is hier niet te meten. Zonder nldd-shell eromheen houdt
// nldd-page in recente browsers het muiswiel tegen, en scrolt geen enkel scherm.
test("de pagina staat in nldd-shell, zodat het document scrolt", async () => {
  const scherm = await shell(["meekijker"]);

  expect(scherm.querySelector("nldd-shell > nldd-page")).not.toBeNull();
  expect(scherm.querySelector("nldd-page")?.getAttribute("data-scroll")).toBe("root");
});

test.each([
  [["meekijker"], ["Start"]],
  [["meekijker", "beheerder"], ["Start", "Beheer"]],
  [[], []],
])("het menu toont bij rollen %j de schermen %j", async (rollen, verwacht) => {
  const scherm = await shell(rollen);
  const items = [...scherm.querySelectorAll('[slot="global"] nldd-menu-bar-item')];

  expect(items.map((i) => i.getAttribute("text"))).toEqual(verwacht);
});
