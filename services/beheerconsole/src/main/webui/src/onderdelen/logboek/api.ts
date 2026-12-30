import { haalVanBron } from "../../shell/bron";

// De typen volgen het schema Logboekafwijkingenlijst in beheerconsole-api.yaml.
export interface Afwijking {
  id: number;
  opgetredenOp: string;
  soort: string;
  betreft: string;
}

export interface Afwijkingenlijst {
  afwijkingen: Afwijking[];
  page: number;
  pageSize: number;
  totalElements: number;
  totalPages: number;
}

export const haalAfwijkingen = (pagina: number) =>
  haalVanBron<Afwijkingenlijst>(`api/v1/logboekafwijkingen?page=${pagina}`, {
    configuratie: "het portaal heeft geen toegang tot het magazijn; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
    bron: "het magazijn gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de werklijst niet ophalen",
    vorm: "het antwoord was geen werklijst; log mogelijk opnieuw in",
  });
