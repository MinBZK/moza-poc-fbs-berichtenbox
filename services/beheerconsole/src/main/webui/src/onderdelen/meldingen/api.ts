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
  volledigVanaf: string;
  laatsteHartslag?: string;
}

export async function haalMeldingen(): Promise<Meldingenoverzicht> {
  let antwoord: Response;

  try {
    antwoord = await fetch(import.meta.env.BASE_URL + "api/v1/meldingen", { headers: { Accept: "application/json" } });
  } catch {
    throw new Error("de console is niet bereikbaar");
  }

  if (!antwoord.ok) throw new Error(`de console kon de meldingen niet ophalen (${antwoord.status})`);

  // Achter de inlogmuur komt na een verlopen sessie een HTML-pagina terug in plaats van JSON.
  if (!antwoord.headers.get("Content-Type")?.includes("application/json")) {
    throw new Error("het antwoord was geen lijst met meldingen; log mogelijk opnieuw in");
  }

  return antwoord.json();
}
