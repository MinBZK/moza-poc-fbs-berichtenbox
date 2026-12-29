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
import { opErnst, type Oordeel, Oordeelbanner } from "../../shell/oordeel";
import { useSchermlink } from "../../shell/schermlink";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { Voortgang } from "../../shell/Voortgang";

const MERK: Record<Oordeel["variant"], string> = {
  critical: "Actie nodig",
  warning: "Let op",
  neutral: "Ter info",
  success: "In orde",
};

type Oordelen = Record<string, Oordeel[]>;

/** De actuele stand van elk scherm in [schermen] dat er een heeft, met een link erheen. */
export function StartPagina({ kop, uitleg, schermen }: { kop: string; uitleg: ReactNode; schermen: Scherm[] }) {
  const link = useSchermlink();
  const [oordelen, setOordelen] = useState<Oordelen>({});
  const [opgehaaldOm, setOpgehaaldOm] = useState<Date>();
  const binnen = useRef(new Set<string>());

  const verversing = useVerversen((aanvaard) => {
    // Elk scherm apart, zodat een trage bron de rest niet ophoudt.
    for (const { pad, stand } of schermen) {
      if (!stand || (stand.eenmalig && binnen.current.has(pad))) continue;

      stand.haal().then((oordeel) => {
        if (!aanvaard()) return;

        if (!oordeel.some((o) => o.nietOpgehaald)) binnen.current.add(pad);

        setOordelen((vorige) => ({ ...vorige, [pad]: opErnst(oordeel) }));
        setOpgehaaldOm(new Date());
      });
    }
  });

  const rijen = schermen.filter((s) => s.stand);
  const compleet = rijen.every((s) => oordelen[s.pad]);
  const mislukt = Object.values(oordelen).flat().some((o) => o.nietOpgehaald);
  const samen = compleet ? samenvatting(rijen, oordelen) : undefined;

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>{kop}</h1>
      </nldd-title>
      <nldd-rich-text>{uitleg}</nldd-rich-text>
      <Verversknop verversing={verversing} stand={opgehaaldOm && datumVan(opgehaaldOm)} mislukt={mislukt} />
      <nldd-spacer size="24" />
      {/* Met een key: een schermlezer meldt een ernstiger stand alleen zeker als de banner nieuw is. */}
      {samen && <Oordeelbanner key={samen.variant} oordeel={samen} />}
      <Voortgang laadt={!compleet} bezig="De stand wordt opgehaald." klaar="De stand is opgehaald." />
      <nldd-spacer size="16" />
      <nldd-table columns="minmax(148px,1fr) minmax(180px,3fr)" accessible-label="De stand per onderdeel">
        <nldd-table-row slot="header">
          <nldd-text-cell text="Onderdeel" />
          <nldd-text-cell text="Stand" />
        </nldd-table-row>
        {rijen.map(({ pad, menutekst, stand }) => {
          const [ergste, ...rest] = oordelen[pad] ?? [];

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
                  supporting-text={zinnen(ergste.toelichting, ook(rest), stand?.eenmalig && "Opgehaald bij het openen van dit scherm")}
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

// Niet elke tekst eindigt met een punt.
const zinnen = (...teksten: (string | false | undefined)[]) =>
  teksten
    .filter((t) => typeof t === "string")
    .map((t) => t.replace(/\.$/, ""))
    .join(". ");

// Wat in orde is, hoeft er niet bij als er iets anders te melden is.
const ook = (rest: Oordeel[]) => {
  const over = rest.filter((o) => o.variant !== "success").map((o) => o.tekst);

  return over.length > 0 && `Ook: ${over.join("; ")}`;
};

function samenvatting(rijen: Scherm[], oordelen: Oordelen): Oordeel {
  const met = (...varianten: Oordeel["variant"][]) => rijen.filter((s) => varianten.includes(oordelen[s.pad][0].variant)).map((s) => s.menutekst);
  const aandacht = met("critical", "warning");

  if (aandacht.length > 0) {
    return {
      variant: met("critical").length > 0 ? "critical" : "warning",
      tekst: aandacht.length === 1 ? "1 onderdeel vraagt aandacht" : `${aandacht.length} onderdelen vragen aandacht`,
      toelichting: aandacht.join(", "),
    };
  }

  // Ter info kan ook zijn dat iets hier niet te zien is; dan is niet alles in orde.
  return met("neutral").length > 0
    ? { variant: "neutral", tekst: "Geen onderdeel vraagt nu aandacht" }
    : { variant: "success", tekst: "Alles is in orde" };
}
