import "@nldd/design-system/simple-section";
import "@nldd/design-system/title";
import "@nldd/design-system/banner";
import "@nldd/design-system/table";
import "@nldd/design-system/text-cell";
import "@nldd/design-system/rich-text";
import "@nldd/design-system/segmented-control";
import "@nldd/design-system/pagination";
import "@nldd/design-system/spacer";
import { useEffect, useRef, useState, type CSSProperties } from "react";
import { haalAanmeldingen, type Aanmelding, type Aanmeldingenlijst, type Wachtrijstatus } from "./api";

const VERVERSEN_MS = 30_000;

const DOELEN: Record<string, string> = {
  aanmeld: "Berichtenuitvraag",
  notificatie: "Notificatieservice",
};

const OORZAKEN: Record<string, string> = {
  HTTP_FOUT: "De bestemming gaf een foutantwoord",
  TIMEOUT: "De bestemming antwoordde niet op tijd",
  NETWERKFOUT: "De bestemming was niet bereikbaar",
  TLS_FOUT: "De beveiligde verbinding met de bestemming lukte niet",
  CONFIGURATIEFOUT: "De instellingen van het magazijn voor deze bestemming kloppen niet",
  SERIALISATIEFOUT: "Het magazijn kon de aanmelding niet omzetten om te versturen",
  OPBOUWFOUT: "Het magazijn kon de aanmelding niet opstellen",
  BERICHT_ONTBREEKT: "Het bericht stond niet meer in het magazijn",
  ONBEKEND: "Een oorzaak die dit portaal niet kent",
};

const datum = (iso: string) => {
  const d = new Date(iso);

  if (Number.isNaN(d.getTime())) return iso;

  return new Intl.DateTimeFormat("nl-NL", { dateStyle: "medium", timeStyle: "short", timeZone: "Europe/Amsterdam" }).format(d);
};

const tijd = (d: Date) => new Intl.DateTimeFormat("nl-NL", { timeStyle: "short", timeZone: "Europe/Amsterdam" }).format(d);

const aantal = (n: number, enkel: string, meer: string) => `${n} ${n === 1 ? enkel : meer}`;

const leeftijd = (iso: string, nu: Date) => {
  const minuten = Math.floor((nu.getTime() - new Date(iso).getTime()) / 60_000);

  if (Number.isNaN(minuten)) return undefined;

  if (minuten < 1) return "minder dan een minuut";

  if (minuten < 60) return aantal(minuten, "minuut", "minuten");

  if (minuten < 48 * 60) return aantal(Math.floor(minuten / 60), "uur", "uur");

  return aantal(Math.floor(minuten / (24 * 60)), "dag", "dagen");
};

const fouttekst = (a: Aanmelding) => {
  if (a.oorzaak) return OORZAKEN[a.oorzaak] ?? OORZAKEN.ONBEKEND;

  return a.pogingen === 0 ? "Nog geen mislukte poging" : "Niet vastgelegd";
};

interface Stand {
  lijst: Aanmeldingenlijst;
  /** De gevraagde pagina, waar de rijen bij horen. */
  pagina: number;
  opgehaaldOm: Date;
}

