import { haalVanBron } from "../../shell/bron";
import { isTijdstip } from "../../shell/datum";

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
  const lijst = await haalVanBron<Aanmeldingenlijst>(`api/v1/aanmeldingen?status=${status}&page=${pagina}`, {
    configuratie: "het portaal heeft geen toegang tot het magazijn; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
    bron: "het magazijn gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de wachtrij niet ophalen",
    vorm: "het antwoord was geen wachtrij; log mogelijk opnieuw in",
  });

  // Anders zou een aanmelding die te lang wacht geen waarschuwing geven.
  if (!isTijdstip(lijst.opgesteldOp)) throw new Error("het antwoord van het portaal was niet te lezen");

  return lijst;
}
