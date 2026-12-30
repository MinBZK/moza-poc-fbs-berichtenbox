import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/segmented-control";
import "@nldd/design-system/spacer";
import "@nldd/design-system/button";
import { Fragment, useRef, useState } from "react";
import { doelnaam } from "../../shell/bestemming";
import { Bladeren } from "../../shell/Bladeren";
import { datum } from "../../shell/datum";
import { useEvent } from "../../shell/event";
import { Oordeelbanner } from "../../shell/oordeel";
import { useHeeftRol } from "../../shell/portaalgegevens";
import { useVerversen, Verversknop } from "../../shell/verversen";
import { Voortgang } from "../../shell/Voortgang";
import { biedOpnieuwAan, haalAanmeldingen, type Aanmelding, type Aanmeldingenlijst, type Wachtrijstatus } from "./api";
import { leeftijd, oordeel } from "./oordeel";

const OORZAKEN: Record<string, string> = {
  HTTP_FOUT: "De bestemming gaf een foutantwoord",
  TIMEOUT: "De bestemming antwoordde niet op tijd",
  NETWERKFOUT: "De bestemming was niet bereikbaar",
  TLS_FOUT: "De beveiligde verbinding met de bestemming lukte niet",
  CONFIGURATIEFOUT: "De instellingen van het magazijn voor deze bestemming kloppen niet",
  SERIALISATIEFOUT: "Het magazijn kon de aanmelding niet omzetten om te versturen",
  OPBOUWFOUT: "Het magazijn kon de aanmelding niet opstellen",
  BERICHT_ONTBREEKT: "Het bericht stond niet meer in het magazijn",
  ONLEESBAAR: "De opgeslagen gegevens van de aanmelding of het bericht kloppen niet",
  ONBEKEND: "Een oorzaak die dit portaal niet kent",
};

const fouttekst = (a: Aanmelding) => {
  if (a.oorzaak) return OORZAKEN[a.oorzaak] ?? OORZAKEN.ONBEKEND;

  return a.pogingen === 0 ? "Nog geen mislukte poging" : "Niet vastgelegd";
};

interface Stand {
  lijst: Aanmeldingenlijst;
  /** De gevraagde pagina, waar de rijen bij horen. */
  pagina: number;
  /** De laatst opgehaalde eerste pagina: alleen daar staat de langst wachtende aanmelding. */
  eerste?: Aanmeldingenlijst;
}

