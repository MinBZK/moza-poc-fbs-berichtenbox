import { act } from "react";
import { MemoryRouter, useNavigate } from "react-router-dom";
import { expect, test, vi } from "vitest";
import type { Portaal } from "../portalen/portaal";
import { meld, toon } from "../test/scherm";
import { Beheerportaal } from "./Beheerportaal";
import type { Ik, Rol } from "./ik";
import { useHeeftRol } from "./portaalgegevens";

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

const inKop = (scherm: Element, attribuut: string) => scherm.querySelector("nldd-top-navigation-bar")?.getAttribute(attribuut);
const kop = (scherm: Element) => inKop(scherm, "logo-title");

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
  ["de OIN als de naam leeg is", async () => " ", `OIN ${OIN}`],
  ["de OIN als de naam niet op te halen is", () => Promise.reject(new Error("weg")), `OIN ${OIN}`],
])("de kop en het tabblad noemen van wie het portaal is: %s", async (_, haalOrganisatie, verwacht) => {
  const scherm = await open({ haalOrganisatie });

  expect(kop(scherm)).toBe(verwacht);
  expect(document.title).toBe(`Start - ${verwacht} - Beheer proef`);
});

test("ook zonder rol staat er van wie het portaal is", async () => {
  const scherm = await open({ haalOrganisatie: () => Promise.reject(new Error("geen toegang")) }, "/", { rollen: [] });

  expect(kop(scherm)).toBe(`OIN ${OIN}`);
  expect(document.title).toBe(`Geen toegang - OIN ${OIN} - Beheer proef`);
});

test("zolang de naam niet bekend is, en in een portaal zonder organisatie, staat er de titel", async () => {
  expect(kop(await open({ haalOrganisatie: () => new Promise(() => {}) }))).toBe("Proefmagazijn");
  expect(kop(await open({}, "/", { oin: undefined }))).toBe("Proefmagazijn");
  expect(kop(await open({ haalOrganisatie: async () => undefined }, "/", { oin: undefined }))).toBe("Proefmagazijn");
});

// Naast het menu drukt een lange naam de schermen weg; op een smal scherm is het woordmerk naast het logo er niet.
test("de organisatie staat naast het logo, en alleen op een smal scherm op de titelregel", async () => {
  const breedte = Object.assign(new EventTarget(), { matches: false });

  vi.stubGlobal("matchMedia", () => breedte);

  const scherm = await open({ haalOrganisatie: async () => "RVO" });

  expect(["logo-title", "logo-subtitle", "logo-supporting-text-1"].map((naam) => inKop(scherm, naam))).toEqual(["RVO", "Proefmagazijn", "Beheer"]);
  expect(inKop(scherm, "website-title")).toBe("Proefmagazijn");

  await act(async () => {
    breedte.matches = true;
    breedte.dispatchEvent(new Event("change"));
  });

  expect(inKop(scherm, "website-title")).toBe("RVO");
});

test("zonder organisatie staan titel en ondertitel naast het logo", async () => {
  const scherm = await open();

  expect(["logo-title", "logo-subtitle", "logo-supporting-text-1"].map((naam) => inKop(scherm, naam))).toEqual(["Proefmagazijn", "Beheer", null]);
});

const Terug = () => {
  const navigeer = useNavigate();

  return <button onClick={() => navigeer(-1)}>terug</button>;
};

const frame = () => act(() => new Promise<void>((klaar) => requestAnimationFrame(() => klaar())));

test("een ander scherm begint bovenaan met de focus op zijn kop; bij terug verschuift alleen de focus", async () => {
  const focus = vi.spyOn(HTMLElement.prototype, "focus");
  const scrol = vi.spyOn(window, "scrollTo").mockImplementation(() => {});
  // De div voorkomt dat React de kop hergebruikt; echte schermen zijn elk een eigen component.
  const schermen = [
    { pad: "/", rol: "meekijker" as const, menutekst: "Start", inhoud: <div><h1>start</h1></div> },
    { pad: "/lijst", rol: "meekijker" as const, menutekst: "Lijst", inhoud: <><h1>lijst</h1><Terug /></> },
  ];
  const scherm = await open({ onderdelen: [{ naam: "proef", schermen }] });
  const kies = async (nummer: number) => {
    await meld(scherm.querySelectorAll('[slot="global"] nldd-menu-bar-item')[nummer], new MouseEvent("click", { bubbles: true, cancelable: true }));
    await frame();
  };

  await frame();
  expect(document.activeElement).toBe(document.body);
  // Ook niet na een klik op het scherm dat al openstaat.
  await kies(0);
  expect(document.activeElement).toBe(document.body);
  expect(scrol).not.toHaveBeenCalled();

  await kies(1);
  expect(scherm.querySelector("h1")?.textContent).toBe("lijst");
  expect(document.activeElement).toBe(scherm.querySelector("h1"));
  expect(focus).toHaveBeenLastCalledWith({ preventScroll: true });
  expect(scrol).toHaveBeenCalledExactlyOnceWith(0, 0);

  // Nog een klik op Lijst is geen stap: terug gaat meteen naar het vorige scherm.
  await kies(1);
  await meld(scherm.querySelector("button"), new MouseEvent("click", { bubbles: true }));
  await frame();
  expect(scherm.querySelector("h1")?.textContent).toBe("start");
  expect(document.activeElement).toBe(scherm.querySelector("h1"));
  expect(scrol).toHaveBeenCalledTimes(1);

  await kies(1);
  expect(scherm.querySelector("h1")?.textContent).toBe("lijst");
  expect(document.activeElement).toBe(scherm.querySelector("h1"));
  expect(scrol).toHaveBeenCalledTimes(2);
});

const AlleenBeheerder = () => <p>{useHeeftRol("beheerder") ? "met knop" : "zonder knop"}</p>;

test.each<[Rol[], string]>([
  [["meekijker"], "zonder knop"],
  [["meekijker", "beheerder"], "met knop"],
])("een scherm weet of de gebruiker met de rollen %j iets mag veranderen", async (rollen, verwacht) => {
  const onderdelen = [{ naam: "proef", schermen: [{ pad: "/", rol: "meekijker" as const, menutekst: "Start", inhoud: <AlleenBeheerder /> }] }];
  const scherm = await open({ onderdelen }, "/", { rollen });

  expect(scherm.textContent).toContain(verwacht);
});

test("zonder bekende rollen mag de gebruiker niets veranderen", async () => {
  expect((await toon(<AlleenBeheerder />)).textContent).toBe("zonder knop");
});
