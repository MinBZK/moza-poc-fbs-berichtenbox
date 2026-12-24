import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/link";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/spacer";
import { useState } from "react";
import { datum, datumVan } from "../../shell/datum";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { Voortgang } from "../../shell/Voortgang";
import { haalWissen, type Wisoverzicht } from "./api";

const FOUTEN: Record<string, string> = {
  wissen: "bericht niet te wissen",
  logboek: "gewist, maar niet vastgelegd in het logboek",
  ronde: "ronde afgebroken",
};

const OORDEEL: Record<NonNullable<Wisoverzicht["stand"]>, [variant: "success" | "warning" | "critical" | "neutral", text: string, toelichting?: string]> = {
  LOOPT: ["success", "Het wissen loopt"],
  FOUTEN: [
    "warning",
    "Bij het wissen ging iets mis",
    "Een bericht dat niet te wissen was, komt de volgende ronde weer aan de beurt. Zoek in de log van het magazijn op hard-delete.",
  ],
  STAAT_STIL: [
    "critical",
    "Het wissen staat stil",
    "Verwijderde berichten blijven langer staan dan de bewaartermijn. Zoek in de log van het magazijn op hard-delete.",
  ],
  NOG_GEEN_RONDE: ["neutral", "Er is nog geen ronde geweest", "Het magazijn wordt nog maar kort gemeten."],
  GEEN_MEETGEGEVENS: ["warning", "Er zijn geen meetgegevens van je magazijn"],
};

const aantal = (n: number, een: string, meer: string) => (n === 1 ? `1 ${een}` : `${n.toLocaleString("nl-NL")} ${meer}`);

const UUR = 3600;
const DAG = 24 * UUR;

const duur = (seconden: number) =>
  seconden < UUR
    ? "minder dan een uur"
    : seconden < 2 * DAG
      ? aantal(Math.floor(seconden / UUR), "uur", "uur")
      : aantal(Math.floor(seconden / DAG), "dag", "dagen");

const wanneer = (op?: string) => (op ? datum(op) : "Niet in de laatste zeven dagen");

function rijen(w: Wisoverzicht): [vraag: string, antwoord: string, toelichting?: string][] {
  const fouten = w.fouten ?? [];
  const achterstand = w.achterstandSeconden ?? 0;

  return [
    ["Laatste ronde", wanneer(w.laatsteRondeOp)],
    ["Laatste ronde zonder fouten", wanneer(w.laatsteGeslaagdeRondeOp)],
    ["Definitief gewist", aantal(w.aantalGewist ?? 0, "bericht", "berichten"), "In de laatste zeven dagen, bij benadering"],
    [
      "Wacht nog op wissen",
      w.aantalWachtend === undefined ? "Nog niet geteld" : aantal(w.aantalWachtend, "bericht", "berichten"),
      w.aantalWachtend === undefined
        ? "Het magazijn telt dit bij een ronde, en maakte er sinds zijn laatste start nog geen af"
        : achterstand > 0
          ? `Het oudste had ${duur(achterstand)} eerder gewist moeten zijn`
          : undefined,
    ],
    [
      "Fouten in het laatste etmaal",
      fouten.length === 0 ? "Geen" : fouten.map((f) => `${f.aantal} × ${FOUTEN[f.soort] ?? f.soort}`).join(", "),
    ],
  ];
}

export function WissenPagina() {
  const [stand, setStand] = useState<{ wissen: Wisoverzicht; opgehaaldOm: Date }>();
  const [fout, setFout] = useState<string>();

  const verversing = useVerversen((aanvaard) => {
    haalWissen().then(
      (wissen) => {
        if (!aanvaard()) return;

        setStand({ wissen, opgehaaldOm: new Date() });
        setFout(undefined);
      },
      (e: Error) => {
        if (aanvaard()) setFout(e.message);
      },
    );
  });

  const wissen = stand?.wissen;
  const heeftCijfers = wissen?.stand !== undefined && wissen.stand !== "GEEN_MEETGEGEVENS";

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Wissen</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Een verwijderd bericht blijft nog een vaste termijn bewaard. Daarna wist het magazijn het definitief, in
          een ronde die standaard elke nacht draait. Hier staat of dat op tijd gebeurt.
        </p>
      </nldd-rich-text>
      <Verversknop verversing={verversing} stand={stand && datumVan(stand.opgehaaldOm)} mislukt={fout !== undefined} />
      <nldd-spacer size="24" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De gegevens over het wissen zijn niet opgehaald"
          supporting-text={stand && heeftCijfers ? `${fout}. Hieronder de stand van ${datumVan(stand.opgehaaldOm)}.` : fout}
        />
      )}
      {!fout && wissen && <Oordeel wissen={wissen} />}
      <Voortgang laadt={!fout && !stand} bezig="De gegevens over het wissen worden opgehaald." klaar={fout ? "" : "De gegevens over het wissen zijn opgehaald."} />
      {wissen && heeftCijfers && (
        <>
          <nldd-spacer size="16" />
          <nldd-table columns="minmax(130px,1fr) minmax(130px,1fr)" accessible-label="Het definitief wissen van berichten">
            <nldd-table-row slot="header">
              <nldd-text-cell text="Onderdeel" />
              <nldd-text-cell text="Stand" />
            </nldd-table-row>
            {rijen(wissen).map(([vraag, antwoord, toelichting]) => (
              <nldd-table-row key={vraag}>
                <nldd-text-cell row-header text={vraag} />
                <nldd-text-cell text={antwoord} supporting-text={toelichting} />
              </nldd-table-row>
            ))}
          </nldd-table>
          <p>Gemeten in de omgeving {wissen.omgeving}.</p>
        </>
      )}
      {wissen?.dashboardUrl && (
        <>
          <nldd-spacer size="16" />
          <nldd-link href={wissen.dashboardUrl} text="Bekijk het verloop in het dashboard" target="_blank" rel="noopener noreferrer" />
        </>
      )}
    </nldd-simple-section>
  );
}

function Oordeel({ wissen: { stand, omgeving } }: { wissen: Wisoverzicht }) {
  if (stand === undefined) {
    return (
      <nldd-banner
        variant="neutral"
        text="Het wissen is hier niet te zien"
        supporting-text="Dit portaal heeft geen verbinding met de monitoring. Stel BEHEERPORTAAL_PROMETHEUS_URL in."
      />
    );
  }

  const [variant, tekst, toelichting] = OORDEEL[stand];

  return (
    <nldd-banner
      variant={variant}
      text={tekst}
      supporting-text={
        stand === "GEEN_MEETGEGEVENS"
          ? `De monitoring meet nu niets in de omgeving ${omgeving}. Staat het magazijn aan, en leest de monitoring deze omgeving?`
          : toelichting
      }
    />
  );
}
