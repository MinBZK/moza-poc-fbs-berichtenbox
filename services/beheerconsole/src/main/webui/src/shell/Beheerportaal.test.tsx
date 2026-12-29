import { MemoryRouter } from "react-router-dom";
import { expect, test } from "vitest";
import type { Portaal } from "../portalen/portaal";
import { meld, toon } from "../test/scherm";
import { Beheerportaal } from "./Beheerportaal";
import type { Ik } from "./ik";

const OIN = "00000001823288444000";

const portaal: Portaal = {
  titel: "Proefmagazijn",
  ondertitel: "Beheer",
  paginatitel: "Beheer proef",
  onderdelen: [
    {
      naam: "proef",
      schermen: [
        { pad: "/", rol: "meekijker", menutekst: "Start", inhoud: <p>start</p> },
        { pad: "/lijst", rol: "meekijker", menutekst: "Lijst", inhoud: <p>lijst</p> },
        { pad: "/beheer", rol: "beheerder", menutekst: "Beheer", inhoud: <p>beheer</p> },
      ],
    },
  ],
};

const open = (extra: Partial<Portaal> = {}, pad = "/", ik: Partial<Ik> = {}) =>
  toon(
    <MemoryRouter initialEntries={[pad]}>
      <Beheerportaal portaal={{ ...portaal, ...extra }} ik={{ naam: "alex", rollen: ["meekijker"], oin: OIN, ...ik }} />
    </MemoryRouter>,
  );

const kop = (scherm: Element) => scherm.querySelector("nldd-top-navigation-bar")?.getAttribute("website-title");

test.each([
  ["/", "Start - Beheer proef"],
  ["/lijst", "Lijst - Beheer proef"],
  ["/beheer", "Geen toegang - Beheer proef"],
  ["/bestaat-niet", "Pagina niet gevonden - Beheer proef"],
])("het tabblad van %s heet '%s'", async (pad, titel) => {
  await open({}, pad);

  expect(document.title).toBe(titel);
});

test("bij een ander scherm verandert de titel van het tabblad mee", async () => {
  const scherm = await open();

  await meld(scherm.querySelectorAll('[slot="global"] nldd-menu-bar-item')[1], new MouseEvent("click", { bubbles: true, cancelable: true }));

  expect(document.title).toBe("Lijst - Beheer proef");
});

test.each([
  ["de naam", async () => "RVO", "RVO"],
  ["de OIN als er geen naam is", async () => undefined, `OIN ${OIN}`],
  ["de OIN als de naam niet op te halen is", () => Promise.reject(new Error("weg")), `OIN ${OIN}`],
])("de kop en het tabblad noemen van wie het portaal is: %s", async (_, haalOrganisatie, verwacht) => {
  const scherm = await open({ haalOrganisatie });

  expect(kop(scherm)).toBe(verwacht);
  expect(document.title).toBe(`Start - Beheer proef - ${verwacht}`);
});

test("ook zonder rol staat er van wie het portaal is", async () => {
  const scherm = await open({ haalOrganisatie: () => Promise.reject(new Error("geen toegang")) }, "/", { rollen: [] });

  expect(kop(scherm)).toBe(`OIN ${OIN}`);
  expect(document.title).toBe(`Geen toegang - Beheer proef - OIN ${OIN}`);
});

test("zolang de naam niet bekend is, en in een portaal zonder organisatie, staat er de titel", async () => {
  expect(kop(await open({ haalOrganisatie: () => new Promise(() => {}) }))).toBe("Proefmagazijn");
  expect(kop(await open({}, "/", { oin: undefined }))).toBe("Proefmagazijn");
});
