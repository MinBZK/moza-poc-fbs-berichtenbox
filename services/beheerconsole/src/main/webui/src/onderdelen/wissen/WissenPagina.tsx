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
import { Oordeelbanner } from "../../shell/oordeel";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { Voortgang } from "../../shell/Voortgang";
import { haalWissen, type Wisfout, type Wisoverzicht } from "./api";
import { oordeel } from "./oordeel";

const SOORTEN: Record<string, string> = {
  wissen: "bericht niet gewist, of dat is onbekend",
  logboek: "bericht gewist zonder registratie in het logboek",
  ronde: "ronde voortijdig gestopt",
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

const NIET_BEKEND = "Niet bekend";

function rijen(w: Wisoverzicht): [vraag: string, antwoord: string, toelichting?: string][] {
  const wanneer = (op?: string) =>
    op ? datum(op) : w.stand === "NOG_GEEN_RONDE" ? "Nog niet gemeten" : "Niet in de laatste zeven dagen";
  const berichten = (n?: number) => (n === undefined ? NIET_BEKEND : aantal(n, "bericht", "berichten"));
  const achterstand = w.achterstandSeconden ?? 0;

  return [
    ["Laatste ronde", wanneer(w.laatsteRondeOp)],
    ["Laatste ronde zonder fouten", wanneer(w.laatsteGeslaagdeRondeOp)],
    ["Definitief gewist", berichten(w.aantalGewist), "In de laatste zeven dagen, bij benadering"],
    [
      "Wacht nog op wissen",
      berichten(w.aantalWachtend),
      `${achterstand > 0 ? `Het oudste had ${duur(achterstand)} eerder gewist moeten zijn. ` : ""}Geteld na de laatste ronde of bij de laatste start`,
    ],
    ["Fouten in het laatste etmaal", foutenlijst(w.fouten)],
  ];
}

function foutenlijst(fouten?: Wisfout[]): string {
  if (!fouten) return NIET_BEKEND;

  if (fouten.length === 0) return "Geen gemeten";

  return fouten.map((f) => `${f.aantal} × ${SOORTEN[f.soort] ?? `andere fout (${f.soort})`}`).join("; ");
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
  const uitkomst = wissen && oordeel(wissen);

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Controle op wissen</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Een verwijderd bericht blijft bewaard tot de bewaartermijn van dit magazijn voorbij is. Daarna wist het
          magazijn het definitief, in een ronde die standaard elke nacht draait. Hier staat of dat op tijd gebeurt.
        </p>
      </nldd-rich-text>
      <Verversknop verversing={verversing} stand={stand && datumVan(stand.opgehaaldOm)} mislukt={fout !== undefined} />
      <nldd-spacer size="24" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De gegevens over het wissen zijn niet opgehaald"
          supporting-text={stand && heeftCijfers ? `${fout}. Hieronder de stand van ${datumVan(stand.opgehaaldOm)}: ${uitkomst?.tekst}.` : fout}
        />
      )}
      {/* Met een key: een schermlezer meldt een ernstiger stand alleen zeker als de banner nieuw is. */}
      {!fout && uitkomst && <Oordeelbanner key={uitkomst.variant} oordeel={uitkomst} />}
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
