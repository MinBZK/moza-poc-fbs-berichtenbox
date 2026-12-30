import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/cell";
import "@nldd/design-system/badge";
import "@nldd/design-system/link";
import "@nldd/design-system/spacer";
import { type ReactNode, useRef, useState } from "react";
import { datumVan } from "../../shell/datum";
import type { Scherm } from "../../shell/onderdeel";
import { isErnstiger, opErnst, type Oordeel, Oordeelbanner, type Stand } from "../../shell/oordeel";
import { useSchermlink } from "../../shell/schermlink";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { Voortgang } from "../../shell/Voortgang";

const MERK: Record<Oordeel["variant"], string> = {
  critical: "Actie nodig",
  warning: "Let op",
  neutral: "Ter info",
  success: "In orde",
};

interface Opgehaald {
  /** Het ergste eerst. */
  oordelen: Oordeel[];
  om: Date;
  /** Bij de volgende ronde hoe dan ook opnieuw ophalen. */
  verouderd?: boolean;
}

type Standen = Record<string, Opgehaald>;

/** De actuele stand van elk scherm in [schermen] dat er een heeft, met een link erheen. */
export function StartPagina({ kop, uitleg, schermen }: { kop: string; uitleg: ReactNode; schermen: Scherm[] }) {
  const link = useSchermlink();
  const [standen, setStanden] = useState<Standen>({});
  const [samen, setSamen] = useState<Oordeel>();
  const [opgehaaldOm, setOpgehaaldOm] = useState<Date>();
  const laatste = useRef<Standen>({});
  const rijen = schermen.filter((s) => s.stand);

  const verversing = useVerversen((aanvaard) => {
    const begonnen = new Date();

    const verwerkt = rijen.map(async ({ pad, stand }) => {
      if (!stand || !isToe(stand, laatste.current[pad], begonnen)) return;

      const oordelen = opErnst(await stand.haal());

      if (!aanvaard()) return;

      // Elke rij apart, zodat een trage bron de rest niet ophoudt.
      laatste.current = { ...laatste.current, [pad]: { oordelen, om: new Date() } };
      setStanden(laatste.current);
      // Boven een rij die erger is, mag de balk niet tot het einde van de ronde geruststellen.
      setSamen((balk) => (balk && isErnstiger(oordelen[0], balk) ? samenvatting(rijen, laatste.current) : balk));
    });

    // Verder pas na de hele ronde: een schermlezer leest de balk bij elke wijziging opnieuw voor.
    void Promise.all(verwerkt).then(() => {
      if (!aanvaard()) return;

      setSamen(samenvatting(rijen, laatste.current));
      setOpgehaaldOm(begonnen);
    });
  });

  const wissel = () => {
    // Na het hervatten is alles vers, ook wat anders minder vaak opgehaald wordt.
    laatste.current = Object.fromEntries(Object.entries(laatste.current).map(([pad, stand]) => [pad, { ...stand, verouderd: true }]));
    verversing.wissel();
  };

  const mislukt = Object.values(standen).some((s) => s.oordelen.some((o) => o.nietOpgehaald));
  const stand = opgehaaldOm && datumVan(opgehaaldOm);

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>{kop}</h1>
      </nldd-title>
      <nldd-rich-text>{uitleg}</nldd-rich-text>
      <Verversknop verversing={{ ...verversing, wissel }} stand={stand} mislukt={mislukt} />
      {verversing.gepauzeerd && mislukt && stand && <p>Wat wel opgehaald is, is de stand van {stand}.</p>}
      <nldd-spacer size="24" />
      {/* Alleen een kritieke banner is een alert, en die meldt een schermlezer zeker als hij nieuw is. De andere zijn
          een statusmelding: daarvan meldt hij juist een wijziging in het bestaande element. */}
      {samen && <Oordeelbanner key={samen.variant === "critical" ? "alert" : "status"} oordeel={samen} />}
      <Voortgang laadt={!samen} bezig="De stand wordt opgehaald." klaar={mislukt ? "" : "De stand is opgehaald."} />
      <nldd-spacer size="16" />
      <nldd-table columns="minmax(148px,1fr) minmax(180px,3fr)" sm-columns="minmax(140px,1fr) minmax(0,2fr)" accessible-label="De stand per onderdeel">
        <nldd-table-row slot="header">
          <nldd-text-cell text="Onderdeel" />
          <nldd-text-cell text="Stand" />
        </nldd-table-row>
        {rijen.map(({ pad, menutekst, stand: { hoogstensElkeMinuten } = {} }) => {
          const { oordelen: [ergste, ...rest], om } = standen[pad] ?? { oordelen: [] };

          return (
            <nldd-table-row key={pad}>
              <nldd-cell row-header>
                <div>
                  <nldd-link {...link(pad)} text={menutekst} />
                </div>
                {ergste && <nldd-badge color={ergste.variant} text={ergste.nietOpgehaald ? "Niet bekend" : MERK[ergste.variant]} />}
              </nldd-cell>
              {ergste ? (
                <nldd-text-cell
                  text={ergste.tekst}
                  supporting-text={zinnen(
                    ergste.kort ?? ergste.toelichting,
                    ook(rest),
                    hoogstensElkeMinuten !== undefined && `Stand van ${datumVan(om)}; ververst hooguit elke ${hoogstensElkeMinuten} minuten`,
                  )}
                />
              ) : (
                <nldd-text-cell text="Wordt opgehaald" />
              )}
            </nldd-table-row>
          );
        })}
      </nldd-table>
    </nldd-simple-section>
  );
}

