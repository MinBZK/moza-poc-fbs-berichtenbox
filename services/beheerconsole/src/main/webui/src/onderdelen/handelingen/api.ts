import { haalVanBron } from "../../shell/bron";

// De typen volgen het schema Handelingenlijst in beheerconsole-api.yaml.
export interface Handeling {
  id: number;
  begonnenOp: string;
  beheerder: string;
  soort: string;
  betreft?: string;
  uitkomst: string;
}

export interface Handelingenlijst {
  handelingen: Handeling[];
  page: number;
  pageSize: number;
  totalElements: number;
  totalPages: number;
}

export const haalHandelingen = (pagina: number) =>
  haalVanBron<Handelingenlijst>(`api/v1/handelingen?page=${pagina}`, {
    configuratie: "het magazijn kan niet nagaan wie dit vraagt; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
    bron: "het magazijn gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de handelingen niet ophalen",
    vorm: "het antwoord was geen lijst met handelingen; log mogelijk opnieuw in",
  });
