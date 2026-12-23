import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/spacer";
import { useEffect, useState } from "react";
import { langeDatum } from "../../shell/datum";
import { haalAansluiting, type Aansluiting } from "./api";
import { Certificaten } from "./Certificaten";
import { Contracten } from "./Contracten";
import { Instellingen } from "./Instellingen";

export function AansluitingPagina() {
  const [aansluiting, setAansluiting] = useState<Aansluiting>();
  const [fout, setFout] = useState<Error>();

  useEffect(() => {
    haalAansluiting().then(setAansluiting, setFout);
  }, []);

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Aansluiting</h1>
      </nldd-title>
      <nldd-spacer size="24" />
      <nldd-title size="display-4">
        <h2>Stelseldocument</h2>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Het stelseldocument is de ondertekende lijst van aangesloten magazijnen. De stelselbeheerder
          geeft hem uit. Hier staat hoe je eigen magazijn erin staat.
        </p>
      </nldd-rich-text>
      <nldd-spacer size="16" />
      {fout && <nldd-banner variant="critical" text="De aansluiting is niet opgehaald" supporting-text={fout.message} />}
      {!fout && !aansluiting && <p>Het stelseldocument wordt opgehaald.</p>}
      {aansluiting && <Stand aansluiting={aansluiting} />}
      <nldd-spacer size="32" />
      <nldd-title size="display-4">
        <h2>Contracten</h2>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Met een FSC-contract spreken twee organisaties af dat de een een dienst van de ander mag gebruiken.
          Zonder geldig contract komt er geen verkeer door.
        </p>
      </nldd-rich-text>
      <nldd-spacer size="16" />
      <Contracten />
      <nldd-spacer size="32" />
      <nldd-title size="display-4">
        <h2>Certificaten</h2>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Dit zijn de certificaten die je magazijn aan anderen laat zien. Certificaten waarmee het zich
          zelf bij een ander meldt, zoals die van de outway, staan er niet bij.
        </p>
      </nldd-rich-text>
      <nldd-spacer size="16" />
      <Certificaten />
      <nldd-spacer size="32" />
      <nldd-title size="display-4">
        <h2>Instellingen</h2>
      </nldd-title>
      <nldd-rich-text>
        <p>Sommige beveiligingen van het magazijn zijn uit te zetten. Hier staat welke nu uit staan.</p>
      </nldd-rich-text>
      <nldd-spacer size="16" />
      <Instellingen />
    </nldd-simple-section>
  );
}

function Stand({ aansluiting }: { aansluiting: Aansluiting }) {
  const { inschrijving, document, verificatie } = aansluiting;

  return (
    <>
      <Oordeel aansluiting={aansluiting} />
      {inschrijving && (
        <>
          <nldd-spacer size="16" />
          <nldd-table columns="minmax(140px,220px) minmax(200px,1fr)" accessible-label="Je magazijn in het stelseldocument">
            <nldd-table-row slot="header">
              <nldd-text-cell text="Gegeven" />
              <nldd-text-cell text="In het stelseldocument" />
            </nldd-table-row>
            <Gegeven naam="Organisatie" waarde={inschrijving.naam} />
            <Gegeven naam="OIN" waarde={aansluiting.oin} />
            <Gegeven naam="Adres van het magazijn" waarde={inschrijving.magazijnUrl} />
          </nldd-table>
        </>
      )}
      <nldd-spacer size="16" />
      {document && (
        <nldd-rich-text>
          {inschrijving && verificatie.status === "GELDIG" && <p>Klopt de naam of het adres niet? Geef dat door aan de stelselbeheerder.</p>}
          <p>
            Het document is uitgegeven door {document.uitgever} voor de omgeving {document.omgeving}, op{" "}
            {langeDatum(document.uitgegevenOp)}. Het is geldig tot {langeDatum(document.geldigTot)}.
          </p>
        </nldd-rich-text>
      )}
    </>
  );
}

function Gegeven({ naam, waarde }: { naam: string; waarde: string }) {
  return (
    <nldd-table-row>
      <nldd-text-cell row-header text={naam} />
      <nldd-text-cell text={waarde} />
    </nldd-table-row>
  );
}

// Of het magazijn erin staat, telt pas als het document zelf te vertrouwen is; daarom gaat de verificatie voor.
function Oordeel({ aansluiting: { oin, verificatie, inschrijving, document } }: { aansluiting: Aansluiting }) {
  if (verificatie.status === "GELDIG") {
    return inschrijving ? (
      <nldd-banner variant="success" text="Je magazijn staat in het stelseldocument" />
    ) : (
      <nldd-banner
        variant="critical"
        text="Je magazijn staat niet in het stelseldocument"
        supporting-text={`Er is geen inschrijving met OIN ${oin}. Neem contact op met de stelselbeheerder.`}
      />
    );
  }

  const ongeldig = verificatie.status === "ONGELDIG";

  return (
    <>
      <nldd-banner
        variant={ongeldig ? "critical" : "warning"}
        text={ongeldig ? "Het stelseldocument is niet geldig" : "Het stelseldocument is niet getoetst"}
        supporting-text={verificatie.reden}
      />
      <nldd-spacer size="16" />
      {document && (
        <nldd-rich-text>
          <p>
            {inschrijving
              ? "Je magazijn staat er wel in, maar op deze gegevens kun je niet vertrouwen."
              : `Er staat geen magazijn in met OIN ${oin}, maar daar kun je niet op vertrouwen.`}
          </p>
        </nldd-rich-text>
      )}
    </>
  );
}
