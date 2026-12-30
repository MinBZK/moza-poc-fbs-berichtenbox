import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/spacer";
import "@nldd/design-system/link";
import { useState } from "react";
import { Bladeren } from "../../shell/Bladeren";
import { datum, datumVan } from "../../shell/datum";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { Voortgang } from "../../shell/Voortgang";
import { haalAfwijkingen, type Afwijking, type Afwijkingenlijst } from "./api";

const HANDLEIDING =
  "https://github.com/MinBZK/moza-poc-fbs-berichtenbox/blob/main/docs/operator-handleiding.md#uitkomst-van-een-verwerking-in-het-logboek";

const SOORTEN: Record<string, { mis: string; doen: string }> = {
  UITKOMST_ONTBREEKT: {
    mis: "Mislukt, maar het logboek toont de verwerking als geslaagd",
    doen: "Laat in het logboek vastleggen dat deze verwerking mislukte.",
  },
  OPSLAG_ONZEKER: {
    mis: "Niet zeker of de wijziging is opgeslagen",
    doen: "Zoek het bericht op in het magazijn en vergelijk het met het logboek. Kijk eerst of het er staat voordat iemand het opnieuw aanlevert.",
  },
  ZONDER_LOGREGEL: {
    mis: "Gewijzigd, maar de regel in het logboek ontbreekt",
    doen: "Kijk of de regel alsnog in het logboek staat. Zo niet, laat hem dan toevoegen.",
  },
  WISSEN_ONTBREEKT: {
    mis: "Definitief gewist zonder regel in het logboek",
    doen: "Laat de ontbrekende regel toevoegen. Staat erbij dat onbekend is of het bericht gewist is, kijk dan eerst of het er nog staat.",
  },
  ONBEKEND: {
    mis: "Een geval dat dit portaal niet kent",
    doen: "Kijk in de handleiding van het magazijn.",
  },
};

interface Stand {
  lijst: Afwijkingenlijst;
  /** De gevraagde pagina, waar de rijen bij horen. */
  pagina: number;
  opgehaaldOm: Date;
}

export function LogboekPagina() {
  const [pagina, setPagina] = useState(0);
  const [laatste, setLaatste] = useState<Stand>();
  const [fout, setFout] = useState<string>();
  // De rijen van de vorige pagina horen niet onder het nieuwe paginanummer te staan, ook niet tijdens het laden.
  const stand = laatste?.pagina === pagina ? laatste : undefined;

  const ga = (nieuw: number) => {
    // De fout hoorde bij de vorige pagina.
    setFout(undefined);
    setPagina(nieuw);
  };

  const verversing = useVerversen((aanvaard) => {
    haalAfwijkingen(pagina).then(
      (lijst) => {
        if (!aanvaard()) return;

        // Is de database teruggezet, dan kan de lijst korter zijn dan de pagina die openstaat.
        if (pagina > 0 && pagina >= lijst.totalPages) {
          ga(Math.max(0, lijst.totalPages - 1));

          return;
        }

        setLaatste({ lijst, pagina, opgehaaldOm: new Date() });
        setFout(undefined);
      },
      (e: Error) => {
        if (aanvaard()) setFout(e.message);
      },
    );
  }, String(pagina));

  const paginas = laatste?.lijst.totalPages ?? 0;

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Werklijst logboek</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Het magazijn legt elke verwerking van persoonsgegevens vast in het logboek. Hieronder staan de
          gevallen waarin het logboek mogelijk niet klopt met wat er echt gebeurde. Die moet iemand met de
          hand nakijken en herstellen. Een geval blijft staan, ook nadat het hersteld is.
        </p>
      </nldd-rich-text>
      <nldd-link href={HANDLEIDING} text="Stappen per geval in de handleiding" target="_blank" rel="noopener noreferrer" />
      <nldd-spacer size="16" />
      <Verversknop verversing={verversing} stand={stand && datumVan(stand.opgehaaldOm)} mislukt={fout !== undefined} />
      <nldd-spacer size="24" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De werklijst is niet opgehaald"
          supporting-text={stand ? `${fout}. Hieronder de stand van ${datumVan(stand.opgehaaldOm)}.` : fout}
        />
      )}
      {!fout && laatste?.lijst.totalElements === 0 && <nldd-banner variant="neutral" text="Er zijn geen gevallen om te herstellen" />}
      <Voortgang laadt={!fout && !stand} bezig="De werklijst wordt opgehaald." klaar={fout ? "" : `Pagina ${pagina + 1} van ${Math.max(1, paginas)} is opgehaald.`} />
      {stand && stand.lijst.afwijkingen.length > 0 && (
        <>
          <nldd-spacer size="16" />
          <Tabel afwijkingen={stand.lijst.afwijkingen} />
        </>
      )}
      {paginas > 1 && (
        <>
          <nldd-spacer size="16" />
          <Bladeren pagina={pagina} totaal={paginas} ga={ga} />
        </>
      )}
    </nldd-simple-section>
  );
}

function Tabel({ afwijkingen }: { afwijkingen: Afwijking[] }) {
  return (
    <nldd-table
      columns="190px minmax(260px,1fr) minmax(260px,1fr)"
      // Smaller, zodat op een telefoon te zien is dat de tabel verder loopt.
      sm-columns="118px 220px 240px"
      accessible-label="Gevallen om te herstellen, de nieuwste eerst"
    >
      <nldd-table-row slot="header">
        <nldd-text-cell text="Wanneer" />
        <nldd-text-cell text="Wat er mis is" />
        <nldd-text-cell text="Wat te doen" />
      </nldd-table-row>
      {afwijkingen.map((a) => {
        const { mis, doen } = SOORTEN[a.soort] ?? SOORTEN.ONBEKEND;

        return (
          <nldd-table-row key={a.id}>
            <nldd-text-cell row-header text={datum(a.opgetredenOp)} />
            <nldd-text-cell text={mis} supporting-text={a.betreft} />
            <nldd-text-cell text={doen} />
          </nldd-table-row>
        );
      })}
    </nldd-table>
  );
}
