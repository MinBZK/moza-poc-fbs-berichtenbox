import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/spacer";
import { useEffect, useState } from "react";
import { langeDatum } from "../../shell/datum";
import { Oordeelbanner } from "../../shell/oordeel";
import { haalContracten, type Contract, type Contractenlijst } from "./api";
import { contractoordeel } from "./oordeel";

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

  return (
    <>
      <Oordeelbanner oordeel={contractoordeel(lijst)} />
      {lijst.contracten.length > 0 && (
        <>
          <nldd-spacer size="16" />
          <nldd-table columns="minmax(130px,1fr) minmax(130px,1fr)" accessible-label="FSC-contracten van je magazijn">
            <nldd-table-row slot="header">
              <nldd-text-cell text="Dienst" />
              <nldd-text-cell text="Contract" />
            </nldd-table-row>
            {lijst.contracten.map((contract) => {
              const [stand, toelichting] = (STATUS[contract.status] ?? STATUS.ONBEKEND)(contract);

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
