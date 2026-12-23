import { haalVanBron } from "../../shell/bron";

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
  page: number;
  pageSize: number;
  totalElements: number;
  totalPages: number;
}

export const haalAanmeldingen = (status: Wachtrijstatus, pagina: number) =>
  haalVanBron<Aanmeldingenlijst>(`api/v1/aanmeldingen?status=${status}&page=${pagina}`, {
    configuratie: "het portaal heeft geen toegang tot het magazijn; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
    bron: "het magazijn gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de wachtrij niet ophalen",
    vorm: "het antwoord was geen wachtrij; log mogelijk opnieuw in",
  });
