import { haalVanBron } from "../../shell/bron";

export interface Wisfout {
  soort: string;
  aantal: number;
}

// De typen volgen het schema Wisoverzicht in beheerconsole-api.yaml.
export interface Wisoverzicht {
  ingericht: boolean;
  omgeving: string;
  stand?: "LOOPT" | "FOUTEN" | "LOOPT_ACHTER" | "STAAT_STIL" | "NOG_GEEN_RONDE" | "GEEN_MEETGEGEVENS";
  laatsteRondeOp?: string;
  laatsteGeslaagdeRondeOp?: string;
  aantalWachtend?: number;
  achterstandSeconden?: number;
  aantalGewist?: number;
  fouten?: Wisfout[];
  dashboardUrl?: string;
}

export const haalWissen = () =>
  haalVanBron<Wisoverzicht>("api/v1/wissen", {
    configuratie: "de monitoring (Prometheus) weigert het portaal; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
    bron: "de monitoring (Prometheus) gaf geen bruikbaar antwoord, dus of het wissen loopt is nu niet bekend",
    portaal: "het portaal kon de gegevens over het wissen niet ophalen",
    vorm: "het antwoord ging niet over het wissen; log mogelijk opnieuw in",
  });