export function WachtrijPagina() {
  const [keuze, setKeuze] = useState<{ status: Wachtrijstatus; pagina: number }>({ status: "WACHTEND", pagina: 0 });
  const [laatste, setLaatste] = useState<Stand>();
  const [fout, setFout] = useState<string>();
  const { status, pagina } = keuze;
  // De rijen van de vorige pagina horen niet onder het nieuwe paginanummer te staan, ook niet tijdens het laden.
  const stand = laatste?.pagina === pagina ? laatste : undefined;

  const ga = (nieuw: number) => {
    // De fout hoorde bij de vorige pagina.
    setFout(undefined);
    setKeuze({ status, pagina: nieuw });
  };

  useEffect(() => {
    // Een antwoord op een vorige keuze mag de nieuwe niet overschrijven.
    let actueel = true;

    const ververs = () =>
      haalAanmeldingen(status, pagina).then(
        (lijst) => {
          if (!actueel) return;

          // De wachtrij kan intussen korter zijn dan de pagina die openstaat.
          if (pagina > 0 && pagina >= lijst.totalPages) {
            ga(Math.max(0, lijst.totalPages - 1));

            return;
          }

          setLaatste({ lijst, pagina, opgehaaldOm: new Date() });
          setFout(undefined);
        },
        (e: Error) => {
          if (actueel) setFout(e.message);
        },
      );

    ververs();

    const timer = window.setInterval(ververs, VERVERSEN_MS);

    return () => {
      actueel = false;
      window.clearInterval(timer);
    };
  }, [status, pagina]);

  const kiesStatus = (nieuw: Wachtrijstatus) => {
    if (nieuw === status) return;

    // De oude lijst hoort niet onder de nieuwe keuze te staan, ook niet even.
    setLaatste(undefined);
    setFout(undefined);
    setKeuze({ status: nieuw, pagina: 0 });
  };

  // Aantallen en bladerknoppen blijven staan tijdens het laden en na een fout, zodat er een weg terug is.
  const totaal = laatste?.lijst.totalElements;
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
      <nldd-spacer size="24" />
      <Statuskeuze status={status} kies={kiesStatus} />
      <nldd-spacer size="16" />
      {fout && (
        <nldd-banner
          variant="critical"
          text="De wachtrij is niet opgehaald"
          supporting-text={stand ? `${fout}. Hieronder de stand van ${tijd(stand.opgehaaldOm)}.` : fout}
        />
      )}
      {!fout && totaal !== undefined && <Samenvatting status={status} totaal={totaal} />}
      <Voortgang laadt={!fout && !stand} klaar={fout ? "" : `Pagina ${pagina + 1} van ${Math.max(1, paginas)} is opgehaald.`} />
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

const ALLEEN_VOORGELEZEN: CSSProperties = {
  position: "absolute",
  width: 1,
  height: 1,
  margin: -1,
  overflow: "hidden",
  clipPath: "inset(50%)",
  whiteSpace: "nowrap",
};

// Staat er altijd: een schermlezer meldt een wijziging in dit element, maar niet elke meldt er een die gevuld
// binnenkomt. Bij verversen blijft de tekst gelijk, en is er niets te horen.
function Voortgang({ laadt, klaar }: { laadt: boolean; klaar: string }) {
  return (
    <p role="status" style={laadt ? undefined : ALLEEN_VOORGELEZEN}>
      {laadt ? "De wachtrij wordt opgehaald." : klaar}
    </p>
  );
}

function Samenvatting({ status, totaal }: { status: Wachtrijstatus; totaal: number }) {
  if (status === "WACHTEND") {
    return totaal === 0 ? (
      <nldd-banner variant="success" text="Er wachten geen aanmeldingen" />
    ) : (
      <nldd-banner variant="neutral" text={totaal === 1 ? "Er wacht 1 aanmelding" : `Er wachten ${totaal} aanmeldingen`} />
    );
  }

  return totaal === 0 ? (
    <nldd-banner variant="success" text="Er zijn geen definitief mislukte aanmeldingen" />
  ) : (
    <nldd-banner
      variant="warning"
      text={totaal === 1 ? "1 aanmelding is definitief mislukt" : `${totaal} aanmeldingen zijn definitief mislukt`}
      supporting-text="Het magazijn probeert deze niet opnieuw. Ze blijven staan voor onderzoek."
    />
  );
}

// De componenten melden een keuze met een eigen event; volgens hun typen koppel je dat via een ref.
function useEvent<E extends HTMLElement, T>(naam: string, verwerk: (detail: T) => void) {
  const ref = useRef<E>(null);
  const laatste = useRef(verwerk);

  useEffect(() => {
    laatste.current = verwerk;
  });

  useEffect(() => {
    const element = ref.current;
    const luister = (e: Event) => laatste.current((e as CustomEvent<T>).detail);

    element?.addEventListener(naam, luister);

    return () => element?.removeEventListener(naam, luister);
  }, [naam]);

  return ref;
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

function Bladeren({ pagina, totaal, ga }: { pagina: number; totaal: number; ga: (pagina: number) => void }) {
  // Het component telt vanaf 1, de API vanaf 0.
  const ref = useEvent<HTMLElementTagNameMap["nldd-pagination"], { page: number }>("page-change", (d) => ga(d.page - 1));

  return <nldd-pagination ref={ref} current={pagina + 1} total={totaal} />;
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
          <nldd-text-cell row-header text={DOELEN[a.doel] ?? a.doel} supporting-text={`nummer ${a.id}`} />
          <nldd-text-cell text={datum(a.wachtSinds)} supporting-text={wachtend ? leeftijd(a.wachtSinds, stand.opgehaaldOm) : undefined} />
          <nldd-text-cell text={String(a.pogingen)} />
          <nldd-text-cell text={fouttekst(a)} supporting-text={a.httpStatus === undefined ? undefined : `HTTP-status ${a.httpStatus}`} />
          <nldd-text-cell text={datum(a.volgendePoging)} />
        </nldd-table-row>
      ))}
    </nldd-table>
  );
}