export function WachtrijPagina() {
  const [keuze, setKeuze] = useState<{ status: Wachtrijstatus; pagina: number }>({ status: "WACHTEND", pagina: 0 });
  const [laatste, setLaatste] = useState<Stand>();
  const [fout, setFout] = useState<string>();
  // Hoger na het opnieuw aanbieden: dan is de lijst meteen anders, misschien ook na een fout.
  const [ronde, setRonde] = useState(0);
  const beheerder = useHeeftRol("beheerder");
  const { status, pagina } = keuze;
  // De rijen van de vorige pagina horen niet onder het nieuwe paginanummer te staan, ook niet tijdens het laden.
  const stand = laatste?.pagina === pagina ? laatste : undefined;

  const ga = (nieuw: number) => {
    // De fout hoorde bij de vorige pagina.
    setFout(undefined);
    setKeuze({ status, pagina: nieuw });
  };

  const verversing = useVerversen((aanvaard) => {
    haalAanmeldingen(status, pagina).then(
      (lijst) => {
        if (!aanvaard()) return;

        // De wachtrij kan intussen korter zijn dan de pagina die openstaat.
        if (pagina > 0 && pagina >= lijst.totalPages) {
          ga(Math.max(0, lijst.totalPages - 1));

          return;
        }

        setLaatste((vorige) => ({
          lijst,
          pagina,
          eerste: pagina === 0 ? lijst : vorige?.eerste,
        }));
        setFout(undefined);
      },
      (e: Error) => {
        if (aanvaard()) setFout(e.message);
      },
    );
  }, `${status}/${pagina}/${ronde}`);

  const kiesStatus = (nieuw: Wachtrijstatus) => {
    if (nieuw === status) return;

    // De oude lijst hoort niet onder de nieuwe keuze te staan, ook niet even.
    setLaatste(undefined);
    setFout(undefined);
    setKeuze({ status: nieuw, pagina: 0 });
  };

  // Aantallen en bladerknoppen blijven staan tijdens het laden en na een fout, zodat er een weg terug is.
  const paginas = laatste?.lijst.totalPages ?? 0;

  return (
    <nldd-simple-section>
      <nldd-title size="display-2">
        <h1>Wachtrij</h1>
      </nldd-title>
      <nldd-rich-text>
        <p>
          Het magazijn meldt elk nieuw bericht aan bij zijn bestemmingen. Lukt dat niet, dan probeert
          het magazijn het later opnieuw. Een aanmelding is definitief mislukt na het maximum aantal
          pogingen, of meteen bij een fout die niet vanzelf overgaat.
        </p>
      </nldd-rich-text>
      <Verversknop verversing={verversing} stand={stand && datum(stand.lijst.opgesteldOp)} mislukt={fout !== undefined} />
      <nldd-spacer size="24" />
      <Statuskeuze status={status} kies={kiesStatus} />
      <nldd-spacer size="16" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De wachtrij is niet opgehaald"
          supporting-text={stand ? `${fout}. Hieronder de stand van ${datum(stand.lijst.opgesteldOp)}.` : fout}
        />
      )}
      {/* De wachttijd van de oudste hoort bij het antwoord waar hij in stond; anders loopt hij op een volgende pagina
          door, ook als die aanmelding al weg is. */}
      {!fout && laatste && (
        <Oordeelbanner
          oordeel={oordeel(
            status,
            laatste.lijst.totalElements,
            laatste.eerste?.aanmeldingen[0]?.wachtSinds,
            new Date((laatste.eerste ?? laatste.lijst).opgesteldOp),
          )}
        />
      )}
      <Voortgang laadt={!fout && !stand} bezig="De wachtrij wordt opgehaald." klaar={fout ? "" : `Pagina ${pagina + 1} van ${Math.max(1, paginas)} is opgehaald.`} />
      {/* Ook bij Wachtend: wie tijdens het verzoek wisselt, hoort de uitkomst nog te zien. */}
      {beheerder && (
        <OpnieuwAanbieden
          mislukt={status === "MISLUKT" ? stand?.lijst.bestemmingen.map((b) => b.doel) : undefined}
          klaar={() => setRonde((r) => r + 1)}
        />
      )}
      {stand && stand.lijst.aanmeldingen.length > 0 && (
        <>
          <nldd-spacer size="16" />
          <Tabel status={status} stand={stand} />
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

/**
 * Per bestemming en niet per aanmelding: na een storing bij een bestemming staan er vaak veel. De uitkomst blijft
 * staan als de lijst daarna leeg is. [mislukt] zijn de bestemmingen met mislukte aanmeldingen, als die in beeld zijn.
 */
function OpnieuwAanbieden({ mislukt, klaar }: { mislukt?: string[]; klaar: () => void }) {
  const doelen = mislukt ?? [];
  const [bezig, setBezig] = useState<string>();
  const [uitkomst, setUitkomst] = useState<{ doel: string; aantal: number } | { doel: string; fout: string }>();
  // Een tweede klik kan binnenkomen voordat React de knop heeft bijgewerkt.
  const onderweg = useRef(false);

  const biedAan = async (doel: string) => {
    if (onderweg.current) return;

    onderweg.current = true;
    setBezig(doel);
    setUitkomst(undefined);

    try {
      setUitkomst({ doel, aantal: await biedOpnieuwAan(doel) });
    } catch (e) {
      setUitkomst({ doel, fout: (e as Error).message });
    } finally {
      onderweg.current = false;
      setBezig(undefined);
      klaar();
    }
  };

  // Bleef alleen het antwoord weg, dan deed het magazijn het werk wel, en spreekt de fout de lijst tegen.
  const tochGelukt = uitkomst && "fout" in uitkomst && mislukt && !mislukt.includes(uitkomst.doel);

  return (
    <>
      {doelen.length > 0 && (
        <>
          <nldd-spacer size="16" />
          <nldd-rich-text>
            <p>
              Is de oorzaak verholpen, dan kun je alle mislukte aanmeldingen voor een bestemming opnieuw aanbieden. Het magazijn
              probeert ze dan weer een aantal keer. Zijn het er veel, dan gaan ze in porties. Wat opnieuw mislukt, komt hier terug.
            </p>
          </nldd-rich-text>
          {doelen.map((doel) => (
            <Fragment key={doel}>
              <nldd-spacer size="8" />
              <nldd-button
                appearance="secondary"
                text={`Opnieuw aanbieden aan ${doelnaam(doel)}`}
                loading={bezig === doel || undefined}
                onClick={() => biedAan(doel)}
              />
            </Fragment>
          ))}
          <nldd-spacer size="16" />
        </>
      )}
      {doelen.length === 0 && uitkomst && <nldd-spacer size="16" />}
      <div role="status">
        {bezig && <p>De aanmeldingen worden opnieuw aangeboden.</p>}
        {uitkomst && "aantal" in uitkomst && (
          <nldd-banner
            variant="success"
            text={gelukt(uitkomst.aantal, doelnaam(uitkomst.doel))}
            supporting-text={uitkomst.aantal === 0 ? "Misschien zijn ze al eerder opnieuw aangeboden; dat staat dan bij Handelingen." : undefined}
          />
        )}
        {uitkomst && tochGelukt && (
          <nldd-banner
            variant="neutral"
            text={`Er staan geen mislukte aanmeldingen meer voor ${doelnaam(uitkomst.doel)}`}
            supporting-text="Het opnieuw aanbieden gaf een fout, maar is waarschijnlijk wel gelukt; Handelingen toont dat."
          />
        )}
        {uitkomst && "fout" in uitkomst && !tochGelukt && (
          <nldd-banner variant="critical" text={`Opnieuw aanbieden aan ${doelnaam(uitkomst.doel)} gaf een fout`} supporting-text={uitkomst.fout} />
        )}
      </div>
    </>
  );
}

function gelukt(aantal: number, naam: string) {
  if (aantal === 0) return `Er stonden geen mislukte aanmeldingen meer voor ${naam}`;

  return aantal === 1 ? `1 aanmelding voor ${naam} staat weer in de wachtrij` : `${aantal} aanmeldingen voor ${naam} staan weer in de wachtrij`;
}

function Statuskeuze({ status, kies }: { status: Wachtrijstatus; kies: (status: Wachtrijstatus) => void }) {
  const ref = useEvent<HTMLElementTagNameMap["nldd-segmented-control"], { value: Wachtrijstatus }>("change", (d) => kies(d.value));

  return (
    <nldd-segmented-control ref={ref} value={status} width="fit-content" accessible-label="Welke aanmeldingen">
      <nldd-segmented-control-item value="WACHTEND" text="Wachtend" />
      <nldd-segmented-control-item value="MISLUKT" text="Definitief mislukt" />
    </nldd-segmented-control>
  );
}

function Tabel({ status, stand }: { status: Wachtrijstatus; stand: Stand }) {
  const wachtend = status === "WACHTEND";

  return (
    <nldd-table
      columns="minmax(180px,1fr) 190px 110px minmax(240px,2fr) 170px"
      // Smaller, zodat op een telefoon te zien is dat de tabel verder loopt.
      sm-columns="156px 118px 90px 200px 130px"
      accessible-label={wachtend ? "Wachtende aanmeldingen" : "Definitief mislukte aanmeldingen"}
    >
      <nldd-table-row slot="header">
        <nldd-text-cell text="Bestemming" />
        <nldd-text-cell text={wachtend ? "Wacht sinds" : "Aangeboden op"} />
        <nldd-text-cell text="Mislukte pogingen" />
        <nldd-text-cell text="Laatste fout" />
        <nldd-text-cell text={wachtend ? "Volgende poging" : "Laatste poging gepland"} />
      </nldd-table-row>
      {stand.lijst.aanmeldingen.map((a) => (
        <nldd-table-row key={a.id}>
          <nldd-text-cell row-header text={doelnaam(a.doel)} supporting-text={`nummer ${a.id}`} />
          <nldd-text-cell text={datum(a.wachtSinds)} supporting-text={wachtend ? leeftijd(a.wachtSinds, new Date(stand.lijst.opgesteldOp)) : undefined} />
          <nldd-text-cell text={String(a.pogingen)} />
          <nldd-text-cell text={fouttekst(a)} supporting-text={a.httpStatus === undefined ? undefined : `HTTP-status ${a.httpStatus}`} />
          <nldd-text-cell text={datum(a.volgendePoging)} />
        </nldd-table-row>
      ))}
    </nldd-table>
  );
}
