import { haalVanBron } from "../../shell/bron";

// De typen volgen het schema Afhankelijkhedenlijst in beheerconsole-api.yaml.
export interface Afhankelijkheid {
  naam: string;
  stand: "BEREIKBAAR" | "STORING_BIJ_DIENST" | "FOUT_IN_KOPPELING" | "GEEN_AANROEPEN";
  percentageMislukt?: number;
  oorzaak?: string;
}

export interface Afhankelijkhedenlijst {
  ingericht: boolean;
  omgeving: string;
  afhankelijkheden: Afhankelijkheid[];
  dashboardUrl?: string;
}

export const haalAfhankelijkheden = () =>
  haalVanBron<Afhankelijkhedenlijst>("api/v1/afhankelijkheden", {
    configuratie: "de monitoring (Prometheus) weigert het portaal; de instellingen kloppen niet, dus opnieuw proberen helpt niet",
    bron: "de monitoring (Prometheus) gaf geen bruikbaar antwoord, dus of de diensten bereikbaar zijn is nu niet bekend",
    portaal: "het portaal kon de afhankelijkheden niet ophalen",
    vorm: "het antwoord was geen lijst met afhankelijkheden; log mogelijk opnieuw in",
  });
