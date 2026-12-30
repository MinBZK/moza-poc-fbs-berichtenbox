import { vraag } from "../../shell/vraag";

// De typen volgen het schema Stelseloverzicht in beheerconsole-api.yaml.
export interface Stelseloverzicht {
  verificatie: { status: "GELDIG" | "ONGELDIG" | "NIET_GETOETST"; reden?: string };
  document?: { uitgever: string; omgeving: string; versie: string; uitgegevenOp: string; geldigTot: string };
  ondertekening?: { kid: string; onderwerp: string; certificaatGeldigTot: string };
  organisaties: { oin: string; naam: string; magazijnUrl: string }[];
}

/** Het stelselregister gaf geen document (502); elke andere fout zegt niets over het document. */
export class GeenStelseldocument extends Error {
  constructor() {
    super("het stelselregister gaf geen document");
  }
}

export async function haalStelseloverzicht(): Promise<Stelseloverzicht> {
  const antwoord = await vraag("api/v1/stelsel");

  if (antwoord.status === 502) throw new GeenStelseldocument();

  if (!antwoord.ok) throw new Error(`de console kon het overzicht niet maken (${antwoord.status})`);

  if (!antwoord.headers.get("Content-Type")?.includes("application/json")) {
    throw new Error("het antwoord was geen overzicht van magazijnen; log mogelijk opnieuw in");
  }

  // De melding van de JSON-lezer is Engels en zegt een beheerder niets.
  return antwoord.json().catch(() => {
    throw new Error("het antwoord van de console was niet te lezen");
  });
}

/** De naam per OIN; niet uit een document dat bij de controle is afgekeurd. */
export async function haalMagazijnnamen(): Promise<Record<string, string>> {
  const { verificatie, organisaties } = await haalStelseloverzicht();

  return verificatie.status === "ONGELDIG" ? {} : Object.fromEntries(organisaties.map((o) => [o.oin, o.naam]));
}
