import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/spacer";
import { useEffect, useState } from "react";
import { langeDatum } from "../../shell/datum";
import { haalContracten, type Contract, type Contractenlijst } from "./api";

const SOORT: Record<Contract["soort"], (partij: string) => string> = {
  PUBLICATIE: (partij) => `Vindbaar in de directory van ${partij}`,
  AANGEBODEN: (partij) => `Te gebruiken door ${partij}`,
  AFGENOMEN: (partij) => `Dienst van ${partij}, door jou gebruikt`,
};

const STATUS: Record<Contract["status"], (contract: Contract) => [stand: string, toelichting?: string]> = {
  GELDIG: (c) => [`Geldig tot ${langeDatum(c.geldigTot)}`],
  VERLOOPT_BINNENKORT: (c) => [`Geldig tot ${langeDatum(c.geldigTot)}`, "Verloopt binnen 28 dagen"],
  VOORGESTELD: () => ["Nog niet geldig", "Niet iedereen heeft getekend"],
  VERLOPEN: (c) => [`Verlopen op ${langeDatum(c.geldigTot)}`],
  AFGEWEZEN: () => ["Afgewezen"],
  INGETROKKEN: () => ["Ingetrokken"],
  ONBEKEND: () => ["Onbekend", "De FSC-manager gaf een status die dit portaal niet kent"],
};

export function Contracten() {
  const [lijst, setLijst] = useState<Contractenlijst>();
  const [fout, setFout] = useState<Error>();

  useEffect(() => {
    haalContracten().then(setLijst, setFout);
  }, []);

  if (fout) return <nldd-banner variant="critical" text="De contracten zijn niet opgehaald" supporting-text={fout.message} />;

  if (!lijst) return <p>De contracten worden opgehaald.</p>;

  if (!lijst.ingericht) {
    return (
      <nldd-banner
        variant="neutral"
        text="De contracten zijn hier niet te zien"
        supporting-text="Dit portaal heeft geen verbinding met een FSC-manager. Gebruikt je magazijn wel FSC, stel dan MAGAZIJN_FSC_MANAGER_URL in."
      />
    );
  }

  return (
    <>
      <Oordeel contracten={lijst.contracten} />
      {lijst.contracten.length > 0 && (
        <>
          <nldd-spacer size="16" />
          <nldd-table columns="minmax(130px,1fr) minmax(130px,1fr)" accessible-label="FSC-contracten van je magazijn">
            <nldd-table-row slot="header">
              <nldd-text-cell text="Dienst" />
              <nldd-text-cell text="Contract" />
            </nldd-table-row>
            {lijst.contracten.map((contract) => {
              const [stand, toelichting] = STATUS[contract.status](contract);

              return (
                <nldd-table-row key={`${contract.soort} ${contract.dienst} ${contract.partij}`}>
                  <nldd-text-cell
                    row-header
                    text={contract.dienst}
                    supporting-text={SOORT[contract.soort](contract.partijNaam ?? `OIN ${contract.partij}`)}
                  />
                  <nldd-text-cell text={stand} supporting-text={toelichting} />
                </nldd-table-row>
              );
            })}
          </nldd-table>
        </>
      )}
    </>
  );
}

// Afgewezen en ingetrokken zijn besluiten van iemand, geen storing; ze tellen niet mee in het oordeel.
function Oordeel({ contracten }: { contracten: Contract[] }) {
  const diensten = (...statussen: Contract["status"][]) =>
    [...new Set(contracten.filter((c) => statussen.includes(c.status)).map((c) => c.dienst))].join(", ");

  if (!diensten("GELDIG", "VERLOOPT_BINNENKORT")) {
    return (
      <nldd-banner
        variant="critical"
        text="Je magazijn heeft geen geldig contract"
        supporting-text="Via FSC kan het nu geen verkeer ontvangen of versturen."
      />
    );
  }

  const nietGeldig = diensten("VERLOPEN", "VOORGESTELD", "ONBEKEND");
  const binnenkort = diensten("VERLOOPT_BINNENKORT");

  if (nietGeldig) return <nldd-banner variant="warning" text="Niet elk contract is geldig" supporting-text={nietGeldig} />;

  if (binnenkort) return <nldd-banner variant="warning" text="Niet elk contract is nog lang geldig" supporting-text={binnenkort} />;

  return <nldd-banner variant="success" text="De contracten zijn geldig" />;
}
