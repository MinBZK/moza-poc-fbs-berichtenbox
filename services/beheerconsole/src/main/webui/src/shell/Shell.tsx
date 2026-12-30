import "@nldd/design-system/shell";
import "@nldd/design-system/page";
import "@nldd/design-system/page-footer";
import "@nldd/design-system/top-navigation-bar";
import "@nldd/design-system/menu-bar";
import "@nldd/design-system/menu-bar-item";
import "@nldd/design-system/skip-link";
import { queryBreakpoints } from "@nldd/design-system/breakpoints";
import { type ReactNode, useEffect, useRef, useSyncExternalStore } from "react";
import { useLocation, useNavigationType } from "react-router-dom";
import type { Ik } from "./ik";
import { magZien, type Onderdeel } from "./onderdeel";
import { useSchermlink } from "./schermlink";

interface ShellProps {
  titel: string;
  ondertitel?: string;
  /** Staat dan bovenaan naast het logo, met de titel eronder. */
  organisatie?: string;
  onderdelen: Onderdeel[];
  ik: Ik;
  children: ReactNode;
}

const smal = () => window.matchMedia(`(max-width: ${queryBreakpoints.smMax})`);

const volgSmal = (gewijzigd: () => void) => {
  const breedte = smal();

  breedte.addEventListener("change", gewijzigd);

  return () => breedte.removeEventListener("change", gewijzigd);
};

/**
 * Een ander scherm begint bovenaan, met de focus op zijn kop. Anders verdwijnt de focus samen met de aangeklikte link,
 * en blijft de scrollpositie van het vorige scherm staan. Bij terug en vooruit gaat alleen de focus mee: de positie
 * herstelt de browser, zo ver als het scherm op dat moment al gevuld is.
 */
function useBeginBovenaan() {
  const { pathname } = useLocation();
  const soort = useNavigationType();
  const inhoud = useRef<HTMLDivElement>(null);
  const vorig = useRef(pathname);

  useEffect(() => {
    if (vorig.current === pathname) return;

    vorig.current = pathname;

    const kop = inhoud.current?.querySelector("h1") ?? inhoud.current;

    if (soort !== "POP") window.scrollTo(0, 0);

    kop?.setAttribute("tabindex", "-1");

    // Pas in het volgende frame is de kop getekend; eerder neemt hij bij terug en vooruit de focus niet aan.
    const frame = requestAnimationFrame(() => kop?.focus({ preventScroll: true }));

    return () => cancelAnimationFrame(frame);
  }, [pathname, soort]);

  return inhoud;
}

/**
 * Het paginaraamwerk dat elk beheerportaal deelt: navigatiebalk, inhoud en voet. Kent geen
 * FBS-begrippen: titel en ondertitel krijgt hij van de app mee, het menu komt uit de onderdelen. Het
 * menu toont alleen de schermen waarvoor de gebruiker een rol heeft.
 */
export function Shell({ titel, ondertitel, organisatie, onderdelen, ik, children }: ShellProps) {
  const locatie = useLocation();
  const link = useSchermlink();
  const inhoud = useBeginBovenaan();
  const opSmal = useSyncExternalStore(volgSmal, () => smal().matches);
  const woordmerk = [organisatie, titel, ondertitel].filter(Boolean);
  const schermen = onderdelen.flatMap((onderdeel) => onderdeel.schermen).filter((scherm) => magZien(ik, scherm));

  return (
    // Zonder nldd-shell krijgt nldd-page een eigen scrollvak dat bij ons nooit hoeft te scrollen, maar in
    // recente browsers het muiswiel wel tegenhoudt. Met de shell scrolt het document. Geen sticky-header:
    // het designsysteem houdt dan geen ruimte vrij, en een link met focus verdwijnt achter de kop (WCAG 2.4.11).
    <nldd-shell>
      <nldd-page>
        <nldd-skip-link slot="header" href="#inhoud" />
        {/* Naast het menu staat de titel op één regel, en een lange organisatienaam drukt dan het menu weg. Naast het
            logo breekt hij af. Op een smal scherm is het woordmerk er niet, en breekt juist de titelregel af. */}
        <nldd-top-navigation-bar
          slot="header"
          logo-title={woordmerk[0]}
          logo-subtitle={woordmerk[1]}
          logo-supporting-text-1={woordmerk[2]}
          website-title={(opSmal && organisatie) || titel}
        >
          <nldd-menu-bar slot="global" accessible-label="Hoofdmenu">
            {schermen.map((scherm) => (
              <nldd-menu-bar-item
                key={scherm.pad}
                text={scherm.menutekst}
                icon={scherm.icoon}
                {...link(scherm.pad)}
                current={locatie.pathname === scherm.pad || undefined}
              />
            ))}
          </nldd-menu-bar>
          {/* In de balk voor het account, los van de schermen; een gewone link, want uitloggen verlaat de
              app en gaat langs Keycloak. */}
          <nldd-menu-bar slot="utility" accessible-label="Account">
            <nldd-menu-bar-item text={`Uitloggen (${ik.naam})`} href={import.meta.env.BASE_URL + "uitloggen"} />
          </nldd-menu-bar>
        </nldd-top-navigation-bar>
        {/* Geen main: die zet nldd-page er zelf al omheen. */}
        <div id="inhoud" ref={inhoud}>{children}</div>
        <nldd-page-footer slot="footer" />
      </nldd-page>
    </nldd-shell>
  );
}
