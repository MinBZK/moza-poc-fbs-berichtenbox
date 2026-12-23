import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/spacer";
import { useEffect, useState } from "react";
import { langeDatum } from "../../shell/datum";
import { haalCertificaten, type Certificaat } from "./api";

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
      <Oordeel certificaten={certificaten} />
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
    default:
      return [`Geldig tot ${langeDatum(geldigTot)}`];
  }
}

// Het ergste eerst. Een certificaat dat niet gelezen is, mag niet onder een groen oordeel verdwijnen.
function Oordeel({ certificaten }: { certificaten: Certificaat[] }) {
  const namen = (...statussen: Certificaat["status"][]) =>
    certificaten.filter((c) => statussen.includes(c.status)).map((c) => c.naam).join(", ");

  const ongeldig = namen("VERLOPEN", "NOG_NIET_GELDIG");
  const binnenkort = namen("VERLOOPT_BINNENKORT");
  const nietGelezen = namen("NIET_GELEZEN");

  if (ongeldig) return <nldd-banner variant="critical" text="Niet elk certificaat is geldig" supporting-text={ongeldig} />;

  if (binnenkort) return <nldd-banner variant="warning" text="Niet elk certificaat is nog lang geldig" supporting-text={binnenkort} />;

  if (nietGelezen) return <nldd-banner variant="warning" text="Niet elk certificaat is gelezen" supporting-text={nietGelezen} />;

  return <nldd-banner variant="success" text="De gelezen certificaten zijn geldig" />;
}
