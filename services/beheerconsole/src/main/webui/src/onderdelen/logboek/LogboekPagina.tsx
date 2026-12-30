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
import { useEffect, useRef, useState } from "react";
import { Bladeren } from "../../shell/Bladeren";
import { datum, datumVan } from "../../shell/datum";
import { useEvent } from "../../shell/event";
import { Oordeelbanner } from "../../shell/oordeel";
import { useHeeftRol } from "../../shell/portaalgegevens";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { SessieVerlopenBijVersturen } from "../../shell/vraag";
import { verwerking } from "../../shell/verwerking";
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
    doen: "Laat nakijken of de wijziging is doorgevoerd, en of het logboek hetzelfde zegt. Gaat het om een nieuw bericht, lever het dan pas opnieuw aan als vaststaat dat het er niet is.",
  },
  ZONDER_LOGREGEL: {
    mis: "Gewijzigd, maar de regel in het logboek ontbreekt",
    doen: "Kijk of de regel alsnog in het logboek staat. Zo niet, laat hem dan toevoegen.",
  },
  WISSEN_ONTBREEKT: {
    mis: "Een bericht is gewist, of misschien gewist, zonder dat dit is vastgelegd",
    doen: "Laat nakijken of het bericht er nog staat. Zo ja, dan wist het magazijn het later alsnog. Zo nee, laat dan vastleggen dat het gewist is.",
  },
  ONBEKEND: {
    mis: "Een soort geval die dit portaal niet kent",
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
          Het magazijn legt verwerkingen van persoonsgegevens vast in het logboek. Hieronder staan de
          gevallen waarin het logboek mogelijk niet klopt met wat er echt gebeurde. Die moet iemand met de
          hand nakijken en herstellen. Is dat gedaan, dan markeert een beheerder het geval als afgehandeld;
          aan het logboek zelf verandert dat niets.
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
      {!fout && status === "AFGEHANDELD" && laatste?.lijst.totalElements === 0 && <nldd-banner variant="neutral" text="Er zijn geen afgehandelde gevallen" supporting-text="Een afgehandeld geval verdwijnt na de bewaartermijn." />}
      <Voortgang laadt={!fout && !stand} bezig="De werklijst wordt opgehaald." klaar={fout ? "" : `Pagina ${pagina + 1} van ${Math.max(1, paginas)} is opgehaald.`} />
      <Uitkomst uitkomst={afhandeling.uitkomst} inLijst={stand?.lijst.afwijkingen.some((a) => a.id === afhandeling.uitkomst?.id) ?? false} />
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
  /** Wat hier is afgehandeld: staat het nog in de lijst, dan is die nog niet ververst. */
  gedaan: ReadonlySet<number>;
  uitkomst?: Afhandeluitkomst;
  handelAf: (id: number) => void;
}

function useAfhandelen(klaar: () => void): Afhandeling {
  const [bezig, setBezig] = useState<number>();
  const [gedaan, setGedaan] = useState<ReadonlySet<number>>(new Set());
  const [uitkomst, setUitkomst] = useState<Afhandeluitkomst>();
  // Een tweede klik kan binnenkomen voordat React de knop heeft bijgewerkt.
  const onderweg = useRef(false);

  const doe = async (id: number) => {
    if (onderweg.current) return;

    onderweg.current = true;
    setBezig(id);
    setUitkomst(undefined);

    try {
      const al = await handelAf(id);

      setUitkomst({ id, al });
      setGedaan((eerder) => new Set(eerder).add(id));
      klaar();
    } catch (e) {
      setUitkomst({ id, fout: (e as Error).message });

      // Er is dan niets veranderd, en verversen laadt de pagina opnieuw: de melding zou meteen weg zijn.
      if (!(e instanceof SessieVerlopenBijVersturen)) klaar();
    } finally {
      onderweg.current = false;
      setBezig(undefined);
    }
  };

  return { bezig, gedaan, uitkomst, handelAf: doe };
}

/** Blijft staan als het geval uit de lijst verdwijnt, en ook als de gebruiker intussen de andere lijst kiest. */
function Uitkomst({ uitkomst, inLijst }: { uitkomst?: Afhandeluitkomst; inLijst: boolean }) {
  const ref = useRef<HTMLDivElement>(null);

  // De knop met de focus verdwijnt met het geval; wie met het toetsenbord werkt, begon dan weer bovenaan de pagina.
  // Na een fout verdwijnt het geval soms pas bij het verversen.
  useEffect(() => {
    if (uitkomst && document.activeElement === document.body) ref.current?.focus({ preventScroll: true });
  }, [uitkomst, inLijst]);

  return (
    <>
      {uitkomst && <nldd-spacer size="16" />}
      <div role="status" ref={ref} tabIndex={-1}>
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
            <nldd-text-cell text={mis} supporting-text={verwerking(a.betreft)} />
            <nldd-text-cell text={open ? doen : a.afgehandeldOp && datum(a.afgehandeldOp)} />
            {knop?.gedaan.has(a.id) && <nldd-text-cell text="Afgehandeld" />}
            {knop && !knop.gedaan.has(a.id) && (
              <nldd-cell>
                <nldd-button
                  appearance="secondary"
                  size="sm"
                  text="Afhandelen"
                  accessible-label={`Afhandelen: geval ${a.id}`}
                  loading={knop.bezig === a.id || undefined}
                  disabled={(knop.bezig !== undefined && knop.bezig !== a.id) || undefined}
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
