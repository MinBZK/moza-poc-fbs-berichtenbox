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

const onleesbaar = (iso: string) => Number.isNaN(Date.parse(iso));

export async function haalMeldingen(): Promise<Meldingenoverzicht> {
  const antwoord = await vraag("api/v1/meldingen");

  if (!antwoord.ok) throw new Error(`de console kon de meldingen niet ophalen (${antwoord.status})`);

  // Een HTML-pagina in plaats van JSON (bijvoorbeeld van een proxy ervoor) is geen lijst met meldingen.
  if (!antwoord.headers.get("Content-Type")?.includes("application/json")) {
    throw new Error("het antwoord was geen lijst met meldingen; log mogelijk opnieuw in");
  }

  // De melding van de JSON-lezer is Engels en zegt een beheerder niets.
  const overzicht: Meldingenoverzicht | undefined = await antwoord.json().catch(() => undefined);

  // Met een onleesbaar tijdstip is elke vergelijking onwaar, en zou een zwijgende monitoring in orde lijken.
  if (!overzicht || [overzicht.opgesteldOp, overzicht.volledigVanaf, overzicht.laatsteHartslag ?? overzicht.opgesteldOp].some(onleesbaar)) {
    throw new Error("het antwoord van de console was niet te lezen");
  }

  return overzicht;
}
