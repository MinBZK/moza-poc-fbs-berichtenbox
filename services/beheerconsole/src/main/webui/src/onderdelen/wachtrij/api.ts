import { haalVanBron } from "../../shell/bron";
import { eisVers } from "../../shell/vers";
import { GeenAntwoord, NietBereikbaar, verstuur } from "../../shell/vraag";

export type Wachtrijstatus = "WACHTEND" | "MISLUKT";

// De typen volgen het schema Aanmeldingenlijst in beheerconsole-api.yaml.
export interface Aanmelding {
  id: number;
  doel: string;
  wachtSinds: string;
  pogingen: number;
  volgendePoging: string;
  oorzaak?: string;
  httpStatus?: number;
}

export interface Aanmeldingenlijst {
  aanmeldingen: Aanmelding[];
  /** Over alle pagina's; leeg bij een ouder magazijn. */
  bestemmingen: { doel: string; aantal: number }[];
  opgesteldOp: string;
  page: number;
  pageSize: number;
  totalElements: number;
  totalPages: number;
}

export async function haalAanmeldingen(status: Wachtrijstatus, pagina: number): Promise<Aanmeldingenlijst> {
  const pad = `api/v1/aanmeldingen?status=${status}&page=${pagina}`;
  const lijst = await haalVanBron<Aanmeldingenlijst | null>(pad, {
    configuratie: "het portaal heeft geen toegang tot het magazijn; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
    bron: "het magazijn gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de wachtrij niet ophalen",
    vorm: "het antwoord was geen wachtrij; log mogelijk opnieuw in",
  });

  if (!lijst) throw new Error("het antwoord van het portaal was niet te lezen");

  // Anders zou een aanmelding die te lang wacht geen waarschuwing geven.
  eisVers(pad, lijst.opgesteldOp);

  return lijst;
}

const CONFIGURATIE = "urn:fbs:fout:configuratie-mismatch";

const NOG_EENS = "het is niet bekend of het gelukt is; probeer het gerust nog eens, dat kan geen kwaad";

/** Biedt alle definitief mislukte aanmeldingen voor [doel] opnieuw aan; het resultaat is hoeveel dat er waren. */
export async function biedOpnieuwAan(doel: string): Promise<number> {
  const antwoord = await verstuur("api/v1/aanmeldingen/_heraanbieden", { doel }).catch((e: Error) => {
    throw e instanceof GeenAntwoord || e instanceof NietBereikbaar ? new Error(`${e.message}; ${NOG_EENS}`) : e;
  });
  const inhoud: { aantal?: unknown; type?: string; detail?: string } | null = await antwoord.json().catch(() => null);

  if (antwoord.status === 200 && typeof inhoud?.aantal === "number") return inhoud.aantal;

  // Zonder type komt het antwoord van iets tussen de browser en het portaal in.
  if (antwoord.status === 403) throw new Error((inhoud?.type && inhoud.detail) || "je mag met dit account geen aanmeldingen opnieuw aanbieden");

  if (antwoord.status === 400) throw new Error("het portaal kent deze bestemming niet; er is niets opnieuw aangeboden");

  if (inhoud?.type === CONFIGURATIE) {
    throw new Error("het portaal en het magazijn zijn niet goed op elkaar ingesteld; blijft dit zo, meld het dan bij wie het magazijn technisch beheert");
  }

  throw new Error(NOG_EENS);
}
