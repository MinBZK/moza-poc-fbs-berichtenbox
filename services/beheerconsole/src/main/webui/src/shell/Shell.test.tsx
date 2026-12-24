import { MemoryRouter } from "react-router-dom";
import { expect, test } from "vitest";
import { meld, toon } from "../test/scherm";
import type { Onderdeel } from "./onderdeel";
import { Shell } from "./Shell";

const onderdelen: Onderdeel[] = [
  {
    naam: "proef",
    schermen: [
      { pad: "/", rol: "meekijker", menutekst: "Start", icoon: "house", inhoud: null },
      { pad: "/beheer", rol: "beheerder", menutekst: "Beheer", icoon: "bell", inhoud: null },
      { pad: "/spoor", rol: ["beheerder", "logboekinzage"], menutekst: "Spoor", icoon: "person", inhoud: null },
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

// jsdom kent geen opmaak, dus het scrollen zelf is hier niet te meten; de opbouw wel.
test("de pagina staat in nldd-shell, zodat het document scrolt", async () => {
  const scherm = await shell(["meekijker"]);

  expect(scherm.querySelector("nldd-shell > nldd-page")).not.toBeNull();
  expect(scherm.querySelector("nldd-page")?.getAttribute("data-scroll")).toBe("root");
  // Een vaste kop bedekt met een scrollend document de link die focus krijgt.
  expect(scherm.querySelector("nldd-page")?.hasAttribute("sticky-header")).toBe(false);
});

test("er is één hoofdgebied, en de skiplink wijst naar de inhoud", async () => {
  const scherm = await shell(["meekijker"]);

  expect(scherm.querySelector("nldd-page")?.shadowRoot?.querySelectorAll("main")).toHaveLength(1);
  expect(scherm.querySelectorAll("main")).toHaveLength(0);
  expect(scherm.querySelector(scherm.querySelector("nldd-skip-link")!.href)?.textContent).toBe("inhoud");
});

const menu = (scherm: Element) => [
  ...scherm.querySelectorAll<HTMLElementTagNameMap["nldd-menu-bar-item"]>('[slot="global"] nldd-menu-bar-item'),
];
const actief = (scherm: Element) => menu(scherm).filter((i) => i.current).map((i) => i.text);
const muisklik = (opties: MouseEventInit = {}) => new MouseEvent("click", { bubbles: true, cancelable: true, ...opties });

test("een klik in het menu wisselt van scherm zonder de pagina te laden", async () => {
  const scherm = await shell(["meekijker", "beheerder"]);
  expect(actief(scherm)).toEqual(["Start"]);
  const gebeurtenis = muisklik();

  await meld(menu(scherm)[1], gebeurtenis);

  expect(gebeurtenis.defaultPrevented).toBe(true);
  expect(actief(scherm)).toEqual(["Beheer"]);
});

test.each([{ ctrlKey: true }, { metaKey: true }, { shiftKey: true }, { button: 1 }])(
  "een klik met %j laat de browser zijn werk doen",
  async (opties) => {
    const scherm = await shell(["meekijker", "beheerder"]);
    const gebeurtenis = muisklik(opties);

    await meld(menu(scherm)[1], gebeurtenis);

    expect(gebeurtenis.defaultPrevented).toBe(false);
    expect(actief(scherm)).toEqual(["Start"]);
  },
);

test("uitloggen is een gewone link met de naam van de gebruiker", async () => {
  const scherm = await shell(["meekijker"]);
  const link = scherm.querySelector<HTMLElementTagNameMap["nldd-menu-bar-item"]>('[slot="utility"] nldd-menu-bar-item');

  expect(link?.text).toBe("Uitloggen (Alex)");
  expect(link?.href).toBe("/uitloggen");
});

test.each([
  [["meekijker"], ["Start"]],
  [["meekijker", "beheerder"], ["Start", "Beheer", "Spoor"]],
  [["logboekinzage"], ["Spoor"]],
  [[], []],
])("het menu toont bij rollen %j de schermen %j", async (rollen, verwacht) => {
  const scherm = await shell(rollen);
  const items = [...scherm.querySelectorAll('[slot="global"] nldd-menu-bar-item')];

  expect(items.map((i) => i.getAttribute("text"))).toEqual(verwacht);
});
