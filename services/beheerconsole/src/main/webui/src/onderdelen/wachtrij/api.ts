import { vraag } from "../../shell/vraag";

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

const CONFIGURATIE = "urn:fbs:fout:configuratie-mismatch";

export async function haalAanmeldingen(status: Wachtrijstatus, pagina: number): Promise<Aanmeldingenlijst> {
  const antwoord = await vraag(`api/v1/aanmeldingen?status=${status}&page=${pagina}`);

  if (antwoord.status === 502) {
    // Een 502 zonder leesbare body komt van iets tussen de browser en het portaal in.
    const probleem: { type?: string } = await antwoord.json().catch(() => ({}));

    throw new Error(
      probleem.type === CONFIGURATIE
        ? "het portaal heeft geen toegang tot het magazijn; de instellingen kloppen niet, dus opnieuw proberen helpt niet"
        : "het magazijn gaf geen bruikbaar antwoord",
    );
  }

  if (!antwoord.ok) throw new Error(`het portaal kon de wachtrij niet ophalen (${antwoord.status})`);

  // Een HTML-pagina in plaats van JSON (bijvoorbeeld van een proxy ervoor) is geen wachtrij.
  if (!antwoord.headers.get("Content-Type")?.includes("application/json")) {
    throw new Error("het antwoord was geen wachtrij; log mogelijk opnieuw in");
  }

  return antwoord.json().catch(() => {
    throw new Error("het antwoord van het portaal was niet te lezen");
  });
}
