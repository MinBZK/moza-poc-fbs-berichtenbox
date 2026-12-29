import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/spacer";
import { useEffect, useState } from "react";
import { Oordeelbanner } from "../../shell/oordeel";
import { haalInstellingen, type Instelling } from "./api";
import { instellingenoordeel } from "./oordeel";

// Per alert-token van het magazijn: wat er aan de hand is, en wat dat betekent.
const MELDINGEN: Record<string, [melding: string, gevolg: string]> = {
  OUTBOUND_TLS_DISABLED: [
    "Het logboek dataverwerkingen gaat onversleuteld over het netwerk",
    "Een BSN in het logboek is dan onderweg te lezen.",
  ],
  OUTWAY_TLS_UNVERIFIED: [
    "Het magazijn controleert het certificaat van de outway niet",
    "Wie zich als de outway voordoet, kan het verkeer lezen.",
  ],
  BEHEERPOORT_ONVERSLEUTELD: [
    "Het verkeer tussen dit portaal en het magazijn is niet versleuteld",
    "Wie het netwerk kan afluisteren, leest mee met de beheergegevens en met berichten die met de hand worden aangeleverd.",
  ],
  DOWNSTREAM_URL_VALIDATIE_UIT: [
    "Het magazijn draait met ontwikkelinstellingen",
    "Het controleert de adressen van zijn bestemmingen niet, en vraagt geen versleuteling.",
  ],
  BEHEERPOORT_ZONDER_TOKEN: ["Er is geen token voor de meetgegevens", "De bewaking kan de meetgegevens niet ophalen."],
  BEHEERPOORT_TOKEN_TE_KORT: ["Een token is te kort", "Het magazijn accepteert het niet."],
};

const ONBEKEND: [string, string] = ["Een melding die dit portaal niet kent", "Zoek de code op in de handleiding van het magazijn."];

export function Instellingen() {
  const [meldingen, setMeldingen] = useState<Instelling[]>();
  const [fout, setFout] = useState<Error>();

  useEffect(() => {
    haalInstellingen().then(setMeldingen, setFout);
  }, []);

  if (fout) return <nldd-banner variant="critical" text="De instellingen zijn niet opgehaald" supporting-text={fout.message} />;

  if (!meldingen) return <p>De instellingen worden opgehaald.</p>;

  return (
    <>
      <Oordeelbanner oordeel={instellingenoordeel(meldingen)} />
      {meldingen.length > 0 && (
        <>
          <nldd-spacer size="16" />
          <nldd-table columns="minmax(130px,1fr) minmax(130px,1fr)" accessible-label="Instellingen die aandacht vragen">
            <nldd-table-row slot="header">
              <nldd-text-cell text="Wat er aan de hand is" />
              <nldd-text-cell text="Instelling" />
            </nldd-table-row>
            {meldingen.map(({ code, instelling }) => {
              const [melding, gevolg] = MELDINGEN[code] ?? ONBEKEND;

              return (
                <nldd-table-row key={`${code} ${instelling}`}>
                  <nldd-text-cell row-header text={melding} supporting-text={gevolg} />
                  <nldd-text-cell text={instelling} supporting-text={`In de log: ${code}`} />
                </nldd-table-row>
              );
            })}
          </nldd-table>
        </>
      )}
    </>
  );
}
