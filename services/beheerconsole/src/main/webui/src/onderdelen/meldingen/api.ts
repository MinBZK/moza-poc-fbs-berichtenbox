import { isTijdstip } from "../../shell/datum";
import { eisVers } from "../../shell/vers";
import { vraag } from "../../shell/vraag";

// De typen volgen het schema Meldingenoverzicht in beheerconsole-api.yaml.
export interface Melding {
  id: string;
  naam: string;
  status: "ACTIEF" | "OPGELOST";
  ernst?: string;
  samenvatting?: string;
  beschrijving?: string;
  handleiding?: string;
  labels: Record<string, string>;
  begonnenOp: string;
  opgelostOp?: string;
  laatstOntvangenOp: string;
}

export interface Meldingenoverzicht {
  meldingen: Melding[];
  opgesteldOp: string;
  volledigVanaf: string;
  laatsteHartslag?: string;
}

const PAD = "api/v1/meldingen";

export async function haalMeldingen(): Promise<Meldingenoverzicht> {
  const antwoord = await vraag(PAD);

  if (!antwoord.ok) throw new Error(`de console kon de meldingen niet ophalen (${antwoord.status})`);

  // Een HTML-pagina in plaats van JSON (bijvoorbeeld van een proxy ervoor) is geen lijst met meldingen.
  if (!antwoord.headers.get("Content-Type")?.includes("application/json")) {
    throw new Error("het antwoord was geen lijst met meldingen; log mogelijk opnieuw in");
  }

  // De melding van de JSON-lezer is Engels en zegt een beheerder niets.
  const overzicht: Meldingenoverzicht | undefined = await antwoord.json().catch(() => undefined);

  // Anders zou een zwijgende monitoring in orde lijken.
  if (!overzicht || ![overzicht.volledigVanaf, overzicht.laatsteHartslag ?? overzicht.volledigVanaf].every(isTijdstip)) {
    throw new Error("het antwoord van de console was niet te lezen");
  }

  eisVers(PAD, overzicht.opgesteldOp);

  return overzicht;
}