const isToe = ({ hoogstensElkeMinuten = 0 }: Stand, vorige: Opgehaald | undefined, nu: Date) =>
  !vorige || vorige.verouderd || nu.getTime() - vorige.om.getTime() >= hoogstensElkeMinuten * 60_000;

// Niet elke tekst begint met een hoofdletter of eindigt met een punt.
const zinnen = (...teksten: (string | false | undefined)[]) =>
  teksten
    .filter((t) => typeof t === "string")
    .map((t) => t.charAt(0).toUpperCase() + t.slice(1).replace(/\.$/, ""))
    .join(". ");

// Wat in orde is, hoeft er niet bij als er iets anders te melden is.
const ook = (rest: Oordeel[]) => {
  const over = rest.filter((o) => o.variant !== "success").map((o) => o.tekst.charAt(0).toLowerCase() + o.tekst.slice(1));

  return over.length > 0 && `Ook: ${over.join("; ")}`;
};

const onderdelen = (aantal: number) => (aantal === 1 ? "1 onderdeel" : `${aantal} onderdelen`);

function samenvatting(rijen: Scherm[], standen: Standen): Oordeel {
  const met = (kies: (oordeel: Oordeel) => boolean | undefined) => rijen.filter((s) => standen[s.pad].oordelen.some(kies)).map((s) => s.menutekst);
  const onbekend = met((o) => o.nietOpgehaald);
  const info = met((o) => o.variant === "neutral");
  const aandacht = met((o) => !o.nietOpgehaald && o.variant !== "neutral" && o.variant !== "success");

  if (aandacht.length > 0) {
    return {
      variant: met((o) => o.variant === "critical").length > 0 ? "critical" : "warning",
      tekst: `${onderdelen(aandacht.length)} ${aandacht.length === 1 ? "vraagt" : "vragen"} aandacht`,
      toelichting: zinnen(aandacht.join(", "), onbekend.length > 0 && `Niet alles bekend van: ${onbekend.join(", ")}`),
    };
  }

  if (onbekend.length > 0) {
    return { variant: "critical", tekst: `Van ${onderdelen(onbekend.length)} is de stand niet bekend`, toelichting: onbekend.join(", ") };
  }

  // Ter info kan ook zijn dat iets hier niet te zien is; dan is niet alles in orde.
  return info.length > 0
    ? { variant: "neutral", tekst: "Geen onderdeel vraagt nu aandacht", toelichting: `Ter info: ${info.join(", ")}` }
    : { variant: "success", tekst: "Alles is in orde" };
}
