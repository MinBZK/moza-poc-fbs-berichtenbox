import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/spacer";
import "@nldd/design-system/link";
import "@nldd/design-system/button";
import "@nldd/design-system/cell";
import "@nldd/design-system/segmented-control";
import { useRef, useState } from "react";
import { Bladeren } from "../../shell/Bladeren";
import { datum, datumVan } from "../../shell/datum";
import { useEvent } from "../../shell/event";
import { Oordeelbanner } from "../../shell/oordeel";
import { useHeeftRol } from "../../shell/portaalgegevens";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { Voortgang } from "../../shell/Voortgang";
import { haalAfwijkingen, handelAf, type Afwijking, type Afwijkingenlijst, type Afwijkingstatus } from "./api";
import { oordeel } from "./oordeel";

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
  const [{ status, pagina }, setKeuze] = useState<{ status: Afwijkingstatus; pagina: number }>({ status: "OPEN", pagina: 0 });
  const [laatste, setLaatste] = useState<Stand>();
  const [fout, setFout] = useState<string>();
  // Hoger na het afhandelen: dan is de lijst meteen anders, misschien ook na een fout.
  const [ronde, setRonde] = useState(0);
  const beheerder = useHeeftRol("beheerder");
  const afhandeling = useAfhandelen(() => setRonde((r) => r + 1));
  // De rijen van de vorige pagina horen niet onder het nieuwe paginanummer te staan, ook niet tijdens het laden.
  const stand = laatste?.pagina === pagina ? laatste : undefined;

  const ga = (nieuw: number) => {
    // De fout hoorde bij de vorige pagina.
    setFout(undefined);
    setKeuze({ status, pagina: nieuw });
  };

  const verversing = useVerversen((aanvaard) => {
    haalAfwijkingen(status, pagina).then(
      (lijst) => {
        if (!aanvaard()) return;

        // Na het afhandelen kan de lijst korter zijn dan de pagina die openstaat.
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
  }, `${status}/${pagina}/${ronde}`);

  const kiesStatus = (nieuw: Afwijkingstatus) => {
    if (nieuw === status) return;

    // De oude lijst hoort niet onder de nieuwe keuze te staan, ook niet even.
    setLaatste(undefined);
    setFout(undefined);
    setKeuze({ status: nieuw, pagina: 0 });
  };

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
          hand nakijken en herstellen. Is dat gedaan, dan markeert een beheerder
          het geval als afgehandeld; aan het logboek zelf verandert dat niets.
        </p>
      </nldd-rich-text>
      <nldd-link href={HANDLEIDING} text="Stappen per geval in de handleiding" target="_blank" rel="noopener noreferrer" />
      <nldd-spacer size="16" />
      <Verversknop verversing={verversing} stand={stand && datumVan(stand.opgehaaldOm)} mislukt={fout !== undefined} />
      <nldd-spacer size="24" />
      <Statuskeuze status={status} kies={kiesStatus} />
      <nldd-spacer size="16" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De werklijst is niet opgehaald"
          supporting-text={stand ? `${fout}. Hieronder de stand van ${datumVan(stand.opgehaaldOm)}.` : fout}
        />
      )}
      {!fout && laatste && status === "OPEN" && <Oordeelbanner oordeel={oordeel(laatste.lijst.totalElements)} />}
      {!fout && status === "AFGEHANDELD" && laatste?.lijst.totalElements === 0 && <nldd-banner variant="neutral" text="Er zijn nog geen afgehandelde gevallen" />}
      <Voortgang laadt={!fout && !stand} bezig="De werklijst wordt opgehaald." klaar={fout ? "" : `Pagina ${pagina + 1} van ${Math.max(1, paginas)} is opgehaald.`} />
      <Uitkomst uitkomst={afhandeling.uitkomst} />
      {stand && stand.lijst.afwijkingen.length > 0 && (
        <>
          <nldd-spacer size="16" />
          <Tabel status={status} afwijkingen={stand.lijst.afwijkingen} afhandeling={beheerder ? afhandeling : undefined} />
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

type Afhandeluitkomst = { id: number; al: boolean } | { id: number; fout: string };

interface Afhandeling {
  /** Het geval waarvoor een verzoek loopt. */
  bezig?: number;
  uitkomst?: Afhandeluitkomst;
  handelAf: (id: number) => void;
}

function useAfhandelen(klaar: () => void): Afhandeling {
  const [bezig, setBezig] = useState<number>();
  const [uitkomst, setUitkomst] = useState<Afhandeluitkomst>();
  // Een tweede klik kan binnenkomen voordat React de knop heeft bijgewerkt.
  const onderweg = useRef(false);

  const doe = async (id: number) => {
    if (onderweg.current) return;

    onderweg.current = true;
    setBezig(id);
    setUitkomst(undefined);

    try {
      setUitkomst({ id, al: await handelAf(id) });
    } catch (e) {
      setUitkomst({ id, fout: (e as Error).message });
    } finally {
      onderweg.current = false;
      setBezig(undefined);
      klaar();
    }
  };

  return { bezig, uitkomst, handelAf: doe };
}

/** Blijft staan als het geval uit de lijst verdwijnt, en ook als de gebruiker intussen de andere lijst kiest. */
function Uitkomst({ uitkomst }: { uitkomst?: Afhandeluitkomst }) {
  return (
    <>
      {uitkomst && <nldd-spacer size="16" />}
      <div role="status">
        {uitkomst && "al" in uitkomst && (
          <nldd-banner variant="success" text={uitkomst.al ? `Geval ${uitkomst.id} was al afgehandeld` : `Geval ${uitkomst.id} is afgehandeld`} />
        )}
        {uitkomst && "fout" in uitkomst && (
          <nldd-banner variant="critical" text={`Geval ${uitkomst.id} afhandelen gaf een fout`} supporting-text={uitkomst.fout} />
        )}
      </div>
    </>
  );
}

function Statuskeuze({ status, kies }: { status: Afwijkingstatus; kies: (status: Afwijkingstatus) => void }) {
  const ref = useEvent<HTMLElementTagNameMap["nldd-segmented-control"], { value: Afwijkingstatus }>("change", (d) => kies(d.value));

  return (
    <nldd-segmented-control ref={ref} value={status} width="fit-content" accessible-label="Welke gevallen">
      <nldd-segmented-control-item value="OPEN" text="Open" />
      <nldd-segmented-control-item value="AFGEHANDELD" text="Afgehandeld" />
    </nldd-segmented-control>
  );
}

function Tabel({ status, afwijkingen, afhandeling }: { status: Afwijkingstatus; afwijkingen: Afwijking[]; afhandeling?: Afhandeling }) {
  const open = status === "OPEN";
  const knop = open ? afhandeling : undefined;

  return (
    <nldd-table
      columns={`190px minmax(260px,1fr) ${open ? "minmax(260px,1fr)" : "190px"}${knop ? " 170px" : ""}`}
      // Smaller, zodat op een telefoon te zien is dat de tabel verder loopt.
      sm-columns={`118px 220px ${open ? "240px" : "118px"}${knop ? " 160px" : ""}`}
      accessible-label={open ? "Gevallen om te herstellen, de nieuwste eerst" : "Afgehandelde gevallen, het laatst afgehandelde eerst"}
    >
      <nldd-table-row slot="header">
        <nldd-text-cell text="Wanneer" />
        <nldd-text-cell text="Wat er mis is" />
        <nldd-text-cell text={open ? "Wat te doen" : "Afgehandeld op"} />
        {knop && <nldd-text-cell text="Hersteld?" />}
      </nldd-table-row>
      {afwijkingen.map((a) => {
        const { mis, doen } = SOORTEN[a.soort] ?? SOORTEN.ONBEKEND;

        return (
          <nldd-table-row key={a.id}>
            <nldd-text-cell row-header text={datum(a.opgetredenOp)} supporting-text={`geval ${a.id}`} />
            <nldd-text-cell text={mis} supporting-text={a.betreft} />
            <nldd-text-cell text={open ? doen : a.afgehandeldOp && datum(a.afgehandeldOp)} />
            {knop && (
              <nldd-cell>
                <nldd-button
                  appearance="secondary"
                  size="sm"
                  text="Afhandelen"
                  accessible-label={`Afhandelen: geval ${a.id}`}
                  loading={knop.bezig === a.id || undefined}
                  onClick={() => knop.handelAf(a.id)}
                />
              </nldd-cell>
            )}
          </nldd-table-row>
        );
      })}
    </nldd-table>
  );
}
