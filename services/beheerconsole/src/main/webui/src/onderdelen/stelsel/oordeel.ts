import { beoordeel, type Oordeel } from "../../shell/oordeel";
import { GeenStelseldocument, haalStelseloverzicht, type Stelseloverzicht } from "./api";

const VERIFICATIE = {
  GELDIG: { variant: "success", tekst: "Het stelseldocument is geldig" },
  ONGELDIG: { variant: "critical", tekst: "Het stelseldocument is niet geldig" },
  NIET_GETOETST: { variant: "warning", tekst: "Het stelseldocument is niet getoetst" },
} as const;

export function oordeel({ verificatie, organisaties }: Stelseloverzicht): Oordeel {
  if (verificatie.status === "GELDIG" && organisaties.length === 0) {
    return { variant: "warning", tekst: "Er zijn geen magazijnen aangesloten", toelichting: "Het stelseldocument is geldig, maar er staat geen magazijn in" };
  }

  return {
    ...(VERIFICATIE[verificatie.status] ?? { variant: "warning", tekst: "Dit scherm kent de stand van het stelseldocument niet" }),
    toelichting: verificatie.reden,
  };
}

// Alleen een 502 zegt iets over het stelseldocument; sessie, netwerk en andere fouten niet.
export const foutkop = (fout: Error) => (fout instanceof GeenStelseldocument ? "Geen stelseldocument" : "Het overzicht van magazijnen is niet opgehaald");

export const haalStand = () =>
  beoordeel(haalStelseloverzicht, foutkop, (overzicht) => {
    const uitkomst = oordeel(overzicht);
    const aantal = overzicht.organisaties.length;

    // Alleen bij een geldig document zegt het aantal iets.
    return uitkomst.variant === "success"
      ? [{ ...uitkomst, toelichting: aantal === 1 ? "Er is 1 magazijn aangesloten" : `Er zijn ${aantal} magazijnen aangesloten` }]
      : [uitkomst];
  });
