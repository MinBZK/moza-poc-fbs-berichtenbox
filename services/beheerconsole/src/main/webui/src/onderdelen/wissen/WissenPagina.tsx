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
import { haalWissen, type Wisfout, type Wisoverzicht } from "./api";

const SOORTEN: Record<string, string> = {
  wissen: "bericht niet gewist, of dat is onbekend",
  logboek: "bericht gewist zonder registratie in het logboek",
  ronde: "ronde voortijdig gestopt",
};

const GEVOLGEN: [soort: string, gevolg: string][] = [
  [
    "wissen",
    "Een bericht dat niet gewist is, komt de volgende ronde weer aan de beurt. Staat er LDV_WISSEN_ONTBREEKT in de log, dan kan het toch gewist zijn, zonder registratie in het logboek.",
  ],
  ["logboek", "Van een gewist bericht ontbreekt de registratie in het logboek; die komt niet vanzelf."],
  ["ronde", "Een ronde stopte voortijdig; de volgende gaat verder waar deze bleef."],
];

const ZOEK = "Laat de technisch beheerder in de log van het magazijn zoeken op hard-delete";

const TE_LANG = "Er kunnen berichten langer bewaard blijven dan de bewaartermijn.";

type Melding = [variant: "success" | "warning" | "critical" | "neutral", text: string, toelichting?: string];

function oordeel({ ingericht, omgeving, stand, fouten = [] }: Wisoverzicht): Melding {
  if (!ingericht) {
    return [
      "neutral",
      "Het wissen is hier niet te zien",
      "Dit portaal heeft geen verbinding met de monitoring. Stel BEHEERPORTAAL_PROMETHEUS_URL in.",
    ];
  }

  const gevolgen = GEVOLGEN.filter(([soort]) => fouten.some((f) => f.soort === soort)).map(([, gevolg]) => gevolg);

  switch (stand) {
    case "LOOPT":
      return ["success", "Het wissen loopt"];
    case "FOUTEN": {
      const uitleg = fouten.length === 0 ? ["De laatste ronde had fouten; in het laatste etmaal zijn er geen gemeten."] : gevolgen;

      return ["warning", "Bij het wissen ging iets mis", [...uitleg, `${ZOEK} en LDV_WISSEN_ONTBREEKT.`].join(" ")];
    }
    case "LOOPT_ACHTER":
      return ["critical", "Het wissen loopt meer dan twee dagen achter", [TE_LANG, ...gevolgen, `${ZOEK} en LDV_WISSEN_ONTBREEKT.`].join(" ")];
    case "STAAT_STIL":
      return [
        "critical",
        "Het wissen staat stil",
        [TE_LANG, ...gevolgen, `${ZOEK}. Staat daar niets van de laatste nacht, dan is de ronde niet gestart of niet afgemaakt.`].join(" "),
      ];
    case "NOG_GEEN_RONDE":
      return ["neutral", "Er is nog geen ronde gemeten", "Waarschijnlijk draait het magazijn nog maar kort."];
    case "GEEN_MEETGEGEVENS":
      return [
        "warning",
        "Er zijn geen meetgegevens van je magazijn",
        `De monitoring meet nu niets in de omgeving ${omgeving}. Staat het magazijn aan, en leest de monitoring deze omgeving?`,
      ];
    default:
      return ["warning", "Dit scherm kent de stand van het wissen niet", "Ververs de pagina; mogelijk is er een nieuwe versie."];
  }
}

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
  const [variant, tekst, toelichting] = wissen ? oordeel(wissen) : [];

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
          supporting-text={stand && heeftCijfers ? `${fout}. Hieronder de stand van ${datumVan(stand.opgehaaldOm)}: ${tekst}.` : fout}
        />
      )}
      {/* Met een key: een schermlezer meldt een ernstiger stand alleen zeker als de banner nieuw is. */}
      {!fout && wissen && <nldd-banner key={variant} variant={variant} text={tekst} supporting-text={toelichting} />}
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
