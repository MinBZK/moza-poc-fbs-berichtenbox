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

export async function haalMeldingen(): Promise<Melding[]> {
  const antwoord = await fetch(import.meta.env.BASE_URL + "api/v1/meldingen", { headers: { Accept: "application/json" } });

  if (!antwoord.ok) throw new Error(`de console kon de meldingen niet ophalen (${antwoord.status})`);

  return (await antwoord.json()).meldingen;
}
