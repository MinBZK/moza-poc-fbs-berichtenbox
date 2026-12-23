import { haalVanBron } from "../../shell/bron";

// De typen volgen het schema Aansluiting in beheerconsole-api.yaml.
export interface Aansluiting {
  oin: string;
  verificatie: { status: "GELDIG" | "ONGELDIG" | "NIET_GETOETST"; reden?: string };
  inschrijving?: { naam: string; magazijnUrl: string };
  document?: { uitgever: string; omgeving: string; versie: string; uitgegevenOp: string; geldigTot: string };
}

export const haalAansluiting = () =>
  haalVanBron<Aansluiting>("api/v1/aansluiting", {
    configuratie: "het portaal is niet ingesteld op het stelselregister, dus opnieuw proberen helpt niet",
    bron: "het stelselregister gaf geen bruikbaar antwoord",
    portaal: "het portaal kon de aansluiting niet ophalen",
    vorm: "het antwoord was geen aansluiting; log mogelijk opnieuw in",
  });
