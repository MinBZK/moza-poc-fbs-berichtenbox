import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/spacer";
import { useEffect, useState } from "react";
import { langeDatum } from "../../shell/datum";
import { Oordeelbanner } from "../../shell/oordeel";
import { haalCertificaten, type Certificaat } from "./api";
import { certificaatoordeel } from "./oordeel";

export function Certificaten() {
  const [certificaten, setCertificaten] = useState<Certificaat[]>();
  const [fout, setFout] = useState<Error>();

  useEffect(() => {
    haalCertificaten().then(setCertificaten, setFout);
  }, []);

  if (fout) return <nldd-banner variant="critical" text="De certificaten zijn niet opgehaald" supporting-text={fout.message} />;

  if (!certificaten) return <p>De certificaten worden gelezen.</p>;

  return (
    <>
      <Oordeelbanner oordeel={certificaatoordeel(certificaten)} />
      <nldd-spacer size="16" />
      <nldd-table columns="minmax(130px,1fr) minmax(130px,1fr)" accessible-label="Certificaten van je magazijn">
        <nldd-table-row slot="header">
          <nldd-text-cell text="Certificaat" />
          <nldd-text-cell text="Geldigheid" />
        </nldd-table-row>
        {certificaten.map((certificaat) => {
          const [stand, toelichting] = geldigheid(certificaat);

          return (
            <nldd-table-row key={certificaat.naam}>
              <nldd-text-cell row-header text={certificaat.naam} supporting-text={certificaat.adres} />
              <nldd-text-cell text={stand} supporting-text={toelichting} />
            </nldd-table-row>
          );
        })}
      </nldd-table>
    </>
  );
}

function geldigheid({ status, geldigVanaf = "", geldigTot = "", reden }: Certificaat): [stand: string, toelichting?: string] {
  switch (status) {
    case "NIET_GELEZEN":
      return ["Niet gelezen", reden];
    case "VERLOPEN":
      return [`Verlopen op ${langeDatum(geldigTot)}`];
    case "NOG_NIET_GELDIG":
      return [`Pas geldig vanaf ${langeDatum(geldigVanaf)}`];
    case "VERLOOPT_BINNENKORT":
      return [`Geldig tot ${langeDatum(geldigTot)}`, "Verloopt binnen 28 dagen"];
    case "GELDIG":
      return [`Geldig tot ${langeDatum(geldigTot)}`];
    default:
      return ["Niet bekend", "Dit scherm kent deze stand niet. Ververs de pagina; mogelijk is er een nieuwe versie"];
  }
}
