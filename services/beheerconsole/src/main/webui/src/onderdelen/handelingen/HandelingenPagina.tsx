import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/spacer";
import { useState } from "react";
import { doelnaam } from "../../shell/bestemming";
import { Bladeren } from "../../shell/Bladeren";
import { datum, datumVan } from "../../shell/datum";
import { verwerking } from "../../shell/verwerking";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { Voortgang } from "../../shell/Voortgang";
import { haalHandelingen, type Handeling, type Handelingenlijst } from "./api";

const SOORTEN: Record<string, string> = {
  BERICHT_AANGELEVERD: "Bericht met de hand aangeleverd",
  AANMELDINGEN_OPNIEUW_AANGEBODEN: "Mislukte aanmeldingen opnieuw aangeboden",
  LOGBOEKAFWIJKING_AFGEHANDELD: "Geval van de werklijst logboek afgehandeld",
  ONBEKEND: "Een handeling die dit portaal niet kent",
};

const UITKOMSTEN: Record<string, string> = {
  GESLAAGD: "Geslaagd",
  MISLUKT: "Mislukt",
  BEGONNEN: "Niet bekend of het gelukt is",
  ONBEKEND: "Een uitkomst die dit portaal niet kent",
};

/** Het magazijn legt bij opnieuw aanbieden "<aantal> voor <doel>" vast, en alleen het doel als het niet lukte. */
const betreft = ({ soort, betreft }: Handeling) => {
  if (soort === "AANMELDINGEN_OPNIEUW_AANGEBODEN") return betreft?.replace(/\S+$/, doelnaam);

  return soort === "LOGBOEKAFWIJKING_AFGEHANDELD" ? betreft && verwerking(betreft) : betreft;
};

interface Stand {
  lijst: Handelingenlijst;
  /** De gevraagde pagina, waar de rijen bij horen. */
  pagina: number;
  opgehaaldOm: Date;
}

export function HandelingenPagina() {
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
    haalHandelingen(pagina).then(
      (lijst) => {
        if (!aanvaard()) return;

        // Na het opruimen kan de lijst korter zijn dan de pagina die openstaat.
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
        <h1>Handelingen</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Wat beheerders in dit portaal veranderden, wie dat deed en of het lukte. Een handeling blijft
          een jaar staan. De beheerder staat er met het nummer uit het gebruikersbeheer, niet met een
          naam; wie de gebruikers beheert, kan daar de naam bij zoeken.
        </p>
      </nldd-rich-text>
      <Verversknop verversing={verversing} stand={stand && datumVan(stand.opgehaaldOm)} mislukt={fout !== undefined} />
      <nldd-spacer size="24" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De handelingen zijn niet opgehaald"
          supporting-text={stand ? `${fout}. Hieronder de stand van ${datumVan(stand.opgehaaldOm)}.` : fout}
        />
      )}
      {!fout && laatste?.lijst.totalElements === 0 && <nldd-banner variant="neutral" text="Er zijn geen handelingen vastgelegd" />}
      <Voortgang laadt={!fout && !stand} bezig="De handelingen worden opgehaald." klaar={fout ? "" : `Pagina ${pagina + 1} van ${Math.max(1, paginas)} is opgehaald.`} />
      {stand && stand.lijst.handelingen.length > 0 && (
        <>
          <nldd-spacer size="16" />
          <Tabel handelingen={stand.lijst.handelingen} />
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

function Tabel({ handelingen }: { handelingen: Handeling[] }) {
  return (
    <nldd-table
      columns="190px minmax(220px,2fr) minmax(220px,2fr) minmax(150px,1fr)"
      // Smaller, zodat op een telefoon te zien is dat de tabel verder loopt.
      sm-columns="118px 190px 190px 140px"
      accessible-label="Handelingen van beheerders, de nieuwste eerst"
    >
      <nldd-table-row slot="header">
        <nldd-text-cell text="Wanneer" />
        <nldd-text-cell text="Handeling" />
        <nldd-text-cell text="Beheerder" />
        <nldd-text-cell text="Uitkomst" />
      </nldd-table-row>
      {handelingen.map((h) => (
        <nldd-table-row key={h.id}>
          <nldd-text-cell row-header text={datum(h.begonnenOp)} />
          <nldd-text-cell text={SOORTEN[h.soort] ?? SOORTEN.ONBEKEND} supporting-text={betreft(h)} />
          <nldd-text-cell text={h.beheerder} />
          <nldd-text-cell text={UITKOMSTEN[h.uitkomst] ?? UITKOMSTEN.ONBEKEND} />
        </nldd-table-row>
      ))}
    </nldd-table>
  );
}
