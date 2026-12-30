import { haalVanBron } from "../../shell/bron";
import { eisVers } from "../../shell/vers";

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
