import { haalVanBron } from "../../shell/bron";
import { GeenAntwoord, NietBereikbaar, verstuur } from "../../shell/vraag";

export type Afwijkingstatus = "OPEN" | "AFGEHANDELD";

// De typen volgen het schema Logboekafwijkingenlijst in beheerconsole-api.yaml.
export interface Afwijking {
  id: number;
  opgetredenOp: string;
  soort: string;
  betreft: string;
  afgehandeldOp?: string;
}

export interface Afwijkingenlijst {
  afwijkingen: Afwijking[];
  page: number;
  pageSize: number;
  totalElements: number;
  totalPages: number;
}

export const haalAfwijkingen = (status: Afwijkingstatus, pagina: number) =>
  haalVanBron<Afwijkingenlijst>(`api/v1/logboekafwijkingen?status=${status}&page=${pagina}`, {
    configuratie: "het portaal heeft geen toegang tot het magazijn; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
    bron: "het magazijn gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de werklijst niet ophalen",
    vorm: "het antwoord was geen werklijst; log mogelijk opnieuw in",
  });

const NOG_EENS = "het is niet bekend of het gelukt is; staat het geval nog in de lijst, probeer het dan gerust nog eens";

/** Markeert geval [id] als afgehandeld; het resultaat is of het dat al was. */
export async function handelAf(id: number): Promise<boolean> {
  const antwoord = await verstuur("api/v1/logboekafwijkingen/_afhandelen", { id }).catch((e: Error) => {
    throw e instanceof GeenAntwoord || e instanceof NietBereikbaar ? new Error(`${e.message}; ${NOG_EENS}`) : e;
  });
  const inhoud: { wasAlAfgehandeld?: unknown; type?: string; detail?: string } | null = await antwoord.json().catch(() => null);

  if (antwoord.status === 200 && typeof inhoud?.wasAlAfgehandeld === "boolean") return inhoud.wasAlAfgehandeld;

  if (antwoord.status === 400) throw new Error("dit geval staat niet op de werklijst van het magazijn; er is niets afgehandeld");

  // Zonder type komt het antwoord van iets tussen de browser en het portaal in.
  if (antwoord.status === 403) throw new Error((inhoud?.type && inhoud.detail) || "je mag met dit account geen gevallen afhandelen");

  if (inhoud?.type === "urn:fbs:fout:configuratie-mismatch") {
    throw new Error("het portaal en het magazijn zijn niet goed op elkaar ingesteld; blijft dit zo, meld het dan bij wie het magazijn technisch beheert");
  }

  throw new Error(NOG_EENS);
}
