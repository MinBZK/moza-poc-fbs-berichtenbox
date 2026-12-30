import { beoordeel, type Oordeel } from "../../shell/oordeel";
import { haalAfhankelijkheden, type Afhankelijkheid, type Afhankelijkhedenlijst } from "./api";

// Een magazijn kan meer bestemmingen hebben; die staan er onder de naam die het magazijn zelf gebruikt.
export const DIENSTEN: Record<string, [naam: string, gevolg: string]> = {
  profielservice: ["Profielservice", "Zonder deze dienst lukt het aanleveren van berichten aan burgers en bedrijven niet"],
  aanmeld: ["Berichtenuitvraag", "Lukt het aanmelden niet, dan ziet de ontvanger een nieuw bericht pas na opnieuw ophalen"],
  notificatie: ["Notificatieservice", "Lukt het aanmelden niet, dan komt de notificatie later of helemaal niet"],
};

export const naam = (a: Afhankelijkheid) => DIENSTEN[a.naam]?.[0] ?? a.naam;

export function oordeel({ ingericht, omgeving, afhankelijkheden }: Afhankelijkhedenlijst): Oordeel {
  const met = (gezocht: (a: Afhankelijkheid) => boolean) => afhankelijkheden.filter(gezocht).map(naam).join(", ");

  if (!ingericht) {
    return {
      variant: "neutral",
      tekst: "De afhankelijkheden zijn hier niet te zien",
      toelichting: "Dit portaal heeft geen verbinding met de monitoring. Stel BEHEERPORTAAL_PROMETHEUS_URL in.",
      kort: "Dit portaal heeft geen verbinding met de monitoring",
    };
  }

  if (afhankelijkheden.length === 0) {
    return {
      variant: "warning",
      tekst: "Er zijn geen meetgegevens van je magazijn",
      toelichting: `De monitoring meet nu niets in de omgeving ${omgeving}. Staat het magazijn aan, en leest de monitoring deze omgeving?`,
    };
  }

  const stuk = met((a) => a.stand === "STORING_BIJ_DIENST" || a.stand === "FOUT_IN_KOPPELING");
  const deels = met((a) => a.stand === "BEREIKBAAR" && (a.percentageMislukt ?? 0) > 0);
  const vreemd = met((a) => !["BEREIKBAAR", "STORING_BIJ_DIENST", "FOUT_IN_KOPPELING", "GEEN_AANROEPEN"].includes(a.stand));
  const onbekend = met((a) => a.stand === "GEEN_AANROEPEN");

  if (stuk) return { variant: "critical", tekst: "Bij een of meer diensten mislukten de laatste aanroepen", toelichting: stuk };

  if (deels) return { variant: "warning", tekst: "Een deel van de aanroepen mislukte", toelichting: deels };

  if (vreemd) return { variant: "warning", tekst: "Dit scherm kent niet elke stand", toelichting: vreemd };

  if (onbekend) return { variant: "neutral", tekst: "Niet van elke dienst is bekend of hij bereikbaar was", toelichting: onbekend };

  return { variant: "success", tekst: "Alle diensten waren het laatste kwartier bereikbaar" };
}

export const haalStand = () => beoordeel(haalAfhankelijkheden, "De afhankelijkheden zijn niet opgehaald", (lijst) => [oordeel(lijst)]);
