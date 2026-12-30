import { beoordeel, type Oordeel } from "../../shell/oordeel";
import { haalAanmeldingen, type Aanmeldingenlijst, type Wachtrijstatus } from "./api";

const aantal = (n: number, enkel: string, meer: string) => `${n} ${n === 1 ? enkel : meer}`;

export const leeftijd = (iso: string, nu: Date) => {
  const minuten = Math.floor((nu.getTime() - new Date(iso).getTime()) / 60_000);

  if (Number.isNaN(minuten)) return undefined;

  if (minuten < 1) return "minder dan een minuut";

  if (minuten < 60) return aantal(minuten, "minuut", "minuten");

  if (minuten < 48 * 60) return aantal(Math.floor(minuten / 60), "uur", "uur");

  return aantal(Math.floor(minuten / (24 * 60)), "dag", "dagen");
};

// Vanaf dan waarschuwt ook de monitoring (MagazijnPublicatieStaatStil).
const TE_LANG_MS = 15 * 60_000;

/** [oudste] is vanaf wanneer de langst wachtende aanmelding weg had gemogen; [nu] is de klok van de console, niet die van de browser. */
export function oordeel(status: Wachtrijstatus, totaal: number, oudste: string | undefined, nu: Date): Oordeel {
  if (status === "WACHTEND") {
    if (totaal === 0) return { variant: "success", tekst: "Er wachten geen aanmeldingen" };

    const wacht = oudste && leeftijd(oudste, nu);

    return {
      variant: oudste && nu.getTime() - new Date(oudste).getTime() > TE_LANG_MS ? "warning" : "neutral",
      tekst: totaal === 1 ? "Er wacht 1 aanmelding" : `Er wachten ${totaal} aanmeldingen`,
      toelichting: wacht && `De oudste wacht ${wacht}`,
    };
  }

  return totaal === 0
    ? { variant: "success", tekst: "Er zijn geen definitief mislukte aanmeldingen" }
    : {
        variant: "warning",
        tekst: totaal === 1 ? "1 aanmelding is definitief mislukt" : `${totaal} aanmeldingen zijn definitief mislukt`,
        toelichting: "Het magazijn probeert deze niet opnieuw. Ze blijven staan voor onderzoek.",
      };
}

/** Beide lijsten samen. [wachtend] is de eerste pagina, en die begint met de oudste. */
const totaaloordeel = (wachtend: Aanmeldingenlijst, mislukt: Aanmeldingenlijst): Oordeel[] => [
  oordeel("WACHTEND", wachtend.totalElements, wachtend.aanmeldingen[0]?.wachtSinds, new Date(wachtend.opgesteldOp)),
  oordeel("MISLUKT", mislukt.totalElements, undefined, new Date(mislukt.opgesteldOp)),
];

export const haalStand = () =>
  beoordeel(
    () => Promise.all([haalAanmeldingen("WACHTEND", 0), haalAanmeldingen("MISLUKT", 0)]),
    "De wachtrij is niet opgehaald",
    ([wachtend, mislukt]) => totaaloordeel(wachtend, mislukt),
  );
