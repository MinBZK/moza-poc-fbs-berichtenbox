import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/rich-text";
import { useEffect, useState } from "react";
import { langeDatum } from "../../shell/datum";
import { Oordeelbanner } from "../../shell/oordeel";
import { haalStelseloverzicht, type Stelseloverzicht } from "./api";
import { foutkop, oordeel } from "./oordeel";

export function StelselPagina() {
  const [overzicht, setOverzicht] = useState<Stelseloverzicht>();
  const [fout, setFout] = useState<Error>();

  useEffect(() => {
    haalStelseloverzicht().then(setOverzicht, setFout);
  }, []);

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Aangesloten magazijnen</h1>
      </nldd-title>
      {fout && <nldd-banner variant="critical" text={foutkop(fout)} supporting-text={fout.message} />}
      {!fout && !overzicht && <p>Het stelseldocument wordt opgehaald.</p>}
      {overzicht && <Overzicht overzicht={overzicht} />}
    </nldd-simple-section>
  );
}

function Overzicht({ overzicht }: { overzicht: Stelseloverzicht }) {
  const { document, ondertekening, organisaties } = overzicht;

  return (
    <>
      <Oordeelbanner oordeel={oordeel(overzicht)} />
      {document && (
        <nldd-rich-text>
          <p>
            Uitgegeven door {document.uitgever} voor de omgeving {document.omgeving}, op{" "}
            {langeDatum(document.uitgegevenOp)}. Geldig tot {langeDatum(document.geldigTot)}.
          </p>
          {ondertekening && <p>Het ondertekencertificaat verloopt op {langeDatum(ondertekening.certificaatGeldigTot)}.</p>}
        </nldd-rich-text>
      )}
      <nldd-table columns="minmax(200px,1fr) 220px minmax(240px,1fr)" accessible-label="Aangesloten magazijnen">
        <nldd-table-row slot="header">
          <nldd-text-cell text="Organisatie" />
          <nldd-text-cell text="OIN" />
          <nldd-text-cell text="Adres van het magazijn" />
        </nldd-table-row>
        {organisaties.map((o) => (
          <nldd-table-row key={o.oin}>
            <nldd-text-cell row-header text={o.naam} />
            <nldd-text-cell text={o.oin} />
            <nldd-text-cell text={o.magazijnUrl} />
          </nldd-table-row>
        ))}
      </nldd-table>
      {organisaties.length === 0 && <p>Er zijn geen organisaties aangesloten.</p>}
    </>
  );
}
