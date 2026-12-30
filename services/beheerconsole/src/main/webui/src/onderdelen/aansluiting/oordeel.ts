import { beoordeel, type Oordeel } from "../../shell/oordeel";
import {
  haalAansluiting,
  haalCertificaten,
  haalContracten,
  haalInstellingen,
  type Aansluiting,
  type Certificaat,
  type Contract,
  type Contractenlijst,
  type Instelling,
} from "./api";

// Afgewezen en ingetrokken zijn besluiten van iemand, geen storing; ze tellen niet mee in het oordeel.
export function contractoordeel({ ingericht, contracten }: Contractenlijst): Oordeel {
  if (!ingericht) {
    return {
      variant: "neutral",
      tekst: "De contracten zijn hier niet te zien",
      toelichting:
        "Dit portaal heeft geen verbinding met een FSC-manager. Gebruikt je magazijn wel FSC, stel dan MAGAZIJN_FSC_MANAGER_URL in.",
      kort: "Dit portaal heeft geen verbinding met een FSC-manager",
    };
  }

  const diensten = (...statussen: Contract["status"][]) =>
    [...new Set(contracten.filter((c) => statussen.includes(c.status)).map((c) => c.dienst))].join(", ");

  if (!diensten("GELDIG", "VERLOOPT_BINNENKORT")) {
    return {
      variant: "critical",
      tekst: "Je magazijn heeft geen geldig contract",
      toelichting: "Via FSC kan het nu geen verkeer ontvangen of versturen.",
    };
  }

  // Al het andere, zodat ook een status die dit scherm niet kent geen groen oordeel geeft.
  const nietGeldig = [
    ...new Set(
      contracten.filter((c) => !["GELDIG", "VERLOOPT_BINNENKORT", "AFGEWEZEN", "INGETROKKEN"].includes(c.status)).map((c) => c.dienst),
    ),
  ].join(", ");
  const binnenkort = diensten("VERLOOPT_BINNENKORT");

  if (nietGeldig) return { variant: "warning", tekst: "Niet elk contract is geldig", toelichting: nietGeldig };

  if (binnenkort) return { variant: "warning", tekst: "Niet elk contract is nog lang geldig", toelichting: binnenkort };

  return { variant: "success", tekst: "De contracten zijn geldig" };
}

// Het ergste eerst. Een certificaat dat niet gelezen is, mag niet onder een groen oordeel verdwijnen.
export function certificaatoordeel(certificaten: Certificaat[]): Oordeel {
  const namen = (...statussen: Certificaat["status"][]) =>
    certificaten.filter((c) => statussen.includes(c.status)).map((c) => c.naam).join(", ");

  if (certificaten.length === 0) return { variant: "warning", tekst: "Er zijn geen certificaten gelezen" };

  const ongeldig = namen("VERLOPEN", "NOG_NIET_GELDIG");
  const binnenkort = namen("VERLOOPT_BINNENKORT");
  const nietGelezen = certificaten
    .filter((c) => !["GELDIG", "VERLOOPT_BINNENKORT", "VERLOPEN", "NOG_NIET_GELDIG"].includes(c.status))
    .map((c) => c.naam)
    .join(", ");

  if (ongeldig) return { variant: "critical", tekst: "Niet elk certificaat is geldig", toelichting: ongeldig };

  if (binnenkort) return { variant: "warning", tekst: "Niet elk certificaat is nog lang geldig", toelichting: binnenkort };

  if (nietGelezen) return { variant: "warning", tekst: "Niet elk certificaat is gelezen", toelichting: nietGelezen };

  return { variant: "success", tekst: "De gelezen certificaten zijn geldig" };
}

export function instellingenoordeel(meldingen: Instelling[]): Oordeel {
  const onveilig = meldingen.filter((m) => m.soort === "ONVEILIG").length;

  if (onveilig > 0) {
    return {
      variant: "critical",
      tekst: onveilig === 1 ? "Er staat 1 beveiliging uit" : `Er staan ${onveilig} beveiligingen uit`,
      toelichting: "Dat kan een bewuste keuze zijn. Controleer of die nog klopt.",
    };
  }

  return meldingen.length > 0
    ? { variant: "warning", tekst: "Er staat geen beveiliging uit, maar niet alles is ingesteld" }
    : { variant: "success", tekst: "Het magazijn meldt geen onveilige instellingen" };
}

// Of het magazijn erin staat, telt pas als het document zelf te vertrouwen is; daarom gaat de verificatie voor.
export function documentoordeel({ oin, verificatie, inschrijving }: Aansluiting): Oordeel {
  switch (verificatie.status) {
    case "GELDIG":
      return inschrijving
        ? { variant: "success", tekst: "Je magazijn staat in het stelseldocument" }
        : {
            variant: "critical",
            tekst: "Je magazijn staat niet in het stelseldocument",
            toelichting: `Er is geen inschrijving met OIN ${oin}. Neem contact op met de stelselbeheerder.`,
          };
    case "ONGELDIG":
      return { variant: "critical", tekst: "Het stelseldocument is niet geldig", toelichting: verificatie.reden };
    default:
      return { variant: "warning", tekst: "Het stelseldocument is niet getoetst", toelichting: verificatie.reden };
  }
}

export const haalStand = async () =>
  (
    await Promise.all([
      beoordeel(haalAansluiting, "De aansluiting is niet opgehaald", (aansluiting) => [documentoordeel(aansluiting)]),
      beoordeel(haalContracten, "De contracten zijn niet opgehaald", (lijst) => [contractoordeel(lijst)]),
      beoordeel(haalCertificaten, "De certificaten zijn niet opgehaald", (certificaten) => [certificaatoordeel(certificaten)]),
      beoordeel(haalInstellingen, "De instellingen zijn niet opgehaald", (meldingen) => [instellingenoordeel(meldingen)]),
    ])
  ).flat();
